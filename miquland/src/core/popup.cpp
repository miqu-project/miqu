#include "core/popup.hpp"
#include "core/view.hpp"
#include "core/layer_surface.hpp"
#include "core/server.hpp"
#include "core/output.hpp"
#include "core/config/config.hpp"
#include "core/common/border_paint.hpp"
#include <cmath>

namespace miquland {

Popup::Popup(struct wlr_xdg_popup* popup, struct wlr_scene_tree* parent_tree, View* view, std::function<void(Popup*)> on_destroy)
    : m_popup(popup), m_view(view), m_on_destroy(std::move(on_destroy))
{
    struct wlr_xdg_surface* parent_surface = wlr_xdg_surface_try_from_wlr_surface(popup->parent);
    bool is_root_popup = (!parent_surface || parent_surface->role != WLR_XDG_SURFACE_ROLE_POPUP);

    if (is_root_popup) {
        m_is_root = true;
        m_scene_tree = wlr_scene_tree_create(parent_tree);
        if (m_scene_tree) {
            m_scene_tree->node.data = view;
        }
        m_xdg_surface_tree = wlr_scene_xdg_surface_create(m_scene_tree ? m_scene_tree : parent_tree, popup->base);
        if (m_xdg_surface_tree) {
            m_xdg_surface_tree->node.data = view;
        }
        popup->base->data = m_xdg_surface_tree;
        update_position();
    } else {
        m_is_root = false;
        struct wlr_scene_tree* target_parent = parent_tree;
        if (parent_surface && parent_surface->data) {
            target_parent = static_cast<struct wlr_scene_tree*>(parent_surface->data);
        }
        if (!target_parent && view && view->get_server()) {
            target_parent = view->get_server()->get_popup_tree();
        }
        m_scene_tree = nullptr;
        m_xdg_surface_tree = wlr_scene_xdg_surface_create(target_parent, popup->base);
        if (m_xdg_surface_tree) {
            m_xdg_surface_tree->node.data = view;
        }
        popup->base->data = m_xdg_surface_tree;
    }

    m_commit_listener.notify = handle_commit;
    wl_signal_add(&popup->base->surface->events.commit, &m_commit_listener);

    m_reposition_listener.notify = handle_reposition;
    wl_signal_add(&popup->events.reposition, &m_reposition_listener);

    m_destroy_listener.notify = handle_destroy;
    wl_signal_add(&popup->events.destroy, &m_destroy_listener);

    m_new_popup_listener.notify = handle_new_popup;
    wl_signal_add(&popup->base->events.new_popup, &m_new_popup_listener);
}

Popup::Popup(struct wlr_xdg_popup* popup, struct wlr_scene_tree* parent_tree, LayerSurface* layer_surface, std::function<void(Popup*)> on_destroy)
    : m_popup(popup), m_layer_surface(layer_surface), m_on_destroy(std::move(on_destroy))
{
    struct wlr_xdg_surface* parent_surface = wlr_xdg_surface_try_from_wlr_surface(popup->parent);
    bool is_root_popup = (!parent_surface || parent_surface->role != WLR_XDG_SURFACE_ROLE_POPUP);

    if (is_root_popup) {
        m_is_root = true;
        m_scene_tree = wlr_scene_tree_create(parent_tree);
        m_xdg_surface_tree = wlr_scene_xdg_surface_create(m_scene_tree ? m_scene_tree : parent_tree, popup->base);
        popup->base->data = m_xdg_surface_tree;
        update_position();
    } else {
        m_is_root = false;
        struct wlr_scene_tree* target_parent = parent_tree;
        if (parent_surface && parent_surface->data) {
            target_parent = static_cast<struct wlr_scene_tree*>(parent_surface->data);
        }
        if (!target_parent && layer_surface && layer_surface->get_server()) {
            target_parent = layer_surface->get_server()->get_popup_tree();
        }
        m_scene_tree = nullptr;
        m_xdg_surface_tree = wlr_scene_xdg_surface_create(target_parent, popup->base);
        popup->base->data = m_xdg_surface_tree;
    }

    m_commit_listener.notify = handle_commit;
    wl_signal_add(&popup->base->surface->events.commit, &m_commit_listener);

    m_reposition_listener.notify = handle_reposition;
    wl_signal_add(&popup->events.reposition, &m_reposition_listener);

    m_destroy_listener.notify = handle_destroy;
    wl_signal_add(&popup->events.destroy, &m_destroy_listener);

    m_new_popup_listener.notify = handle_new_popup;
    wl_signal_add(&popup->base->events.new_popup, &m_new_popup_listener);
}

Popup::~Popup() {
    safe_remove_listener(m_commit_listener);
    safe_remove_listener(m_reposition_listener);
    safe_remove_listener(m_destroy_listener);
    safe_remove_listener(m_new_popup_listener);

    m_child_popups.clear();

    if (m_popup && m_popup->base && m_popup->base->data == m_xdg_surface_tree) {
        m_popup->base->data = nullptr;
    }

    if (m_scene_tree) {
        wlr_scene_node_destroy(&m_scene_tree->node);
        m_scene_tree = nullptr;
    } else if (m_xdg_surface_tree) {
        wlr_scene_node_destroy(&m_xdg_surface_tree->node);
        m_xdg_surface_tree = nullptr;
    }
    m_blur_node = nullptr;
    m_shadow_node = nullptr;
}

void Popup::update_position() {
    if (!m_is_root || !m_scene_tree) return;

    if (m_view) {
        int ox = 0, oy = 0;
        m_view->get_surface_offset(ox, oy);
        wlr_scene_node_set_position(&m_scene_tree->node, m_view->get_x() + ox, m_view->get_y() + oy);
    } else if (m_layer_surface) {
        wlr_scene_node_set_position(&m_scene_tree->node, m_layer_surface->get_geo_x(), m_layer_surface->get_geo_y());
    }
}

void Popup::unconstrain() {
    if (!m_popup) return;

    if (m_view) {
        Server* server = m_view->get_server();
        if (!server || !server->get_output_manager()) return;

        struct wlr_output_layout* layout = server->get_output_manager()->get_layout();
        if (!layout) return;

        struct wlr_output* output = wlr_output_layout_output_at(
            layout, m_view->get_x() + m_view->get_width() / 2, m_view->get_y() + m_view->get_height() / 2);
        if (!output) {
            output = wlr_output_layout_get_center_output(layout);
        }
        if (!output) return;

        struct wlr_box output_box = {};
        wlr_output_layout_get_box(layout, output, &output_box);

        int ox = 0, oy = 0;
        m_view->get_surface_offset(ox, oy);

        struct wlr_box toplevel_space_box = {
            .x = output_box.x - (m_view->get_x() + ox),
            .y = output_box.y - (m_view->get_y() + oy),
            .width = output_box.width,
            .height = output_box.height,
        };

        wlr_xdg_popup_unconstrain_from_box(m_popup, &toplevel_space_box);
    } else if (m_layer_surface) {
        struct wlr_layer_surface_v1* layer_surf = m_layer_surface->get_wlr_layer_surface();
        if (!layer_surf || !layer_surf->output) return;

        struct wlr_box box = {
            .x = 0,
            .y = 0,
            .width = layer_surf->output->width,
            .height = layer_surf->output->height,
        };
        wlr_xdg_popup_unconstrain_from_box(m_popup, &box);
    }
}

static struct fx_corner_radii to_fx_corner_radii(const CornerRadii& r) {
    return corner_radii_new(r.top_left, r.top_right, r.bottom_right, r.bottom_left);
}

void Popup::update_corner_radius() {
    if (!m_xdg_surface_tree) return;
    struct fx_corner_radii radii = to_fx_corner_radii(Config::get().get_popup_corner_radii());
    wlr_scene_node_for_each_buffer(&m_xdg_surface_tree->node,
        [](struct wlr_scene_buffer* buffer, int /*sx*/, int /*sy*/, void* user_data) {
            auto* r = static_cast<struct fx_corner_radii*>(user_data);
            wlr_scene_buffer_set_corner_radii(buffer, *r);
        }, &radii);
}

void Popup::update_blur() {
    const auto& cfg = Config::get();
    if (!cfg.is_blur_enabled() || !cfg.is_blur_popups_enabled() ||
        !m_xdg_surface_tree || !m_popup || !m_popup->base ||
        !m_popup->base->surface || !m_popup->base->surface->mapped) {
        if (m_blur_node) {
            wlr_scene_node_set_enabled(&m_blur_node->node, false);
        }
        update_corner_radius();
        return;
    }

    int w = m_popup->base->surface->current.width;
    int h = m_popup->base->surface->current.height;
    if (w <= 0 || h <= 0) return;

    if (!m_blur_node) {
        m_blur_node = wlr_scene_blur_create(m_xdg_surface_tree, w, h);
        if (m_blur_node) {
            wlr_scene_node_lower_to_bottom(&m_blur_node->node);
        }
    }

    if (m_blur_node) {
        wlr_scene_blur_set_size(m_blur_node, w, h);
        wlr_scene_node_set_enabled(&m_blur_node->node, true);

        wlr_scene_blur_set_corner_radii(m_blur_node, to_fx_corner_radii(cfg.get_popup_blur_corner_radii()));

        if (!cfg.is_blur_popups_ignore_opacity()) {
            struct wlr_scene_buffer* surf_buf = nullptr;
            wlr_scene_node_for_each_buffer(&m_xdg_surface_tree->node,
                [](struct wlr_scene_buffer* buffer, int /*sx*/, int /*sy*/, void* user_data) {
                    auto** out = static_cast<struct wlr_scene_buffer**>(user_data);
                    if (!*out) *out = buffer;
                }, &surf_buf);
            wlr_scene_blur_set_transparency_mask_source(m_blur_node, surf_buf);
            if (surf_buf) {
                wlr_scene_blur_set_ignore_alpha_threshold(m_blur_node, 0.1f);
            }
        } else {
            wlr_scene_blur_set_transparency_mask_source(m_blur_node, nullptr);
        }
    }

    update_corner_radius();
}

void Popup::update_shadow() {
    const auto& cfg = Config::get();
    if (!cfg.is_shadow_enabled() || !cfg.is_shadow_popups_enabled() ||
        !m_xdg_surface_tree || !m_popup || !m_popup->base ||
        !m_popup->base->surface || !m_popup->base->surface->mapped) {
        if (m_shadow_node) {
            wlr_scene_node_set_enabled(&m_shadow_node->node, false);
        }
        return;
    }

    int w = m_popup->base->surface->current.width;
    int h = m_popup->base->surface->current.height;
    if (w <= 0 || h <= 0) return;

    float sigma = cfg.get_shadow_blur_sigma();
    if (sigma <= 0.0f) {
        if (m_shadow_node) {
            wlr_scene_node_set_enabled(&m_shadow_node->node, false);
        }
        return;
    }

    CornerRadii pop_radii = cfg.get_popup_shadow_corner_radii();
    int radius = pop_radii.max_radius();
    double ox = cfg.get_shadow_offset_x();
    double oy = cfg.get_shadow_offset_y();
    const std::string& col_str = cfg.get_shadow_color_active();

    if (!m_shadow_node) {
        float initial_color[4] = {0.0f, 0.0f, 0.0f, 0.0f};
        BorderPaint::parse_hex_color(col_str, initial_color[0], initial_color[1], initial_color[2], initial_color[3]);
        m_shadow_node = wlr_scene_shadow_create(m_xdg_surface_tree, w, h, radius, sigma, initial_color);
        if (m_shadow_node) {
            wlr_scene_node_lower_to_bottom(&m_shadow_node->node);
        }
    }

    if (!m_shadow_node) return;

    int pad = static_cast<int>(std::ceil(std::max(4.0f, sigma * 2.5f)));
    int int_ox = static_cast<int>(std::round(ox));
    int int_oy = static_cast<int>(std::round(oy));

    wlr_scene_node_set_position(&m_shadow_node->node, -pad + int_ox, -pad + int_oy);
    wlr_scene_shadow_set_size(m_shadow_node, w + 2 * pad, h + 2 * pad);
    wlr_scene_shadow_set_blur_sigma(m_shadow_node, sigma);
    wlr_scene_shadow_set_corner_radius(m_shadow_node, radius);

    struct clipped_region cr = clipped_region_get_default();
    cr.area.x = pad - int_ox;
    cr.area.y = pad - int_oy;
    cr.area.width = w;
    cr.area.height = h;
    cr.corners = to_fx_corner_radii(pop_radii);
    wlr_scene_shadow_set_clipped_region(m_shadow_node, cr);

    float final_col[4] = {0.0f, 0.0f, 0.0f, 0.0f};
    BorderPaint::parse_hex_color(col_str, final_col[0], final_col[1], final_col[2], final_col[3]);
    wlr_scene_shadow_set_color(m_shadow_node, final_col);
    wlr_scene_node_set_enabled(&m_shadow_node->node, true);
}

void Popup::handle_commit(struct wl_listener* listener, void* data) {
    Popup* popup = wl_container_of(listener, popup, m_commit_listener);
    if (popup->m_popup && popup->m_popup->base) {
        if (popup->m_popup->base->initial_commit) {
            popup->unconstrain();
        }
        popup->update_blur();
        popup->update_shadow();
    }
}

void Popup::handle_reposition(struct wl_listener* listener, void* data) {
    Popup* popup = wl_container_of(listener, popup, m_reposition_listener);
    popup->unconstrain();
}

void Popup::handle_destroy(struct wl_listener* listener, void* data) {
    Popup* popup = wl_container_of(listener, popup, m_destroy_listener);
    safe_remove_listener(popup->m_destroy_listener);
    auto on_destroy = std::move(popup->m_on_destroy);
    if (on_destroy) {
        on_destroy(popup);
    }
}

void Popup::handle_new_popup(struct wl_listener* listener, void* data) {
    Popup* popup = wl_container_of(listener, popup, m_new_popup_listener);
    auto* child_popup = static_cast<struct wlr_xdg_popup*>(data);

    struct wlr_scene_tree* parent_tree = popup->m_xdg_surface_tree;
    if (!parent_tree) return;

    if (popup->m_view) {
        auto child = std::make_unique<Popup>(child_popup, parent_tree, popup->m_view, [popup](Popup* target) {
            for (auto it = popup->m_child_popups.begin(); it != popup->m_child_popups.end(); ++it) {
                if (it->get() == target) {
                    popup->m_child_popups.erase(it);
                    break;
                }
            }
        });
        popup->m_child_popups.push_back(std::move(child));
    } else if (popup->m_layer_surface) {
        auto child = std::make_unique<Popup>(child_popup, parent_tree, popup->m_layer_surface, [popup](Popup* target) {
            for (auto it = popup->m_child_popups.begin(); it != popup->m_child_popups.end(); ++it) {
                if (it->get() == target) {
                    popup->m_child_popups.erase(it);
                    break;
                }
            }
        });
        popup->m_child_popups.push_back(std::move(child));
    }
}

} // namespace miquland
