#pragma once

#include <string>
#include <vector>

namespace miqu {

struct ProcessResult {
    int exit_code = -1;
    std::string stdout_str;
    std::string stderr_str;
    bool ok() const { return exit_code == 0; }
};

/// Execute a command directly via fork/execvp without invoking /bin/sh.
/// Captures stdout and stderr and returns the exit status (or -1 on exec failure).
ProcessResult exec_capture(const std::vector<std::string>& args);

/// Execute a command via pkexec without invoking /bin/sh.
ProcessResult exec_pkexec(const std::vector<std::string>& args);

/// Launch a command completely detached in a new session (double-fork, no shell, no zombies).
bool exec_detached(const std::vector<std::string>& args);

/// Write content atomically to target_path using a temporary file in the same directory + rename.
bool atomic_write_file(const std::string& target_path, const std::string& content, std::string* out_error = nullptr);

/// Format a floating-point number using the C locale (dot decimal separator).
std::string format_c_float(double value, int precision = 2);

/// Execute a command via /bin/sh (popen) with RAII pipe cleanup and capture stdout.
/// Use exec_capture() when shell pipelines/redirections are not needed.
std::string run_shell_capture(const std::string& cmd, bool trim_trailing_newlines = false);

/// Split an nmcli -t line on unescaped ':' characters and unescape '\:' / '\\'.
std::vector<std::string> split_nmcli_terse(const std::string& line);

} // namespace miqu
