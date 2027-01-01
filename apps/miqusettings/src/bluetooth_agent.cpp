#include "bluetooth_agent.hpp"
#include <cstdio>
#include "bluetooth_backend.hpp"
#include <miqutoolkit/core/app_engine.hpp>
#include <iostream>
#include <algorithm>

namespace miqu {

BluetoothAgent::BluetoothAgent() = default;

BluetoothAgent::~BluetoothAgent() {
    stop();
}

std::string BluetoothAgent::extract_mac_from_path(const sdbus::ObjectPath& path) {
    std::string s = path;
    size_t dev_idx = s.find("dev_");
    if (dev_idx == std::string::npos) return s;
    std::string raw = s.substr(dev_idx + 4);
    std::replace(raw.begin(), raw.end(), '_', ':');
    return raw;
}

static std::mutex s_name_cache_mutex;
static std::unordered_map<std::string, std::string> s_name_cache;

void BluetoothAgent::cache_device_name(const std::string& mac, const std::string& name) {
    if (mac.empty() || name.empty()) return;
    std::lock_guard<std::mutex> lock(s_name_cache_mutex);
    s_name_cache[mac] = name;
}

std::string BluetoothAgent::get_cached_device_name(const std::string& mac) {
    std::lock_guard<std::mutex> lock(s_name_cache_mutex);
    auto it = s_name_cache.find(mac);
    if (it != s_name_cache.end()) return it->second;
    return "";
}

std::string BluetoothAgent::resolve_device_name(const sdbus::ObjectPath& path, const std::string& mac) {
    std::string cached = get_cached_device_name(mac);
    if (!cached.empty()) return cached;

    try {
        if (m_connection) {
            auto dev_proxy = sdbus::createProxy(*m_connection, sdbus::ServiceName{"org.bluez"}, path);
            try {
                std::string alias = dev_proxy->getProperty("Alias").onInterface("org.bluez.Device1").get<std::string>();
                if (!alias.empty()) {
                    cache_device_name(mac, alias);
                    return alias;
                }
            } catch (const std::exception& e) { std::fprintf(stderr, "[bluetooth_agent] Ignored error: %s\n", e.what()); }
            try {
                std::string name = dev_proxy->getProperty("Name").onInterface("org.bluez.Device1").get<std::string>();
                if (!name.empty()) {
                    cache_device_name(mac, name);
                    return name;
                }
            } catch (const std::exception& e) { std::fprintf(stderr, "[bluetooth_agent] Ignored error: %s\n", e.what()); }
        }
    } catch (const std::exception& e) { std::fprintf(stderr, "[bluetooth_agent] Ignored error: %s\n", e.what()); }
    return mac;
}

bool BluetoothAgent::start() {
    if (m_running) return true;
    m_alive = std::make_shared<std::atomic<bool>>(true);
    std::weak_ptr<std::atomic<bool>> weak_alive = m_alive;

    try {
        m_connection = sdbus::createSystemBusConnection();
        m_agent_object = sdbus::createObject(*m_connection, m_agent_path);

        m_agent_object->addVTable(
            sdbus::registerMethod("Release")
                .implementedAs([this, weak_alive]() {
                    if (auto a = weak_alive.lock(); a && *a) {
                        m_running = false;
                    }
                }),
            sdbus::registerMethod("RequestPinCode")
                .withInputParamNames("device")
                .withOutputParamNames("pincode")
                .implementedAs([this, weak_alive](sdbus::Result<std::string> result, sdbus::ObjectPath device) {
                    auto a = weak_alive.lock();
                    if (!a || !*a) {
                        result.returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Canceled"}, "Agent stopped"));
                        return;
                    }
                    std::string mac = extract_mac_from_path(device);
                    std::string dev_name = resolve_device_name(device, mac);

                    if (m_on_request_pin) {
                        if (auto engine = AppEngine::instance()) {
                            auto res_ptr = std::make_shared<sdbus::Result<std::string>>(std::move(result));
                            engine->post([this, weak_alive, dev_name, mac, res_ptr]() {
                                auto alive = weak_alive.lock();
                                if (!alive || !*alive || !m_on_request_pin) {
                                    res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Canceled"}, "Agent stopped"));
                                    return;
                                }
                                m_on_request_pin(dev_name, mac, [res_ptr](const std::string& pin) {
                                    if (!pin.empty()) {
                                        res_ptr->returnResults(pin);
                                    } else {
                                        res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "PIN entry rejected"));
                                    }
                                });
                            });
                            return;
                        }
                    }
                    result.returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "No PIN handler available"));
                }),
            sdbus::registerMethod("DisplayPinCode")
                .withInputParamNames("device", "pincode")
                .implementedAs([this, weak_alive](sdbus::ObjectPath device, std::string pincode) {
                    auto a = weak_alive.lock();
                    if (!a || !*a) return;
                    std::string mac = extract_mac_from_path(device);
                    std::string dev_name = resolve_device_name(device, mac);
                    uint32_t numeric = 0;
                    try { numeric = static_cast<uint32_t>(std::stoul(pincode)); } catch (const std::exception& e) { std::fprintf(stderr, "[bluetooth_agent] Ignored error: %s\n", e.what()); }
                    if (auto engine = AppEngine::instance()) {
                        engine->post([this, weak_alive, dev_name, mac, numeric]() {
                            auto alive = weak_alive.lock();
                            if (!alive || !*alive) return;
                            if (m_on_display_passkey) {
                                m_on_display_passkey(dev_name, mac, numeric);
                            }
                        });
                    }
                }),
            sdbus::registerMethod("RequestPasskey")
                .withInputParamNames("device")
                .withOutputParamNames("passkey")
                .implementedAs([this, weak_alive](sdbus::Result<uint32_t> result, sdbus::ObjectPath device) {
                    auto a = weak_alive.lock();
                    if (!a || !*a) {
                        result.returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Canceled"}, "Agent stopped"));
                        return;
                    }
                    std::string mac = extract_mac_from_path(device);
                    std::string dev_name = resolve_device_name(device, mac);
                    if (m_on_request_pin) {
                        if (auto engine = AppEngine::instance()) {
                            auto res_ptr = std::make_shared<sdbus::Result<uint32_t>>(std::move(result));
                            engine->post([this, weak_alive, dev_name, mac, res_ptr]() {
                                auto alive = weak_alive.lock();
                                if (!alive || !*alive || !m_on_request_pin) {
                                    res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Canceled"}, "Agent stopped"));
                                    return;
                                }
                                m_on_request_pin(dev_name, mac, [res_ptr](const std::string& pin) {
                                    try {
                                        if (!pin.empty()) {
                                            uint32_t pk = static_cast<uint32_t>(std::stoul(pin));
                                            res_ptr->returnResults(pk);
                                            return;
                                        }
                                    } catch (const std::exception& e) { std::fprintf(stderr, "[bluetooth_agent] Ignored error: %s\n", e.what()); }
                                    res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "Invalid or rejected passkey"));
                                });
                            });
                            return;
                        }
                    }
                    result.returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "No passkey handler available"));
                }),
            sdbus::registerMethod("DisplayPasskey")
                .withInputParamNames("device", "passkey", "entered")
                .implementedAs([this, weak_alive](sdbus::ObjectPath device, uint32_t passkey, uint16_t) {
                    auto a = weak_alive.lock();
                    if (!a || !*a) return;
                    std::string mac = extract_mac_from_path(device);
                    std::string dev_name = resolve_device_name(device, mac);

                    if (auto engine = AppEngine::instance()) {
                        engine->post([this, weak_alive, dev_name, mac, passkey]() {
                            auto alive = weak_alive.lock();
                            if (!alive || !*alive) return;
                            if (m_on_display_passkey) {
                                m_on_display_passkey(dev_name, mac, passkey);
                            }
                        });
                    }
                }),
            sdbus::registerMethod("RequestConfirmation")
                .withInputParamNames("device", "passkey")
                .implementedAs([this, weak_alive](sdbus::Result<> result, sdbus::ObjectPath device, uint32_t passkey) {
                    auto a = weak_alive.lock();
                    if (!a || !*a) {
                        result.returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Canceled"}, "Agent stopped"));
                        return;
                    }
                    std::string mac = extract_mac_from_path(device);
                    std::string dev_name = resolve_device_name(device, mac);

                    if (auto engine = AppEngine::instance()) {
                        auto res_ptr = std::make_shared<sdbus::Result<>>(std::move(result));
                        engine->post([this, weak_alive, dev_name, mac, passkey, res_ptr]() {
                            auto alive = weak_alive.lock();
                            if (!alive || !*alive) {
                                res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Canceled"}, "Agent stopped"));
                                return;
                            }
                            if (m_on_request_confirmation) {
                                m_on_request_confirmation(dev_name, mac, passkey, [res_ptr](bool confirmed) {
                                    if (confirmed) {
                                        res_ptr->returnResults();
                                    } else {
                                        res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "Pairing rejected by user"));
                                    }
                                });
                            } else {
                                res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "No confirmation UI"));
                            }
                        });
                    } else {
                        result.returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "No UI loop"));
                    }
                }),
            sdbus::registerMethod("RequestAuthorization")
                .withInputParamNames("device")
                .implementedAs([this, weak_alive](sdbus::Result<> result, sdbus::ObjectPath device) {
                    auto a = weak_alive.lock();
                    if (!a || !*a) {
                        result.returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Canceled"}, "Agent stopped"));
                        return;
                    }
                    std::string mac = extract_mac_from_path(device);
                    std::string dev_name = resolve_device_name(device, mac);

                    if (auto engine = AppEngine::instance()) {
                        auto res_ptr = std::make_shared<sdbus::Result<>>(std::move(result));
                        engine->post([this, weak_alive, dev_name, mac, res_ptr]() {
                            auto alive = weak_alive.lock();
                            if (!alive || !*alive) {
                                res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Canceled"}, "Agent stopped"));
                                return;
                            }
                            if (m_on_request_authorization) {
                                m_on_request_authorization(dev_name, mac, [res_ptr](bool auth) {
                                    if (auth) {
                                        res_ptr->returnResults();
                                    } else {
                                        res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "Authorization rejected"));
                                    }
                                });
                            } else {
                                res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "No authorization UI"));
                            }
                        });
                    } else {
                        result.returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "No UI loop"));
                    }
                }),
            sdbus::registerMethod("AuthorizeService")
                .withInputParamNames("device", "uuid")
                .implementedAs([this, weak_alive](sdbus::Result<> result, sdbus::ObjectPath device, std::string) {
                    auto a = weak_alive.lock();
                    if (!a || !*a) {
                        result.returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Canceled"}, "Agent stopped"));
                        return;
                    }
                    // Check if device is already paired/trusted or prompt via authorization callback
                    std::string mac = extract_mac_from_path(device);
                    std::string dev_name = resolve_device_name(device, mac);
                    if (m_on_request_authorization) {
                        if (auto engine = AppEngine::instance()) {
                            auto res_ptr = std::make_shared<sdbus::Result<>>(std::move(result));
                            engine->post([this, weak_alive, dev_name, mac, res_ptr]() {
                                auto alive = weak_alive.lock();
                                if (!alive || !*alive || !m_on_request_authorization) {
                                    res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Canceled"}, "Agent stopped"));
                                    return;
                                }
                                m_on_request_authorization(dev_name, mac, [res_ptr](bool auth) {
                                    if (auth) {
                                        res_ptr->returnResults();
                                    } else {
                                        res_ptr->returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "Service authorization rejected"));
                                    }
                                });
                            });
                            return;
                        }
                    }
                    result.returnError(sdbus::Error(sdbus::Error::Name{"org.bluez.Error.Rejected"}, "No service authorization handler available"));
                }),
            sdbus::registerMethod("Cancel")
                .implementedAs([this, weak_alive]() {
                    auto a = weak_alive.lock();
                    if (!a || !*a) return;
                    if (auto engine = AppEngine::instance()) {
                        engine->post([this, weak_alive]() {
                            auto alive = weak_alive.lock();
                            if (!alive || !*alive) return;
                            if (m_on_cancel) m_on_cancel();
                        });
                    }
                })
        ).forInterface("org.bluez.Agent1");

        m_connection->enterEventLoopAsync();

        m_manager_proxy = sdbus::createProxy(*m_connection, sdbus::ServiceName{"org.bluez"}, sdbus::ObjectPath{"/org/bluez"});
        m_manager_proxy->callMethod("RegisterAgent")
            .onInterface("org.bluez.AgentManager1")
            .withArguments(m_agent_path, "KeyboardDisplay");

        m_manager_proxy->callMethod("RequestDefaultAgent")
            .onInterface("org.bluez.AgentManager1")
            .withArguments(m_agent_path);

        m_running = true;
        return true;
    } catch (const sdbus::Error& e) {
        std::cerr << "[BluetoothAgent] Failed to register agent: " << e.getMessage() << std::endl;
        stop();
        return false;
    }
}

void BluetoothAgent::stop() {
    if (m_alive) m_alive->store(false);
    if (!m_running && !m_connection) return;
    m_running = false;

    try {
        if (m_manager_proxy) {
            m_manager_proxy->callMethod("UnregisterAgent")
                .onInterface("org.bluez.AgentManager1")
                .withArguments(m_agent_path);
        }
    } catch (const std::exception& e) { std::fprintf(stderr, "[bluetooth_agent] Ignored error: %s\n", e.what()); }

    if (m_connection) {
        m_connection->leaveEventLoop();
    }

    m_manager_proxy.reset();
    m_agent_object.reset();
    m_connection.reset();
}

} // namespace miqu
