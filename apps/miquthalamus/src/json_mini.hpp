#pragma once

#include <cctype>
#include <cstdint>
#include <cstdio>
#include <map>
#include <sstream>
#include <string>
#include <variant>
#include <vector>

namespace miquthalamus::json {

struct Value;
using Object = std::map<std::string, Value>;
using Array = std::vector<Value>;

struct Value {
    using Storage = std::variant<std::nullptr_t, bool, int64_t, double, std::string, Array, Object>;
    Storage data{nullptr};

    Value() = default;
    Value(std::nullptr_t) : data(nullptr) {}
    Value(bool b) : data(b) {}
    Value(int i) : data(static_cast<int64_t>(i)) {}
    Value(int64_t i) : data(i) {}
    Value(double d) : data(d) {}
    Value(const char* s) : data(std::string(s ? s : "")) {}
    Value(std::string s) : data(std::move(s)) {}
    Value(Array a) : data(std::move(a)) {}
    Value(Object o) : data(std::move(o)) {}

    bool is_object() const { return std::holds_alternative<Object>(data); }
    bool is_array() const { return std::holds_alternative<Array>(data); }
    bool is_string() const { return std::holds_alternative<std::string>(data); }
    bool is_bool() const { return std::holds_alternative<bool>(data); }

    bool contains(const std::string& key) const {
        if (auto* p = std::get_if<Object>(&data)) return p->find(key) != p->end();
        return false;
    }

    std::string as_string(const std::string& def = "") const {
        if (auto* p = std::get_if<std::string>(&data)) return *p;
        return def;
    }
    int64_t as_int(int64_t def = 0) const {
        if (auto* p = std::get_if<int64_t>(&data)) return *p;
        if (auto* p = std::get_if<double>(&data)) return static_cast<int64_t>(*p);
        return def;
    }
    const Array& as_array() const {
        static const Array empty;
        if (auto* p = std::get_if<Array>(&data)) return *p;
        return empty;
    }
    const Object& as_object() const {
        static const Object empty;
        if (auto* p = std::get_if<Object>(&data)) return *p;
        return empty;
    }
    const Value& get(const std::string& key) const {
        static const Value null_val;
        if (auto* p = std::get_if<Object>(&data)) {
            auto it = p->find(key);
            if (it != p->end()) return it->second;
        }
        return null_val;
    }

    static std::string escape(const std::string& s) {
        std::string out;
        out.reserve(s.size() + 8);
        for (unsigned char c : s) {
            switch (c) {
                case '"': out += "\\\""; break;
                case '\\': out += "\\\\"; break;
                case '\b': out += "\\b"; break;
                case '\f': out += "\\f"; break;
                case '\n': out += "\\n"; break;
                case '\r': out += "\\r"; break;
                case '\t': out += "\\t"; break;
                default:
                    if (c < 0x20) {
                        char buf[8];
                        std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                        out += buf;
                    } else {
                        out += static_cast<char>(c);
                    }
            }
        }
        return out;
    }

    std::string dump() const {
        if (std::holds_alternative<std::nullptr_t>(data)) return "null";
        if (auto* p = std::get_if<bool>(&data)) return *p ? "true" : "false";
        if (auto* p = std::get_if<int64_t>(&data)) return std::to_string(*p);
        if (auto* p = std::get_if<double>(&data)) {
            std::ostringstream oss;
            oss << *p;
            return oss.str();
        }
        if (auto* p = std::get_if<std::string>(&data)) return "\"" + escape(*p) + "\"";
        if (auto* p = std::get_if<Array>(&data)) {
            std::string out = "[";
            for (size_t i = 0; i < p->size(); ++i) {
                if (i > 0) out += ',';
                out += (*p)[i].dump();
            }
            out += ']';
            return out;
        }
        if (auto* p = std::get_if<Object>(&data)) {
            std::string out = "{";
            bool first = true;
            for (const auto& [k, v] : *p) {
                if (!first) out += ',';
                first = false;
                out += "\"" + escape(k) + "\":" + v.dump();
            }
            out += '}';
            return out;
        }
        return "null";
    }
};

class Parser {
public:
    explicit Parser(const std::string& src) : m_src(src) {}
    bool parse(Value& out) {
        skip_ws();
        if (!parse_value(out, 0)) return false;
        skip_ws();
        return m_pos == m_src.size();
    }

private:
    static constexpr int kMaxDepth = 32;
    const std::string& m_src;
    size_t m_pos = 0;

    void skip_ws() {
        while (m_pos < m_src.size() && std::isspace(static_cast<unsigned char>(m_src[m_pos]))) ++m_pos;
    }

    static void append_utf8(std::string& out, unsigned long cp) {
        if (cp < 0x80) {
            out += static_cast<char>(cp);
        } else if (cp < 0x800) {
            out += static_cast<char>(0xC0 | (cp >> 6));
            out += static_cast<char>(0x80 | (cp & 0x3F));
        } else if (cp < 0x10000) {
            out += static_cast<char>(0xE0 | (cp >> 12));
            out += static_cast<char>(0x80 | ((cp >> 6) & 0x3F));
            out += static_cast<char>(0x80 | (cp & 0x3F));
        } else {
            out += static_cast<char>(0xF0 | (cp >> 18));
            out += static_cast<char>(0x80 | ((cp >> 12) & 0x3F));
            out += static_cast<char>(0x80 | ((cp >> 6) & 0x3F));
            out += static_cast<char>(0x80 | (cp & 0x3F));
        }
    }

    bool parse_hex4(unsigned long& out_cp) {
        if (m_pos + 4 > m_src.size()) return false;
        for (size_t i = 0; i < 4; ++i) {
            if (!std::isxdigit(static_cast<unsigned char>(m_src[m_pos + i]))) return false;
        }
        try {
            out_cp = std::stoul(m_src.substr(m_pos, 4), nullptr, 16);
        } catch (...) {
            return false;
        }
        m_pos += 4;
        return true;
    }

    bool parse_value(Value& out, int depth) {
        if (depth > kMaxDepth) return false;
        skip_ws();
        if (m_pos >= m_src.size()) return false;
        char c = m_src[m_pos];
        if (c == '{') return parse_object(out, depth + 1);
        if (c == '[') return parse_array(out, depth + 1);
        if (c == '"') {
            std::string s;
            if (!parse_string(s)) return false;
            out = Value(std::move(s));
            return true;
        }
        if (c == 't' && m_src.compare(m_pos, 4, "true") == 0) { m_pos += 4; out = Value(true); return true; }
        if (c == 'f' && m_src.compare(m_pos, 5, "false") == 0) { m_pos += 5; out = Value(false); return true; }
        if (c == 'n' && m_src.compare(m_pos, 4, "null") == 0) { m_pos += 4; out = Value(nullptr); return true; }
        if (c == '-' || std::isdigit(static_cast<unsigned char>(c))) return parse_number(out);
        return false;
    }

    bool parse_string(std::string& out) {
        if (m_pos >= m_src.size() || m_src[m_pos] != '"') return false;
        ++m_pos;
        out.clear();
        while (m_pos < m_src.size()) {
            char c = m_src[m_pos++];
            if (c == '"') return true;
            if (c == '\\') {
                if (m_pos >= m_src.size()) return false;
                char esc = m_src[m_pos++];
                switch (esc) {
                    case '"': out += '"'; break;
                    case '\\': out += '\\'; break;
                    case '/': out += '/'; break;
                    case 'b': out += '\b'; break;
                    case 'f': out += '\f'; break;
                    case 'n': out += '\n'; break;
                    case 'r': out += '\r'; break;
                    case 't': out += '\t'; break;
                    case 'u': {
                        unsigned long cp = 0;
                        if (!parse_hex4(cp)) return false;
                        if (cp >= 0xD800 && cp <= 0xDBFF && m_pos + 2 <= m_src.size() &&
                            m_src[m_pos] == '\\' && m_src[m_pos + 1] == 'u') {
                            size_t save = m_pos;
                            m_pos += 2;
                            unsigned long low = 0;
                            if (parse_hex4(low) && low >= 0xDC00 && low <= 0xDFFF) {
                                cp = 0x10000 + (((cp - 0xD800) << 10) | (low - 0xDC00));
                            } else {
                                m_pos = save;
                            }
                        }
                        append_utf8(out, cp);
                        break;
                    }
                    default: return false;
                }
            } else {
                out += c;
            }
        }
        return false;
    }

    bool parse_number(Value& out) {
        size_t start = m_pos;
        if (m_src[m_pos] == '-') ++m_pos;
        bool is_float = false;
        while (m_pos < m_src.size() && std::isdigit(static_cast<unsigned char>(m_src[m_pos]))) ++m_pos;
        if (m_pos < m_src.size() && m_src[m_pos] == '.') {
            is_float = true;
            ++m_pos;
            while (m_pos < m_src.size() && std::isdigit(static_cast<unsigned char>(m_src[m_pos]))) ++m_pos;
        }
        if (m_pos < m_src.size() && (m_src[m_pos] == 'e' || m_src[m_pos] == 'E')) {
            is_float = true;
            ++m_pos;
            if (m_pos < m_src.size() && (m_src[m_pos] == '+' || m_src[m_pos] == '-')) ++m_pos;
            while (m_pos < m_src.size() && std::isdigit(static_cast<unsigned char>(m_src[m_pos]))) ++m_pos;
        }
        std::string num = m_src.substr(start, m_pos - start);
        try {
            out = is_float ? Value(std::stod(num)) : Value(static_cast<int64_t>(std::stoll(num)));
            return true;
        } catch (...) {
            return false;
        }
    }

    bool parse_array(Value& out, int depth) {
        ++m_pos;
        Array arr;
        skip_ws();
        if (m_pos < m_src.size() && m_src[m_pos] == ']') { ++m_pos; out = Value(std::move(arr)); return true; }
        while (m_pos < m_src.size()) {
            Value v;
            if (!parse_value(v, depth)) return false;
            arr.push_back(std::move(v));
            skip_ws();
            if (m_pos < m_src.size() && m_src[m_pos] == ',') { ++m_pos; continue; }
            if (m_pos < m_src.size() && m_src[m_pos] == ']') { ++m_pos; out = Value(std::move(arr)); return true; }
            return false;
        }
        return false;
    }

    bool parse_object(Value& out, int depth) {
        ++m_pos;
        Object obj;
        skip_ws();
        if (m_pos < m_src.size() && m_src[m_pos] == '}') { ++m_pos; out = Value(std::move(obj)); return true; }
        while (m_pos < m_src.size()) {
            skip_ws();
            std::string key;
            if (!parse_string(key)) return false;
            skip_ws();
            if (m_pos >= m_src.size() || m_src[m_pos] != ':') return false;
            ++m_pos;
            Value val;
            if (!parse_value(val, depth)) return false;
            obj[std::move(key)] = std::move(val);
            skip_ws();
            if (m_pos < m_src.size() && m_src[m_pos] == ',') { ++m_pos; continue; }
            if (m_pos < m_src.size() && m_src[m_pos] == '}') { ++m_pos; out = Value(std::move(obj)); return true; }
            return false;
        }
        return false;
    }
};

inline bool parse(const std::string& src, Value& out) {
    Parser p(src);
    return p.parse(out);
}

} // namespace miquthalamus::json
