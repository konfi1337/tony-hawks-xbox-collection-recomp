#include "app/app.h"

#include <toml++/toml.hpp>

#include "common/autosave.h"
#include "common/balance_cheats.h"
#include "common/controls.h"
#include "common/menu.h"
#include "common/options.h"
#include "host.h"

namespace {

// the control profile (common/controls.h) rides in the settings file as one string -
// the same string the panel hands out as the share code. Its feel settings mirror the
// matching Options fields: the code wins at load, the Options win at save.
void SyncToOptions() {
    const controls::Profile& p = controls::Prof();
    game::Options& o = game::Opt();
    o.pad_sens = p.pad_sens;
    o.touch_cam_sens = p.touch_cam_sens;
    o.dynamic_stick = p.dynamic_stick;
    o.invert_stick_y = p.invert_stick_y;
    o.invert_camera_x = p.invert_camera_x;
    o.invert_camera_y = p.invert_camera_y;
}

void LoadControls(const void* table) {
    const auto& t = *static_cast<const toml::table*>(table);
    if (auto v = t["controls"].value<std::string>(); v && controls::FromCode(*v, controls::Prof())) SyncToOptions();
    // the pre-game launcher's lists (pack order and switches, music switches)
    game::Options& o = game::Opt();
    balance_cheats::SetMask(o.cheat_mask);
    autosave::SetEnabled(o.autosave);
    if (auto v = t["mods_order"].value<std::string>()) o.mods_order = *v;
    if (auto v = t["mods_disabled"].value<std::string>()) o.mods_disabled = *v;
    if (auto v = t["music_disabled"].value<std::string>()) o.music_disabled = *v;
}

void SaveControls(void* table) {
    auto& t = *static_cast<toml::table*>(table);
    controls::Profile& p = controls::Prof();
    const game::Options& o = game::Opt();
    p.pad_sens = uint16_t(o.pad_sens);
    p.touch_cam_sens = uint16_t(o.touch_cam_sens);
    p.dynamic_stick = o.dynamic_stick;
    p.invert_stick_y = o.invert_stick_y;
    p.invert_camera_x = o.invert_camera_x;
    p.invert_camera_y = o.invert_camera_y;
    controls::Profile saved = p;
    saved.touch_theme = touch::CurrentTheme();
    t.insert_or_assign("controls", controls::ToCode(saved));
    t.insert_or_assign("mods_order", o.mods_order);
    t.insert_or_assign("mods_disabled", o.mods_disabled);
    t.insert_or_assign("music_disabled", o.music_disabled);
}

}  // namespace

// what the runtime asks of the game; strings must be set, hooks may stay null
const app::GameInfo app::kGame = {
#if defined(MULTIGAME_THAW)
    .title = L"Tony Hawk's American Wasteland",
    .short_title = L"THAW",
    .name = L"THAW",
    .log = "thaw",
    .settings = "thaw-settings.toml",
#elif defined(MULTIGAME_THUG)
    .title = L"Tony Hawk's Underground",
    .short_title = L"THUG",
    .name = L"THUG",
    .log = "thug",
    .settings = "thug-settings.toml",
#else
    .title = L"Tony Hawk's Underground 2",  // window and splash
    .short_title = L"THUG2",               // message boxes
    .name = L"THUG2",                      // window classes, crash dumps, handover event
#ifdef PORT_VARIANT_B
    .log = "thug2b",                       // the test variant's own log file
#else
    .log = "thug2",                        // log file prefix
#endif
    .settings = "settings.toml",           // settings file beside the exe
#endif
    .splash = L"splash",                   // optional splash.png or splash.bmp beside the exe
    .missing = L"Put the game in the assets folder: its disc image (.iso), or default.xbe with its folders beside it.",
    .images = {{"default.xbe", host::kGameFolder}},
    // the game's settings in the settings file, filled by app::Load and written by
    // app::Save (panel_open is runtime only and stays out)
    .options = {
        {"screen_filter", nullptr, &game::Opt().screen_filter},
        {"anti_aliasing", nullptr, &game::Opt().anti_aliasing},
        {"aspect_ratio", nullptr, &game::Opt().aspect_ratio},
        {"ultrawide", &game::Opt().ultrawide, nullptr},
        {"bloom", &game::Opt().bloom, nullptr},
        {"fog", &game::Opt().fog, nullptr},
        {"dyn_res", &game::Opt().dyn_res, nullptr},
        {"show_fps", &game::Opt().show_fps, nullptr},
        {"meter_fps", &game::Opt().meter_fps, nullptr},
        {"meter_gpu", &game::Opt().meter_gpu, nullptr},
        {"meter_gpu_info", &game::Opt().meter_gpu_info, nullptr},
        {"meter_cpu", &game::Opt().meter_cpu, nullptr},
        {"meter_ram", &game::Opt().meter_ram, nullptr},
        {"meter_bat", &game::Opt().meter_bat, nullptr},
        {"overlay_pos", nullptr, &game::Opt().overlay_pos},
        {"invert_stick_y", &game::Opt().invert_stick_y, nullptr},
        {"invert_camera_x", &game::Opt().invert_camera_x, nullptr},
        {"invert_camera_y", &game::Opt().invert_camera_y, nullptr},
        {"pad_sens", nullptr, &game::Opt().pad_sens},
        {"touch_cam_sens", nullptr, &game::Opt().touch_cam_sens},
        {"mouse_sens", nullptr, &game::Opt().mouse_sens},
        {"dynamic_stick", &game::Opt().dynamic_stick, nullptr},
        {"menu_touch", &game::Opt().menu_touch, nullptr},
        {"sensor_landscape", &game::Opt().sensor_landscape, nullptr},
        {"language", nullptr, &game::Opt().language},
        {"enable_mods", &game::Opt().enable_mods, nullptr},
        {"music_source", nullptr, &game::Opt().music_source},
        {"music_shuffle", nullptr, &game::Opt().music_shuffle},
        {"music_eq0", nullptr, &game::Opt().music_eq0},
        {"music_eq1", nullptr, &game::Opt().music_eq1},
        {"music_eq2", nullptr, &game::Opt().music_eq2},
        {"music_eq3", nullptr, &game::Opt().music_eq3},
        {"music_eq4", nullptr, &game::Opt().music_eq4},
        {"dump_textures", &game::Opt().dump_textures, nullptr},
        {"pad_player", nullptr, &game::Opt().pad_player},
        {"kb_player", nullptr, &game::Opt().kb_player},
        {"cheat_mask", nullptr, &game::Opt().cheat_mask},
        {"autosave", &game::Opt().autosave, nullptr},
        {"inf_cash", &game::Opt().inf_cash, nullptr},
        {"inf_pro_points", &game::Opt().inf_pro_points, nullptr},
    },
    .load = &LoadControls,                 // reads more from the settings file's toml::table
    .save = &SaveControls,                 // writes more into it
    .init = nullptr,                       // after the settings load, before the window and boot
    .loaded = nullptr,                     // image in memory, before its entry point runs
    .window = nullptr,                     // the game window is up
    .message = nullptr,                    // window messages first; true takes one
    .ui = &game::MenuUi,                   // the gear, the settings panel, the FPS meter
    .pad = nullptr,                        // changes a polled pad
    .rumble = nullptr,                      // changes a rumble before it is set
};

namespace game {

// the low-end preset (section 222): render scale 70 with dynamic
// resolution on, a 30 FPS cap, vsync on, bloom / screen filter /
// anti-aliasing off - then both settings stores are saved
void ApplyLowEndPreset() {
    Options& o = Opt();
    o.dyn_res = true;
    o.bloom = false;
    o.screen_filter = 0;
    o.anti_aliasing = kAaOff;
    app::Settings& a = app::Get();
    a.render_percent = 70;
    a.fps_cap = 60;
    a.vsync = true;
    app::Save();
}

}  // namespace game
