#include "live_config.h"

#include <cerrno>
#include <cmath>
#include <cstdlib>
#include <map>
#include <sstream>

namespace poollive {
namespace {

std::string trim(const std::string& s) {
    size_t b = 0, e = s.size();
    while (b < e && (s[b] == ' ' || s[b] == '\t' || s[b] == '\r')) ++b;
    while (e > b && (s[e - 1] == ' ' || s[e - 1] == '\t' || s[e - 1] == '\r')) --e;
    return s.substr(b, e - b);
}

bool toInt(const std::string& s, int64_t* v) {
    if (s.empty()) return false;
    char* end = nullptr;
    errno = 0;
    const long long x = std::strtoll(s.c_str(), &end, 0);
    if (errno != 0 || end == s.c_str() || *end != '\0') return false;
    *v = x;
    return true;
}

bool toDouble(const std::string& s, double* v) {
    if (s.empty()) return false;
    char* end = nullptr;
    errno = 0;
    const double x = std::strtod(s.c_str(), &end);
    if (errno != 0 || end == s.c_str() || *end != '\0' || !std::isfinite(x)) return false;
    *v = x;
    return true;
}

struct Reader {
    std::map<std::string, std::string> kv;
    std::vector<std::string> problems;

    bool has(const std::string& k) const { return kv.count(k) != 0; }

    void fail(const std::string& k, const char* why) { problems.push_back(k + ": " + why); }

    std::string str(const std::string& k) {
        auto it = kv.find(k);
        if (it == kv.end() || it->second.empty()) { fail(k, "missing"); return {}; }
        return it->second;
    }
    double num(const std::string& k) {
        auto it = kv.find(k);
        double v = 0;
        if (it == kv.end()) { fail(k, "missing"); return 0; }
        if (!toDouble(it->second, &v)) fail(k, "not a finite number");
        return v;
    }
    int64_t integer(const std::string& k) {
        auto it = kv.find(k);
        int64_t v = 0;
        if (it == kv.end()) { fail(k, "missing"); return 0; }
        if (!toInt(it->second, &v)) fail(k, "not an integer");
        return v;
    }
    uint64_t positive(const std::string& k) {
        const int64_t v = integer(k);
        if (v <= 0) { fail(k, "must be > 0"); return 0; }
        return static_cast<uint64_t>(v);
    }
    uint64_t offset(const std::string& k) {
        const int64_t v = integer(k);
        if (v < 0) { fail(k, "must be >= 0"); return 0; }
        return static_cast<uint64_t>(v);
    }
    bool boolean(const std::string& k) {
        auto it = kv.find(k);
        if (it == kv.end()) { fail(k, "missing"); return false; }
        if (it->second == "true" || it->second == "1") return true;
        if (it->second == "false" || it->second == "0") return false;
        fail(k, "not a boolean");
        return false;
    }
    Chain chain(const std::string& k) {
        Chain c;
        auto it = kv.find(k);
        if (it == kv.end()) { fail(k, "missing"); return c; }
        const std::string& s = it->second;
        const size_t colon = s.find(':');
        int64_t rva = 0;
        if (!toInt(trim(s.substr(0, colon)), &rva) || rva <= 0) { fail(k, "bad or zero rva"); return c; }
        c.rva = static_cast<uint64_t>(rva);
        if (colon == std::string::npos) return c;
        std::stringstream parts(s.substr(colon + 1));
        std::string item;
        while (std::getline(parts, item, ',')) {
            int64_t off = 0;
            if (!toInt(trim(item), &off)) { fail(k, "bad chain offset"); return c; }
            c.offsets.push_back(off);
        }
        return c;
    }
    template <typename E>
    E choice(const std::string& k, std::initializer_list<std::pair<const char*, E>> options, E fallback) {
        auto it = kv.find(k);
        if (it == kv.end()) { fail(k, "missing"); return fallback; }
        for (const auto& o : options) if (it->second == o.first) return o.second;
        fail(k, "unknown value");
        return fallback;
    }
};

}  // namespace

bool parseConfig(const std::string& text, LiveConfig& out, std::string& err) {
    Reader r;
    std::stringstream in(text);
    std::string line;
    while (std::getline(in, line)) {
        line = trim(line);
        if (line.empty() || line[0] == '#') continue;
        const size_t eq = line.find('=');
        if (eq == std::string::npos) continue;
        r.kv[trim(line.substr(0, eq))] = trim(line.substr(eq + 1));
    }

    LiveConfig c;
    c.package = r.str("package");
    c.module = r.str("module");
    c.tableMinX = r.num("table_min_x");
    c.tableMaxX = r.num("table_max_x");
    c.tableMinY = r.num("table_min_y");
    c.tableMaxY = r.num("table_max_y");
    c.ballRadius = r.num("ball_radius");
    c.cueBallId = static_cast<int32_t>(r.integer("cue_ball_id"));

    c.ballsArray = r.chain("balls_array_chain");
    c.ballsArrayIsPointer = r.boolean("balls_array_is_pointer");
    c.ballsElemIsPointer = r.boolean("balls_elem_is_pointer");
    c.ballsCount = r.chain("balls_count_chain");
    c.ballsCountKind = r.choice<CountKind>("balls_count_kind",
        {{"i32", CountKind::I32}, {"u32", CountKind::U32}, {"end_ptr", CountKind::EndPointer}}, CountKind::I32);
    c.ballsStride = r.positive("balls_stride");
    c.ballIdOff = r.offset("balls_id_off");
    c.ballXOff = r.offset("balls_x_off");
    c.ballYOff = r.offset("balls_y_off");
    c.ballPresentOff = r.offset("balls_present_off");
    c.presentMode = r.choice<PresentMode>("balls_present_mode",
        {{"nonzero_on_table", PresentMode::NonzeroOnTable}, {"zero_on_table", PresentMode::ZeroOnTable}},
        PresentMode::NonzeroOnTable);
    c.ballCoordType = r.choice<CoordType>("balls_coord_type",
        {{"f32", CoordType::F32}, {"f64", CoordType::F64}}, CoordType::F32);

    c.aim = r.chain("aim_chain");
    c.aimKind = r.choice<AimKind>("aim_kind",
        {{"dir_xy", AimKind::DirXY}, {"angle_rad", AimKind::AngleRad}}, AimKind::DirXY);
    c.aimValueType = r.choice<CoordType>("aim_value_type",
        {{"f32", CoordType::F32}, {"f64", CoordType::F64}}, CoordType::F32);
    c.aimAOff = r.offset("aim_a_off");
    if (c.aimKind == AimKind::DirXY) c.aimBOff = r.offset("aim_b_off");

    if (!(c.tableMinX < c.tableMaxX) || !(c.tableMinY < c.tableMaxY)) r.fail("table_*", "min must be below max");
    if (!(c.ballRadius > 0)) r.fail("ball_radius", "must be > 0");

    if (!r.problems.empty()) {
        err.clear();
        for (const auto& p : r.problems) err += p + "; ";
        return false;
    }
    out = c;
    return true;
}

}  // namespace poollive
