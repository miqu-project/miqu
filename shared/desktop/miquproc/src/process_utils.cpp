#include "miquproc/process_utils.hpp"

#include <cerrno>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <filesystem>
#include <iomanip>
#include <locale>
#include <memory>
#include <poll.h>
#include <sstream>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miquproc {

namespace {

std::vector<char*> make_argv(const std::vector<std::string>& args) {
    std::vector<char*> argv;
    argv.reserve(args.size() + 1);
    for (const auto& a : args) {
        argv.push_back(const_cast<char*>(a.c_str()));
    }
    argv.push_back(nullptr);
    return argv;
}

} // namespace

ProcessResult exec_capture(const std::vector<std::string>& args) {
    ProcessResult res;
    if (args.empty() || args[0].empty()) {
        res.stderr_str = "Empty command";
        return res;
    }

    int out_pipe[2] = {-1, -1};
    int err_pipe[2] = {-1, -1};
    if (::pipe2(out_pipe, O_CLOEXEC) != 0) {
        res.stderr_str = std::strerror(errno);
        return res;
    }
    if (::pipe2(err_pipe, O_CLOEXEC) != 0) {
        int saved = errno;
        ::close(out_pipe[0]);
        ::close(out_pipe[1]);
        res.stderr_str = std::strerror(saved);
        return res;
    }

    pid_t pid = ::fork();
    if (pid < 0) {
        int saved = errno;
        ::close(out_pipe[0]);
        ::close(out_pipe[1]);
        ::close(err_pipe[0]);
        ::close(err_pipe[1]);
        res.stderr_str = std::strerror(saved);
        return res;
    }

    if (pid == 0) {
        ::dup2(out_pipe[1], STDOUT_FILENO);
        ::dup2(err_pipe[1], STDERR_FILENO);
        int devnull = ::open("/dev/null", O_RDONLY);
        if (devnull >= 0) {
            ::dup2(devnull, STDIN_FILENO);
            ::close(devnull);
        }
        ::close(out_pipe[0]);
        ::close(out_pipe[1]);
        ::close(err_pipe[0]);
        ::close(err_pipe[1]);

        auto argv = make_argv(args);
        ::execvp(argv[0], argv.data());
        _exit(127);
    }

    ::close(out_pipe[1]);
    ::close(err_pipe[1]);
    ::fcntl(out_pipe[0], F_SETFL, O_NONBLOCK);
    ::fcntl(err_pipe[0], F_SETFL, O_NONBLOCK);

    bool out_open = true;
    bool err_open = true;
    char buf[4096];
    while (out_open || err_open) {
        struct pollfd fds[2];
        nfds_t nfds = 0;
        if (out_open) fds[nfds++] = {out_pipe[0], POLLIN, 0};
        if (err_open) fds[nfds++] = {err_pipe[0], POLLIN, 0};
        int pr = ::poll(fds, nfds, -1);
        if (pr < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (out_open) {
            ssize_t n = ::read(out_pipe[0], buf, sizeof(buf));
            if (n > 0) res.stdout_str.append(buf, static_cast<size_t>(n));
            else if (n == 0 || (errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR)) out_open = false;
        }
        if (err_open) {
            ssize_t n = ::read(err_pipe[0], buf, sizeof(buf));
            if (n > 0) res.stderr_str.append(buf, static_cast<size_t>(n));
            else if (n == 0 || (errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR)) err_open = false;
        }
    }

    ::close(out_pipe[0]);
    ::close(err_pipe[0]);

    int status = 0;
    while (::waitpid(pid, &status, 0) < 0) {
        if (errno != EINTR) {
            res.exit_code = -1;
            return res;
        }
    }
    if (WIFEXITED(status)) res.exit_code = WEXITSTATUS(status);
    else if (WIFSIGNALED(status)) res.exit_code = 128 + WTERMSIG(status);
    else res.exit_code = -1;
    return res;
}

ProcessResult exec_pkexec(const std::vector<std::string>& args) {
    std::vector<std::string> full;
    full.reserve(args.size() + 1);
    full.push_back("pkexec");
    full.insert(full.end(), args.begin(), args.end());
    return exec_capture(full);
}

bool exec_detached(const std::vector<std::string>& args) {
    if (args.empty() || args[0].empty()) return false;

    pid_t pid = ::fork();
    if (pid < 0) return false;
    if (pid == 0) {
        ::setsid();
        pid_t grand = ::fork();
        if (grand < 0) _exit(1);
        if (grand > 0) _exit(0);

        int devnull = ::open("/dev/null", O_RDWR);
        if (devnull >= 0) {
            ::dup2(devnull, STDIN_FILENO);
            ::dup2(devnull, STDOUT_FILENO);
            ::dup2(devnull, STDERR_FILENO);
            if (devnull > STDERR_FILENO) ::close(devnull);
        }

        auto argv = make_argv(args);
        ::execvp(argv[0], argv.data());
        _exit(127);
    }

    int status = 0;
    while (::waitpid(pid, &status, 0) < 0) {
        if (errno != EINTR) break;
    }
    return true;
}

bool atomic_write_file(const std::string& target_path, const std::string& content, std::string* out_error) {
    std::error_code ec;
    fs::path p(target_path);
    if (p.has_parent_path()) {
        fs::create_directories(p.parent_path(), ec);
        if (ec) {
            if (out_error) *out_error = ec.message();
            return false;
        }
    }

    std::string tmpl = target_path + ".tmp.XXXXXX";
    std::vector<char> tmpl_buf(tmpl.begin(), tmpl.end());
    tmpl_buf.push_back('\0');
    int fd = ::mkstemp(tmpl_buf.data());
    if (fd < 0) {
        if (out_error) *out_error = std::strerror(errno);
        return false;
    }
    std::string tmp_path(tmpl_buf.data());

    size_t written = 0;
    while (written < content.size()) {
        ssize_t n = ::write(fd, content.data() + written, content.size() - written);
        if (n < 0) {
            if (errno == EINTR) continue;
            if (out_error) *out_error = std::strerror(errno);
            ::close(fd);
            fs::remove(tmp_path, ec);
            return false;
        }
        written += static_cast<size_t>(n);
    }
    if (::fsync(fd) != 0) {
        if (out_error) *out_error = std::strerror(errno);
        ::close(fd);
        fs::remove(tmp_path, ec);
        return false;
    }
    if (::close(fd) != 0) {
        if (out_error) *out_error = std::strerror(errno);
        fs::remove(tmp_path, ec);
        return false;
    }

    fs::rename(tmp_path, target_path, ec);
    if (ec) {
        if (out_error) *out_error = ec.message();
        fs::remove(tmp_path, ec);
        return false;
    }
    return true;
}

std::string format_c_float(double value, int precision) {
    std::ostringstream oss;
    oss.imbue(std::locale::classic());
    oss << std::fixed << std::setprecision(precision) << value;
    return oss.str();
}

std::string run_shell_capture(const std::string& cmd, bool trim_trailing_newlines) {
    struct PipeCloser {
        void operator()(FILE* fp) const {
            if (fp) pclose(fp);
        }
    };

    std::string result;
    std::unique_ptr<FILE, PipeCloser> pipe(popen(cmd.c_str(), "r"));
    if (!pipe) return result;

    char buffer[256];
    while (fgets(buffer, sizeof(buffer), pipe.get()) != nullptr) {
        result += buffer;
    }
    if (trim_trailing_newlines) {
        while (!result.empty() && (result.back() == '\r' || result.back() == '\n')) {
            result.pop_back();
        }
    }
    return result;
}

std::vector<std::string> split_nmcli_terse(const std::string& line) {
    std::vector<std::string> fields;
    std::string cur;
    for (size_t i = 0; i < line.size(); ++i) {
        if (line[i] == '\\' && i + 1 < line.size()) {
            char next = line[i + 1];
            if (next == ':' || next == '\\') {
                cur.push_back(next);
                ++i;
                continue;
            }
        }
        if (line[i] == ':') {
            fields.push_back(std::move(cur));
            cur.clear();
        } else {
            cur.push_back(line[i]);
        }
    }
    fields.push_back(std::move(cur));
    return fields;
}

std::string trim_ws(std::string s) {
    while (!s.empty() && (s.back() == '\n' || s.back() == '\r' || s.back() == ' ' || s.back() == '\t')) {
        s.pop_back();
    }
    size_t start = 0;
    while (start < s.size() && (s[start] == ' ' || s[start] == '\t' || s[start] == '\r' || s[start] == '\n')) {
        ++start;
    }
    return s.substr(start);
}

} // namespace miquproc
