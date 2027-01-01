#include "semantic_search.hpp"

#include <miquai/miquai.hpp>
#include <miqutoolkit/miqutoolkit.hpp>

#include <atomic>
#include <filesystem>
#include <iomanip>
#include <iostream>
#include <memory>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

namespace fs = std::filesystem;

namespace {

std::string build_summarise_prompt(const std::string& query,
                                   const std::vector<miqurecitation::SearchResult>& results) {
    std::ostringstream oss;
    oss << "i searched quran for '" << query << "' and found the following results:\n\n";
    for (const auto& r : results) {
        oss << "[" << r.surah << ":" << r.verse << "] — " << r.english << "\n";
    }
    oss << "\nNow please summarise";
    return oss.str();
}

int run_cli_query(const std::string& query, int top_k, float min_score, bool summarise) {
    miqurecitation::SemanticSearchEngine engine;
    auto paths = miqurecitation::SemanticSearchEngine::resolve_default_paths();
    std::string err;
    if (!engine.init(paths, &err)) {
        std::cerr << "Error: " << err << "\n";
        return 1;
    }

    auto results = engine.search(query, top_k, min_score, &err);
    if (!err.empty()) {
        std::cerr << "Search error: " << err << "\n";
        return 1;
    }

    std::cout << "Index: " << engine.index_count() << " verses (dim " << engine.index_dim() << ")\n";
    std::cout << "Model: " << paths.model_onnx.string() << "\n";
    std::cout << "DB:    " << paths.quran_db.string() << "\n";
    std::cout << "Query: \"" << query << "\"\n\n";

    if (results.empty()) {
        std::cout << "No matching verses found.\n";
        return 0;
    }

    for (size_t i = 0; i < results.size(); ++i) {
        const auto& r = results[i];
        std::cout << (i + 1) << ". [" << r.surah << ":" << r.verse << "] "
                  << std::fixed << std::setprecision(4) << "(score " << r.score << ")\n"
                  << "   " << r.arabic << "\n"
                  << "   " << r.english << "\n\n";
    }

    if (summarise) {
        miquai::global_init();
        std::atomic<bool> cancel{false};
        std::cout << "=== AI Summary ===\n";
        auto res = miquai::stream_prompt(
            build_summarise_prompt(query, results),
            cancel,
            [](const std::string& delta) {
                std::cout << delta << std::flush;
            });
        std::cout << "\n";
        miquai::global_cleanup();
        if (!res.ok) {
            std::cerr << "Summary error: " << res.error << "\n";
            return 1;
        }
    }
    return 0;
}

int run_gui() {
    auto engine = std::make_shared<miqurecitation::SemanticSearchEngine>();
    auto paths = miqurecitation::SemanticSearchEngine::resolve_default_paths();
    std::string init_err;
    bool ready = engine->init(paths, &init_err);

    // 1. Resolve Tier 2 user config or Tier 1 system baseline
    std::string user_conf = miqu::FsUtils::get_user_config_file("miqurecitation");
    std::error_code ec;
    std::string target_conf = fs::exists(user_conf, ec)
        ? user_conf
        : miqu::FsUtils::get_system_config_file("miqurecitation");
    miqu::Config::get()->load_from_file(target_conf);

    auto app = miqu::AppEngine::create();
    if (!app) {
        std::cerr << "Failed to create AppEngine.\n";
        return 1;
    }
    app->setup_config_watcher();
    auto cfg = miqu::Config::get();

    const int kMatch = static_cast<int>(miqu::LayoutDimension::MatchParent);
    const int kWrap = static_cast<int>(miqu::LayoutDimension::WrapContent);

    auto last_query = std::make_shared<std::string>();
    auto last_results = std::make_shared<std::vector<miqurecitation::SearchResult>>();
    auto ai_cancel = std::make_shared<std::atomic<bool>>(false);
    auto nav_ref = std::make_shared<std::shared_ptr<miqu::NavigationView>>();

    // Root container
    auto root = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(10)
        ->backgroundColor(cfg->colors.background)
        ->build();

    // Shared header with back button for NavigationView pages
    auto header = std::make_shared<miqu::AppHeaderBar>("miqurecitation", "Miqu Recitation", "Quit Miqu Recitation");
    header->set_subtitle("Semantic Search (ONNX Runtime)");
    header->set_padding(0, 0, 0, 0);
    header->set_on_back([nav_ref, ai_cancel]() {
        ai_cancel->store(true);
        if (*nav_ref && (*nav_ref)->can_go_back()) {
            (*nav_ref)->pop();
        }
    });
    header->set_on_close([app, ai_cancel]() {
        ai_cancel->store(true);
        if (app) app->quit(0);
    });
    root->add_view(header, miqu::LayoutParams(kMatch, kWrap));

    // --- Page 1: Search ---
    auto search_page = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->spacing(10)
        ->backgroundColor(miqu::Color::transparent())
        ->build();

    auto status = miqu::TextViewBuilder::create()
        ->text(ready
            ? ("Ready · " + std::to_string(engine->index_count()) + " verses · dim " + std::to_string(engine->index_dim()))
            : ("Init failed: " + init_err))
        ->caption(true)
        ->multiline(true)
        ->wrapMode(miqu::WrapMode::WordChar)
        ->ellipsize(false)
        ->maxLines(0)
        ->textColor(ready ? cfg->colors.primary : cfg->colors.error)
        ->build();
    search_page->add_view(status, miqu::LayoutParams(kMatch, kWrap));

    auto bar = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(8)
        ->build();

    auto input = miqu::EditTextBuilder::create()
        ->hint("Search meaning (e.g. patience in hardship, mercy, creation)...")
        ->build();
    miqu::LayoutParams input_lp;
    input_lp.width = 0;
    input_lp.height = kWrap;
    input_lp.weight = 1.0f;
    bar->add_view(input, input_lp);

    auto results_col = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->spacing(10)
        ->build();

    // --- Page 2: AI Summary ---
    auto summary_page = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->spacing(10)
        ->backgroundColor(miqu::Color::transparent())
        ->build();

    auto summary_status = miqu::TextViewBuilder::create()
        ->text("")
        ->caption(true)
        ->multiline(true)
        ->wrapMode(miqu::WrapMode::WordChar)
        ->ellipsize(false)
        ->maxLines(0)
        ->textColor(cfg->colors.primary)
        ->build();
    summary_page->add_view(summary_status, miqu::LayoutParams(kMatch, kWrap));

    auto summary_card = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(8)
        ->backgroundColor(cfg->colors.surface)
        ->stroke(1, cfg->colors.outline.with_alpha(0.3f))
        ->cornerRadius(10)
        ->build();

    auto summary_heading = miqu::TextViewBuilder::create()
        ->text("AI Summary")
        ->bold(true)
        ->textColor(cfg->colors.primary)
        ->multiline(true)
        ->wrapMode(miqu::WrapMode::WordChar)
        ->ellipsize(false)
        ->maxLines(0)
        ->build();
    summary_card->add_view(summary_heading, miqu::LayoutParams(kMatch, kWrap));

    auto summary_body = miqu::TextViewBuilder::create()
        ->text("")
        ->textColor(cfg->colors.on_surface)
        ->multiline(true)
        ->wrapMode(miqu::WrapMode::WordChar)
        ->ellipsize(false)
        ->maxLines(0)
        ->lineSpacing(1.3f)
        ->build();
    summary_card->add_view(summary_body, miqu::LayoutParams(kMatch, kWrap));

    auto summary_scroll = miqu::ScrollViewBuilder::create()
        ->contentView(summary_card)
        ->scrollbar(true)
        ->build();
    summary_page->add_view(summary_scroll, miqu::LayoutParams(kMatch, 0, 1.0f));

    auto back_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->gravity(miqu::Gravity::End)
        ->build();
    auto back_btn = miqu::ButtonBuilder::create()
        ->text("Back to Results")
        ->style(miqu::ButtonStyle::Outlined)
        ->padding(14, 6)
        ->cornerRadius(8)
        ->onClick([nav_ref, ai_cancel]() {
            ai_cancel->store(true);
            if (*nav_ref && (*nav_ref)->can_go_back()) {
                (*nav_ref)->pop();
            }
        })
        ->build();
    back_row->add_view(back_btn);
    summary_page->add_view(back_row, miqu::LayoutParams(kMatch, kWrap));

    // Search action
    auto do_search = [=]() {
        results_col->clear_views();
        last_results->clear();
        if (!engine->is_ready()) {
            status->set_text("Engine not ready: " + init_err);
            return;
        }
        std::string q = input->get_text();
        if (q.empty()) return;

        std::string err;
        auto matches = engine->search(q, 10, 0.0f, &err);
        if (!err.empty()) {
            status->set_text("Search error: " + err);
            return;
        }
        *last_query = q;
        *last_results = matches;
        status->set_text("Showing " + std::to_string(matches.size()) + " semantic matches for \"" + q + "\"");

        for (const auto& r : matches) {
            std::ostringstream hdr;
            hdr << r.surah << ":" << r.verse << "  ·  score " << std::fixed << std::setprecision(4) << r.score;

            auto card = miqu::LinearLayoutBuilder::create()
                ->orientation(miqu::Orientation::Vertical)
                ->padding(14, 10)
                ->spacing(6)
                ->backgroundColor(cfg->colors.surface)
                ->stroke(1, cfg->colors.outline.with_alpha(0.3f))
                ->cornerRadius(8)
                ->build();

            card->add_view(miqu::TextViewBuilder::create()
                ->text(hdr.str())
                ->bold(true)
                ->textColor(cfg->colors.primary)
                ->multiline(true)
                ->wrapMode(miqu::WrapMode::WordChar)
                ->ellipsize(false)
                ->maxLines(0)
                ->build(), miqu::LayoutParams(kMatch, kWrap));
            card->add_view(miqu::TextViewBuilder::create()
                ->text(r.arabic)
                ->textColor(cfg->colors.on_surface)
                ->multiline(true)
                ->wrapMode(miqu::WrapMode::WordChar)
                ->ellipsize(false)
                ->maxLines(0)
                ->lineSpacing(1.25f)
                ->build(), miqu::LayoutParams(kMatch, kWrap));
            card->add_view(miqu::TextViewBuilder::create()
                ->text(r.english)
                ->caption(true)
                ->textColor(cfg->colors.on_surface_variant)
                ->multiline(true)
                ->wrapMode(miqu::WrapMode::WordChar)
                ->ellipsize(false)
                ->maxLines(0)
                ->lineSpacing(1.2f)
                ->build(), miqu::LayoutParams(kMatch, kWrap));
            results_col->add_view(card, miqu::LayoutParams(kMatch, kWrap));
        }
    };

    auto search_btn = miqu::ButtonBuilder::create()
        ->text("Search")
        ->primary(true)
        ->style(miqu::ButtonStyle::Primary)
        ->padding(16, 6)
        ->cornerRadius(8)
        ->onClick(do_search)
        ->build();
    bar->add_view(search_btn);

    auto summarise_btn = miqu::ButtonBuilder::create()
        ->text("Summarise")
        ->style(miqu::ButtonStyle::Outlined)
        ->padding(14, 6)
        ->cornerRadius(8)
        ->onClick([=]() {
            if (last_results->empty()) {
                status->set_text("Search first to summarise results.");
                return;
            }
            ai_cancel->store(false);
            summary_heading->set_text("Summary for \"" + *last_query + "\"");
            summary_body->set_text("Summarising " + std::to_string(last_results->size()) + " verses...");
            summary_status->set_text("Streaming from MiquSettings AI Provider (via shared miquai)...");

            if (*nav_ref && (*nav_ref)->get_current_tag() != "summary") {
                (*nav_ref)->push(summary_page, "AI Summary", *last_query, "summary");
            }

            std::string prompt = build_summarise_prompt(*last_query, *last_results);
            auto acc = std::make_shared<std::string>();
            std::thread([app, summary_body, summary_status, ai_cancel, acc, prompt]() {
                miquai::global_init();
                auto res = miquai::stream_prompt(prompt, *ai_cancel, [app, summary_body, acc](const std::string& delta) {
                    *acc += delta;
                    std::string snap = *acc;
                    app->post([summary_body, snap]() {
                        summary_body->set_text(snap);
                    });
                });
                miquai::global_cleanup();
                app->post([summary_body, summary_status, res, acc]() {
                    if (res.ok) {
                        summary_status->set_text("Summary complete.");
                    } else if (res.error != "Cancelled") {
                        std::string msg = acc->empty() ? res.error : (*acc + "\n\n" + res.error);
                        summary_body->set_text(msg);
                        summary_status->set_text("Summary error: " + res.error);
                    }
                });
            }).detach();
        })
        ->build();
    bar->add_view(summarise_btn);
    search_page->add_view(bar, miqu::LayoutParams(kMatch, kWrap));

    auto scroll = miqu::ScrollViewBuilder::create()
        ->contentView(results_col)
        ->scrollbar(true)
        ->build();
    search_page->add_view(scroll, miqu::LayoutParams(kMatch, 0, 1.0f));

    // NavigationView hosting Search <-> AI Summary
    auto nav = miqu::NavigationViewBuilder::create()
        ->root(search_page, "Miqu Recitation", "Semantic Search (ONNX Runtime)", "search")
        ->autoBack(true)
        ->backOnEscape(true)
        ->onNavigation([header, ai_cancel](const miqu::NavigationPage& page, bool can_go_back) {
            const bool in_summary = (page.tag == "summary");
            if (!in_summary) {
                ai_cancel->store(true);
            }
            header->set_back_visible(can_go_back);
            header->set_title(in_summary ? "AI Summary" : "Miqu Recitation");
            header->set_subtitle(in_summary ? page.subtitle : "Semantic Search (ONNX Runtime)");
        })
        ->build();
    *nav_ref = nav;
    root->add_view(nav, miqu::LayoutParams(kMatch, 0, 1.0f));

    auto win = miqu::WindowBuilder::create()
        ->title("Miqu Recitation (Semantic Search)")
        ->appId("miqurecitation")
        ->role(miqu::WindowRole::Toplevel)
        ->preferredSize(760, 620)
        ->keyboardInteractive(true)
        ->contentView(root)
        ->onClose([app, ai_cancel]() {
            ai_cancel->store(true);
            if (app) app->quit(0);
        })
        ->build();
    if (!win) {
        std::cerr << "Failed to create window.\n";
        return 1;
    }
    app->register_window(win);

    // Live theme reload synchronization (AGENTS.md §2.2 & §2.4)
    auto sync_theme = [ready, root, status, summary_status, summary_card, summary_heading, summary_body, win]() {
        auto c = miqu::Config::get();
        if (!c) return;
        root->set_background_color(c->colors.background);
        status->set_text_color(ready ? c->colors.primary : c->colors.error);
        summary_status->set_text_color(c->colors.primary);
        summary_card->set_background_color(c->colors.surface);
        summary_card->set_stroke(1, c->colors.outline.with_alpha(0.3f));
        summary_heading->set_text_color(c->colors.primary);
        summary_body->set_text_color(c->colors.on_surface);
        if (win) win->schedule_redraw();
    };
    app->add_theme_change_listener(sync_theme);

    return app->enter_loop();
}

} // namespace

int main(int argc, char** argv) {
    std::string query;
    int top_k = 5;
    float min_score = 0.0f;
    bool summarise = false;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if ((arg == "--query" || arg == "-q") && i + 1 < argc) {
            query = argv[++i];
        } else if (arg == "--top" && i + 1 < argc) {
            top_k = std::max(1, std::atoi(argv[++i]));
        } else if (arg == "--min-score" && i + 1 < argc) {
            min_score = std::strtof(argv[++i], nullptr);
        } else if (arg == "--summarise" || arg == "--summarize") {
            summarise = true;
        } else if (arg == "--init-config") {
            std::string path = miqu::FsUtils::init_user_config("miqurecitation");
            std::cout << "[miqurecitation] Configuration initialized at: " << path << "\n";
            return 0;
        } else if (arg == "--help" || arg == "-h") {
            std::cout << "Usage: miqurecitation [--query \"...\" [--top K] [--min-score F] [--summarise]] [--init-config]\n";
            return 0;
        }
    }

    if (!query.empty()) {
        return run_cli_query(query, top_k, min_score, summarise);
    }
    return run_gui();
}
