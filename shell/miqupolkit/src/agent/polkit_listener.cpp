#include "agent/polkit_listener.hpp"
#include "ui/auth_dialog.hpp"
#include <miqutoolkit/core/app_engine.hpp>

#include <polkitagent/polkitagent.h>
#include <polkit/polkit.h>
#include <gio/gio.h>
#include <glib.h>
#include <pwd.h>
#include <unistd.h>
#include <cstring>
#include <iostream>
#include <string>
#include <mutex>
#include <memory>
#include <unordered_map>

G_BEGIN_DECLS

#define MIQU_TYPE_POLKIT_LISTENER (miqu_polkit_listener_get_type())
G_DECLARE_FINAL_TYPE(MiquPolkitListener, miqu_polkit_listener, MIQU, POLKIT_LISTENER, PolkitAgentListener)

struct _MiquPolkitListener {
    PolkitAgentListener parent_instance;
};

G_END_DECLS

struct AuthSessionContext {
    PolkitAgentListener* listener = nullptr;
    GTask* task = nullptr;
    PolkitAgentSession* session = nullptr;
    GCancellable* cancellable = nullptr;
    gulong cancellable_handler_id = 0;

    std::string action_id;
    std::string message;
    std::string icon_name;
    std::string user_name;
    std::string cookie;
    bool completed = false;
    bool cancelled = false;
    std::mutex mutex;
};

static void miqu_polkit_listener_initiate_authentication(
    PolkitAgentListener* listener,
    const gchar* action_id,
    const gchar* message,
    const gchar* icon_name,
    PolkitDetails* details,
    const gchar* cookie,
    GList* identities,
    GCancellable* cancellable,
    GAsyncReadyCallback callback,
    gpointer user_data
);

static gboolean miqu_polkit_listener_initiate_authentication_finish(
    PolkitAgentListener* listener,
    GAsyncResult* res,
    GError** error
);

G_DEFINE_TYPE(MiquPolkitListener, miqu_polkit_listener, POLKIT_AGENT_TYPE_LISTENER)

static void miqu_polkit_listener_init(MiquPolkitListener* self) {
    (void)self;
}

static void miqu_polkit_listener_class_init(MiquPolkitListenerClass* klass) {
    PolkitAgentListenerClass* listener_class = POLKIT_AGENT_LISTENER_CLASS(klass);
    listener_class->initiate_authentication = miqu_polkit_listener_initiate_authentication;
    listener_class->initiate_authentication_finish = miqu_polkit_listener_initiate_authentication_finish;
}

static std::mutex s_sessions_mutex;
static std::unordered_map<AuthSessionContext*, std::shared_ptr<AuthSessionContext>> s_active_sessions;

static std::shared_ptr<AuthSessionContext> get_session_ctx(gpointer user_data) {
    std::lock_guard<std::mutex> lock(s_sessions_mutex);
    auto it = s_active_sessions.find(static_cast<AuthSessionContext*>(user_data));
    if (it != s_active_sessions.end()) {
        return it->second;
    }
    return nullptr;
}

static void on_session_request(
    PolkitAgentSession* s,
    gchar* request,
    gboolean echo_on,
    gpointer user_data
) {
    (void)s;
    auto ctx = get_session_ctx(user_data);
    if (!ctx) return;

    std::string req_prompt = request ? request : "";
    bool echo = (echo_on != FALSE);

    auto* engine = miqu::AppEngine::instance();
    if (!engine) return;
    engine->post([ctx, req_prompt, echo]() {
        miqu::AuthDialogManager::instance()->show_dialog(
            ctx->action_id,
            ctx->message,
            ctx->icon_name,
            ctx->user_name,
            [ctx](const std::string& password) {
                std::string pw = password;
                {
                    std::lock_guard<std::mutex> lock(ctx->mutex);
                    if (ctx->session && !ctx->completed) {
                        polkit_agent_session_response(ctx->session, pw.c_str());
                    }
                }
                if (!pw.empty()) {
                    explicit_bzero(pw.data(), pw.size());
                }
            },
            [ctx]() {
                std::lock_guard<std::mutex> lock(ctx->mutex);
                if (ctx->session && !ctx->completed) {
                    ctx->cancelled = true;
                    polkit_agent_session_cancel(ctx->session);
                }
            },
            req_prompt,
            echo
        );
    });
}

static void on_session_show_error(
    PolkitAgentSession* s,
    gchar* text,
    gpointer user_data
) {
    (void)s;
    std::string err_msg = text ? text : "Authentication failed.";

    if (auto* engine = miqu::AppEngine::instance()) {
        engine->post([err_msg]() {
            miqu::AuthDialogManager::instance()->show_error(err_msg);
        });
    }
}

static void on_session_show_info(
    PolkitAgentSession* s,
    gchar* text,
    gpointer user_data
) {
    (void)s;
    (void)user_data;
    std::string info_msg = text ? text : "";

    if (auto* engine = miqu::AppEngine::instance()) {
        engine->post([info_msg]() {
            miqu::AuthDialogManager::instance()->show_info(info_msg);
        });
    }
}

static void on_session_completed(
    PolkitAgentSession* s,
    gboolean gained_authorization,
    gpointer user_data
) {
    (void)s;
    std::shared_ptr<AuthSessionContext> ctx;
    {
        std::lock_guard<std::mutex> lock(s_sessions_mutex);
        auto it = s_active_sessions.find(static_cast<AuthSessionContext*>(user_data));
        if (it != s_active_sessions.end()) {
            ctx = it->second;
            s_active_sessions.erase(it);
        }
    }
    if (!ctx) return;

    {
        std::lock_guard<std::mutex> lock(ctx->mutex);
        if (ctx->completed) return;
        ctx->completed = true;

        if (ctx->cancellable) {
            if (ctx->cancellable_handler_id > 0) {
                g_cancellable_disconnect(ctx->cancellable, ctx->cancellable_handler_id);
                ctx->cancellable_handler_id = 0;
            }
            g_object_unref(ctx->cancellable);
            ctx->cancellable = nullptr;
        }

        if (ctx->task) {
            if (gained_authorization) {
                g_task_return_boolean(ctx->task, TRUE);
            } else {
                g_task_return_new_error(
                    ctx->task,
                    POLKIT_ERROR,
                    ctx->cancelled ? POLKIT_ERROR_CANCELLED : POLKIT_ERROR_FAILED,
                    ctx->cancelled ? "Authentication cancelled." : "Authentication failed."
                );
            }
            g_object_unref(ctx->task);
            ctx->task = nullptr;
        }

        if (ctx->session) {
            g_object_unref(ctx->session);
            ctx->session = nullptr;
        }
    }

    if (auto* engine = miqu::AppEngine::instance()) {
        engine->post([]() {
            miqu::AuthDialogManager::instance()->dismiss_dialog();
        });
    }
}

static void on_cancellable_cancelled(GCancellable* cancellable, gpointer user_data) {
    (void)cancellable;
    auto ctx = get_session_ctx(user_data);
    if (!ctx) return;
    std::lock_guard<std::mutex> lock(ctx->mutex);
    if (ctx->session && !ctx->completed) {
        ctx->cancelled = true;
        polkit_agent_session_cancel(ctx->session);
    }
}

static void miqu_polkit_listener_initiate_authentication(
    PolkitAgentListener* listener,
    const gchar* action_id,
    const gchar* message,
    const gchar* icon_name,
    PolkitDetails* details,
    const gchar* cookie,
    GList* identities,
    GCancellable* cancellable,
    GAsyncReadyCallback callback,
    gpointer user_data
) {
    GTask* task = g_task_new(G_OBJECT(listener), cancellable, callback, user_data);

    auto ctx = std::make_shared<AuthSessionContext>();
    {
        std::lock_guard<std::mutex> lock(s_sessions_mutex);
        if (!s_active_sessions.empty()) {
            g_task_return_new_error(
                task,
                POLKIT_ERROR,
                POLKIT_ERROR_FAILED,
                "Another authentication request is currently active."
            );
            g_object_unref(task);
            return;
        }
        s_active_sessions[ctx.get()] = ctx;
    }

    ctx->listener = listener;
    ctx->task = task;
    ctx->action_id = action_id ? action_id : "";
    ctx->message = message ? message : "";
    ctx->icon_name = icon_name ? icon_name : "";
    ctx->cookie = cookie ? cookie : "";
    ctx->cancellable = cancellable ? G_CANCELLABLE(g_object_ref(cancellable)) : nullptr;

    if (ctx->message.empty() && details) {
        const gchar* det_msg = polkit_details_lookup(details, "polkit.message");
        if (det_msg) {
            ctx->message = det_msg;
        } else {
            const gchar* prog = polkit_details_lookup(details, "program");
            if (prog) {
                ctx->message = std::string("Authentication is required to run '") + prog + "'.";
            }
        }
    }
    if (ctx->message.empty()) {
        ctx->message = "Authentication is required to perform an action.";
    }

    if (ctx->icon_name.empty() && details) {
        const gchar* det_icon = polkit_details_lookup(details, "polkit.icon_name");
        if (det_icon) ctx->icon_name = det_icon;
    }
    if (ctx->icon_name.empty()) {
        ctx->icon_name = "dialog-password";
    }

    // Pick identity
    PolkitIdentity* identity = nullptr;
    if (identities && identities->data) {
        identity = POLKIT_IDENTITY(identities->data);
    }

    if (identity && POLKIT_IS_UNIX_USER(identity)) {
        const char* name = polkit_unix_user_get_name(POLKIT_UNIX_USER(identity));
        if (name) {
            ctx->user_name = name;
        } else {
            int uid = polkit_unix_user_get_uid(POLKIT_UNIX_USER(identity));
            struct passwd* pw = getpwuid(uid);
            if (pw && pw->pw_name) ctx->user_name = pw->pw_name;
            else ctx->user_name = std::to_string(uid);
        }
    }
    if (ctx->user_name.empty()) {
        struct passwd* pw = getpwuid(getuid());
        if (pw && pw->pw_name) ctx->user_name = pw->pw_name;
        else ctx->user_name = "root";
    }

    // Create session
    ctx->session = polkit_agent_session_new(identity, ctx->cookie.c_str());
    if (!ctx->session) {
        {
            std::lock_guard<std::mutex> lock(s_sessions_mutex);
            s_active_sessions.erase(ctx.get());
        }
        if (ctx->cancellable) {
            g_object_unref(ctx->cancellable);
            ctx->cancellable = nullptr;
        }
        g_task_return_new_error(
            task,
            POLKIT_ERROR,
            POLKIT_ERROR_FAILED,
            "Failed to create PolkitAgentSession."
        );
        g_object_unref(task);
        return;
    }

    g_signal_connect(ctx->session, "request", G_CALLBACK(on_session_request), ctx.get());
    g_signal_connect(ctx->session, "show-error", G_CALLBACK(on_session_show_error), ctx.get());
    g_signal_connect(ctx->session, "show-info", G_CALLBACK(on_session_show_info), ctx.get());
    g_signal_connect(ctx->session, "completed", G_CALLBACK(on_session_completed), ctx.get());

    if (cancellable) {
        ctx->cancellable_handler_id = g_cancellable_connect(
            cancellable,
            G_CALLBACK(on_cancellable_cancelled),
            ctx.get(),
            nullptr
        );
    }

    polkit_agent_session_initiate(ctx->session);
}

static gboolean miqu_polkit_listener_initiate_authentication_finish(
    PolkitAgentListener* listener,
    GAsyncResult* res,
    GError** error
) {
    (void)listener;
    return g_task_propagate_boolean(G_TASK(res), error);
}

namespace miqu {

PolkitAgent::PolkitAgent() = default;

PolkitAgent::~PolkitAgent() {
    stop();
}

bool PolkitAgent::start() {
    m_listener = POLKIT_AGENT_LISTENER(g_object_new(MIQU_TYPE_POLKIT_LISTENER, nullptr));

    GError* error = nullptr;
    PolkitSubject* subject = polkit_unix_session_new_for_process_sync(getpid(), nullptr, &error);
    if (!subject) {
        if (error) g_clear_error(&error);
        const char* session_id = getenv("XDG_SESSION_ID");
        if (session_id && strlen(session_id) > 0) {
            subject = polkit_unix_session_new(session_id);
        }
    }
    if (!subject) {
        if (error) {
            std::cerr << "[miqupolkit] Warning: Session lookup failed: " << error->message
                      << ", falling back to unix process subject" << std::endl;
            g_clear_error(&error);
        }
        subject = polkit_unix_process_new_for_owner(getpid(), 0, getuid());
    }

    m_registration_handle = polkit_agent_listener_register(
        m_listener,
        POLKIT_AGENT_REGISTER_FLAGS_RUN_IN_THREAD,
        subject,
        nullptr,
        nullptr,
        &error
    );

    g_object_unref(subject);

    if (!m_registration_handle) {
        if (error) {
            std::cerr << "[miqupolkit] Failed to register agent listener: " << error->message << std::endl;
            g_clear_error(&error);
        }
        g_object_unref(m_listener);
        m_listener = nullptr;
        return false;
    }

    return true;
}

void PolkitAgent::stop() {
    if (m_registration_handle) {
        polkit_agent_listener_unregister(m_registration_handle);
        m_registration_handle = nullptr;
    }
    if (m_listener) {
        g_object_unref(m_listener);
        m_listener = nullptr;
    }
}

} // namespace miqu
