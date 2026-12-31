#pragma once

#include "archive_engine.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <atomic>
#include <filesystem>
#include <memory>
#include <string>
#include <vector>

namespace miqu {

struct ArchiveConfig {
    int window_width = 780;
    int window_height = 540;
};

enum class InitialArchiveAction {
    Default,
    ExtractHere,
    ExtractTo
};

class ArchiveApp {
public:
    ArchiveApp(std::shared_ptr<AppEngine> engine, std::vector<std::string> initial_paths,
               InitialArchiveAction initial_action = InitialArchiveAction::Default);
    ~ArchiveApp() { if (m_alive) m_alive->store(false); }
    static std::filesystem::path default_extract_dest(const std::filesystem::path& archive_path);
    bool init();
    void sync_theme();

private:
    void load_config_options(const std::string& conf_path);
    void setup_ui();
    bool handle_key_press(const KeyPressEvent& ev);

    void open_archive(const std::filesystem::path& path);
    void prompt_open_archive();
    void extract_here();
    void prompt_extract_to();
    void prompt_create_archive(const std::vector<std::filesystem::path>& sources = {});

    void navigate_virtual_dir(const std::string& vdir);
    void navigate_up();
    void rebuild_list();
    void set_busy(bool busy, const std::string& status_msg = "");
    void update_status(const std::string& msg);

    std::shared_ptr<AppEngine> m_engine;
    std::shared_ptr<Window> m_window;
    ArchiveConfig m_app_config;
    std::vector<std::string> m_initial_paths;
    InitialArchiveAction m_initial_action = InitialArchiveAction::Default;

    std::shared_ptr<LinearLayout> m_root_layout;
    std::shared_ptr<AppHeaderBar> m_header_bar;
    std::shared_ptr<Button> m_up_btn;
    std::shared_ptr<Button> m_open_btn;
    std::shared_ptr<Button> m_extract_here_btn;
    std::shared_ptr<Button> m_extract_to_btn;
    std::shared_ptr<Button> m_create_btn;

    std::shared_ptr<TextView> m_path_label;
    std::shared_ptr<ListView> m_list_view;
    std::shared_ptr<LinearLayout> m_status_bar;
    std::shared_ptr<TextView> m_status_label;
    std::shared_ptr<ProgressBar> m_progress_bar;

    std::filesystem::path m_current_archive;
    std::string m_virtual_dir;
    std::vector<ArchiveItem> m_all_items;
    std::vector<ArchiveItem> m_visible_items;
    bool m_busy = false;
    std::shared_ptr<std::atomic<bool>> m_alive = std::make_shared<std::atomic<bool>>(true);
};

} // namespace miqu
