#include "offset_config.hpp"

#include <cctype>
#include <cstdlib>
#include <sstream>

namespace pool {

namespace {

std::string trim(const std::string& s) {
    size_t start = 0;
    while (start < s.size() && std::isspace(static_cast<unsigned char>(s[start]))) {
        ++start;
    }
    size_t end = s.size();
    while (end > start && std::isspace(static_cast<unsigned char>(s[end - 1]))) {
        --end;
    }
    return s.substr(start, end - start);
}

bool parse_u64(const std::string& val, uint64_t& out) {
    if (val.empty()) return false;
    char* end_ptr = nullptr;
    unsigned long long parsed = std::strtoull(val.c_str(), &end_ptr, 0);
    if (end_ptr == val.c_str() || *end_ptr != '\0') return false;
    out = static_cast<uint64_t>(parsed);
    return true;
}

bool parse_f32(const std::string& val, float& out) {
    if (val.empty()) return false;
    char* end_ptr = nullptr;
    float parsed = std::strtof(val.c_str(), &end_ptr);
    if (end_ptr == val.c_str() || *end_ptr != '\0') return false;
    out = parsed;
    return true;
}

} // namespace

std::vector<std::string> BuildOffsetConfig::missing_required_fields() const {
    std::vector<std::string> missing;
    if (!ball_manager_ptr) missing.emplace_back("ball_manager_ptr");
    if (!ball_array_offset) missing.emplace_back("ball_array_offset");
    if (!ball_count_offset) missing.emplace_back("ball_count_offset");
    if (!ball_stride) missing.emplace_back("ball_stride");
    if (!ball_pos_x) missing.emplace_back("ball_pos_x");
    if (!ball_pos_y) missing.emplace_back("ball_pos_y");
    if (!ball_radius) missing.emplace_back("ball_radius");
    if (!ball_active) missing.emplace_back("ball_active");
    if (!cue_manager_ptr) missing.emplace_back("cue_manager_ptr");

    const bool has_angle = cue_angle_offset.has_value();
    const bool has_dir_vec = cue_dir_x_offset.has_value() && cue_dir_y_offset.has_value();
    if (!has_angle && !has_dir_vec) {
        missing.emplace_back("cue_angle_offset (or cue_dir_x_offset + cue_dir_y_offset)");
    }

    if (!cue_power_offset) missing.emplace_back("cue_power_offset");
    if (!table_bounds_offset) missing.emplace_back("table_bounds_offset");
    return missing;
}

bool BuildOffsetConfig::is_ready_for_memory_read() const {
    return missing_required_fields().empty();
}

bool parse_offset_config(const std::string& text, BuildOffsetConfig& out_config, std::string& out_error) {
    BuildOffsetConfig cfg = out_config;
    std::istringstream stream(text);
    std::string line;
    int line_num = 0;

    while (std::getline(stream, line)) {
        ++line_num;
        const size_t hash_pos = line.find('#');
        if (hash_pos != std::string::npos) {
            line = line.substr(0, hash_pos);
        }
        line = trim(line);
        if (line.empty()) continue;

        const size_t eq_pos = line.find('=');
        if (eq_pos == std::string::npos) {
            out_error = "Line " + std::to_string(line_num) + ": missing '='";
            return false;
        }

        const std::string key = trim(line.substr(0, eq_pos));
        const std::string val = trim(line.substr(eq_pos + 1));

        if (key == "target_package") {
            cfg.target_package = val;
        } else if (key == "target_module") {
            cfg.target_module = val;
        } else if (key == "build_version") {
            cfg.build_version = val;
        } else if (key == "offset_kind") {
            if (val == "RVA") cfg.offset_kind = OffsetKind::RVA;
            else if (val == "RuntimeVA") cfg.offset_kind = OffsetKind::RuntimeVA;
            else {
                out_error = "Line " + std::to_string(line_num) + ": invalid offset_kind";
                return false;
            }
        } else {
            auto set_u64 = [&](std::optional<uint64_t>& target) -> bool {
                if (val == "UNSET" || val == "unset") {
                    target = std::nullopt;
                    return true;
                }
                uint64_t parsed = 0;
                if (!parse_u64(val, parsed)) {
                    out_error = "Line " + std::to_string(line_num) + ": invalid uint64 for " + key;
                    return false;
                }
                target = parsed;
                return true;
            };

            auto set_f32 = [&](std::optional<float>& target) -> bool {
                if (val == "UNSET" || val == "unset") {
                    target = std::nullopt;
                    return true;
                }
                float parsed = 0.0f;
                if (!parse_f32(val, parsed)) {
                    out_error = "Line " + std::to_string(line_num) + ": invalid float for " + key;
                    return false;
                }
                target = parsed;
                return true;
            };

            if (key == "expected_module_size") { if (!set_u64(cfg.expected_module_size)) return false; }
            else if (key == "ball_manager_ptr") { if (!set_u64(cfg.ball_manager_ptr)) return false; }
            else if (key == "ball_array_offset") { if (!set_u64(cfg.ball_array_offset)) return false; }
            else if (key == "ball_count_offset") { if (!set_u64(cfg.ball_count_offset)) return false; }
            else if (key == "ball_stride") { if (!set_u64(cfg.ball_stride)) return false; }
            else if (key == "ball_pos_x") { if (!set_u64(cfg.ball_pos_x)) return false; }
            else if (key == "ball_pos_y") { if (!set_u64(cfg.ball_pos_y)) return false; }
            else if (key == "ball_radius") { if (!set_u64(cfg.ball_radius)) return false; }
            else if (key == "ball_active") { if (!set_u64(cfg.ball_active)) return false; }
            else if (key == "ball_id") { if (!set_u64(cfg.ball_id)) return false; }
            else if (key == "cue_manager_ptr") { if (!set_u64(cfg.cue_manager_ptr)) return false; }
            else if (key == "cue_angle_offset") { if (!set_u64(cfg.cue_angle_offset)) return false; }
            else if (key == "cue_dir_x_offset") { if (!set_u64(cfg.cue_dir_x_offset)) return false; }
            else if (key == "cue_dir_y_offset") { if (!set_u64(cfg.cue_dir_y_offset)) return false; }
            else if (key == "cue_power_offset") { if (!set_u64(cfg.cue_power_offset)) return false; }
            else if (key == "cue_spin_x_offset") { if (!set_u64(cfg.cue_spin_x_offset)) return false; }
            else if (key == "cue_spin_y_offset") { if (!set_u64(cfg.cue_spin_y_offset)) return false; }
            else if (key == "table_bounds_offset") { if (!set_u64(cfg.table_bounds_offset)) return false; }
            else if (key == "pockets_offset") { if (!set_u64(cfg.pockets_offset)) return false; }
            else if (key == "pocket_stride") { if (!set_u64(cfg.pocket_stride)) return false; }
            else if (key == "pocket_pos_x") { if (!set_u64(cfg.pocket_pos_x)) return false; }
            else if (key == "pocket_pos_y") { if (!set_u64(cfg.pocket_pos_y)) return false; }
            else if (key == "pocket_radius") { if (!set_u64(cfg.pocket_radius)) return false; }
            else if (key == "match_manager_ptr") { if (!set_u64(cfg.match_manager_ptr)) return false; }
            else if (key == "is_aiming_offset") { if (!set_u64(cfg.is_aiming_offset)) return false; }
            else if (key == "player_group_offset") { if (!set_u64(cfg.player_group_offset)) return false; }
            else if (key == "max_shot_speed") { if (!set_f32(cfg.max_shot_speed)) return false; }
            else if (key == "power_exponent") { if (!set_f32(cfg.power_exponent)) return false; }
            else if (key == "table_deceleration") { if (!set_f32(cfg.table_deceleration)) return false; }
            else if (key == "wall_restitution") { if (!set_f32(cfg.wall_restitution)) return false; }
            else if (key == "ball_restitution") { if (!set_f32(cfg.ball_restitution)) return false; }
            else if (key == "spin_follow_factor") { if (!set_f32(cfg.spin_follow_factor)) return false; }
            else if (key == "spin_side_wall_factor") { if (!set_f32(cfg.spin_side_wall_factor)) return false; }
            else {
                out_error = "Line " + std::to_string(line_num) + ": unknown key '" + key + "'";
                return false;
            }
        }
    }

    out_config = cfg;
    return true;
}

} // namespace pool
