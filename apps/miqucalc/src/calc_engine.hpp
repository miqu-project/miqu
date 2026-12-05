#pragma once

#include <string>

namespace miqu {

struct CalcResult {
    bool ok = false;
    double value = 0.0;
    std::string formatted;
    std::string error;
};

class CalcEngine {
public:
    static CalcResult evaluate(const std::string& expression, double last_ans = 0.0);
    static std::string format_number(double val);
};

} // namespace miqu
