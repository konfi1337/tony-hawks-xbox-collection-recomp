// The on-screen controls: a stick in a bounded patch of the lower left (where a left thumb
// lives, like other mobile games) whose base lands where the thumb lands (or stays fixed
// at its home - the panel's Controls section chooses), a D-pad above it,
// the Xbox face diamond on the right (in its colours), the shoulders and triggers along the
// top, and Start and Back at the bottom centre. There is no right stick: a drag on the right
// of the screen steers the camera, as in the other recomp ports. The controls are drawn as
// skateboard wheels - dark grip-tape discs with hazard-yellow rims, the game's own colours -
// and the launcher chooses whether to show them. Finger events arrive on the
// main thread (touch::OnEvent), the state is merged into port 0's
// pad on the game thread (touch::Apply), and the controls are drawn with ImGui's foreground
// draw list inside the renderer's UI pass (touch::Draw). While a game menu is up, only the
// controls a menu needs are shown and live - the D-pad, A, B, Start and Back (section 148);
// the signal is the menu-touch registry, which knows a menu by its tappable items. Where each control sits and how
// big it is comes from the player's control profile (common/controls.h): the panel's
// layout editor (below) drags them around and pinches them to size, and the profile's
// share code carries the layout to other players.
#include <SDL3/SDL.h>
#include <imgui.h>
#include <jni.h>

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <limits>
#include <mutex>

#include "app/app.h"
#include "common/controls.h"
#ifdef MULTIGAME_THPS4
#include "common/menutouch.h"
#endif
#include "common/options.h"
#include "core/input.h"
#include "core/log.h"
#include "host.h"
#include "kernel/kernel.h"
#include "netplay.h"

extern "C" JNIEXPORT void JNICALL
Java_com_thxc_recomp_PadMenu_requestMenu(JNIEnv*, jclass) {
    controls::menu_requested = true;
}

namespace touch {
#ifndef MULTIGAME_THPS3
void ExitToLauncher() {
    auto* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
    auto activity = env ? static_cast<jobject>(SDL_GetAndroidActivity()) : nullptr;
    if (!activity) return;
    jclass cls = env->GetObjectClass(activity);
    if (jmethodID exit = env->GetMethodID(cls, "exitToLauncher", "()V"))
        env->CallVoidMethod(activity, exit);
    env->DeleteLocalRef(cls);
    env->DeleteLocalRef(activity);
}
#endif


// Keep the menu font first. Bake just the button alphabet once per UI
// context so changing the layout scale never rebuilds the GPU atlas.
static ImFont* label_font = nullptr;
void InitLabelFont() {
#ifndef MULTIGAME_THPS3
    controls::gamepad_connected = SDL_HasGamepad();
#endif
    auto* atlas = ImGui::GetIO().Fonts;
    if (atlas->Fonts.empty()) atlas->AddFontDefault();
    label_font = nullptr;
    static const ImWchar ranges[] = {'1', '2', 'A', 'Z', 0};
    ImFontConfig cfg;
    cfg.OversampleH = cfg.OversampleV = 1;
    cfg.RasterizerMultiply = 1.25f;
    for (auto path : {"/system/fonts/Roboto-Bold.ttf", "/system/fonts/RobotoStatic-Regular.ttf",
                      "/system/fonts/Roboto-Regular.ttf", "/system/fonts/NotoSans-Regular.ttf"}) {
        auto* file = std::fopen(path, "rb");
        if (!file) continue;
        std::fclose(file);
        label_font = atlas->AddFontFromFileTTF(path, 192.f, &cfg, ranges);
        if (label_font) break;
    }
}


// Handheld LCD. Each row is a five-bit mask, most significant pixel first.
// Draw solid runs so the GPU never interpolates between neighbouring cells.
static void DrawLcdLabel(ImDrawList* dl, const char* text, ImVec2 center, float radius, ImU32 ink) {
    static constexpr char alphabet[] = "ABCEHIKLRSTVWXY";
    static constexpr uint8_t rows[][7] = {
        {14,17,17,31,17,17,17}, // A
        {30,17,17,30,17,17,30}, // B
        {14,17,16,16,16,17,14}, // C
        {31,16,16,30,16,16,31}, // E
        {17,17,17,31,17,17,17}, // H
        {14,4,4,4,4,4,14},      // I
        {17,18,20,24,20,18,17}, // K
        {16,16,16,16,16,16,31}, // L
        {30,17,17,30,20,18,17}, // R
        {15,16,16,14,1,1,30},   // S
        {31,4,4,4,4,4,4},       // T
        {17,17,17,17,17,10,4},  // V
        {17,17,17,21,21,21,10}, // W
        {17,17,10,4,10,17,17},  // X
        {17,17,10,4,4,4,4},     // Y
    };
    static_assert(sizeof(alphabet) - 1 == std::size(rows));
    if (!*text) return;
    const int width = int(std::strlen(text)) * 6 - 1;
    const float cell = std::min(radius * .12f, radius * 1.24f / width);
    auto point = [&](int x, int y) {
        return ImVec2(std::round(center.x + (x - width * .5f) * cell),
                      std::round(center.y + (y - 3.5f) * cell));
    };
    for (int offset = 0; *text; ++text, offset += 6) {
        const char* glyph = std::strchr(alphabet, *text);
        if (!glyph) continue;
        for (int y = 0; y < 7; ++y) {
            const int bits = rows[glyph - alphabet][y];
            for (int x = 0; x < 5;) {
                if (!(bits & (16 >> x))) { ++x; continue; }
                const int start = x;
                while (x < 5 && (bits & (16 >> x))) ++x;
                dl->AddRectFilled(point(offset + start, y), point(offset + x, y + 1), ink);
            }
        }
    }
}

// a summary string in the player's language (0 EN, 1 ID, 2 ES, 3 PT-BR)
static const char* Lang4(const char* en, const char* id, const char* es, const char* pt) {
    switch (game::Opt().language) {
        case 1: return id;
        case 2: return es;
        case 3: return pt;
        default: return en;
    }
}

const char* ThemeLabel(controls::TouchTheme theme) {
    using controls::TouchTheme;
    switch (theme) {
        case TouchTheme::Minimal: return Lang4("Minimal", "Minimal", "Minimal", "Minimal");
        case TouchTheme::Thug2: return "THUG2";
        case TouchTheme::Xbox: return "Xbox";
        case TouchTheme::PlayStation: return "PlayStation";
        case TouchTheme::HighContrast: return Lang4("High Contrast", "Kontras Tinggi", "Alto contraste", "Alto contraste");
        case TouchTheme::DeckStickers: return Lang4("Deck Stickers", "Stiker Papan", "Pegatinas de skate", "Adesivos de skate");
        case TouchTheme::Handheld: return Lang4("Handheld", "Konsol Saku", "Consola portátil", "Portátil");
        default: return Lang4("Classic", "Klasik", "Clásico", "Clássico");
    }
}

namespace {

constexpr int kVertControl = 2;
constexpr int kLeftTrigger = 6, kRightTrigger = 7;  // Xbox Pad::analog slots

// Kind 0 presses a digital button, kind 1 presses an analog button, and Vert presses both triggers.
struct Control {
    float x, y, r;  // centre and radius in pixels, from LayoutNow()
    int kind, index;
    const char* label;
    ImU32 tint;     // the face buttons keep their Xbox colours; 0 is plain glass
    float alpha = 1;  // the control's own opacity, from its spot (section 120)
};

struct Layout {
    float w = 0, h = 0, u = 0;  // the screen, and its short side: every size keys off it
    float stick_x = 0, stick_y = 0, stick_r = 0;  // the stick's home and its travel
    float stick_alpha = 1;                        // the stick's own opacity (section 120)
    std::array<Control, controls::kVertSpot> controls{};
    int count = 0;
};

Layout LayoutNow(float w, float h) {
    Layout l;
    l.w = w;
    l.h = h;
    l.u = std::min(w, h);
    const controls::Profile& prof = controls::Prof();
    l.stick_x = prof.spot[0].x * w;
    l.stick_y = prof.spot[0].y * h;
    l.stick_r = 0.105f * l.u * prof.spot[0].s;
    const float opacity = prof.opacity / 100.0f;
    l.stick_alpha = opacity * std::clamp(prof.spot[0].o, 0.1f, 1.0f);
    // what each control is, in the profile's order; where it sits and how big it is
    // is the player's (the spots in common/controls.h, edited by the layout editor)
    struct Desc {
        int kind, index;
        const char* label;
        ImU32 tint;
        float r;  // the usual radius, a fraction of the screen's short side
    };
    static const Desc kDesc[] = {
        {0, 0, "", 0, 0.042f},  // the D-pad (Pad::buttons bits 0..3)
        {0, 1, "", 0, 0.042f},
        {0, 2, "", 0, 0.042f},
        {0, 3, "", 0, 0.042f},
        {1, 0, "A", IM_COL32(80, 200, 120, 255), 0.050f},  // the face diamond (Pad::analog 0..3)
        {1, 1, "B", IM_COL32(230, 90, 80, 255), 0.050f},
        {1, 2, "X", IM_COL32(90, 140, 240, 255), 0.050f},
        {1, 3, "Y", IM_COL32(240, 200, 70, 255), 0.050f},
        {1, kLeftTrigger, "LT", 0, 0.036f},  // the shoulders along the top (analog 6/7 the
        {1, 5, "WHITE", 0, 0.036f},  // triggers, 5 white, 4 black)
        {1, 4, "BLACK", 0, 0.036f},
        {1, kRightTrigger, "RT", 0, 0.036f},
        {0, 5, "BACK", 0, 0.034f},  // bottom centre (buttons bits 5 and 4)
        {0, 4, "START", 0, 0.034f},
        {kVertControl, 0, "VERT", IM_COL32(255, 200, 80, 255), 0.057f},
    };
    static_assert(std::size(kDesc) == controls::kVertSpot);
    const float button_scale = prof.button_size / 100.0f;
    const int count = prof.show_vert ? controls::kVertSpot : controls::kVertSpot - 1;
    for (int i = 0; i < count; i++) {
        const controls::Spot& s = prof.spot[i + 1];
        const Desc& d = kDesc[i];
        l.controls[l.count++] = {s.x * w, s.y * h, d.r * l.u * s.s * button_scale, d.kind, d.index, d.label, d.tint,
                                 opacity * std::clamp(s.o, 0.1f, 1.0f)};
    }
    return l;
}

// the merged state the game thread reads
std::mutex g_lock;
uint16_t g_buttons = 0;
uint8_t g_analog[8] = {};
bool g_vert = false;
float g_stick_x = 0, g_stick_y = 0;  // -1..1, y up



// the camera drag: a finger moving on the right of the screen, and the travel the game has
// not read yet
bool g_cam_down = false;
SDL_FingerID g_cam_finger = 0;
float g_cam_x = 0, g_cam_y = 0;
float g_cam_dx = 0, g_cam_dy = 0;  // under g_lock

int HitControl(const Layout& l, float x, float y);  // defined below

// Section 148's context-aware set (only the controls a menu needs
// while a menu is up) is gone again (section 154, Connor's call on
// beta-1.20): the full touch set stays on at all times, in menus and
// in the game alike, like it was before. The menutouch registry and
// tap-to-choose are untouched by this - they never depended on the
// overlay's set.

// the layout editor's state (main thread): the element being dragged (0 the stick,
// 1..15 the controls), the fingers on it, and the pinch's starting distance and size
int g_edit_elem = -1;
int g_edit_sel = -1;
SDL_FingerID g_edit_f1 = 0, g_edit_f2 = 0;
float g_edit_ox = 0, g_edit_oy = 0;
float g_edit_x1 = 0, g_edit_y1 = 0, g_edit_x2 = 0, g_edit_y2 = 0;
float g_edit_dist = 0, g_edit_size = 1;

float g_pill_x = 0.25f, g_pill_y = 0.12f;
constexpr float kPillW = 0.50f, kPillH = 0.39f;
constexpr float kHeader = 0.21f, kDone = 0.77f;
constexpr float kThemeRow = 0.59f, kThemeInset = 0.035f;
constexpr int kThemeColumns = 4;
constexpr int kThemeRows = (int(std::size(controls::kTouchThemes)) + kThemeColumns - 1) / kThemeColumns;
constexpr float kTrackStart = 0.39f, kTrackEnd = 0.94f;
SDL_FingerID g_pill_finger = 0;
float g_pill_ox = 0, g_pill_oy = 0;
enum class EditorSlider { None, Size, Opacity };
EditorSlider g_slider = EditorSlider::None;
SDL_FingerID g_slider_finger = 0;

struct SliderRange {
    int min, max, value;
};

SliderRange EditorValue(const controls::Profile& profile, EditorSlider slider) {
    if (g_edit_sel >= 0) {
        const controls::Spot& spot = profile.spot[g_edit_sel];
        if (slider == EditorSlider::Size) return {40, 250, int(std::lround(spot.s * 100))};
        return {10, 100, int(std::lround(spot.o * 100))};
    }
    if (slider == EditorSlider::Size)
        return {controls::kMinButtonSize, controls::kMaxButtonSize, profile.button_size};
    return {10, 100, profile.opacity};
}

void SetSlider(controls::Profile& profile, float normalized_x) {
    const float x = (normalized_x - g_pill_x) / kPillW;
    const float t = std::clamp((x - kTrackStart) / (kTrackEnd - kTrackStart), 0.0f, 1.0f);
    const auto range = EditorValue(profile, g_slider);
    const int value = range.min + int(std::lround(t * (range.max - range.min)));
    if (g_edit_sel >= 0) {
        auto& spot = profile.spot[g_edit_sel];
        if (g_slider == EditorSlider::Size) spot.s = value / 100.0f;
        else spot.o = value / 100.0f;
    } else if (g_slider == EditorSlider::Size) {
        profile.button_size = uint8_t(value);
    } else {
        profile.opacity = uint8_t(value);
    }
}

// leaving the editor, whichever way out was taken: keep the layout
void CloseEditor(const char* how) {
    controls::LayoutEdit() = false;
    g_edit_elem = -1;
    g_edit_sel = -1;
    g_pill_finger = 0;
    g_slider = EditorSlider::None;
    touch::ResetTouchState();
    app::Save();  // the layout persists with the rest of the settings
    LOGI("touch: layout editor closed (%s)", how);
}

// one editor touch: drag an element to move it, pinch it with two fingers to size it,
// tap Done to keep the layout and go back to the game
bool EditEvent(const SDL_Event& e, float w, float h) {
    Layout l = LayoutNow(w, h);
    float x = e.tfinger.x * w, y = e.tfinger.y * h;
    SDL_FingerID id = e.tfinger.fingerID;
    controls::Profile& prof = controls::Prof();
    switch (e.type) {
        case SDL_EVENT_FINGER_DOWN: {
            if (g_slider != EditorSlider::None || g_pill_finger) return true;
            const float panel_x = (x / w - g_pill_x) / kPillW;
            const float panel_y = (y / h - g_pill_y) / kPillH;
            if (panel_x >= 0 && panel_x <= 1 && panel_y >= 0 && panel_y <= 1) {
                if (panel_y < kHeader) {
                    if (panel_x >= kDone) {
                        CloseEditor("done button");
                        return true;
                    }
                    g_pill_finger = id;
                    g_pill_ox = g_pill_x - x / w;
                    g_pill_oy = g_pill_y - y / h;
                } else if (panel_y >= kThemeRow) {
                    if (g_edit_elem < 0 && panel_x >= kThemeInset && panel_x < 1 - kThemeInset) {
                        const float x_in_grid = (panel_x - kThemeInset) / (1 - 2 * kThemeInset);
                        const float y_in_grid = (panel_y - kThemeRow) / (1 - kThemeRow);
                        const int col = std::min(int(x_in_grid * kThemeColumns), kThemeColumns - 1);
                        const int row = std::min(int(y_in_grid * kThemeRows), kThemeRows - 1);
                        const int choice = row * kThemeColumns + col;
                        if (choice < int(std::size(controls::kTouchThemes))) SetTheme(controls::kTouchThemes[choice]);
                    }
                } else if (panel_x >= kTrackStart - 0.035f && g_edit_elem < 0) {
                    g_slider = panel_y < (kThemeRow + kHeader) / 2 ? EditorSlider::Size : EditorSlider::Opacity;
                    g_slider_finger = id;
                    SetSlider(prof, x / w);
                }
                return true;
            }
            if (g_edit_elem >= 0 && id != g_edit_f1 && !g_edit_f2) {
                g_edit_f2 = id;
                g_edit_x2 = x;
                g_edit_y2 = y;
                g_edit_dist = std::sqrt((g_edit_x1 - x) * (g_edit_x1 - x) + (g_edit_y1 - y) * (g_edit_y1 - y));
                g_edit_size = prof.spot[g_edit_elem].s;
                return true;
            }
            int elem = -1;
            float ex = 0, ey = 0;
            float sdx = x - l.stick_x, sdy = y - l.stick_y;
            if (sdx * sdx + sdy * sdy <= (l.stick_r * 1.3f) * (l.stick_r * 1.3f)) {
                elem = 0;
                ex = l.stick_x;
                ey = l.stick_y;
            } else if (int c = HitControl(l, x, y); c >= 0) {
                elem = c + 1;
                ex = l.controls[c].x;
                ey = l.controls[c].y;
            }
            g_edit_sel = elem;
            if (elem >= 0) {
                g_edit_elem = elem;
                g_edit_f1 = id;
                g_edit_f2 = 0;
                g_edit_ox = ex - x;
                g_edit_oy = ey - y;
                g_edit_x1 = x;
                g_edit_y1 = y;
            }
            return true;  // the editor takes every touch while it is up
        }
        case SDL_EVENT_FINGER_MOTION: {
            if (g_slider != EditorSlider::None && id == g_slider_finger) {
                SetSlider(prof, x / w);
                return true;
            }
            if (id == g_pill_finger) {
                g_pill_x = std::clamp(x / w + g_pill_ox, 0.0f, 1.0f - kPillW);
                g_pill_y = std::clamp(y / h + g_pill_oy, 0.0f, 0.92f - kPillH);
                return true;
            }
            if (g_edit_elem < 0) return true;
            if (id == g_edit_f1) {
                g_edit_x1 = x;
                g_edit_y1 = y;
            } else if (id == g_edit_f2) {
                g_edit_x2 = x;
                g_edit_y2 = y;
            } else
                return true;
            controls::Spot& s = prof.spot[g_edit_elem];
            if (g_edit_f2) {
                float d = std::sqrt((g_edit_x1 - g_edit_x2) * (g_edit_x1 - g_edit_x2) +
                                    (g_edit_y1 - g_edit_y2) * (g_edit_y1 - g_edit_y2));
                if (g_edit_dist > 1) s.s = std::clamp(g_edit_size * d / g_edit_dist, 0.4f, 2.5f);
            } else {
                s.x = std::clamp((x + g_edit_ox) / w, 0.02f, 0.98f);
                s.y = std::clamp((y + g_edit_oy) / h, 0.02f, 0.98f);
            }
            return true;
        }
        default: {  // up or canceled
            if (id == g_slider_finger) g_slider = EditorSlider::None;
            if (id == g_pill_finger) g_pill_finger = 0;
            if (id == g_edit_f2)
                g_edit_f2 = 0;
            else if (id == g_edit_f1) {
                g_edit_elem = -1;
                g_edit_f2 = 0;
            }
            return true;
        }
    }
}

// the fingers, main thread only: the stick's, and one per control they hold
bool g_stick_down = false;
SDL_FingerID g_stick_finger = 0;
float g_origin_x = 0, g_origin_y = 0, g_knob_x = 0, g_knob_y = 0;  // pixels
struct Finger {
    bool used = false;
    SDL_FingerID id = 0;
    int control = -1;
};
std::array<Finger, 8> g_fingers{};

#ifdef MULTIGAME_THPS4
// menu-touch tap candidates (section 82): a finger that landed on no
// control may still be a tap on a menu item - quick, and barely moved.
// The stick and camera claims below are harmless for a tap (a zero-length
// drag moves nothing), so tracking runs alongside them; the verdict is
// made at finger-up and reported to menutouch::TapAt, which hit-tests it
// against the game's menu items (and is itself inert unless its option
// is on).
struct TapCand {
    bool active = false;
    SDL_FingerID id = 0;
    float x = 0, y = 0;  // where the finger landed, normalized
    float dev = 0;       // the farthest it has wandered, normalized
    uint64_t down = 0;   // SDL_GetTicks at the landing
};
std::array<TapCand, 8> g_taps{};

void TapDown(SDL_FingerID id, float nx, float ny) {
    for (TapCand& t : g_taps)
        if (!t.active) {
            t = {true, id, nx, ny, 0, SDL_GetTicks()};
            return;
        }
}

void TapMotion(SDL_FingerID id, float nx, float ny) {
    for (TapCand& t : g_taps)
        if (t.active && t.id == id) {
            t.dev = std::max(t.dev, std::max(std::abs(nx - t.x), std::abs(ny - t.y)));
            return;
        }
}

void TapUp(SDL_FingerID id, bool fire) {
    for (TapCand& t : g_taps)
        if (t.active && t.id == id) {
            if (fire && SDL_GetTicks() - t.down <= 350 && t.dev <= 0.03f)
                menutouch::TapAt(t.x, t.y);
            t.active = false;
            return;
        }
}
#endif

int HitControl(const Layout& l, float x, float y) {
    int selected = -1;
    float nearest = std::numeric_limits<float>::max();
    for (int i = 0; i < l.count; i++) {
        const Control& c = l.controls[i];
        const float dx = x - c.x, dy = y - c.y;
        const float distance = dx * dx + dy * dy;
        const float radius = std::max(c.r, 0.030f * l.u) * 1.2f;
        // A larger layout can overlap. A tap still belongs to the nearest button it hits.
        if (distance <= radius * radius && distance < nearest) {
            nearest = distance;
            selected = i;
        }
    }
    return selected;
}

// recompute the merged state from the fingers as they stand
void Rebuild(const Layout& l) {
    uint16_t buttons = 0;
    uint8_t analog[8] = {};
    bool vert = false;
    for (const Finger& f : g_fingers) {
        if (!f.used || f.control < 0 || f.control >= l.count) continue;
        const Control& c = l.controls[f.control];
        if (c.kind == kVertControl) vert = true;
        else if (c.kind == 0) buttons |= uint16_t(1 << c.index);
        else analog[c.index] = 0xFF;
    }
    float sx = 0, sy = 0;
    if (g_stick_down) {
        sx = (g_knob_x - g_origin_x) / l.stick_r;
        sy = (g_origin_y - g_knob_y) / l.stick_r;  // up is positive
        float m = std::sqrt(sx * sx + sy * sy);
        if (m > 1) {
            sx /= m;
            sy /= m;
        } else {
            sx = std::clamp(sx, -1.0f, 1.0f);
            sy = std::clamp(sy, -1.0f, 1.0f);
        }
    }
    std::lock_guard lock(g_lock);
    g_buttons = buttons;
    std::memcpy(g_analog, analog, sizeof(analog));
    g_vert = vert;
    g_stick_x = sx;
    g_stick_y = sy;
}

}  // namespace

// forget every finger the controls think is down (section 187): a
// button whose finger went down before the layout editor opened
// keeps reporting as held while the editor is up - Apply is muted
// then - and the moment the editor closes it lands as a fresh press
// on the menu underneath, which for the Touch screen's focused row
// meant the editor reopened the instant Done closed it (thps4_42
// looped ten times in two seconds). Clearing the tables on both
// transitions means a finger already on the glass has to lift and
// land again before it counts.
void ResetTouchState() {
    for (Finger& f : g_fingers) f.used = false;
#ifdef MULTIGAME_THPS4
    for (TapCand& t : g_taps) t.active = false;
#endif
    g_stick_down = false;
    g_stick_finger = 0;
    g_cam_down = false;
    g_cam_finger = 0;
    std::lock_guard lock(g_lock);
    g_buttons = 0;
    std::memset(g_analog, 0, sizeof(g_analog));
    g_vert = false;
    g_stick_x = g_stick_y = g_cam_dx = g_cam_dy = 0;
}

bool OnEvent(const SDL_Event& e) {
#ifndef MULTIGAME_THPS3
    if (e.type == SDL_EVENT_GAMEPAD_ADDED || e.type == SDL_EVENT_GAMEPAD_REMOVED) {
        controls::gamepad_connected = SDL_HasGamepad();
        ResetTouchState();
    }
#endif
    // the layout editor's second way out (section 179) is a key, and
    // keys must be checked before the finger-only gate below: the
    // gate used to swallow them first, which left the Back exit
    // dead code (section 187)
    if (e.type == SDL_EVENT_KEY_DOWN && controls::LayoutEdit() &&
        (e.key.key == SDLK_AC_BACK || e.key.key == SDLK_ESCAPE)) {
        CloseEditor("back button");
        return true;
    }
    if (e.type != SDL_EVENT_FINGER_DOWN && e.type != SDL_EVENT_FINGER_MOTION && e.type != SDL_EVENT_FINGER_UP &&
        e.type != SDL_EVENT_FINGER_CANCELED)
        return false;

    // the settings panel has the screen - but it is an ImGui window, fed by the UI's own
    // event pass, so a touch here must NOT be consumed: claiming it starved the panel
    // of every tap (the section-32 build's dead panel). The game side is already safe:
    // Apply reports nothing and Draw draws nothing while the panel is up.
    if (game::Opt().panel_open) return false;
    int w = 0, h = 0;
    host::WindowPixels(w, h);
    if (!w || !h) return false;
    // the layout editor stands in front of the game: every touch is
    // its (its Back-key exit is handled above the finger gate)
    if (controls::LayoutEdit()) {
        return EditEvent(e, float(w), float(h));
    }
    if (!controls::ShowScreenButtons()) return false;
    Layout l = LayoutNow(float(w), float(h));
    float x = e.tfinger.x * float(w), y = e.tfinger.y * float(h);
    SDL_FingerID id = e.tfinger.fingerID;
    switch (e.type) {
        case SDL_EVENT_FINGER_DOWN: {
#ifdef MULTIGAME_THPS4
            if (HitControl(l, x, y) < 0) TapDown(id, e.tfinger.x, e.tfinger.y);
#endif
            if (int c = HitControl(l, x, y); c >= 0) {
                for (Finger& f : g_fingers)
                    if (!f.used) {
                        f = {true, id, c};
                        break;
                    }
                Rebuild(l);
                return true;
            }
            // the stick takes any other touch inside its patch - a generous region
            // around its home, wherever the player has put it - and no other. Dynamic
            // (the panel's default): its base lands where the thumb lands and stays
            // there for the whole touch. Fixed: the base is pinned to its home and
            // only the knob travels. The D-pad's own ground is excluded from the
            // patch (section 159's audit): the patch reaches up toward the pad,
            // and a press that missed a D-pad circle by a few pixels used to be
            // claimed as a stick touch instead - in a menu the stick does
            // nothing, so the navigation press was simply lost.
            bool on_dpad_ground = false;
            {
                const controls::Profile& prof = controls::Prof();
                float x0 = 1e9f, y0 = 1e9f, x1 = -1e9f, y1 = -1e9f;
                for (int i = 1; i <= 4; i++) {
                    x0 = std::min(x0, prof.spot[i].x * float(w));
                    x1 = std::max(x1, prof.spot[i].x * float(w));
                    y0 = std::min(y0, prof.spot[i].y * float(h));
                    y1 = std::max(y1, prof.spot[i].y * float(h));
                }
                const float m = 0.075f * l.u;
                on_dpad_ground = x >= x0 - m && x <= x1 + m && y >= y0 - m && y <= y1 + m;
            }
            if (!on_dpad_ground && !g_stick_down && std::abs(x - l.stick_x) <= 0.20f * l.w && std::abs(y - l.stick_y) <= 0.30f * l.h) {
                g_stick_down = true;
                g_stick_finger = id;
                if (game::Opt().dynamic_stick) {
                    g_origin_x = x;
                    g_origin_y = y;
                } else {
                    g_origin_x = l.stick_x;
                    g_origin_y = l.stick_y;
                }
                g_knob_x = x;
                g_knob_y = y;
                Rebuild(l);
                return true;
            }
            // a touch on the right of the screen that hits no control drags the camera
            if (!g_cam_down && x > 0.55f * l.w && y > 0.22f * l.h) {
                g_cam_down = true;
                g_cam_finger = id;
                g_cam_x = x;
                g_cam_y = y;
                return true;
            }
            return false;
        }
        case SDL_EVENT_FINGER_MOTION: {
#ifdef MULTIGAME_THPS4
            TapMotion(id, e.tfinger.x, e.tfinger.y);
#endif
            if (g_stick_down && id == g_stick_finger) {
                g_knob_x = x;
                g_knob_y = y;
                Rebuild(l);  // the knob clamps at the rim; the base does not move
                return true;
            }
            if (g_cam_down && id == g_cam_finger) {
                std::lock_guard lock(g_lock);
                g_cam_dx += x - g_cam_x;
                g_cam_dy += y - g_cam_y;
                g_cam_x = x;
                g_cam_y = y;
                return true;
            }
            for (Finger& f : g_fingers)
                if (f.used && f.id == id) {
                    f.control = HitControl(l, x, y);  // sliding across the buttons works
                    Rebuild(l);
                    return true;
                }
            return false;
        }
        default: {  // up or canceled: the finger lets go of whatever it held
#ifdef MULTIGAME_THPS4
            TapUp(id, e.type == SDL_EVENT_FINGER_UP);
#endif
            bool took = false;
            if (g_stick_down && id == g_stick_finger) {
                g_stick_down = false;
                took = true;
            }
            if (g_cam_down && id == g_cam_finger) {
                g_cam_down = false;
                took = true;
            }
            for (Finger& f : g_fingers)
                if (f.used && f.id == id) {
                    f.used = false;
                    f.control = -1;
                    took = true;
                }
            if (took) Rebuild(l);
            return took;
        }
    }
}

void Apply(int port, input::Pad& pad) {
    // input::Poll calls this only for the touch controls' own port (the player
    // assignment in native/input.cpp); the port itself needs no check here
    (void)port;
    if (!controls::ShowScreenButtons()) return;
    float cdx, cdy;
    if (game::Opt().panel_open || controls::LayoutEdit()) {  // the panel or the layout editor is up: no game input
        std::lock_guard lock(g_lock);
        g_cam_dx = g_cam_dy = 0;
        return;
    }
    {
        std::lock_guard lock(g_lock);
        pad.connected = true;  // the touch controls are always this port's controller
        pad.buttons |= g_buttons;
        for (int i = 0; i < 8; i++) pad.analog[i] = std::max(pad.analog[i], g_analog[i]);
        if (g_vert && controls::Prof().show_vert)
            pad.analog[kLeftTrigger] = pad.analog[kRightTrigger] = 0xFF;
        // the panel's analog sensitivity scales the touch stick like the pad's sticks
        float ssens = float(game::Opt().pad_sens) / 100.0f;
        float stick_x = std::clamp(g_stick_x * ssens, -1.0f, 1.0f);
        if (std::abs(stick_x) > std::abs(pad.lx / 32767.0f)) pad.lx = int16_t(stick_x * 32767.0f);
        float stick_y = game::Opt().invert_stick_y ? -g_stick_y : g_stick_y;
        stick_y = std::clamp(stick_y * ssens, -1.0f, 1.0f);
        if (std::abs(stick_y) > std::abs(pad.ly / 32767.0f)) pad.ly = int16_t(stick_y * 32767.0f);
        cdx = g_cam_dx;
        cdy = g_cam_dy;
        g_cam_dx = g_cam_dy = 0;
    }
    // the camera drag steers the right stick. A drag is a pull on the world where a push
    // on the stick is a lean, so the travel enters negated: with the inverts off, dragging
    // feels like pushing the camera stick the same way (the section-36 build had this the
    // other way round, which played as permanently inverted). The panel's invert options
    // flip either axis from there, and its touch-view sensitivity scales the travel
    float csens = float(game::Opt().touch_cam_sens) / 100.0f;
    if (cdx != 0) {
        float drag = -cdx * csens;
        if (game::Opt().invert_camera_x) drag = -drag;
        int v = std::clamp(int(drag / 45.0f * 32767.0f), -32767, 32767);
        if (std::abs(v) > std::abs(int(pad.rx))) pad.rx = int16_t(v);
    }
    if (cdy != 0) {
        float drag = cdy * csens;
        if (game::Opt().invert_camera_y) drag = -drag;
        int v = std::clamp(int(drag / 45.0f * 32767.0f), -32767, 32767);
        if (std::abs(v) > std::abs(int(pad.ry))) pad.ry = int16_t(v);
    }
}

// scale a colour's alpha channel by a factor (each touch control's opacity)
ImU32 Fade(ImU32 c, float a) {
    const uint32_t alpha = uint32_t(float((c >> 24) & 0xFF) * a);
    return (c & 0x00FFFFFF) | (alpha << 24);
}

void Draw() {
    ImGuiIO& io = ImGui::GetIO();
    if (io.DisplaySize.x <= 0 || io.DisplaySize.y <= 0) return;
    if (game::Opt().panel_open) return;  // the settings panel has the screen
    const bool edit = controls::LayoutEdit();
    if (!edit && !controls::ShowScreenButtons()) return;
    Layout l = LayoutNow(io.DisplaySize.x, io.DisplaySize.y);
    uint16_t buttons;
    uint8_t analog[8];
    bool vert;
    float sx, sy;
    {
        std::lock_guard lock(g_lock);
        buttons = g_buttons;
        std::memcpy(analog, g_analog, sizeof(analog));
        vert = g_vert;
        sx = g_stick_x;
        sy = g_stick_y;
    }
    ImDrawList* dl = ImGui::GetForegroundDrawList();
    // the skin is artwork now (section 49): PNG sprites in the game's own
    // style - smoked discs, a pale reticle ring, hazard yellow while pressed,
    // skate icons on the face buttons - shipped in the app's assets/touch and
    // loaded by the Vulkan backend (tools/touch-assets/make_touch_assets.py).
    // The disc fills 218/256 of each sprite, so a sprite is drawn a touch
    // larger than the control it skins. Any sprite that failed to load falls
    // back to the plain disc drawn underneath it all.
    constexpr float kSpriteHalf = 256.0f / 218.0f;  // control radius -> sprite half size
    constexpr ImU32 kRing = IM_COL32(235, 238, 242, 165);
    auto themed_label = [&](const char* name, ImVec2 p, float r, ImU32 color, float alpha, float scale = 1.f) {
        ImFont* font = label_font ? label_font : ImGui::GetFont();
        float fs = r * scale;
        ImVec2 bounds = font->CalcTextSizeA(fs, FLT_MAX, 0, name);
        if (bounds.x > r * 1.37f) {
            fs *= r * 1.37f / bounds.x;
            bounds = font->CalcTextSizeA(fs, FLT_MAX, 0, name);
        }
        dl->AddText(font, fs, ImVec2(p.x - bounds.x / 2, p.y - bounds.y / 2), Fade(color, alpha), name);
    };
    auto disc = [&](float x, float y, float r, ImU32 rim, bool pressed, const char* text, float alpha) {
        dl->AddCircleFilled(ImVec2(x, y), r,
                            Fade(pressed ? IM_COL32(70, 74, 84, 165) : IM_COL32(10, 11, 15, 105), alpha));
        ImU32 ring = (rim & 0x00FFFFFF) | (uint32_t(pressed ? 255 : 165) << 24);
        dl->AddCircle(ImVec2(x, y), r, Fade(ring, alpha), 0, 2.0f);
        if (*text) {
            themed_label(text, ImVec2(x, y), r, IM_COL32(255, 255, 255, 235), alpha);
        } else {
            dl->AddCircleFilled(ImVec2(x, y), r * 0.10f, Fade(IM_COL32(235, 238, 242, pressed ? 200 : 110), alpha));
        }
    };
    auto sprite = [&](const char* name, bool pressed, float x, float y, float half, float alpha) {
        char buf[32];
        std::snprintf(buf, sizeof(buf), "%s%s", name, pressed ? "_p" : "");
        uint64_t id = ui::UiImage(buf);
        if (!id) return false;
        dl->AddImage((ImTextureID)id, ImVec2(x - half, y - half), ImVec2(x + half, y + half), ImVec2(0, 0),
                     ImVec2(1, 1), IM_COL32(255, 255, 255, uint8_t(255.0f * alpha)));
        return true;
    };
    using controls::TouchTheme;
    const TouchTheme theme = CurrentTheme();
    constexpr ImU32 warm = IM_COL32(255, 207, 48, 255);
    constexpr ImU32 xbox_green = IM_COL32(133, 214, 55, 255);
    constexpr ImU32 pale = IM_COL32(247, 246, 239, 248);
    auto tag = [&](ImVec2 p, float r, ImU32 border, ImU32 fill, float alpha) {
        const ImVec2 outline[] = {
            {p.x - r * .66f, p.y - r * .65f}, {p.x + r * .86f, p.y - r * .81f},
            {p.x + r * .96f, p.y - r * .45f}, {p.x + r * .67f, p.y + r * .70f},
            {p.x - r * .87f, p.y + r * .82f}, {p.x - r * .97f, p.y + r * .46f},
        };
        dl->AddConvexPolyFilled(outline, 6, Fade(fill, alpha));
        dl->AddPolyline(outline, 6, Fade(border, alpha), ImDrawFlags_Closed, std::max(1.0f, r * .075f));
    };
    constexpr ImU32 lcd_light = IM_COL32(194, 212, 150, 255);
    constexpr ImU32 lcd_dark = IM_COL32(32, 54, 38, 255);
    constexpr ImU32 sticker_paper = IM_COL32(254, 241, 214, 255);
    auto sticker = [&](ImVec2 p, float r, ImU32 ink, bool pressed, float alpha) {
        const ImVec2 shadow(p.x + r * .05f, p.y + r * .09f);
        tag(shadow, r, IM_COL32(24, 19, 21, 255), IM_COL32(24, 19, 21, 255), alpha);
        tag(p, r * .94f, sticker_paper, pressed ? sticker_paper : ink, alpha);
        const ImVec2 fold[] = {{p.x + r * .56f, p.y - r * .51f}, {p.x + r * .80f, p.y - r * .48f},
                               {p.x + r * .69f, p.y - r * .23f}};
        dl->AddTriangleFilled(fold[0], fold[1], fold[2], Fade(sticker_paper, alpha));
    };
    auto ps_glyph = [&](const Control& c, ImVec2 p, ImU32 color) {
        const float h = c.r * .34f;
        const float stroke = std::max(1.0f, c.r * .095f);
        const ImU32 ink = Fade(color, c.alpha);
        const ImVec2 tl(p.x - h, p.y - h), br(p.x + h, p.y + h);
        switch (c.index) {
            case 0:
                dl->AddLine(tl, br, ink, stroke);
                dl->AddLine(ImVec2(br.x, tl.y), ImVec2(tl.x, br.y), ink, stroke);
                break;
            case 1:
                dl->AddCircle(p, h * 1.14f, ink, 0, stroke);
                break;
            case 2:
                dl->AddRect(tl, br, ink, 0, 0, stroke);
                break;
            case 3:
                dl->AddTriangle(ImVec2(p.x, p.y - h * 1.25f), ImVec2(p.x + h * 1.2f, p.y + h * .90f),
                                ImVec2(p.x - h * 1.2f, p.y + h * .90f), ink, stroke);
                break;
        }
    };
    auto themed_button = [&](const Control& c, bool pressed) {
        const ImVec2 p(c.x, c.y);
        const bool skate = theme == TouchTheme::Thug2;
        const ImU32 accent = c.tint ? c.tint : warm;
        ImU32 color = skate && pressed ? IM_COL32(20, 17, 15, 255) : pale;
        const bool contrast = theme == TouchTheme::HighContrast;
        const bool handheld = theme == TouchTheme::Handheld;
        const bool deck = theme == TouchTheme::DeckStickers;
        if (contrast) {
            const ImU32 white = IM_COL32_WHITE, black = IM_COL32_BLACK;
            color = pressed ? black : white;
            dl->AddCircleFilled(p, c.r, Fade(pressed ? white : black, c.alpha));
            dl->AddCircle(p, c.r * .93f, Fade(white, c.alpha), 0, std::max(2.f, c.r * .12f));
        } else if (deck) {
            sticker(p, c.r, c.tint ? c.tint : IM_COL32(228, 188, 125, 255), pressed, c.alpha);
            color = IM_COL32(22, 16, 20, 255);
        } else if (handheld) {
            const float edge = c.r * .76f;
            const ImVec2 tl(p.x - edge, p.y - edge), br(p.x + edge, p.y + edge);
            const float pixel = std::max(1.f, c.r * .12f);
            dl->AddRectFilled(tl, br, Fade(pressed ? lcd_dark : lcd_light, c.alpha), pixel);
            dl->AddRect(tl, br, Fade(pressed ? lcd_light : lcd_dark, c.alpha), pixel, 0, pixel);
            dl->AddLine(ImVec2(tl.x + pixel, br.y - pixel), ImVec2(br.x - pixel, br.y - pixel),
                        Fade(pressed ? lcd_light : lcd_dark, c.alpha * .52f), pixel);
            color = pressed ? lcd_light : lcd_dark;
        } else if (theme == TouchTheme::PlayStation) {
            const ImU32 fill = pressed ? IM_COL32(69, 76, 105, 235) : IM_COL32(28, 31, 44, 217);
            const bool face = c.kind == 1 && c.index < 4;
            if (face) {
                constexpr ImU32 symbols[] = {IM_COL32(128, 180, 255, 255), IM_COL32(255, 120, 139, 255),
                                             IM_COL32(235, 155, 237, 255), IM_COL32(104, 233, 185, 255)};
                const ImU32 symbol = symbols[c.index];
                dl->AddCircleFilled(p, c.r, Fade(fill, c.alpha));
                dl->AddCircle(p, c.r * .92f, Fade(symbol, c.alpha * (pressed ? 1.f : .53f)),
                              0, std::max(1.0f, c.r * .075f));
                ps_glyph(c, p, symbol);
                return;
            }
            const float edge = c.r * .78f;
            const ImVec2 tl(p.x - edge, p.y - edge), br(p.x + edge, p.y + edge);
            const float round = c.r * .24f;
            dl->AddRectFilled(tl, br, Fade(fill, c.alpha), round);
            dl->AddRect(tl, br, Fade(IM_COL32(160, 170, 197, 197), c.alpha), round,
                        0, std::max(1.0f, c.r * .055f));
        } else if (theme == TouchTheme::Xbox) {
            const bool black = c.kind == 1 && c.index == 4;
            const bool white = c.kind == 1 && c.index == 5;
            const ImU32 cap = c.tint ? c.tint : white ? pale : black ? IM_COL32(73, 78, 70, 255) : xbox_green;
            const ImU32 shell = IM_COL32(18, 24, 19, 230);
            dl->AddCircleFilled(p, c.r, Fade(shell, c.alpha));
            dl->AddCircle(p, c.r * .96f, Fade(xbox_green, c.alpha * .62f),
                          0, std::max(1.0f, c.r * .065f));
            dl->AddCircleFilled(ImVec2(p.x, p.y - c.r * .05f), c.r * .79f,
                                Fade(cap, c.alpha * (pressed ? 1.f : .76f)));
            dl->AddCircle(ImVec2(p.x, p.y - c.r * .05f), c.r * .77f,
                          Fade(pale, c.alpha * (pressed ? .80f : .32f)), 0, std::max(1.f, c.r * .045f));
            color = black ? pale : IM_COL32(17, 23, 18, 255);
        } else if (skate) {
            tag(p, c.r, accent, pressed ? accent : IM_COL32(27, 21, 21, 205), c.alpha);
            if (!pressed)
                dl->AddLine(ImVec2(p.x - c.r * .56f, p.y + c.r * .56f),
                            ImVec2(p.x - c.r * .34f, p.y + c.r * .53f),
                            Fade(accent, c.alpha), std::max(1.0f, c.r * .08f));
        } else {
            dl->AddCircleFilled(p, c.r, Fade(pressed ? IM_COL32(215, 216, 222, 125) :
                                                       IM_COL32(9, 12, 16, 105), c.alpha));
            dl->AddCircle(p, c.r * .96f, Fade(pale, c.alpha * (pressed ? 1.f : .68f)),
                          0, std::max(1.f, c.r * .055f));
        }

        if (c.kind == 0 && c.index < 4) {
            constexpr ImVec2 directions[] = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
            const ImVec2 dir = directions[c.index];
            const ImVec2 tip(p.x + dir.x * c.r * .27f, p.y + dir.y * c.r * .27f);
            const float bx = p.x - dir.x * c.r * .13f, by = p.y - dir.y * c.r * .13f;
            const ImVec2 left(bx - dir.y * c.r * .22f, by + dir.x * c.r * .22f);
            const ImVec2 right(bx + dir.y * c.r * .22f, by - dir.x * c.r * .22f);
            if (handheld) {
                const float pixel = std::max(1.f, c.r * .16f);
                const ImVec2 cross(-dir.y, dir.x);
                for (int row = 0; row < 3; ++row) {
                    const ImVec2 center(p.x + dir.x * (1 - row) * pixel, p.y + dir.y * (1 - row) * pixel);
                    for (int column = -row; column <= row; ++column) {
                        const ImVec2 cell(center.x + cross.x * column * pixel, center.y + cross.y * column * pixel);
                        dl->AddRectFilled(ImVec2(cell.x - pixel / 2, cell.y - pixel / 2),
                                          ImVec2(cell.x + pixel / 2, cell.y + pixel / 2), Fade(color, c.alpha));
                    }
                }
                return;
            }
            const float width = std::max(1.f, c.r * (contrast ? .16f : .09f));
            dl->AddLine(left, tip, Fade(color, c.alpha), width);
            dl->AddLine(tip, right, Fade(color, c.alpha), width);
        } else {
            const char* label = c.label;
            if (theme == TouchTheme::PlayStation) {
                constexpr const char* shoulders[] = {"R1", "L1", "L2", "R2"};
                if (c.kind == 1) label = shoulders[c.index - 4];
                else if (c.kind == 0 && c.index == 5) label = "SELECT";
            }
            if (handheld) DrawLcdLabel(dl, label, p, c.r, Fade(color, c.alpha));
            else themed_label(label, p, c.r, color, c.alpha, contrast ? 1.4f : 1.f);
        }
    };
    for (int i = 0; i < l.count; i++) {
        const Control& c = l.controls[i];
        bool pressed = c.kind == kVertControl ? vert :
                       c.kind == 1 ? analog[c.index] != 0 : (buttons >> c.index) & 1;
        if (theme != TouchTheme::Classic) {
            themed_button(c, pressed);
            continue;
        }
        const char* name = nullptr;
        if (c.kind == 0) {
            static const char* kDpad[] = {"dpad_up", "dpad_down", "dpad_left", "dpad_right"};
            name = kDpad[c.index & 3];
        } else if (c.kind == 1) {
            static const char* kFace[] = {"a", "b", "x", "y", "black", "white", "lt", "rt"};
            name = kFace[c.index & 7];
        } else if (c.kind != kVertControl) {
            name = c.index == 5 ? "back" : "start";
        }
        const float a = c.alpha;
        if (!name || !sprite(name, pressed, c.x, c.y, c.r * kSpriteHalf, a))
            disc(c.x, c.y, c.r, c.tint ? c.tint : kRing, pressed, c.label, a);
    }
    // the stick: its base sits where the thumb landed, its knob where the thumb is
    {
        float bx = g_stick_down ? g_origin_x : l.stick_x, by = g_stick_down ? g_origin_y : l.stick_y;
        float kx = bx + sx * l.stick_r, ky = by - sy * l.stick_r;
        const float sa = l.stick_alpha;
        const float knob_radius = l.stick_r * (0.048f / 0.105f);
        if (theme == TouchTheme::Classic) {
            if (!sprite("stick_base", false, bx, by, l.stick_r * (256.0f / 232.0f), sa)) {
                dl->AddCircleFilled(ImVec2(bx, by), l.stick_r, Fade(IM_COL32(10, 11, 15, 80), sa));
                dl->AddCircle(ImVec2(bx, by), l.stick_r, Fade(IM_COL32(235, 238, 242, 120), sa), 0, 2.0f);
            }
            if (!sprite("knob", g_stick_down, kx, ky, knob_radius * kSpriteHalf, sa)) {
                dl->AddCircleFilled(ImVec2(kx, ky), knob_radius,
                                    Fade(g_stick_down ? IM_COL32(70, 74, 84, 190) : IM_COL32(18, 19, 24, 165), sa));
                dl->AddCircle(ImVec2(kx, ky), knob_radius, Fade(IM_COL32(255, 200, 0, 230), sa), 0, 2.0f);
                dl->AddCircleFilled(ImVec2(kx, ky), knob_radius * 0.16f, Fade(IM_COL32(255, 255, 255, 200), sa));
            }
        } else {
            const bool skate = theme == TouchTheme::Thug2;
            const bool xbox = theme == TouchTheme::Xbox;
            const bool playstation = theme == TouchTheme::PlayStation;
            const bool contrast = theme == TouchTheme::HighContrast;
            const bool handheld = theme == TouchTheme::Handheld;
            const bool deck = theme == TouchTheme::DeckStickers;
            const ImVec2 base(bx, by), knob(kx, ky);
            ImU32 edge = pale;
            if (skate) edge = warm;
            else if (xbox) edge = xbox_green;
            else if (playstation) edge = IM_COL32(128, 180, 255, 255);
            else if (handheld) edge = lcd_light;
            else if (deck) edge = sticker_paper;
            else if (contrast) edge = IM_COL32_WHITE;
            dl->AddCircleFilled(base, l.stick_r, Fade(contrast ? IM_COL32_BLACK : IM_COL32(14, 14, 16, 95), sa));
            dl->AddCircle(base, l.stick_r, Fade(edge, sa * (contrast ? 1.f : .73f)), 0,
                          std::max(1.f, l.stick_r * (contrast ? .055f : .035f)));
            if (deck) {
                sticker(knob, knob_radius, IM_COL32(239, 146, 98, 255), g_stick_down, sa);
                dl->AddCircle(knob, knob_radius * .27f, Fade(IM_COL32(22, 16, 20, 255), sa), 0,
                              std::max(1.f, knob_radius * .09f));
            } else if (contrast) {
                dl->AddCircleFilled(knob, knob_radius * .8f, Fade(edge, sa));
                if (g_stick_down) dl->AddCircleFilled(knob, knob_radius * .28f, Fade(IM_COL32_BLACK, sa));
            } else if (handheld) {
                const float half = knob_radius * .66f;
                const ImVec2 tl(knob.x - half, knob.y - half), br(knob.x + half, knob.y + half);
                dl->AddRectFilled(tl, br, Fade(g_stick_down ? lcd_dark : lcd_light, sa), half * .16f);
                dl->AddRect(tl, br, Fade(g_stick_down ? lcd_light : lcd_dark, sa), half * .16f, 0, half * .15f);
            } else if (skate) {
                tag(knob, knob_radius, warm, g_stick_down ? warm : IM_COL32(27, 21, 21, 215), sa);
            } else if (xbox) {
                dl->AddCircleFilled(knob, knob_radius, Fade(IM_COL32(28, 35, 29, 240), sa));
                dl->AddCircle(knob, knob_radius * .80f, Fade(edge, sa * (g_stick_down ? 1.f : .72f)),
                              0, std::max(1.f, knob_radius * .09f));
                dl->AddCircleFilled(knob, knob_radius * .46f, Fade(edge, sa * (g_stick_down ? .62f : .24f)));
            } else if (playstation) {
                dl->AddCircleFilled(knob, knob_radius, Fade(IM_COL32(36, 40, 56, 240), sa));
                dl->AddCircle(knob, knob_radius * .84f, Fade(edge, sa * (g_stick_down ? 1.f : .58f)),
                              0, std::max(1.0f, knob_radius * .10f));
                dl->AddCircleFilled(knob, knob_radius * .44f, Fade(edge, sa * (g_stick_down ? .62f : .22f)));
            } else {
                dl->AddCircleFilled(knob, knob_radius * .80f, Fade(pale, sa * (g_stick_down ? .9f : .45f)));
                dl->AddCircle(knob, knob_radius * .80f, Fade(pale, sa));
            }
        }
    }
    if (edit) {
        // the editor's chrome: a yellow ring on everything movable and
        // the floating control bar (its rects are EditEvent's, above)
        const float W = io.DisplaySize.x, H = io.DisplaySize.y;
        for (int i = 0; i < l.count; i++)
            dl->AddCircle(ImVec2(l.controls[i].x, l.controls[i].y), l.controls[i].r + 5, IM_COL32(255, 200, 0, 130), 0,
                          1.5f);
        dl->AddCircle(ImVec2(l.stick_x, l.stick_y), l.stick_r + 5, IM_COL32(255, 200, 0, 130), 0, 1.5f);
        // the selected element wears a brighter ring (section 120)
        static const char* kElemNames[] = {"Stick",     "D-pad Up", "D-pad Down", "D-pad Left", "D-pad Right",
                                             "A",        "B",        "X",          "Y",          "LT",
                                             "White",    "Black",    "RT",         "Back",       "Start", "Vert"};
        const bool has_selection = g_edit_sel >= 0 && g_edit_sel <= l.count;
        if (has_selection) {
            if (g_edit_sel == 0)
                dl->AddCircle(ImVec2(l.stick_x, l.stick_y), l.stick_r + 9, IM_COL32(255, 220, 80, 255), 0, 3.0f);
            else {
                const Control& c = l.controls[g_edit_sel - 1];
                dl->AddCircle(ImVec2(c.x, c.y), c.r + 9, IM_COL32(255, 220, 80, 255), 0, 3.0f);
            }
        }
        const float pw = kPillW * W, ph = kPillH * H;
        const ImVec2 p0(g_pill_x * W, g_pill_y * H), p1(p0.x + pw, p0.y + ph);
        const float font_size = std::min(ImGui::GetFontSize(), ph * 0.14f);
        auto label = [&](const char* text, float x, float y, ImU32 color) {
            dl->AddText(ImGui::GetFont(), font_size, ImVec2(x, y - font_size / 2), color, text);
        };
        constexpr ImU32 yellow = IM_COL32(255, 200, 0, 255);
        constexpr ImU32 white = IM_COL32(255, 255, 255, 230);
        dl->AddRectFilled(p0, p1, IM_COL32(10, 10, 12, 235), 10.0f);
        dl->AddRect(p0, p1, yellow, 10.0f);
        const float header_y = p0.y + ph * kHeader / 2;
        for (int row = -1; row <= 1; ++row)
            dl->AddCircleFilled(ImVec2(p0.x + pw * 0.03f, header_y + row * font_size * 0.22f),
                                1.7f, white);
        static constexpr const char* kPsNames[] = {
            "Cross", "Circle", "Square", "Triangle", "L2", "L1", "R1", "R2", "Select", "Start",
        };
        const char* selection = has_selection ? kElemNames[g_edit_sel] :
            Lang4("All controls", "Semua kontrol", "Todos los controles", "Todos os controles");
        if (theme == TouchTheme::PlayStation && g_edit_sel >= 5 && g_edit_sel < controls::kVertSpot)
            selection = kPsNames[g_edit_sel - 5];
        label(selection, p0.x + pw * 0.055f, header_y, white);

        const char* done = Lang4("DONE", "SELESAI", "LISTO", "PRONTO");
        const ImVec2 done_size = ImGui::GetFont()->CalcTextSizeA(font_size, FLT_MAX, 0, done);
        const float done_x = p0.x + kDone * pw;
        dl->AddRectFilled(ImVec2(done_x + 3, p0.y + 3),
                          ImVec2(p1.x - 3, p0.y + ph * kHeader - 3), yellow, 6.0f);
        label(done, (done_x + p1.x - done_size.x) / 2, header_y, IM_COL32(24, 20, 0, 255));

        for (EditorSlider slider : {EditorSlider::Size, EditorSlider::Opacity}) {
            const bool size = slider == EditorSlider::Size;
            const char* name = Lang4("Opacity", "Opasitas", "Opacidad", "Opacidade");
            if (size) name = g_edit_sel >= 0 ? Lang4("Size", "Ukuran", "Tamaño", "Tamanho") :
                Lang4("Button size", "Ukuran tombol", "Tamaño botones", "Tamanho botões");
            const auto [min, max, value] = EditorValue(controls::Prof(), slider);
            const float row_y = p0.y + ph * (kHeader + (kThemeRow - kHeader) * (size ? 0.25f : 0.75f));
            char text[48];
            std::snprintf(text, sizeof(text), "%s %d%%", name, value);
            label(text, p0.x + pw * 0.045f, row_y, white);
            const float x0 = p0.x + pw * kTrackStart, x1 = p0.x + pw * kTrackEnd;
            const float thumb = x0 + (x1 - x0) * (value - min) / (max - min);
            dl->AddLine(ImVec2(x0, row_y), ImVec2(x1, row_y), IM_COL32(255, 255, 255, 65), 3);
            dl->AddLine(ImVec2(x0, row_y), ImVec2(thumb, row_y), yellow, 3);
            dl->AddCircleFilled(ImVec2(thumb, row_y), ph * 0.043f, yellow);
        }
        const float theme_width = pw * (1 - 2 * kThemeInset) / kThemeColumns;
        const float theme_height = ph * (1 - kThemeRow) / kThemeRows;
        for (int i = 0; i < int(std::size(controls::kTouchThemes)); ++i) {
            const auto choice = controls::kTouchThemes[i];
            const float x = p0.x + pw * kThemeInset + theme_width * (i % kThemeColumns);
            const float y0 = p0.y + ph * kThemeRow + theme_height * (i / kThemeColumns);
            const bool active = choice == theme;
            dl->AddRectFilled(ImVec2(x + 2, y0 + 2), ImVec2(x + theme_width - 2, y0 + theme_height - 3),
                              active ? yellow : IM_COL32(45, 43, 40, 255), 5.0f);
            const char* name = ThemeLabel(choice);
            ImFont* font = ImGui::GetFont();
            const float width = font->CalcTextSizeA(font_size, FLT_MAX, 0, name).x;
            const float scale = std::min(1.0f, theme_width * .88f / width);
            const float y = y0 + (theme_height - font_size * scale) / 2;
            dl->AddText(font, font_size * scale, ImVec2(x + (theme_width - width * scale) / 2, y),
                        active ? IM_COL32(24, 20, 0, 255) : white, name);
        }
    }
}

}  // namespace touch
