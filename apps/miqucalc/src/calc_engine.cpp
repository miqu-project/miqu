#include "calc_engine.hpp"
#include <cctype>
#include <cmath>
#include <iomanip>
#include <sstream>
#include <stdexcept>
#include <vector>

namespace miqu {

namespace {

class Parser {
public:
    Parser(const std::string& expr, double ans)
        : m_expr(expr), m_ans(ans) {}

    double parse() {
        skip_ws();
        if (m_pos >= m_expr.size()) {
            throw std::runtime_error("Empty expression");
        }
        double val = parse_expr();
        skip_ws();
        if (m_pos < m_expr.size()) {
            throw std::runtime_error("Unexpected character");
        }
        return val;
    }

private:
    const std::string& m_expr;
    double m_ans = 0.0;
    size_t m_pos = 0;

    void skip_ws() {
        while (m_pos < m_expr.size() && std::isspace(static_cast<unsigned char>(m_expr[m_pos]))) {
            ++m_pos;
        }
    }

    bool match(char c) {
        skip_ws();
        if (m_pos < m_expr.size() && m_expr[m_pos] == c) {
            ++m_pos;
            return true;
        }
        return false;
    }

    double parse_expr() {
        double left = parse_term();
        while (true) {
            skip_ws();
            if (match('+')) {
                left += parse_term();
            } else if (match('-')) {
                left -= parse_term();
            } else {
                break;
            }
        }
        return left;
    }

    double parse_term() {
        double left = parse_unary();
        while (true) {
            skip_ws();
            if (match('*')) {
                left *= parse_unary();
            } else if (match('/')) {
                double rhs = parse_unary();
                if (rhs == 0.0) throw std::runtime_error("Division by zero");
                left /= rhs;
            } else if (match('%')) {
                double rhs = parse_unary();
                if (rhs == 0.0) throw std::runtime_error("Modulo by zero");
                left = std::fmod(left, rhs);
            } else {
                break;
            }
        }
        return left;
    }

    double parse_unary() {
        skip_ws();
        if (match('+')) return parse_unary();
        if (match('-')) return -parse_unary();
        return parse_power();
    }

    double parse_power() {
        double base = parse_primary();
        skip_ws();
        if (match('^')) {
            double exp = parse_unary(); // right-associative; allows 2^-3 and -2^2 = -4
            return std::pow(base, exp);
        }
        return base;
    }

    double parse_primary() {
        skip_ws();
        if (m_pos >= m_expr.size()) {
            throw std::runtime_error("Unexpected end of expression");
        }

        if (match('(')) {
            double v = parse_expr();
            if (!match(')')) {
                throw std::runtime_error("Missing ')'");
            }
            return v;
        }

        // Number literal
        if (std::isdigit(static_cast<unsigned char>(m_expr[m_pos])) || m_expr[m_pos] == '.') {
            size_t start = m_pos;
            bool has_dot = false;
            while (m_pos < m_expr.size()) {
                char c = m_expr[m_pos];
                if (std::isdigit(static_cast<unsigned char>(c))) {
                    ++m_pos;
                } else if (c == '.' && !has_dot) {
                    has_dot = true;
                    ++m_pos;
                } else {
                    break;
                }
            }
            // Optional scientific notation exponent (e.g. 1e-5)
            if (m_pos < m_expr.size() && (m_expr[m_pos] == 'e' || m_expr[m_pos] == 'E')) {
                size_t exp_pos = m_pos + 1;
                if (exp_pos < m_expr.size() && (m_expr[exp_pos] == '+' || m_expr[exp_pos] == '-')) {
                    ++exp_pos;
                }
                if (exp_pos < m_expr.size() && std::isdigit(static_cast<unsigned char>(m_expr[exp_pos]))) {
                    m_pos = exp_pos;
                    while (m_pos < m_expr.size() && std::isdigit(static_cast<unsigned char>(m_expr[m_pos]))) {
                        ++m_pos;
                    }
                }
            }
            try {
                return std::stod(m_expr.substr(start, m_pos - start));
            } catch (const std::out_of_range&) {
                throw std::runtime_error("Number out of range");
            } catch (const std::invalid_argument&) {
                throw std::runtime_error("Invalid number");
            }
        }

        // Identifier: constants or functions
        if (std::isalpha(static_cast<unsigned char>(m_expr[m_pos]))) {
            size_t start = m_pos;
            while (m_pos < m_expr.size() &&
                   (std::isalnum(static_cast<unsigned char>(m_expr[m_pos])) || m_expr[m_pos] == '_')) {
                ++m_pos;
            }
            std::string ident = m_expr.substr(start, m_pos - start);
            for (char& c : ident) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));

            if (ident == "pi") return 3.14159265358979323846;
            if (ident == "e") return 2.71828182845904523536;
            if (ident == "ans") return m_ans;

            if (!match('(')) {
                throw std::runtime_error("Unknown identifier: " + ident);
            }
            double arg = parse_expr();
            if (!match(')')) {
                throw std::runtime_error("Missing ')'");
            }

            if (ident == "sin") return std::sin(arg);
            if (ident == "cos") return std::cos(arg);
            if (ident == "tan") return std::tan(arg);
            if (ident == "sqrt") {
                if (arg < 0.0) throw std::runtime_error("Negative sqrt");
                return std::sqrt(arg);
            }
            if (ident == "ln") {
                if (arg <= 0.0) throw std::runtime_error("Domain error");
                return std::log(arg);
            }
            if (ident == "log") {
                if (arg <= 0.0) throw std::runtime_error("Domain error");
                return std::log10(arg);
            }
            if (ident == "abs") return std::fabs(arg);

            throw std::runtime_error("Unknown function: " + ident);
        }

        throw std::runtime_error("Syntax error");
    }
};

std::string normalize_operators(const std::string& in) {
    std::string out;
    out.reserve(in.size());
    for (size_t i = 0; i < in.size();) {
        unsigned char c = static_cast<unsigned char>(in[i]);
        // UTF-8 × (C3 97)
        if (c == 0xC3 && i + 1 < in.size() && static_cast<unsigned char>(in[i + 1]) == 0x97) {
            out.push_back('*');
            i += 2;
        // UTF-8 ÷ (C3 B7)
        } else if (c == 0xC3 && i + 1 < in.size() && static_cast<unsigned char>(in[i + 1]) == 0xB7) {
            out.push_back('/');
            i += 2;
        // UTF-8 − (E2 88 92)
        } else if (c == 0xE2 && i + 2 < in.size() &&
                   static_cast<unsigned char>(in[i + 1]) == 0x88 &&
                   static_cast<unsigned char>(in[i + 2]) == 0x92) {
            out.push_back('-');
            i += 3;
        // UTF-8 π (CF 80)
        } else if (c == 0xCF && i + 1 < in.size() && static_cast<unsigned char>(in[i + 1]) == 0x80) {
            out += "pi";
            i += 2;
        // UTF-8 √ (E2 88 9A)
        } else if (c == 0xE2 && i + 2 < in.size() &&
                   static_cast<unsigned char>(in[i + 1]) == 0x88 &&
                   static_cast<unsigned char>(in[i + 2]) == 0x9A) {
            out += "sqrt";
            i += 3;
        } else {
            out.push_back(in[i]);
            ++i;
        }
    }
    return out;
}

} // namespace

std::string CalcEngine::format_number(double val) {
    if (std::isnan(val)) return "Error";
    if (std::isinf(val)) return val > 0 ? "Infinity" : "-Infinity";
    if (val == 0.0) val = 0.0;

    std::ostringstream oss;
    oss << std::setprecision(12) << val;
    std::string s = oss.str();
    if (s == "-0") s = "0";
    return s;
}

CalcResult CalcEngine::evaluate(const std::string& expression, double last_ans) {
    CalcResult res;
    try {
        std::string normalized = normalize_operators(expression);
        Parser parser(normalized, last_ans);
        double val = parser.parse();
        if (std::isnan(val) || std::isinf(val)) {
            res.ok = false;
            res.error = "Math error";
            return res;
        }
        res.ok = true;
        res.value = val;
        res.formatted = format_number(val);
    } catch (const std::exception& ex) {
        res.ok = false;
        res.error = ex.what();
    }
    return res;
}

} // namespace miqu
