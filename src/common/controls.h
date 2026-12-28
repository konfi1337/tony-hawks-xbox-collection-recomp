#pragma once
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <string>

// The player's control profile: which physical control drives each game action, on a
// gamepad, on a keyboard and mouse, and where the touch controls sit and how big they
// are. One profile is the port's single source for all three (native/input.cpp reads
// the mappings, native/touch.cpp reads the layout, the panel's Controls page edits
// them). It persists as one string in the settings file (game_info.cpp's load/save
// hooks) - and that string IS the share code: a player copies it out of the panel and
// another player loads it to run the exact same setup.
namespace controls {

// the game actions, in Pad order: 0..7 are Pad::buttons bits, 8..15 are Pad::analog
// slots, 16..23 are the keyboard's stick and camera directions (a pad's sticks need
// no mapping)
enum Action : int {
    kDUp = 0, kDDown, kDLeft, kDRight, kStart, kBack, kL3, kR3,
    kA, kB, kX, kY, kBlack, kWhite, kLT, kRT,
    kStickLeft, kStickRight, kStickUp, kStickDown,
    kCamLeft, kCamRight, kCamUp, kCamDown,
    kActionCount
};

// a gamepad source: an SDL_GamepadButton value, or one of these for the triggers
inline constexpr int kPadNone = -1, kPadTrigL = 90, kPadTrigR = 91;
// a keyboard source: an SDL_Scancode value; a mouse source: an SDL_BUTTON_* value
inline constexpr int kKeyNone = -1, kMouseNone = -1;

// one touch control's place: centre as fractions of the screen, size as a scale on
// its usual radius, opacity as a fraction (each control has its own, set in the
// layout editor). Index 0 is the stick's home; 1..15 are the drawn
// controls in native/touch.cpp's LayoutNow order (D-pad, face diamond, shoulders,
// Back/Start, Vert).
struct Spot {
    float x = 0, y = 0, s = 1;
    float o = 1;
    bool operator==(const Spot&) const = default;
};

inline constexpr int kVertSpot = 15;
inline constexpr Spot kDefaultVertSpot{0.87f, 0.30f};

inline constexpr int kMinButtonSize = 60;
inline constexpr int kMaxButtonSize = 160;
inline constexpr int kDefaultButtonSize = 100;

enum class LauncherPreset : int { Automatic, Screen, Gamepad };
inline std::atomic<LauncherPreset> launcher_preset{LauncherPreset::Automatic};
inline std::atomic<bool> gamepad_connected{false};
inline std::atomic<bool> menu_requested{false};

inline void SetLauncherPreset(int value) {
    launcher_preset = value >= 0 && value <= int(LauncherPreset::Gamepad)
        ? static_cast<LauncherPreset>(value) : LauncherPreset::Automatic;
}

inline bool ShowScreenButtons() {
    const auto mode = launcher_preset.load();
    return mode == LauncherPreset::Screen || (mode == LauncherPreset::Automatic && !gamepad_connected.load());
}

enum class TouchTheme : uint8_t { Classic, Minimal, Thug2, Xbox, PlayStation, HighContrast, DeckStickers, Handheld };
inline constexpr TouchTheme kTouchThemes[] = {
    TouchTheme::Classic, TouchTheme::Minimal, TouchTheme::Thug2, TouchTheme::Xbox,
    TouchTheme::PlayStation, TouchTheme::HighContrast, TouchTheme::DeckStickers, TouchTheme::Handheld,
};

struct Profile {
    int8_t pad[kActionCount] = {};    // per action, a gamepad source (kPadNone off)
    int16_t key[kActionCount] = {};   // per action, a scancode (kKeyNone off)
    int8_t mouse[16] = {};            // per pad action (0..15), a mouse button
    Spot spot[kVertSpot + 1] = {};
    TouchTheme touch_theme = TouchTheme::Classic;
    uint8_t opacity = 100;  // percent, shared by all touch controls
    uint8_t button_size = kDefaultButtonSize;  // percent, shared by the buttons only
    // the feel settings ride in the code too, so a shared code is the whole setup;
    // at runtime they live in game::Options and are synced at load and save
    uint16_t pad_sens = 100, touch_cam_sens = 100;
    bool dynamic_stick = true, invert_stick_y = false, invert_camera_x = false, invert_camera_y = false;
    bool show_vert = true;
};

// the defaults are exactly the port's original fixed behaviour
inline Profile DefaultProfile() {
    Profile p;
    // gamepad: D-pad, Start, Back, stick clicks; face buttons south/east/west/north,
    // black on the right shoulder, white on the left, the triggers on their axes
    const int8_t pad[kActionCount] = {11, 12, 13, 14, 6, 4, 7, 8, 0, 1, 2, 3, 10, 9,
                                      kPadTrigL, kPadTrigR, -1, -1, -1, -1, -1, -1, -1, -1};
    std::memcpy(p.pad, pad, sizeof(pad));
    // keyboard: arrows, Enter, Backspace; Space F R T E Q, Shift and Ctrl the
    // triggers; WASD skate; the camera is the mouse's alone, so the camera
    // directions stay unbound (section 121) (SDL scancodes)
    const int16_t key[kActionCount] = {82, 81, 80, 79, 40, 42, -1, -1, 44, 9, 21, 23, 8, 20,
                                       225, 224, 4, 7, 26, 22, -1, -1, -1, -1};
    std::memcpy(p.key, key, sizeof(key));
    for (int8_t& m : p.mouse) m = kMouseNone;
    p.mouse[kA] = 1;  // the left mouse button ollies
    p.mouse[kB] = 3;  // the right one grinds
    // touch layout: the spots LayoutNow always drew (fractions of the screen)
    const Spot spots[] = {
        {0.155f, 0.70f, 1},   // the stick's home
        {0.115f, 0.237f, 1},  // D-pad up
        {0.115f, 0.433f, 1},  // D-pad down
        {0.071f, 0.335f, 1},  // D-pad left
        {0.159f, 0.335f, 1},  // D-pad right
        {0.885f, 0.712f, 1},  // A
        {0.935f, 0.60f, 1},   // B
        {0.835f, 0.60f, 1},   // X
        {0.885f, 0.488f, 1},  // Y
        {0.335f, 0.085f, 1},  // LT
        {0.445f, 0.085f, 1},  // White
        {0.555f, 0.085f, 1},  // Black
        {0.665f, 0.085f, 1},  // RT
        {0.445f, 0.90f, 1},   // Back
        {0.555f, 0.90f, 1},   // Start
        kDefaultVertSpot,
    };
    static_assert(sizeof(spots) == sizeof(p.spot));
    std::memcpy(p.spot, spots, sizeof(spots));
    return p;
}

inline Profile& Prof() {
    static Profile p = DefaultProfile();
    return p;
}

// the panel's binding capture and the touch layout editor (runtime only)
inline int& CaptureAction() { static int a = -1; return a; }  // an Action, or -1
inline int& CaptureKind() { static int k = 0; return k; }     // 0 gamepad, 1 keyboard/mouse
inline bool& LayoutEdit() { static bool e = false; return e; }

// ---- the share code: a small binary blob, base64'd, with a checksum byte ----

namespace detail {
inline void Put16(std::string& b, uint16_t v) {
    b += char(v & 0xFF);
    b += char((v >> 8) & 0xFF);
}
inline uint16_t Get16(const std::string& b, size_t& i) {
    uint16_t v = uint8_t(b[i]) | (uint16_t(uint8_t(b[i + 1])) << 8);
    i += 2;
    return v;
}
inline const char* kB64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
inline std::string B64Encode(const std::string& in) {
    std::string out;
    for (size_t i = 0; i < in.size(); i += 3) {
        uint32_t v = uint32_t(uint8_t(in[i])) << 16;
        int n = 1;
        if (i + 1 < in.size()) { v |= uint32_t(uint8_t(in[i + 1])) << 8; n = 2; }
        if (i + 2 < in.size()) { v |= uint8_t(in[i + 2]); n = 3; }
        out += kB64[(v >> 18) & 63];
        out += kB64[(v >> 12) & 63];
        out += n > 1 ? kB64[(v >> 6) & 63] : '=';
        out += n > 2 ? kB64[v & 63] : '=';
    }
    return out;
}
inline bool B64Decode(const std::string& in, std::string& out) {
    static int8_t table[256];
    static bool built = [] {
        std::memset(table, -1, sizeof(table));
        for (int i = 0; i < 64; i++) table[uint8_t(kB64[i])] = int8_t(i);
        return true;
    }();
    (void)built;
    uint32_t v = 0;
    int bits = 0;
    for (char c : in) {
        if (c == '=') break;
        int8_t d = table[uint8_t(c)];
        if (d < 0) return false;
        v = (v << 6) | uint32_t(d);
        bits += 6;
        if (bits >= 8) {
            bits -= 8;
            out += char((v >> bits) & 0xFF);
        }
    }
    return true;
}
}  // namespace detail

inline std::string ToCode(const Profile& p) {
    std::string b;
    b += "THPC";
    const int button_size = std::clamp<int>(p.button_size, kMinButtonSize, kMaxButtonSize);
    const bool custom_button_size = button_size != kDefaultButtonSize;
    const int opacity = std::clamp<int>(p.opacity, 10, 100);
    const bool custom_opacity = opacity != 100;
    const bool custom_theme = p.touch_theme > TouchTheme::Classic && p.touch_theme <= kTouchThemes[std::size(kTouchThemes) - 1];
    const Spot& vert = p.spot[kVertSpot];
    const bool custom_vert = !p.show_vert || vert != kDefaultVertSpot;
    const int version = custom_vert ? 6 : custom_theme ? 5 : custom_opacity ? 4 : custom_button_size ? 3 : 2;
    b += char(version);
    for (int i = 0; i < kActionCount; i++) b += char(p.pad[i]);
    for (int i = 0; i < kActionCount; i++) detail::Put16(b, uint16_t(p.key[i]));
    for (int i = 0; i < 16; i++) b += char(p.mouse[i]);
    auto put_spot = [&](const Spot& s) {
        detail::Put16(b, uint16_t(s.x * 1000.0f + 0.5f));
        detail::Put16(b, uint16_t(s.y * 1000.0f + 0.5f));
        detail::Put16(b, uint16_t(s.s * 100.0f + 0.5f));
    };
    for (int i = 0; i < kVertSpot; ++i) put_spot(p.spot[i]);
    detail::Put16(b, p.pad_sens);
    detail::Put16(b, p.touch_cam_sens);
    uint8_t flags = (p.dynamic_stick ? 1 : 0) | (p.invert_stick_y ? 2 : 0) | (p.invert_camera_x ? 4 : 0) |
                    (p.invert_camera_y ? 8 : 0);
    b += char(flags);
    auto put_opacity = [&](const Spot& s) {
        b += char(uint8_t(std::clamp(int(s.o * 100.0f + 0.5f), 10, 100)));
    };
    for (int i = 0; i < kVertSpot; ++i) put_opacity(p.spot[i]);
    if (version >= 3) b += char(button_size);
    if (version >= 4) b += char(opacity);
    if (version >= 5) b += char(p.touch_theme);
    if (version >= 6) {
        put_spot(vert);
        put_opacity(vert);
        b += char(p.show_vert);
    }
    uint8_t sum = 0x5A;
    for (char c : b) sum = uint8_t(sum * 31 + uint8_t(c));
    b += char(sum);
    return "THPS4-" + detail::B64Encode(b);
}

// false: not a code of ours, or a damaged one - the profile is left untouched
inline bool FromCode(const std::string& code, Profile& p) {
    std::string s = code;
    // tolerate pasted whitespace and a missing prefix
    std::string clean;
    for (char c : s)
        if (c != ' ' && c != '\n' && c != '\r' && c != '\t') clean += c;
    if (clean.rfind("THPS4-", 0) == 0) clean = clean.substr(6);
    std::string b;
    if (!detail::B64Decode(clean, b)) return false;
    constexpr size_t kBaseSize = 5 + 24 + 48 + 16 + 90 + 5 + 1;
    if (b.size() < kBaseSize || b.compare(0, 4, "THPC") != 0) return false;
    const uint8_t version = uint8_t(b[4]);
    // v2 adds individual opacity, v3 button size, v4 global opacity, v5 theme, v6 the Vert button.
    if (version < 1 || version > 6) return false;
    const size_t extra = version == 6 ? 26 : version >= 2 ? 15 + (version - 2) : 0;
    if (b.size() != kBaseSize + extra) return false;
    uint8_t sum = 0x5A;
    for (size_t i = 0; i + 1 < b.size(); i++) sum = uint8_t(sum * 31 + uint8_t(b[i]));
    if (sum != uint8_t(b.back())) return false;
    Profile t = DefaultProfile();
    size_t i = 5;
    for (int a = 0; a < kActionCount; a++) {
        int8_t v = int8_t(b[i++]);
        if (v != kPadNone && !(0 <= v && v <= 21) && v != kPadTrigL && v != kPadTrigR) return false;
        t.pad[a] = v;
    }
    for (int a = 0; a < kActionCount; a++) {
        int16_t v = int16_t(detail::Get16(b, i));
        if (v != kKeyNone && !(0 <= v && v < 512)) return false;
        t.key[a] = v;
    }
    for (int a = 0; a < 16; a++) {
        int8_t v = int8_t(b[i++]);
        if (v != kMouseNone && !(1 <= v && v <= 5)) return false;
        t.mouse[a] = v;
    }
    auto read_spot = [&](Spot& sp) {
        uint16_t x = detail::Get16(b, i), y = detail::Get16(b, i), sc = detail::Get16(b, i);
        if (x > 1000 || y > 1000 || sc < 40 || sc > 250) return false;
        sp = {x / 1000.0f, y / 1000.0f, sc / 100.0f};
        return true;
    };
    for (int n = 0; n < kVertSpot; ++n)
        if (!read_spot(t.spot[n])) return false;
    t.pad_sens = detail::Get16(b, i);
    t.touch_cam_sens = detail::Get16(b, i);
    if (t.pad_sens < 25 || t.pad_sens > 300 || t.touch_cam_sens < 25 || t.touch_cam_sens > 300) return false;
    uint8_t flags = uint8_t(b[i++]);
    t.dynamic_stick = flags & 1;
    t.invert_stick_y = flags & 2;
    t.invert_camera_x = flags & 4;
    t.invert_camera_y = flags & 8;
    auto read_opacity = [&](Spot& sp) {
        uint8_t o = uint8_t(b[i++]);
        if (o < 10 || o > 100) return false;
        sp.o = o / 100.0f;
        return true;
    };
    if (version >= 2)
        for (int n = 0; n < kVertSpot; ++n)
            if (!read_opacity(t.spot[n])) return false;
    if (version >= 3) {
        const uint8_t size = uint8_t(b[i++]);
        if (size < kMinButtonSize || size > kMaxButtonSize) return false;
        t.button_size = size;
    }
    if (version >= 4) {
        const uint8_t opacity = uint8_t(b[i++]);
        if (opacity < 10 || opacity > 100) return false;
        t.opacity = opacity;
    }
    if (version >= 5) {
        const uint8_t theme = uint8_t(b[i++]);
        if (theme >= std::size(kTouchThemes)) return false;
        t.touch_theme = TouchTheme(theme);
    }
    if (version >= 6) {
        Spot& vert = t.spot[kVertSpot];
        if (!read_spot(vert) || !read_opacity(vert)) return false;
        const uint8_t visible = uint8_t(b[i++]);
        if (visible > 1) return false;
        t.show_vert = visible != 0;
    }
    p = t;
    return true;
}

}  // namespace controls
