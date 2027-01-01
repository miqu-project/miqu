#include "core/ipc/ipc_server.hpp"
#include <cstdio>
#include "core/server.hpp"
#include "core/view.hpp"
#include "core/workspace.hpp"
#include "core/output.hpp"
#include "core/input/input.hpp"
#include "core/dispatch/dispatcher.hpp"
#include "core/config/config.hpp"
#include "core/layer_surface.hpp"
#include "core/plugin_manager.hpp"
#include "core/common/util.hpp"

#include <wlr/types/wlr_layer_shell_v1.h>
#include <wlr/types/wlr_keyboard.h>
#include <wlr/types/wlr_input_device.h>
#include <xkbcommon/xkbcommon.h>

#include <sys/socket.h>
#include <sys/un.h>
#include <sys/stat.h>
#include <unistd.h>
#include <fcntl.h>
#include <cstring>
#include <sstream>
#include <algorithm>

namespace miquland {

IpcServer::IpcServer(Server* server)
    : m_server(server) {}

IpcServer::~IpcServer() {
    for (auto& client : m_clients) {
        if (client->event_source) {
            wl_event_source_remove(client->event_source);
            client->event_source = nullptr;
        }
        if (client->fd >= 0) {
            ::close(client->fd);
            client->fd = -1;
        }
    }
    m_clients.clear();

    if (m_listen_event_source) {
        wl_event_source_remove(m_listen_event_source);
        m_listen_event_source = nullptr;
    }

    if (m_listen_fd >= 0) {
        ::close(m_listen_fd);
        m_listen_fd = -1;
    }

    if (!m_socket_path.empty()) {
        unlink(m_socket_path.c_str());
        m_socket_path.clear();
    }
}

bool IpcServer::init(const std::string& display_name) {
    const char* runtime_dir = getenv("XDG_RUNTIME_DIR");
    if (runtime_dir && runtime_dir[0] != '\0') {
        m_socket_path = std::string(runtime_dir) + "/miquland-" + display_name + ".sock";
    } else {
        m_socket_path = "/tmp/miquland-" + std::to_string(getuid()) + "-" + display_name + ".sock";
    }

    unlink(m_socket_path.c_str());

    m_listen_fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (m_listen_fd < 0) {
        log_error("Failed to create IPC socket: " + std::string(strerror(errno)));
        return false;
    }

    int flags = fcntl(m_listen_fd, F_GETFL, 0);
    if (flags >= 0) {
        fcntl(m_listen_fd, F_SETFL, flags | O_NONBLOCK | O_CLOEXEC);
    }

    struct sockaddr_un addr = {};
    addr.sun_family = AF_UNIX;
    strncpy(addr.sun_path, m_socket_path.c_str(), sizeof(addr.sun_path) - 1);

    if (bind(m_listen_fd, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) < 0) {
        log_error("Failed to bind IPC socket to " + m_socket_path + ": " + std::string(strerror(errno)));
        ::close(m_listen_fd);
        m_listen_fd = -1;
        return false;
    }

    chmod(m_socket_path.c_str(), 0700);

    if (listen(m_listen_fd, 16) < 0) {
        log_error("Failed to listen on IPC socket: " + std::string(strerror(errno)));
        ::close(m_listen_fd);
        m_listen_fd = -1;
        return false;
    }

    m_listen_event_source = wl_event_loop_add_fd(
        m_server->get_event_loop(),
        m_listen_fd,
        WL_EVENT_READABLE,
        handle_listen_readable,
        this
    );

    if (!m_listen_event_source) {
        log_error("Failed to register IPC socket with Wayland event loop");
        ::close(m_listen_fd);
        m_listen_fd = -1;
        return false;
    }

    setenv("MIQULAND_SOCKET", m_socket_path.c_str(), 1);
    log_info("IPC server listening on " + m_socket_path);
    return true;
}

int IpcServer::handle_listen_readable(int /*fd*/, uint32_t mask, void* data) {
    auto* self = static_cast<IpcServer*>(data);
    if (mask & WL_EVENT_READABLE) {
        self->accept_client();
    }
    return 0;
}

void IpcServer::accept_client() {
    struct sockaddr_un client_addr = {};
    socklen_t client_len = sizeof(client_addr);

    int client_fd = accept4(m_listen_fd, reinterpret_cast<struct sockaddr*>(&client_addr), &client_len, SOCK_NONBLOCK | SOCK_CLOEXEC);
    if (client_fd < 0) {
        if (errno != EAGAIN && errno != EWOULDBLOCK) {
            log_error("Failed to accept IPC client: " + std::string(strerror(errno)));
        }
        return;
    }

    auto client = std::make_unique<ClientConnection>();
    client->fd = client_fd;
    client->event_source = wl_event_loop_add_fd(
        m_server->get_event_loop(),
        client_fd,
        WL_EVENT_READABLE | WL_EVENT_HANGUP | WL_EVENT_ERROR,
        handle_client_readable,
        this
    );

    if (!client->event_source) {
        ::close(client_fd);
        return;
    }

    m_clients.push_back(std::move(client));
}

int IpcServer::handle_client_readable(int fd, uint32_t mask, void* data) {
    auto* self = static_cast<IpcServer*>(data);
    if (mask & (WL_EVENT_HANGUP | WL_EVENT_ERROR)) {
        self->close_client(fd);
        return 0;
    }

    auto find_client = [self, fd]() -> ClientConnection* {
        auto it = std::find_if(self->m_clients.begin(), self->m_clients.end(), [fd](const auto& c) {
            return c->fd == fd;
        });
        return (it != self->m_clients.end()) ? it->get() : nullptr;
    };

    if (mask & WL_EVENT_WRITABLE) {
        if (auto* client = find_client()) {
            while (!client->tx_buffer.empty()) {
                ssize_t n = send(client->fd, client->tx_buffer.data(), client->tx_buffer.size(), MSG_NOSIGNAL);
                if (n > 0) {
                    client->tx_buffer.erase(client->tx_buffer.begin(), client->tx_buffer.begin() + n);
                } else if (n < 0 && errno == EINTR) {
                    continue;
                } else if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
                    break;
                } else {
                    self->close_client(fd);
                    return 0;
                }
            }
            if (client->tx_buffer.empty() && client->event_source) {
                wl_event_source_fd_update(client->event_source, WL_EVENT_READABLE | WL_EVENT_HANGUP | WL_EVENT_ERROR);
            }
        }
    }

    if (mask & WL_EVENT_READABLE) {
        if (auto* client = find_client()) {
            self->process_client_data(*client);
        }
    }
    return 0;
}

void IpcServer::close_client(int fd) {
    auto it = std::find_if(m_clients.begin(), m_clients.end(), [fd](const auto& c) {
        return c->fd == fd;
    });
    if (it != m_clients.end()) {
        if ((*it)->event_source) {
            wl_event_source_remove((*it)->event_source);
            (*it)->event_source = nullptr;
        }
        if ((*it)->fd >= 0) {
            ::close((*it)->fd);
            (*it)->fd = -1;
        }
        m_clients.erase(it);
    }
}

void IpcServer::process_client_data(ClientConnection& client) {
    constexpr size_t kMaxRxBytes = 1024u * 1024u;
    uint8_t buffer[4096];
    while (true) {
        ssize_t n = read(client.fd, buffer, sizeof(buffer));
        if (n > 0) {
            if (client.rx_buffer.size() + static_cast<size_t>(n) > kMaxRxBytes) {
                close_client(client.fd);
                return;
            }
            client.rx_buffer.insert(client.rx_buffer.end(), buffer, buffer + n);
        } else if (n == 0) {
            close_client(client.fd);
            return;
        } else {
            if (errno == EAGAIN || errno == EWOULDBLOCK) {
                break;
            }
            close_client(client.fd);
            return;
        }
    }

    while (!client.rx_buffer.empty()) {
        if (client.rx_buffer.size() >= 4 && memcmp(client.rx_buffer.data(), ipc::IPC_MAGIC, 4) == 0) {
            if (client.rx_buffer.size() < sizeof(ipc::IpcHeader)) {
                break;
            }
            ipc::IpcHeader hdr;
            memcpy(&hdr, client.rx_buffer.data(), sizeof(hdr));
            if (hdr.payload_len > kMaxRxBytes) {
                close_client(client.fd);
                return;
            }

            if (client.rx_buffer.size() < sizeof(ipc::IpcHeader) + static_cast<size_t>(hdr.payload_len)) {
                break;
            }

            std::string payload(
                reinterpret_cast<const char*>(client.rx_buffer.data() + sizeof(ipc::IpcHeader)),
                hdr.payload_len
            );
            client.rx_buffer.erase(client.rx_buffer.begin(), client.rx_buffer.begin() + sizeof(ipc::IpcHeader) + hdr.payload_len);

            handle_client_message(client, static_cast<ipc::MessageType>(hdr.type), payload);
        } else {
            auto newline_it = std::find(client.rx_buffer.begin(), client.rx_buffer.end(), '\n');
            if (newline_it == client.rx_buffer.end()) {
                break;
            }

            std::string line(reinterpret_cast<const char*>(client.rx_buffer.data()), newline_it - client.rx_buffer.begin());
            client.rx_buffer.erase(client.rx_buffer.begin(), newline_it + 1);

            while (!line.empty() && (line.back() == '\r' || line.back() == ' ')) {
                line.pop_back();
            }
            if (!line.empty()) {
                handle_client_message(client, ipc::MessageType::Command, line);
            }
        }
    }
}

void IpcServer::send_response(ClientConnection& client, ipc::MessageType type, const std::string& payload) {
    if (client.fd < 0) return;
    constexpr size_t kMaxTxBytes = 4u * 1024u * 1024u;

    ipc::IpcHeader hdr;
    memcpy(hdr.magic, ipc::IPC_MAGIC, 4);
    hdr.type = static_cast<uint32_t>(type);
    hdr.payload_len = static_cast<uint32_t>(payload.size());

    size_t add_len = sizeof(hdr) + payload.size();
    if (client.tx_buffer.size() + add_len > kMaxTxBytes) {
        close_client(client.fd);
        return;
    }

    const auto* hdr_bytes = reinterpret_cast<const uint8_t*>(&hdr);
    client.tx_buffer.insert(client.tx_buffer.end(), hdr_bytes, hdr_bytes + sizeof(hdr));
    if (!payload.empty()) {
        const auto* pay_bytes = reinterpret_cast<const uint8_t*>(payload.data());
        client.tx_buffer.insert(client.tx_buffer.end(), pay_bytes, pay_bytes + payload.size());
    }

    while (!client.tx_buffer.empty()) {
        ssize_t n = send(client.fd, client.tx_buffer.data(), client.tx_buffer.size(), MSG_NOSIGNAL);
        if (n > 0) {
            client.tx_buffer.erase(client.tx_buffer.begin(), client.tx_buffer.begin() + n);
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
            if (client.event_source) {
                wl_event_source_fd_update(client.event_source,
                                          WL_EVENT_READABLE | WL_EVENT_WRITABLE | WL_EVENT_HANGUP | WL_EVENT_ERROR);
            }
            break;
        } else {
            close_client(client.fd);
            return;
        }
    }
}

void IpcServer::handle_client_message(ClientConnection& client, ipc::MessageType type, const std::string& payload) {
    if (type == ipc::MessageType::Subscribe) {
        std::istringstream iss(payload);
        std::string event_name;
        while (iss >> event_name) {
            client.subscriptions.insert(event_name);
        }
        send_response(client, ipc::MessageType::Response, R"({"status":"subscribed"})");
        return;
    }

    std::string cmd = payload;
    std::string args;
    size_t space_pos = payload.find(' ');
    if (space_pos != std::string::npos) {
        cmd = payload.substr(0, space_pos);
        args = payload.substr(space_pos + 1);
        while (!args.empty() && args.front() == ' ') args.erase(0, 1);
    }

    if (cmd == "workspaces") {
        send_response(client, ipc::MessageType::Response, handle_workspaces_query());
    } else if (cmd == "clients" || cmd == "windows") {
        send_response(client, ipc::MessageType::Response, handle_clients_query());
    } else if (cmd == "monitors" || cmd == "outputs") {
        send_response(client, ipc::MessageType::Response, handle_monitors_query());
    } else if (cmd == "layers") {
        send_response(client, ipc::MessageType::Response, handle_layers_query());
    } else if (cmd == "devices" || cmd == "inputs") {
        send_response(client, ipc::MessageType::Response, handle_devices_query());
    } else if (cmd == "getoption") {
        send_response(client, ipc::MessageType::Response, handle_getoption_query(args));
    } else if (cmd == "setoption") {
        send_response(client, ipc::MessageType::Response, handle_setoption_command(args));
    } else if (cmd == "gaps") {
        send_response(client, ipc::MessageType::Response, handle_gaps_query(args));
    } else if (cmd == "border") {
        send_response(client, ipc::MessageType::Response, handle_border_query(args));
    } else if (cmd == "gamma") {
        send_response(client, ipc::MessageType::Response, handle_gamma_query(args));
    } else if (cmd == "cursor") {
        send_response(client, ipc::MessageType::Response, handle_cursor_query(args));
    } else if (cmd == "activewindow") {
        send_response(client, ipc::MessageType::Response, handle_activewindow_query());
    } else if (cmd == "activeworkspace") {
        send_response(client, ipc::MessageType::Response, handle_activeworkspace_query());
    } else if (cmd == "version") {
        send_response(client, ipc::MessageType::Response, handle_version_query());
    } else if (cmd == "dispatch") {
        send_response(client, ipc::MessageType::Response, handle_dispatch(args));
    } else if (cmd == "shutdown") {
        uint32_t timeout_ms = 2500;
        if (!args.empty()) {
            try { timeout_ms = std::stoul(args); } catch (const std::exception& e) { std::fprintf(stderr, "[ipc_server] Ignored error: %s\n", e.what()); }
        }
        send_response(client, ipc::MessageType::Response, R"({"status":"ok","action":"shutdown","timeout_ms":)" + std::to_string(timeout_ms) + "}");
        m_server->graceful_shutdown(timeout_ms);
    } else if (cmd == "exit" || cmd == "quit") {
        send_response(client, ipc::MessageType::Response, R"({"status":"ok","action":"exit"})");
        m_server->terminate();
    } else if (cmd == "reload") {
        m_server->reload_config();
        send_response(client, ipc::MessageType::Response, R"({"status":"ok","action":"reload"})");
    } else if (cmd == "exec") {
        if (m_server->get_dispatcher() && !args.empty()) {
            m_server->get_dispatcher()->spawn_command(args.c_str());
            send_response(client, ipc::MessageType::Response, R"({"status":"ok","action":"exec"})");
        } else {
            send_response(client, ipc::MessageType::Error, R"({"status":"error","message":"No command specified"})");
        }
    } else {
        std::string res = handle_dispatch(payload);
        send_response(client, ipc::MessageType::Response, res);
    }
}

std::string IpcServer::handle_workspaces_query() {
    WorkspaceManager* wm = m_server->get_workspace_manager();
    if (!wm) return "[]";

    std::ostringstream ss;
    ss << "[";
    bool first = true;
    for (const auto& [id, ws] : wm->get_workspaces_map()) {
        if (!ws) continue;
        if (!first) ss << ",";
        first = false;

        ss << "{"
           << "\"id\":" << id << ","
           << "\"active\":" << (id == wm->get_active_workspace_id() ? "true" : "false") << ","
           << "\"visible\":" << (ws->is_visible() ? "true" : "false") << ","
           << "\"view_count\":" << ws->total_view_count() << ","
           << "\"tiled_view_count\":" << ws->get_tiled_views().size() << ","
           << "\"floating_view_count\":" << ws->get_floating_views().size()
           << "}";
    }
    ss << "]";
    return ss.str();
}

std::string IpcServer::handle_clients_query() {
    std::ostringstream ss;
    ss << "[";
    bool first = true;
    for (const auto& v_ptr : m_server->get_views()) {
        View* v = v_ptr.get();
        if (!v || !v->is_mapped()) continue;
        if (!first) ss << ",";
        first = false;

        size_t ws_id = v->get_workspace() ? v->get_workspace()->get_id() : 0;
        ss << "{"
           << "\"id\":" << v->get_id() << ","
           << "\"title\":\"" << ipc::escape_json(v->get_title()) << "\","
           << "\"app_id\":\"" << ipc::escape_json(v->get_app_id()) << "\","
           << "\"workspace_id\":" << ws_id << ","
           << "\"focused\":" << (v->is_focused() ? "true" : "false") << ","
           << "\"floating\":" << (v->is_floating() ? "true" : "false") << ","
           << "\"fullscreen\":" << (v->is_fullscreen() ? "true" : "false") << ","
           << "\"geometry\":{"
           << "\"x\":" << v->get_x() << ","
           << "\"y\":" << v->get_y() << ","
           << "\"width\":" << v->get_width() << ","
           << "\"height\":" << v->get_height()
           << "}}";
    }
    ss << "]";
    return ss.str();
}

std::string IpcServer::handle_monitors_query() {
    OutputManager* om = m_server->get_output_manager();
    if (!om) return "[]";

    std::ostringstream ss;
    ss << "[";
    bool first = true;
    for (const auto& out : om->get_outputs()) {
        if (!out) continue;
        struct wlr_output* wlr_out = out->get_wlr_output();
        if (!wlr_out) continue;
        if (!first) ss << ",";
        first = false;

        const struct wlr_box& usable = out->get_usable_area();
        ss << "{"
           << "\"name\":\"" << ipc::escape_json(wlr_out->name ? wlr_out->name : "unknown") << "\","
           << "\"width\":" << wlr_out->width << ","
           << "\"height\":" << wlr_out->height << ","
           << "\"refresh_rate_mhz\":" << wlr_out->refresh << ","
           << "\"scale\":" << wlr_out->scale << ","
           << "\"usable_area\":{"
           << "\"x\":" << usable.x << ","
           << "\"y\":" << usable.y << ","
           << "\"width\":" << usable.width << ","
           << "\"height\":" << usable.height
           << "}}";
    }
    ss << "]";
    return ss.str();
}

std::string IpcServer::handle_layers_query() {
    std::ostringstream ss;
    ss << "[";
    bool first = true;
    for (const auto& ls_ptr : m_server->get_layer_surfaces()) {
        LayerSurface* ls = ls_ptr.get();
        if (!ls) continue;
        if (!first) ss << ",";
        first = false;

        std::string layer_name = "background";
        switch (ls->get_layer()) {
            case ZWLR_LAYER_SHELL_V1_LAYER_BACKGROUND: layer_name = "background"; break;
            case ZWLR_LAYER_SHELL_V1_LAYER_BOTTOM:     layer_name = "bottom"; break;
            case ZWLR_LAYER_SHELL_V1_LAYER_TOP:        layer_name = "top"; break;
            case ZWLR_LAYER_SHELL_V1_LAYER_OVERLAY:    layer_name = "overlay"; break;
        }

        struct wlr_layer_surface_v1* wls = ls->get_wlr_layer_surface();
        std::string output_name = (wls && wls->output && wls->output->name) ? wls->output->name : "all";
        int exclusive_zone = wls ? wls->current.exclusive_zone : 0;

        ss << "{"
           << "\"namespace\":\"" << ipc::escape_json(ls->get_namespace()) << "\","
           << "\"layer\":\"" << layer_name << "\","
           << "\"output\":\"" << ipc::escape_json(output_name) << "\","
           << "\"mapped\":" << (ls->is_mapped() ? "true" : "false") << ","
           << "\"exclusive_zone\":" << exclusive_zone << ","
           << "\"geometry\":{"
           << "\"x\":" << ls->get_geo_x() << ","
           << "\"y\":" << ls->get_geo_y() << ","
           << "\"width\":" << ls->get_width() << ","
           << "\"height\":" << ls->get_height()
           << "}}";
    }
    ss << "]";
    return ss.str();
}

std::string IpcServer::handle_devices_query() {
    InputManager* im = m_server->get_input_manager();
    if (!im) return "{\"keyboards\":[],\"pointers\":[],\"touch\":[]}";

    std::ostringstream ss;
    ss << "{\"keyboards\":[";
    bool first_kb = true;
    for (const auto& kb : im->get_keyboards()) {
        if (!kb) continue;
        struct wlr_input_device* dev = kb->get_device();
        struct wlr_keyboard* wlr_kb = kb->get_wlr_keyboard();
        if (!dev) continue;

        if (!first_kb) ss << ",";
        first_kb = false;

        const char* name = dev->name ? dev->name : "unknown";
        std::string layout = "default";
        if (wlr_kb && wlr_kb->keymap) {
            xkb_layout_index_t num_layouts = xkb_keymap_num_layouts(wlr_kb->keymap);
            if (num_layouts > 0) {
                const char* l_name = xkb_keymap_layout_get_name(wlr_kb->keymap, 0);
                if (l_name) layout = l_name;
            }
        }

        ss << "{"
           << "\"name\":\"" << ipc::escape_json(name) << "\","
           << "\"type\":\"keyboard\","
           << "\"layout\":\"" << ipc::escape_json(layout) << "\","
           << "\"repeat_rate\":" << (wlr_kb ? wlr_kb->repeat_info.rate : 0) << ","
           << "\"repeat_delay\":" << (wlr_kb ? wlr_kb->repeat_info.delay : 0)
           << "}";
    }
    ss << "],\"pointers\":[";
    bool first_ptr = true;
    for (auto* ptr : im->get_pointers()) {
        if (!ptr) continue;
        if (!first_ptr) ss << ",";
        first_ptr = false;

        const char* name = ptr->name ? ptr->name : "unknown";
        ss << "{"
           << "\"name\":\"" << ipc::escape_json(name) << "\","
           << "\"type\":\"pointer\""
           << "}";
    }
    ss << "],\"touch\":[";
    bool first_touch = true;
    for (auto* tch : im->get_touch_devices()) {
        if (!tch) continue;
        if (!first_touch) ss << ",";
        first_touch = false;

        const char* name = tch->name ? tch->name : "unknown";
        ss << "{"
           << "\"name\":\"" << ipc::escape_json(name) << "\","
           << "\"type\":\"touch\""
           << "}";
    }
    ss << "]}";
    return ss.str();
}

std::string IpcServer::handle_getoption_query(const std::string& key) {
    Config& cfg = Config::get();
    std::string k = key;
    while (!k.empty() && k.front() == ' ') k.erase(0, 1);
    while (!k.empty() && k.back() == ' ') k.pop_back();

    if (k.empty() || k == "all") {
        std::ostringstream ss;
        ss << "{"
           << "\"layout\":\"" << Config::layout_mode_to_string(cfg.get_layout_mode()) << "\","
           << "\"gaps_in\":" << cfg.get_space_between_windows() << ","
           << "\"gaps_out\":" << cfg.get_screen_edge_padding() << ","
           << "\"border_width\":" << cfg.get_window_border_width() << ","
           << "\"border_radius\":" << cfg.get_window_border_radius() << ","
           << "\"corner_radius\":" << cfg.get_window_corner_radii().max_radius() << ","
           << "\"blur_corner_radius\":" << cfg.get_window_blur_corner_radii().max_radius() << ","
           << "\"shadow_corner_radius\":" << cfg.get_window_shadow_corner_radii().max_radius() << ","
           << "\"border_active\":\"" << ipc::escape_json(cfg.get_window_border_color_active()) << "\","
           << "\"border_inactive\":\"" << ipc::escape_json(cfg.get_window_border_color_inactive()) << "\","
           << "\"border_shading\":" << (cfg.is_window_border_shading_enabled() ? "true" : "false") << ","
           << "\"border_shading_strength\":" << cfg.get_window_border_shading_strength() << ","
           << "\"resize_on_border\":" << (cfg.is_resize_on_border_enabled() ? "true" : "false") << ","
           << "\"border_grab_area\":" << cfg.get_border_grab_area() << ","
           << "\"opacity_active\":" << cfg.get_window_opacity_active() << ","
           << "\"opacity_inactive\":" << cfg.get_window_opacity_inactive() << ","
           << "\"animations\":" << (cfg.is_animations_enabled() ? "true" : "false") << ","
           << "\"blur\":" << (cfg.is_blur_enabled() ? "true" : "false") << ","
           << "\"smart_gaps\":" << (cfg.is_smart_gaps_enabled() ? "true" : "false") << ","
           << "\"gamma_enabled\":" << (m_server->is_gamma_enabled() ? "true" : "false") << ","
           << "\"gamma_temperature\":" << m_server->get_gamma_temperature() << ","
           << "\"cursor_theme\":\"" << ipc::escape_json(cfg.get_cursor_theme()) << "\","
           << "\"cursor_size\":" << cfg.get_cursor_size()
           << "}";
        return ss.str();
    }

    if (k == "layout") return "{\"option\":\"layout\",\"value\":\"" + Config::layout_mode_to_string(cfg.get_layout_mode()) + "\"}";
    if (k == "gaps_in" || k == "inner_gap") return "{\"option\":\"gaps_in\",\"value\":" + std::to_string(cfg.get_space_between_windows()) + "}";
    if (k == "gaps_out" || k == "outer_gap") return "{\"option\":\"gaps_out\",\"value\":" + std::to_string(cfg.get_screen_edge_padding()) + "}";
    if (k == "border_width") return "{\"option\":\"border_width\",\"value\":" + std::to_string(cfg.get_window_border_width()) + "}";
    if (k == "border_radius" || k == "corner_radius") return "{\"option\":\"corner_radius\",\"value\":" + std::to_string(cfg.get_window_border_radius()) + "}";
    if (k == "blur_corner_radius") return "{\"option\":\"blur_corner_radius\",\"value\":" + std::to_string(cfg.get_window_blur_corner_radii().max_radius()) + "}";
    if (k == "shadow_corner_radius") return "{\"option\":\"shadow_corner_radius\",\"value\":" + std::to_string(cfg.get_window_shadow_corner_radii().max_radius()) + "}";
    if (k == "border_active" || k == "active_border") return "{\"option\":\"border_active\",\"value\":\"" + ipc::escape_json(cfg.get_window_border_color_active()) + "\"}";
    if (k == "border_inactive" || k == "inactive_border") return "{\"option\":\"border_inactive\",\"value\":\"" + ipc::escape_json(cfg.get_window_border_color_inactive()) + "\"}";
    if (k == "border_shading") return "{\"option\":\"border_shading\",\"value\":" + std::string(cfg.is_window_border_shading_enabled() ? "true" : "false") + "}";
    if (k == "border_shading_strength") return "{\"option\":\"border_shading_strength\",\"value\":" + std::to_string(cfg.get_window_border_shading_strength()) + "}";
    if (k == "resize_on_border") return "{\"option\":\"resize_on_border\",\"value\":" + std::string(cfg.is_resize_on_border_enabled() ? "true" : "false") + "}";
    if (k == "border_grab_area") return "{\"option\":\"border_grab_area\",\"value\":" + std::to_string(cfg.get_border_grab_area()) + "}";
    if (k == "opacity_active") return "{\"option\":\"opacity_active\",\"value\":" + std::to_string(cfg.get_window_opacity_active()) + "}";
    if (k == "opacity_inactive") return "{\"option\":\"opacity_inactive\",\"value\":" + std::to_string(cfg.get_window_opacity_inactive()) + "}";
    if (k == "animations") return "{\"option\":\"animations\",\"value\":" + std::string(cfg.is_animations_enabled() ? "true" : "false") + "}";
    if (k == "blur") return "{\"option\":\"blur\",\"value\":" + std::string(cfg.is_blur_enabled() ? "true" : "false") + "}";
    if (k == "smart_gaps") return "{\"option\":\"smart_gaps\",\"value\":" + std::string(cfg.is_smart_gaps_enabled() ? "true" : "false") + "}";
    if (k == "gamma_enabled") return "{\"option\":\"gamma_enabled\",\"value\":" + std::string(m_server->is_gamma_enabled() ? "true" : "false") + "}";
    if (k == "gamma_temperature") return "{\"option\":\"gamma_temperature\",\"value\":" + std::to_string(m_server->get_gamma_temperature()) + "}";
    if (k == "cursor_theme") return "{\"option\":\"cursor_theme\",\"value\":\"" + cfg.get_cursor_theme() + "\"}";
    if (k == "cursor_size") return "{\"option\":\"cursor_size\",\"value\":" + std::to_string(cfg.get_cursor_size()) + "}";

    return "{\"status\":\"error\",\"message\":\"Unknown option: " + ipc::escape_json(k) + "\"}";
}

std::string IpcServer::handle_setoption_command(const std::string& args) {
    Config& cfg = Config::get();
    std::istringstream iss(args);
    std::string key;
    if (!(iss >> key)) {
        return R"({"status":"error","message":"Usage: setoption <name> <value>"})";
    }

    std::string val;
    std::getline(iss, val);
    while (!val.empty() && (val.front() == ' ' || val.front() == '\t')) val.erase(0, 1);
    while (!val.empty() && (val.back() == ' ' || val.back() == '\t' || val.back() == '\r')) val.pop_back();

    bool needs_relayout = false;
    bool needs_view_frame_update = false;

    if (key == "gaps_in" || key == "inner_gap") {
        try {
            cfg.set_space_between_windows(std::max(0, std::stoi(val)));
            needs_relayout = true;
        } catch (...) {
            return R"({"status":"error","message":"Invalid integer value for gaps_in"})";
        }
    } else if (key == "gaps_out" || key == "outer_gap") {
        try {
            cfg.set_screen_edge_padding(std::max(0, std::stoi(val)));
            needs_relayout = true;
        } catch (...) {
            return R"({"status":"error","message":"Invalid integer value for gaps_out"})";
        }
    } else if (key == "smart_gaps") {
        cfg.set_smart_gaps_enabled(val == "true" || val == "1" || val == "on" || val == "yes");
        needs_relayout = true;
    } else if (key == "border_width") {
        try {
            cfg.set_window_border_width(std::max(0, std::stoi(val)));
            needs_view_frame_update = true;
        } catch (...) {
            return R"({"status":"error","message":"Invalid integer value for border_width"})";
        }
    } else if (key == "border_radius" || key == "corner_radius") {
        try {
            int r = std::max(0, std::stoi(val));
            cfg.set_window_corner_radii({r, r, r, r});
            needs_view_frame_update = true;
        } catch (...) {
            return R"({"status":"error","message":"Invalid integer value for corner_radius"})";
        }
    } else if (key == "blur_corner_radius") {
        try {
            int r = std::max(0, std::stoi(val));
            cfg.set_window_blur_corner_radii({r, r, r, r});
            needs_view_frame_update = true;
        } catch (...) {
            return R"({"status":"error","message":"Invalid integer value for blur_corner_radius"})";
        }
    } else if (key == "shadow_corner_radius") {
        try {
            int r = std::max(0, std::stoi(val));
            cfg.set_window_shadow_corner_radii({r, r, r, r});
            needs_view_frame_update = true;
        } catch (...) {
            return R"({"status":"error","message":"Invalid integer value for shadow_corner_radius"})";
        }
    } else if (key == "border_active" || key == "active_border") {
        cfg.set_window_border_color_active(val);
        needs_view_frame_update = true;
    } else if (key == "border_inactive" || key == "inactive_border") {
        cfg.set_window_border_color_inactive(val);
        needs_view_frame_update = true;
    } else if (key == "border_shading") {
        cfg.set_window_border_shading_enabled(val == "true" || val == "1" || val == "on" || val == "yes");
        needs_view_frame_update = true;
    } else if (key == "border_shading_strength") {
        try {
            cfg.set_window_border_shading_strength(std::stof(val));
            needs_view_frame_update = true;
        } catch (...) {
            return R"({"status":"error","message":"Invalid float value for border_shading_strength"})";
        }
    } else if (key == "resize_on_border") {
        cfg.set_resize_on_border_enabled(val == "true" || val == "1" || val == "on" || val == "yes");
    } else if (key == "border_grab_area") {
        try {
            cfg.set_border_grab_area(std::clamp(std::stoi(val), 1, 30));
        } catch (...) {
            return R"({"status":"error","message":"Invalid integer value for border_grab_area"})";
        }
    } else if (key == "cursor_theme") {
        cfg.set_cursor_theme(val);
        if (m_server->get_input_manager()) m_server->get_input_manager()->reapply_device_config();
    } else if (key == "cursor_size") {
        try {
            cfg.set_cursor_size(std::max(1, std::stoi(val)));
            if (m_server->get_input_manager()) m_server->get_input_manager()->reapply_device_config();
        } catch (...) {
            return R"({"status":"error","message":"Invalid integer value for cursor_size"})";
        }
    } else {
        return "{\"status\":\"error\",\"message\":\"Unsupported option: " + ipc::escape_json(key) + "\"}";
    }

    if (needs_relayout && m_server->get_workspace_manager()) {
        m_server->get_workspace_manager()->recalculate_layout();
    }

    if (needs_view_frame_update) {
        for (const auto& v : m_server->get_views()) {
            if (v && v->is_mapped()) {
                v->update_frame();
            }
        }
    }

    if (m_server->get_output_manager()) {
        for (const auto& out : m_server->get_output_manager()->get_outputs()) {
            if (out && out->get_wlr_output()) {
                wlr_output_schedule_frame(out->get_wlr_output());
            }
        }
    }

    return "{\"status\":\"ok\",\"action\":\"setoption\",\"option\":\"" + ipc::escape_json(key) + "\",\"value\":\"" + ipc::escape_json(val) + "\"}";
}

std::string IpcServer::handle_gaps_query(const std::string& args) {
    Config& cfg = Config::get();
    std::string a = args;
    while (!a.empty() && a.front() == ' ') a.erase(0, 1);
    while (!a.empty() && a.back() == ' ') a.pop_back();

    if (a.empty() || a == "status" || a == "get") {
        std::ostringstream ss;
        ss << "{\"inner\":" << cfg.get_space_between_windows()
           << ",\"outer\":" << cfg.get_screen_edge_padding()
           << ",\"smart_gaps\":" << (cfg.is_smart_gaps_enabled() ? "true" : "false")
           << "}";
        return ss.str();
    }

    std::istringstream iss(a);
    std::string token1;
    if (iss >> token1) {
        if (token1 == "inner") {
            int val = 0;
            if (iss >> val) cfg.set_space_between_windows(std::max(0, val));
        } else if (token1 == "outer") {
            int val = 0;
            if (iss >> val) cfg.set_screen_edge_padding(std::max(0, val));
        } else if (token1 == "smart" || token1 == "smart_gaps") {
            std::string s;
            if (iss >> s) cfg.set_smart_gaps_enabled(s == "on" || s == "true" || s == "1" || s == "yes");
        } else {
            try {
                int inner = std::stoi(token1);
                cfg.set_space_between_windows(std::max(0, inner));
                int outer = 0;
                if (iss >> outer) {
                    cfg.set_screen_edge_padding(std::max(0, outer));
                }
            } catch (...) {
                return "{\"status\":\"error\",\"message\":\"Usage: gaps [inner] [outer] or gaps inner <px> or gaps outer <px>\"}";
            }
        }

        if (m_server->get_workspace_manager()) {
            m_server->get_workspace_manager()->recalculate_layout();
        }
        if (m_server->get_output_manager()) {
            for (const auto& out : m_server->get_output_manager()->get_outputs()) {
                if (out && out->get_wlr_output()) {
                    wlr_output_schedule_frame(out->get_wlr_output());
                }
            }
        }

        std::ostringstream ss;
        ss << "{\"status\":\"ok\",\"action\":\"gaps\""
           << ",\"inner\":" << cfg.get_space_between_windows()
           << ",\"outer\":" << cfg.get_screen_edge_padding()
           << ",\"smart_gaps\":" << (cfg.is_smart_gaps_enabled() ? "true" : "false")
           << "}";
        return ss.str();
    }

    return "{\"status\":\"error\",\"message\":\"Usage: gaps [inner] [outer]\"}";
}

std::string IpcServer::handle_border_query(const std::string& args) {
    Config& cfg = Config::get();
    std::string a = args;
    while (!a.empty() && a.front() == ' ') a.erase(0, 1);
    while (!a.empty() && a.back() == ' ') a.pop_back();

    if (a.empty() || a == "status" || a == "get") {
        std::ostringstream ss;
        ss << "{"
           << "\"width\":" << cfg.get_window_border_width() << ","
           << "\"radius\":" << cfg.get_window_border_radius() << ","
           << "\"active\":\"" << ipc::escape_json(cfg.get_window_border_color_active()) << "\","
           << "\"inactive\":\"" << ipc::escape_json(cfg.get_window_border_color_inactive()) << "\","
           << "\"shading\":" << (cfg.is_window_border_shading_enabled() ? "true" : "false") << ","
           << "\"shading_strength\":" << cfg.get_window_border_shading_strength()
           << "}";
        return ss.str();
    }

    std::istringstream iss(a);
    std::string token1;
    if (iss >> token1) {
        if (token1 == "width") {
            int w = 0;
            if (iss >> w) cfg.set_window_border_width(std::max(0, w));
        } else if (token1 == "radius") {
            int r = 0;
            if (iss >> r) cfg.set_window_border_radius(std::max(0, r));
        } else if (token1 == "active") {
            std::string rem;
            std::getline(iss, rem);
            while (!rem.empty() && rem.front() == ' ') rem.erase(0, 1);
            if (!rem.empty()) cfg.set_window_border_color_active(rem);
        } else if (token1 == "inactive") {
            std::string rem;
            std::getline(iss, rem);
            while (!rem.empty() && rem.front() == ' ') rem.erase(0, 1);
            if (!rem.empty()) cfg.set_window_border_color_inactive(rem);
        } else if (token1 == "shading") {
            std::string s;
            if (iss >> s) cfg.set_window_border_shading_enabled(s == "on" || s == "true" || s == "1" || s == "yes");
        } else if (token1 == "shading_strength") {
            float s = 0.0f;
            if (iss >> s) cfg.set_window_border_shading_strength(s);
        } else {
            try {
                int w = std::stoi(token1);
                cfg.set_window_border_width(std::max(0, w));
                int r = 0;
                if (iss >> r) {
                    cfg.set_window_border_radius(std::max(0, r));
                }
            } catch (...) {
                return "{\"status\":\"error\",\"message\":\"Usage: border [width] [radius] or border width <px> or border active <color>\"}";
            }
        }

        for (const auto& v : m_server->get_views()) {
            if (v && v->is_mapped()) {
                v->update_frame();
            }
        }
        if (m_server->get_output_manager()) {
            for (const auto& out : m_server->get_output_manager()->get_outputs()) {
                if (out && out->get_wlr_output()) {
                    wlr_output_schedule_frame(out->get_wlr_output());
                }
            }
        }

        std::ostringstream ss;
        ss << "{\"status\":\"ok\",\"action\":\"border\""
           << ",\"width\":" << cfg.get_window_border_width()
           << ",\"radius\":" << cfg.get_window_border_radius()
           << ",\"active\":\"" << ipc::escape_json(cfg.get_window_border_color_active()) << "\""
           << ",\"inactive\":\"" << ipc::escape_json(cfg.get_window_border_color_inactive()) << "\""
           << ",\"shading\":" << (cfg.is_window_border_shading_enabled() ? "true" : "false")
           << ",\"shading_strength\":" << cfg.get_window_border_shading_strength()
           << "}";
        return ss.str();
    }

    return "{\"status\":\"error\",\"message\":\"Usage: border [width] [radius]\"}";
}

std::string IpcServer::handle_gamma_query(const std::string& args) {
    std::string a = args;
    while (!a.empty() && a.front() == ' ') a.erase(0, 1);
    while (!a.empty() && a.back() == ' ') a.pop_back();

    if (a.empty() || a == "status" || a == "get") {
        std::ostringstream ss;
        ss << "{\"enabled\":" << (m_server->is_gamma_enabled() ? "true" : "false")
           << ",\"temperature\":" << m_server->get_gamma_temperature() << "}";
        return ss.str();
    }

    if (a == "off" || a == "disable" || a == "0") {
        m_server->set_gamma_enabled(false);
        std::ostringstream ss;
        ss << "{\"status\":\"ok\",\"enabled\":false,\"temperature\":" << m_server->get_gamma_temperature() << "}";
        return ss.str();
    }

    if (a == "on" || a == "enable" || a == "1") {
        m_server->set_gamma_enabled(true);
        std::ostringstream ss;
        ss << "{\"status\":\"ok\",\"enabled\":true,\"temperature\":" << m_server->get_gamma_temperature() << "}";
        return ss.str();
    }

    if (a == "toggle") {
        bool new_state = !m_server->is_gamma_enabled();
        m_server->set_gamma_enabled(new_state);
        std::ostringstream ss;
        ss << "{\"status\":\"ok\",\"enabled\":" << (new_state ? "true" : "false")
           << ",\"temperature\":" << m_server->get_gamma_temperature() << "}";
        return ss.str();
    }

    std::string val_str = a;
    if (val_str.rfind("set ", 0) == 0) {
        val_str = val_str.substr(4);
        while (!val_str.empty() && val_str.front() == ' ') val_str.erase(0, 1);
    }

    try {
        int kelvin = std::stoi(val_str);
        kelvin = std::clamp(kelvin, 1000, 10000);
        m_server->set_gamma_temperature(kelvin);
        m_server->set_gamma_enabled(kelvin < 6500);
        std::ostringstream ss;
        ss << "{\"status\":\"ok\",\"enabled\":" << ((kelvin < 6500) ? "true" : "false")
           << ",\"temperature\":" << kelvin << "}";
        return ss.str();
    } catch (...) {
        return "{\"status\":\"error\",\"message\":\"Invalid gamma argument: " + ipc::escape_json(a) + "\"}";
    }
}

std::string IpcServer::handle_cursor_query(const std::string& args) {
    Config& cfg = Config::get();
    std::string a = args;
    while (!a.empty() && a.front() == ' ') a.erase(0, 1);
    while (!a.empty() && a.back() == ' ') a.pop_back();

    if (a.empty() || a == "status" || a == "get") {
        std::ostringstream ss;
        ss << "{\"theme\":\"" << cfg.get_cursor_theme() << "\""
           << ",\"size\":" << cfg.get_cursor_size() << "}";
        return ss.str();
    }

    std::istringstream iss(a);
    std::string theme;
    int size = 0;
    if (iss >> theme) {
        iss >> size;
        cfg.set_cursor_theme(theme);
        if (size > 0) {
            cfg.set_cursor_size(size);
        }
        if (m_server->get_input_manager()) {
            m_server->get_input_manager()->reapply_device_config();
        }
        std::ostringstream ss;
        ss << "{\"status\":\"ok\",\"theme\":\"" << cfg.get_cursor_theme() << "\""
           << ",\"size\":" << cfg.get_cursor_size() << "}";
        return ss.str();
    }

    return R"({"status":"error","message":"Usage: cursor [theme] [size]"})";
}

std::string IpcServer::handle_activewindow_query() {
    View* v = m_server->get_focused_view();
    if (!v || !v->is_mapped()) return "null";

    size_t ws_id = v->get_workspace() ? v->get_workspace()->get_id() : 0;
    std::ostringstream ss;
    ss << "{"
       << "\"id\":" << v->get_id() << ","
       << "\"title\":\"" << ipc::escape_json(v->get_title()) << "\","
       << "\"app_id\":\"" << ipc::escape_json(v->get_app_id()) << "\","
       << "\"workspace_id\":" << ws_id << ","
       << "\"focused\":true,"
       << "\"floating\":" << (v->is_floating() ? "true" : "false") << ","
       << "\"fullscreen\":" << (v->is_fullscreen() ? "true" : "false") << ","
       << "\"geometry\":{"
       << "\"x\":" << v->get_x() << ","
       << "\"y\":" << v->get_y() << ","
       << "\"width\":" << v->get_width() << ","
       << "\"height\":" << v->get_height()
       << "}}";
    return ss.str();
}

std::string IpcServer::handle_activeworkspace_query() {
    WorkspaceManager* wm = m_server->get_workspace_manager();
    if (!wm) return "null";
    Workspace* ws = wm->get_active_workspace();
    if (!ws) return "null";

    std::ostringstream ss;
    ss << "{"
       << "\"id\":" << ws->get_id() << ","
       << "\"active\":true,"
       << "\"visible\":" << (ws->is_visible() ? "true" : "false") << ","
       << "\"view_count\":" << ws->total_view_count() << ","
       << "\"tiled_view_count\":" << ws->get_tiled_views().size() << ","
       << "\"floating_view_count\":" << ws->get_floating_views().size()
       << "}";
    return ss.str();
}

std::string IpcServer::handle_version_query() {
    return R"({"name":"miquland","version":"1.0.0","protocol":"miqu-ipc-v1"})";
}

std::string IpcServer::handle_dispatch(const std::string& args) {
    if (args.empty()) {
        return R"({"status":"error","message":"Empty dispatch command"})";
    }

    std::istringstream iss(args);
    std::string sub_action;
    iss >> sub_action;

    WorkspaceManager* wm = m_server->get_workspace_manager();

    if (sub_action == "cursor" || sub_action == "set_cursor") {
        std::string theme;
        int size = 0;
        if (iss >> theme) {
            iss >> size;
            Config::get().set_cursor_theme(theme);
            if (size > 0) {
                Config::get().set_cursor_size(size);
            }
            if (m_server->get_input_manager()) {
                m_server->get_input_manager()->reapply_device_config();
            }
            return R"({"status":"ok","action":"cursor","theme":")" + theme +
                   R"(","size":)" + std::to_string(Config::get().get_cursor_size()) + "}";
        }
        return R"({"status":"error","message":"Usage: dispatch cursor <theme> [size]"})";
    }

    if (sub_action == "close") {
        uint64_t target_id = 0;
        View* target = nullptr;
        if (iss >> target_id) {
            target = m_server->get_view_by_id(target_id);
            if (!target) {
                return R"({"status":"error","message":"Target window not found"})";
            }
        } else {
            target = m_server->get_focused_view();
            if (!target) {
                return R"({"status":"error","message":"No focused window to close"})";
            }
        }
        target->close();
        return R"({"status":"ok","action":"close","target_id":)" + std::to_string(target->get_id()) + "}";
    }

    if (sub_action == "kill") {
        uint64_t target_id = 0;
        View* target = nullptr;
        if (iss >> target_id) {
            target = m_server->get_view_by_id(target_id);
            if (!target) {
                return R"({"status":"error","message":"Target window not found"})";
            }
        } else {
            target = m_server->get_focused_view();
            if (!target) {
                return R"({"status":"error","message":"No focused window to kill"})";
            }
        }

        uint64_t killed_id = target->get_id();
        if (target->get_type() == ViewType::Xdg && target->get_xdg_toplevel() && target->get_xdg_toplevel()->base) {
            struct wl_client* client = wl_resource_get_client(target->get_xdg_toplevel()->base->resource);
            if (client) {
                wl_client_destroy(client);
            }
        } else if (target->get_type() == ViewType::XWayland && target->get_xwayland_surface()) {
            // Never destroy the Xwayland server's wl_client (that kills ALL X11 apps at once).
            auto* xsurf = target->get_xwayland_surface();
            if (xsurf->pid > 0) {
                ::kill(xsurf->pid, SIGTERM);
            } else {
                wlr_xwayland_surface_close(xsurf);
            }
        } else {
            target->close();
        }
        return R"({"status":"ok","action":"kill","target_id":)" + std::to_string(killed_id) + "}";
    }

    if (sub_action == "focus" || sub_action == "focus_next" || sub_action == "focus_prev" ||
        sub_action == "next_window" || sub_action == "prev_window") {
        if (!wm) return R"({"status":"error","message":"Workspace manager unavailable"})";

        std::string target_spec;
        if (sub_action == "focus") {
            iss >> target_spec;
        } else if (sub_action == "focus_next" || sub_action == "next_window") {
            target_spec = "next";
        } else {
            target_spec = "prev";
        }

        if (target_spec.empty() || target_spec == "next") {
            wm->focus_next_view();
            return R"({"status":"ok","action":"focus","direction":"next"})";
        } else if (target_spec == "prev") {
            wm->focus_prev_view();
            return R"({"status":"ok","action":"focus","direction":"prev"})";
        } else if (target_spec == "left" || target_spec == "right" || target_spec == "up" || target_spec == "down") {
            if (wm->focus_direction(target_spec)) {
                return R"({"status":"ok","action":"focus","direction":")" + target_spec + "\"}";
            }
            return R"({"status":"error","message":"No window in direction: )" + target_spec + "\"}";
        } else {
            try {
                uint64_t target_id = std::stoull(target_spec);
                View* v = m_server->get_view_by_id(target_id);
                if (v && v->is_mapped()) {
                    v->focus();
                    return R"({"status":"ok","action":"focus","target_id":)" + std::to_string(target_id) + "}";
                }
                return R"({"status":"error","message":"Window ID not found"})";
            } catch (...) {
                return R"({"status":"error","message":"Invalid focus argument: )" + ipc::escape_json(target_spec) + "\"}";
            }
        }
    }

    if (sub_action == "workspace" || sub_action.rfind("ws_", 0) == 0) {
        if (!wm) return R"({"status":"error","message":"Workspace manager unavailable"})";
        size_t ws_id = 0;
        if (sub_action.rfind("ws_", 0) == 0) {
            try { ws_id = std::stoul(sub_action.substr(3)); } catch (const std::exception& e) { std::fprintf(stderr, "[ipc_server] Ignored error: %s\n", e.what()); }
        } else {
            iss >> ws_id;
        }
        if (ws_id > 0) {
            wm->switch_to_workspace(ws_id);
            return R"({"status":"ok","action":"workspace","workspace_id":)" + std::to_string(ws_id) + "}";
        }
        return R"({"status":"error","message":"Invalid workspace id"})";
    }

    if (sub_action == "movetoworkspace" || sub_action == "move_to_workspace" ||
        sub_action.rfind("move_ws_", 0) == 0 || sub_action.rfind("move_to_ws_", 0) == 0) {
        if (!wm) return R"({"status":"error","message":"Workspace manager unavailable"})";
        size_t ws_id = 0;
        if (sub_action.rfind("move_to_ws_", 0) == 0) {
            try { ws_id = std::stoul(sub_action.substr(11)); } catch (const std::exception& e) { std::fprintf(stderr, "[ipc_server] Ignored error: %s\n", e.what()); }
        } else if (sub_action.rfind("move_ws_", 0) == 0) {
            try { ws_id = std::stoul(sub_action.substr(8)); } catch (const std::exception& e) { std::fprintf(stderr, "[ipc_server] Ignored error: %s\n", e.what()); }
        } else {
            iss >> ws_id;
        }

        if (ws_id > 0) {
            uint64_t target_id = 0;
            View* target = nullptr;
            if (iss >> target_id) {
                target = m_server->get_view_by_id(target_id);
            } else {
                target = m_server->get_focused_view();
            }

            if (target) {
                wm->move_view_to_workspace(target, ws_id);
                return R"({"status":"ok","action":"movetoworkspace","workspace_id":)" + std::to_string(ws_id) +
                    ",\"target_id\":" + std::to_string(target->get_id()) + "}";
            }
            return R"({"status":"error","message":"Target window not found"})";
        }
        return R"({"status":"error","message":"Invalid workspace id"})";
    }

    if (sub_action == "move" || sub_action == "moveto") {
        int x = 0, y = 0;
        if (!(iss >> x >> y)) {
            return R"({"status":"error","message":"Usage: dispatch move/moveto <x> <y> [target_id]"})";
        }
        uint64_t target_id = 0;
        View* target = (iss >> target_id) ? m_server->get_view_by_id(target_id) : m_server->get_focused_view();
        if (!target) return R"({"status":"error","message":"Target window not found"})";
        if (!target->is_floating()) return R"({"status":"error","message":"Window is not floating"})";

        int new_x = (sub_action == "move") ? (target->get_x() + x) : x;
        int new_y = (sub_action == "move") ? (target->get_y() + y) : y;
        target->set_geometry(new_x, new_y, target->get_width(), target->get_height());
        target->set_user_moved(true);
        target->update_frame();
        return R"({"status":"ok","action":")" + sub_action + R"(","x":)" + std::to_string(new_x) + R"(,"y":)" + std::to_string(new_y) + "}";
    }

    if (sub_action == "resize" || sub_action == "resizeto") {
        int w = 0, h = 0;
        if (!(iss >> w >> h)) {
            return R"({"status":"error","message":"Usage: dispatch resize/resizeto <w> <h> [target_id]"})";
        }
        uint64_t target_id = 0;
        View* target = (iss >> target_id) ? m_server->get_view_by_id(target_id) : m_server->get_focused_view();
        if (!target) return R"({"status":"error","message":"Target window not found"})";

        if (target->is_floating()) {
            int new_w = (sub_action == "resize") ? std::max(100, target->get_width() + w) : std::max(100, w);
            int new_h = (sub_action == "resize") ? std::max(80, target->get_height() + h) : std::max(80, h);
            target->set_geometry(target->get_x(), target->get_y(), new_w, new_h);
            target->update_frame();
            return R"({"status":"ok","action":")" + sub_action + R"(","width":)" + std::to_string(new_w) + R"(,"height":)" + std::to_string(new_h) + "}";
        } else {
            if (wm && wm->get_active_workspace()) {
                Workspace* ws = wm->get_active_workspace();
                double delta = static_cast<double>(w) / 1000.0;
                ws->set_split_ratio(ws->get_split_ratio() + delta);
                wm->recalculate_layout();
                return R"({"status":"ok","action":"resize_split","split_ratio":)" + std::to_string(ws->get_split_ratio()) + "}";
            }
        }
    }

    if (sub_action == "toggle_floating" || sub_action == "toggle_float" || sub_action == "set_floating") {
        uint64_t target_id = 0;
        int explicit_val = -1;
        if (sub_action == "set_floating") {
            iss >> explicit_val;
        }
        View* target = (iss >> target_id) ? m_server->get_view_by_id(target_id) : m_server->get_focused_view();
        if (!target) return R"({"status":"error","message":"Target window not found"})";

        if (explicit_val != -1) {
            bool target_float = (explicit_val != 0);
            if (target->is_floating() != target_float && target->get_workspace()) {
                target->get_workspace()->toggle_floating(target);
                if (wm) wm->recalculate_layout();
            }
        } else {
            if (target->get_workspace()) {
                target->get_workspace()->toggle_floating(target);
                if (wm) wm->recalculate_layout();
            }
        }
        return R"({"status":"ok","action":"toggle_floating","floating":)" + std::string(target->is_floating() ? "true" : "false") + "}";
    }

    if (sub_action == "toggle_fullscreen" || sub_action == "fullscreen" || sub_action == "set_fullscreen") {
        uint64_t target_id = 0;
        int explicit_val = -1;
        if (sub_action == "set_fullscreen") {
            iss >> explicit_val;
        }
        View* target = (iss >> target_id) ? m_server->get_view_by_id(target_id) : m_server->get_focused_view();
        if (!target) return R"({"status":"error","message":"Target window not found"})";

        bool new_fs = (explicit_val != -1) ? (explicit_val != 0) : !target->is_fullscreen();
        target->set_fullscreen(new_fs);
        return R"({"status":"ok","action":"fullscreen","fullscreen":)" + std::string(target->is_fullscreen() ? "true" : "false") + "}";
    }

    if (sub_action == "toggle_layout" || sub_action == "layout_toggle" || sub_action == "cycle_layout") {
        if (wm) {
            std::string dir;
            iss >> dir;
            bool reverse = (dir == "prev" || dir == "previous" || dir == "reverse" || dir == "back");
            wm->cycle_layout_mode(reverse);
            std::string mode_str = Config::layout_mode_to_string(Config::get().get_layout_mode());
            return R"({"status":"ok","action":"cycle_layout","layout":")" + mode_str + "\"}";
        }
        return R"({"status":"error","message":"Workspace manager unavailable"})";
    }

    if (sub_action == "layout" || sub_action == "set_layout") {
        std::string layout_name;
        if (iss >> layout_name) {
            if (wm) {
                auto mode = Config::string_to_layout_mode(layout_name);
                wm->set_layout_mode(mode);
                std::string mode_str = Config::layout_mode_to_string(Config::get().get_layout_mode());
                return R"({"status":"ok","action":"set_layout","layout":")" + mode_str + "\"}";
            }
            return R"({"status":"error","message":"Workspace manager unavailable"})";
        }
        std::string mode_str = Config::layout_mode_to_string(Config::get().get_layout_mode());
        return R"({"status":"ok","action":"get_layout","layout":")" + mode_str + "\"}";
    }

    if (sub_action == "swap_main" || sub_action == "swap_master") {
        if (wm) {
            uint64_t target_id = 0;
            View* target = (iss >> target_id) ? m_server->get_view_by_id(target_id) : m_server->get_focused_view();
            if (target && target->get_workspace()) {
                target->get_workspace()->swap_with_main(target);
                wm->recalculate_layout();
                return R"({"status":"ok","action":"swap_main"})";
            }
            wm->swap_with_main();
            return R"({"status":"ok","action":"swap_main"})";
        }
        return R"({"status":"error","message":"Workspace manager unavailable"})";
    }

    if (sub_action == "toggle_split" || sub_action == "split_toggle" || sub_action == "togglesplit") {
        if (wm) {
            wm->toggle_active_split();
            return R"({"status":"ok","action":"toggle_split"})";
        }
        return R"({"status":"error","message":"Workspace manager unavailable"})";
    }

    if (sub_action == "shutdown") {
        uint32_t timeout_ms = 2500;
        iss >> timeout_ms;
        m_server->graceful_shutdown(timeout_ms);
        return R"({"status":"ok","action":"shutdown","timeout_ms":)" + std::to_string(timeout_ms) + "}";
    }

    if (sub_action == "gaps") {
        std::string rem;
        std::getline(iss, rem);
        return handle_gaps_query(rem);
    }

    if (sub_action == "border") {
        std::string rem;
        std::getline(iss, rem);
        return handle_border_query(rem);
    }

    if (sub_action == "setoption") {
        std::string rem;
        std::getline(iss, rem);
        return handle_setoption_command(rem);
    }

    if (m_server->get_plugin_manager() && m_server->get_plugin_manager()->execute_dispatcher(sub_action)) {
        return R"({"status":"ok","action":")" + ipc::escape_json(sub_action) + "\"}";
    }

    return R"({"status":"error","message":"Unknown dispatch action: )" + ipc::escape_json(args) + "\"}";
}

void IpcServer::broadcast_event(const std::string& event_name, const std::string& payload_json) {
    if (m_clients.empty()) return;

    std::string full_event = "{\"event\":\"" + ipc::escape_json(event_name) + "\",\"data\":" + payload_json + "}";

    // Snapshot client FDs because send_response() can close and erase a dead client.
    std::vector<int> targets;
    targets.reserve(m_clients.size());
    for (const auto& client : m_clients) {
        if (client->subscriptions.contains(event_name) || client->subscriptions.contains("all")) {
            targets.push_back(client->fd);
        }
    }
    for (int fd : targets) {
        auto it = std::find_if(m_clients.begin(), m_clients.end(), [fd](const auto& c) {
            return c->fd == fd;
        });
        if (it != m_clients.end()) {
            send_response(**it, ipc::MessageType::Event, full_event);
        }
    }
}

} // namespace miquland
