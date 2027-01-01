#include "archive_app.hpp"
#include <miqutoolkit/core/thread_pool.hpp>
#include <miqutoolkit/system/portal_file_chooser.hpp>
#include <xkbcommon/xkbcommon-keysyms.h>
#include <algorithm>
#include <cctype>
#include <filesystem>
#include <fstream>
#include <iostream>

namespace fs = std::filesystem;

namespace miqu {

namespace {

constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);

int get_btn_radius(const std::shared_ptr<Config>& config) {
    return config ? std::max(6, config->metrics.corner_radius - 6) : 10;
}

bool is_archive_extension(const fs::path& p) {
    std::string name = p.filename().string();
    for (char& c : name) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    static const char* exts[] = {
        ".zip", ".tar", ".gz", ".tgz", ".bz2", ".tbz2", ".xz", ".txz", ".zst", ".tzst",
        ".7z", ".rar", ".iso", ".deb", ".rpm", ".cab"
    };
    for (const char* ext : exts) {
        std::string s(ext);
        if (name.size() >= s.size() && name.compare(name.size() - s.size(), s.size(), s) == 0) {
            return true;
        }
    }
    return false;
}

} // namespace

ArchiveApp::ArchiveApp(std::shared_ptr<AppEngine> engine, std::vector<std::string> initial_paths,
                       InitialArchiveAction initial_action)
    : m_engine(std::move(engine))
    , m_initial_paths(std::move(initial_paths))
    , m_initial_action(initial_action) {}

fs::path ArchiveApp::default_extract_dest(const fs::path& archive_path) {
    fs::path dest_dir = archive_path.parent_path() / archive_path.stem();
    if (dest_dir.extension() == ".tar") {
        dest_dir = archive_path.parent_path() / dest_dir.stem();
    }
    return dest_dir;
}

bool ArchiveApp::init() {
    if (!m_engine) return false;

    std::string user_conf = FsUtils::get_user_config_file("miquarchive");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miquarchive");
    load_config_options(target_conf);

    setup_ui();

    m_window = WindowBuilder::create()
        ->title("Archive Manager")
        ->appId("miquarchive")
        ->role(WindowRole::Toplevel)
        ->preferredSize(m_app_config.window_width, m_app_config.window_height)
        ->keyboardInteractive(true)
        ->contentView(m_root_layout)
        ->onClose([this]() {
            if (m_engine) m_engine->quit();
        })
        ->onShortcut([this](const KeyPressEvent& ev) -> bool {
            return handle_key_press(ev);
        })
        ->build();

    if (!m_window) {
        std::cerr << "[miquarchive] Failed to create window.\n";
        return false;
    }

    m_engine->register_window(m_window);
    sync_theme();

    if (!m_initial_paths.empty()) {
        std::vector<fs::path> resolved;
        for (const auto& raw : m_initial_paths) {
            resolved.emplace_back(FsUtils::expand_user_path(raw));
        }
        if (resolved.size() == 1 && fs::is_regular_file(resolved[0]) && is_archive_extension(resolved[0])) {
            open_archive(resolved[0]);
        } else {
            prompt_create_archive(resolved);
        }
    }

    return true;
}

void ArchiveApp::load_config_options(const std::string& conf_path) {
    if (conf_path.empty() || !fs::exists(conf_path)) return;
    std::ifstream file(conf_path);
    if (!file.is_open()) return;

    std::string line;
    while (std::getline(file, line)) {
        auto hash_pos = line.find('#');
        if (hash_pos != std::string::npos) line = line.substr(0, hash_pos);
        auto eq = line.find('=');
        if (eq == std::string::npos) continue;

        auto trim = [](std::string s) -> std::string {
            while (!s.empty() && std::isspace(static_cast<unsigned char>(s.front()))) s.erase(s.begin());
            while (!s.empty() && std::isspace(static_cast<unsigned char>(s.back()))) s.pop_back();
            return s;
        };

        std::string k = trim(line.substr(0, eq));
        std::string v = trim(line.substr(eq + 1));
        if (k == "window_width") {
            try { m_app_config.window_width = std::clamp(std::stoi(v), 480, 1600); }
            catch (const std::exception& e) { std::cerr << "[miquarchive] Invalid window_width '" << v << "': " << e.what() << "\n"; }
        } else if (k == "window_height") {
            try { m_app_config.window_height = std::clamp(std::stoi(v), 360, 1200); }
            catch (const std::exception& e) { std::cerr << "[miquarchive] Invalid window_height '" << v << "': " << e.what() << "\n"; }
        }
    }
}

void ArchiveApp::setup_ui() {
    auto config = Config::get();
    int rad = get_btn_radius(config);

    m_root_layout = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(14, 12, 14, 12)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();

    // Header Bar (shared AppHeaderBar)
    m_header_bar = std::make_shared<AppHeaderBar>("system-file-manager", "Archive Manager", "Quit Archive Manager");
    m_header_bar->set_padding(0, 0, 0, 0);
    m_header_bar->set_on_close([this]() {
        if (m_engine) m_engine->quit(0);
    });

    auto make_action_btn = [rad](const std::string& text, ButtonStyle style, std::function<void()> cb) {
        auto b = ButtonBuilder::create()
            ->text(text)
            ->style(style)
            ->cornerRadius(rad)
            ->onClick(std::move(cb))
            ->build();
        b->set_focusable(false);
        b->set_text_size(11);
        return b;
    };

    m_up_btn = make_action_btn("Up", ButtonStyle::Outlined, [this]() { navigate_up(); });
    m_header_bar->add_right_view(m_up_btn, LayoutParams(48, 28, Gravity::CenterVertical));

    m_open_btn = make_action_btn("Open", ButtonStyle::Outlined, [this]() { prompt_open_archive(); });
    m_header_bar->add_right_view(m_open_btn, LayoutParams(62, 28, Gravity::CenterVertical));

    m_extract_here_btn = make_action_btn("Extract Here", ButtonStyle::Primary, [this]() { extract_here(); });
    m_header_bar->add_right_view(m_extract_here_btn, LayoutParams(102, 28, Gravity::CenterVertical));

    m_extract_to_btn = make_action_btn("Extract To...", ButtonStyle::Outlined, [this]() { prompt_extract_to(); });
    m_header_bar->add_right_view(m_extract_to_btn, LayoutParams(98, 28, Gravity::CenterVertical));

    m_create_btn = make_action_btn("Create", ButtonStyle::Outlined, [this]() { prompt_create_archive(); });
    m_header_bar->add_right_view(m_create_btn, LayoutParams(68, 28, Gravity::CenterVertical));

    m_root_layout->add_view(m_header_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    // Path Bar
    m_path_label = TextViewBuilder::create()
        ->text("No archive opened — click Open to browse or Create to compress a file")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->maxLines(1)
        ->padding(4, 2)
        ->build();
    m_root_layout->add_view(m_path_label, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(divider, LayoutParams(MATCH_PARENT, 1));

    // Contents List
    m_list_view = ListViewBuilder::create()
        ->itemHeight(38)
        ->spacing(3)
        ->itemCornerRadius(rad)
        ->scrollbar(true)
        ->selectionMode(SelectionMode::Single)
        ->keyboardNavigation(true)
        ->onItemDoubleClick([this](size_t idx, std::shared_ptr<View>) {
            if (idx < m_visible_items.size() && m_visible_items[idx].is_dir) {
                navigate_virtual_dir(m_visible_items[idx].full_path);
            }
        })
        ->build();
    m_root_layout->add_view(m_list_view, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    // Bottom Status + Progress Bar
    m_status_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->spacing(10)
        ->padding(4, 2)
        ->build();

    m_status_label = TextViewBuilder::create()
        ->text("Ready")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->maxLines(1)
        ->build();
    m_status_bar->add_view(m_status_label, LayoutParams(0, WRAP_CONTENT, 1.0f));

    m_progress_bar = ProgressBarBuilder::create()
        ->progress(0.0f)
        ->build();
    m_progress_bar->set_visibility(Visibility::Gone);
    m_status_bar->add_view(m_progress_bar, LayoutParams(180, 18, Gravity::CenterVertical));

    m_root_layout->add_view(m_status_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
}

void ArchiveApp::open_archive(const fs::path& path) {
    if (m_busy) return;
    set_busy(true, "Reading " + path.filename().string() + "...");

    auto alive = m_alive;
    auto engine = m_engine;
    ThreadPool::get().enqueue([this, alive, engine, path]() {
        std::vector<ArchiveItem> items;
        std::string err;
        bool ok = ArchiveEngine::list_archive(path, items, err);

        if (engine && alive && alive->load()) {
            engine->post([this, alive, path, ok, items = std::move(items), err]() mutable {
                if (!alive || !alive->load()) return;
                set_busy(false);
                if (!ok) {
                    update_status("Failed to open: " + err);
                    return;
                }
                m_current_archive = path;
                m_all_items = std::move(items);
                m_virtual_dir.clear();
                if (m_window) {
                    m_window->set_title("Archive Manager — " + path.filename().string());
                }
                if (m_header_bar) {
                    m_header_bar->set_title(path.filename().string());
                }
                rebuild_list();
                update_status(std::to_string(m_all_items.size()) + " entries in archive");

                if (m_initial_action == InitialArchiveAction::ExtractHere) {
                    m_initial_action = InitialArchiveAction::Default;
                    extract_here();
                } else if (m_initial_action == InitialArchiveAction::ExtractTo) {
                    m_initial_action = InitialArchiveAction::Default;
                    prompt_extract_to();
                }
            });
        }
    });
}

void ArchiveApp::navigate_virtual_dir(const std::string& vdir) {
    m_virtual_dir = vdir;
    rebuild_list();
}

void ArchiveApp::navigate_up() {
    if (m_virtual_dir.empty()) return;
    auto slash = m_virtual_dir.rfind('/');
    if (slash == std::string::npos) {
        m_virtual_dir.clear();
    } else {
        m_virtual_dir = m_virtual_dir.substr(0, slash);
    }
    rebuild_list();
}

void ArchiveApp::rebuild_list() {
    m_visible_items.clear();
    if (!m_current_archive.empty()) {
        std::string prefix = m_virtual_dir.empty() ? "" : (m_virtual_dir + "/");
        for (const auto& item : m_all_items) {
            if (!prefix.empty() && item.full_path.rfind(prefix, 0) != 0) continue;
            std::string rest = prefix.empty() ? item.full_path : item.full_path.substr(prefix.size());
            if (rest.empty() || rest.find('/') != std::string::npos) continue;
            m_visible_items.push_back(item);
        }
        std::sort(m_visible_items.begin(), m_visible_items.end(), [](const ArchiveItem& a, const ArchiveItem& b) {
            if (a.is_dir != b.is_dir) return a.is_dir > b.is_dir;
            return a.name < b.name;
        });
    }

    if (m_path_label) {
        if (m_current_archive.empty()) {
            m_path_label->set_text("No archive opened — click Open to browse or Create to compress a file");
        } else {
            m_path_label->set_text(m_current_archive.string() + " : /" + m_virtual_dir);
        }
    }

    if (!m_list_view) return;
    auto config = Config::get();
    m_list_view->clear_items();

    for (const auto& item : m_visible_items) {
        auto row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->gravity(Gravity::CenterVertical)
            ->padding(10, 0)
            ->spacing(10)
            ->build();

        auto icon = ImageViewBuilder::create()
            ->source(item.is_dir ? "folder" : "text-x-generic")
            ->targetSize(20)
            ->fitMode(FitMode::Contain)
            ->autoTint(true)
            ->build();
        row->add_view(icon, LayoutParams(20, 20, Gravity::CenterVertical));

        auto name_lbl = TextViewBuilder::create()
            ->text(item.name)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->ellipsize(true)
            ->maxLines(1)
            ->build();
        row->add_view(name_lbl, LayoutParams(0, WRAP_CONTENT, 1.0f));

        auto size_lbl = TextViewBuilder::create()
            ->text(item.is_dir ? "Folder" : ArchiveEngine::format_size(item.size))
            ->caption(true)
            ->textAlignment(TextAlignment::Right)
            ->textColor(config->colors.on_surface_variant)
            ->build();
        row->add_view(size_lbl, LayoutParams(90, WRAP_CONTENT, Gravity::CenterVertical));

        m_list_view->add_item(row);
    }

    m_list_view->request_redraw();
}

void ArchiveApp::prompt_open_archive() {
    if (m_busy) return;
    set_busy(true, "Choosing archive...");
    std::string start_dir = m_current_archive.empty() ? "" : m_current_archive.parent_path().string();
    auto alive = m_alive;
    auto engine = m_engine;
    ThreadPool::get().enqueue([this, alive, engine, start_dir]() {
        PortalPickResult pick = PortalFileChooser::pick_open_file("Open Archive", start_dir);
        if (engine && alive && alive->load()) {
            engine->post([this, alive, pick]() {
                if (!alive || !alive->load()) return;
                set_busy(false);
                if (pick.accepted && !pick.path.empty()) {
                    open_archive(fs::path(pick.path));
                }
            });
        }
    });
}

void ArchiveApp::extract_here() {
    if (m_busy || m_current_archive.empty()) {
        if (m_current_archive.empty()) update_status("Open an archive first");
        return;
    }

    fs::path dest_dir = default_extract_dest(m_current_archive);

    set_busy(true, "Extracting to " + dest_dir.filename().string() + "...");
    fs::path archive_copy = m_current_archive;
    auto alive = m_alive;
    auto engine = m_engine;

    ThreadPool::get().enqueue([this, alive, engine, archive_copy, dest_dir]() {
        ArchiveOpResult res = ArchiveEngine::extract_archive(
            archive_copy, dest_dir,
            [this, alive, engine](size_t done, size_t total, const std::string& cur) {
                if (engine && alive && alive->load()) {
                    float pct = (total > 0) ? static_cast<float>(done) / static_cast<float>(total) : 0.0f;
                    engine->post([this, alive, pct, cur]() {
                        if (!alive || !alive->load()) return;
                        if (m_progress_bar) m_progress_bar->set_progress(pct);
                        update_status("Extracting: " + cur);
                    });
                }
            });

        if (engine && alive && alive->load()) {
            engine->post([this, alive, res, dest_dir]() {
                if (!alive || !alive->load()) return;
                set_busy(false);
                if (res.ok) {
                    update_status("Extracted " + std::to_string(res.entries_processed) + " items to " + dest_dir.string());
                } else {
                    update_status("Extract failed: " + res.error);
                }
            });
        }
    });
}

void ArchiveApp::prompt_extract_to() {
    if (m_busy || m_current_archive.empty()) {
        if (m_current_archive.empty()) update_status("Open an archive first");
        return;
    }

    set_busy(true, "Choosing destination folder...");
    std::string start_dir = m_current_archive.parent_path().string();
    std::string suggested = m_current_archive.stem().string();
    fs::path archive_copy = m_current_archive;
    auto alive = m_alive;
    auto engine = m_engine;

    ThreadPool::get().enqueue([this, alive, engine, start_dir, suggested, archive_copy]() {
        PortalPickResult pick = PortalFileChooser::pick_save_file("Choose Extraction Folder Name", suggested, start_dir);
        if (!pick.accepted || pick.path.empty()) {
            if (engine && alive && alive->load()) {
                engine->post([this, alive]() {
                    if (!alive || !alive->load()) return;
                    set_busy(false, "Cancelled");
                });
            }
            return;
        }
        fs::path dest_dir(pick.path);

        if (engine && alive && alive->load()) {
            engine->post([this, alive, dest_dir]() {
                if (!alive || !alive->load()) return;
                set_busy(true, "Extracting to " + dest_dir.filename().string() + "...");
            });
        }

        ArchiveOpResult res = ArchiveEngine::extract_archive(
            archive_copy, dest_dir,
            [this, alive, engine](size_t done, size_t total, const std::string& cur) {
                if (engine && alive && alive->load()) {
                    float pct = (total > 0) ? static_cast<float>(done) / static_cast<float>(total) : 0.0f;
                    engine->post([this, alive, pct, cur]() {
                        if (!alive || !alive->load()) return;
                        if (m_progress_bar) m_progress_bar->set_progress(pct);
                        update_status("Extracting: " + cur);
                    });
                }
            });

        if (engine && alive && alive->load()) {
            engine->post([this, alive, res, dest_dir]() {
                if (!alive || !alive->load()) return;
                set_busy(false);
                if (res.ok) {
                    update_status("Extracted " + std::to_string(res.entries_processed) + " items to " + dest_dir.string());
                } else {
                    update_status("Extract failed: " + res.error);
                }
            });
        }
    });
}

void ArchiveApp::prompt_create_archive(const std::vector<fs::path>& sources) {
    if (m_busy) return;
    set_busy(true, "Preparing archive...");
    std::vector<fs::path> src_copy = sources;
    auto alive = m_alive;
    auto engine = m_engine;
    ThreadPool::get().enqueue([this, alive, engine, src_copy]() mutable {
        if (src_copy.empty()) {
            PortalPickResult src_pick = PortalFileChooser::pick_open_file("Select File to Compress", "");
            if (!src_pick.accepted || src_pick.path.empty()) {
                if (engine && alive && alive->load()) {
                    engine->post([this, alive]() {
                        if (!alive || !alive->load()) return;
                        set_busy(false, "Cancelled");
                    });
                }
                return;
            }
            src_copy.emplace_back(src_pick.path);
        }

        std::string default_name = src_copy[0].filename().string() + ".tar.gz";
        std::string start_dir = src_copy[0].parent_path().string();
        PortalPickResult out_pick = PortalFileChooser::pick_save_file("Save Archive As (.tar.gz / .zip)", default_name, start_dir);
        if (!out_pick.accepted || out_pick.path.empty()) {
            if (engine && alive && alive->load()) {
                engine->post([this, alive]() {
                    if (!alive || !alive->load()) return;
                    set_busy(false, "Cancelled");
                });
            }
            return;
        }

        fs::path out_path(out_pick.path);
        if (engine && alive && alive->load()) {
            engine->post([this, alive, out_path]() {
                if (!alive || !alive->load()) return;
                set_busy(true, "Creating " + out_path.filename().string() + "...");
            });
        }

        ArchiveOpResult res = ArchiveEngine::create_archive(
            src_copy, out_path,
            [this, alive, engine](size_t done, size_t total, const std::string& cur) {
                if (engine && alive && alive->load()) {
                    float pct = (total > 0) ? static_cast<float>(done) / static_cast<float>(total) : 0.0f;
                    engine->post([this, alive, pct, cur]() {
                        if (!alive || !alive->load()) return;
                        if (m_progress_bar) m_progress_bar->set_progress(pct);
                        update_status("Compressing: " + cur);
                    });
                }
            });

        if (engine && alive && alive->load()) {
            engine->post([this, alive, res, out_path]() {
                if (!alive || !alive->load()) return;
                set_busy(false);
                if (res.ok) {
                    open_archive(out_path);
                } else {
                    update_status("Create failed: " + res.error);
                }
            });
        }
    });
}

void ArchiveApp::set_busy(bool busy, const std::string& status_msg) {
    m_busy = busy;
    if (m_progress_bar) {
        m_progress_bar->set_visibility(busy ? Visibility::Visible : Visibility::Gone);
        if (busy) m_progress_bar->set_progress(0.0f);
    }
    if (!status_msg.empty()) {
        update_status(status_msg);
    }
}

void ArchiveApp::update_status(const std::string& msg) {
    if (m_status_label) {
        m_status_label->set_text(msg);
    }
}

bool ArchiveApp::handle_key_press(const KeyPressEvent& ev) {
    if (ev.has_ctrl() && (ev.keysym == XKB_KEY_o || ev.keysym == XKB_KEY_O)) {
        prompt_open_archive();
        return true;
    }
    if (ev.has_ctrl() && (ev.keysym == XKB_KEY_e || ev.keysym == XKB_KEY_E)) {
        extract_here();
        return true;
    }
    if (ev.keysym == XKB_KEY_BackSpace) {
        navigate_up();
        return true;
    }
    if (ev.keysym == XKB_KEY_Return || ev.keysym == XKB_KEY_KP_Enter) {
        if (m_list_view) {
            int idx = m_list_view->get_selected_index();
            if (idx >= 0 && idx < static_cast<int>(m_visible_items.size()) && m_visible_items[idx].is_dir) {
                navigate_virtual_dir(m_visible_items[idx].full_path);
                return true;
            }
        }
    }
    return false;
}

void ArchiveApp::sync_theme() {
    auto config = Config::get();
    if (!config) return;
    if (m_root_layout) m_root_layout->set_background_color(Color::transparent());
    if (m_header_bar) m_header_bar->sync_theme();
    if (m_path_label) m_path_label->set_text_color(config->colors.on_surface_variant);
    if (m_status_label) m_status_label->set_text_color(config->colors.on_surface_variant);
    rebuild_list();
    if (m_root_layout) m_root_layout->request_redraw();
}

} // namespace miqu
