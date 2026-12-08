#pragma once

#include "core/clip_store.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <memory>
#include <vector>

namespace miquclip {

class PickerWindow {
public:
    PickerWindow(miqu::AppEngine* engine, ClipConfig cfg);
    bool init();
    void sync_theme();

private:
    void refresh_list(const std::string& query = "");
    void activate_selected();
    void toggle_pin_selected();
    void delete_selected();
    void clear_unpinned();
    const ClipEntry* current_entry() const;

    miqu::AppEngine* m_engine = nullptr;
    ClipConfig m_cfg;
    ClipStore m_store;

    std::vector<ClipEntry> m_filtered;
    std::shared_ptr<miqu::Window> m_window;
    std::shared_ptr<miqu::CardView> m_root;
    std::shared_ptr<miqu::SearchView> m_search;
    std::shared_ptr<miqu::ListView> m_list;
    std::shared_ptr<miqu::TextView> m_status_label;
};

int run_picker(const ClipConfig& cfg);

} // namespace miquclip
