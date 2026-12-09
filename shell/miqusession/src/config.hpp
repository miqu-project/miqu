#pragma once

#include <string>
#include <vector>

namespace miqu::session {

enum class RestartPolicy {
    Always,
    OnFailure,
    Never,
};

struct ServiceConfig {
    std::string name;
    std::string exec;
    RestartPolicy restart = RestartPolicy::Always;
    int delay_ms = 0;
};

struct SessionConfig {
    int max_restarts = 5;
    int restart_window_sec = 30;
    int restart_delay_ms = 1000;
    int stop_timeout_ms = 2000;
    std::vector<ServiceConfig> services;
};

/// Resolve which config file to load (explicit path, user config, /etc/xdg, or system datadir).
std::string find_config_path(const std::string& explicit_path = "");

/// Initialize user config at ~/.config/miqusession/miqusession.conf (without overwriting).
/// Returns the target path on success, or empty string on failure.
std::string init_user_config();

/// Load session configuration from file, or fall back to built-in defaults if empty/missing.
SessionConfig load_session_config(const std::string& explicit_path = "");

/// Return default session services matching Miqu's standard desktop setup.
SessionConfig default_session_config();

/// Convert RestartPolicy to a human-readable string.
const char* restart_policy_name(RestartPolicy policy);

} // namespace miqu::session
