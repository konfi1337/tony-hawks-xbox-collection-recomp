// The app layer the SDK runtime expects from the host (sdk/runtime/app/app.h), Android side.
// The Windows app layer (settings window, splash, relaunch handover) does not exist here: the
// settings live in a toml file the in-game panel edits (src/common/menu.cpp), there is no
// splash and no second instance to hand over to.
// What is real: the output mode is the phone's display, widescreen follows it, and Pace holds
// the frame rate cap for the game's thread.
#include <SDL3/SDL.h>
#include <SDL3/SDL_system.h>
#include <jni.h>
#include <sys/system_properties.h>

#include <atomic>
#include <chrono>
#include <cmath>
#include <fstream>
#include <thread>

#include <toml++/toml.hpp>

#include "app/app.h"
#include "build_info.h"
#include "common/controls.h"
#include "common/menu.h"
#include "host.h"
#include "common/options.h"
#include "core/log.h"
#include "image_symbols.h"

namespace {

std::atomic<uint64_t> render_output_size{0};

std::atomic<controls::TouchTheme> touch_theme{controls::TouchTheme::Classic};

void ApplyTouchTheme(int value) {
    if (value >= 0 && value < int(std::size(controls::kTouchThemes))) {
        touch_theme.store(controls::kTouchThemes[value], std::memory_order_relaxed);
    }
}

}  // namespace

controls::TouchTheme touch::CurrentTheme() {
    return touch_theme.load(std::memory_order_relaxed);
}

void touch::SetTheme(controls::TouchTheme theme) {
    ApplyTouchTheme(int(theme));
    JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
    jobject activity = static_cast<jobject>(SDL_GetAndroidActivity());
    if (!env || !activity) return;
    if (jclass cls = env->GetObjectClass(activity)) {
        if (jmethodID save = env->GetMethodID(cls, "saveTouchTheme", "(I)V")) {
            env->CallVoidMethod(activity, save, jint(theme));
        }
        env->DeleteLocalRef(cls);
    }
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(activity);
}

void host::SetRenderOutputSize(uint32_t w, uint32_t h) {
    render_output_size.store(uint64_t(w) << 32 | h, std::memory_order_relaxed);
}

namespace app {

Settings& Get() {
    static Settings s = [] {
        Settings defaults;
        defaults.fps_cap = 60;
        defaults.vsync = true;
        defaults.render_percent = 100;
        return defaults;
    }();
    return s;
}

// the app's own external folder (Android/data/<package>/files): SDL keeps the path
std::filesystem::path ExeDir() {
    static const std::filesystem::path dir = [] {
        const char* p = SDL_GetAndroidExternalStoragePath();
        return p ? std::filesystem::path(p) : std::filesystem::path();
    }();
    return dir;
}

// hand the sensor-landscape choice to the activity, which owns the window's
// orientation: on, the game follows the phone between the two landscape sides; off,
// it sits in the one fixed landscape. Called when the settings land and whenever
// they are saved (the panel closing), which is when a toggle takes hold.
void PushOrientation() {
    // Section 92: app::Save() calls this on every save, and the bridge's
    // PortSetSetting saves per change - two presses in a row meant two
    // JNI orientation pushes inside a second, from inside the guest's
    // script execution, and the device logs end right after the second
    // one. Only push when the value actually changed (the first push
    // after boot always goes through).
    static bool s_pushed = false;
    static bool s_last = false;
    const bool on = game::Opt().sensor_landscape;
    if (s_pushed && s_last == on) return;
    s_pushed = true;
    s_last = on;
    JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
    jobject activity = static_cast<jobject>(SDL_GetAndroidActivity());
    if (!env || !activity) return;
    jclass cls = env->GetObjectClass(activity);
    if (!cls) return;
    if (jmethodID mid = env->GetMethodID(cls, "applySensorLandscape", "(Z)V"))
        env->CallVoidMethod(activity, mid, on ? JNI_TRUE : JNI_FALSE);
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(cls);
}

// the settings file (settings.toml in the app's folder): the app's own fields plus the
// game's, through the kGame.options table. Read once before the window opens, written
// when the settings panel closes.
static void ReadLauncherSettings() {
    const jint legacy_theme = jint(controls::Prof().touch_theme);
    ApplyTouchTheme(legacy_theme);
    JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
    jobject activity = static_cast<jobject>(SDL_GetAndroidActivity());
    if (!env || !activity) return;
    jclass cls = env->GetObjectClass(activity);
    if (cls) {
        auto read = [&](const char* name, jint fallback) {
            jmethodID method = env->GetMethodID(cls, name, "()I");
            const jint value = method ? env->CallIntMethod(activity, method) : fallback;
            if (!env->ExceptionCheck()) return value;
            env->ExceptionClear();
            return fallback;
        };
        if (jmethodID resolve = env->GetMethodID(cls, "resolveTouchTheme", "(I)I")) {
            const jint theme = env->CallIntMethod(activity, resolve, legacy_theme);
            if (!env->ExceptionCheck()) ApplyTouchTheme(theme);
        }
        if (env->ExceptionCheck()) env->ExceptionClear();
        controls::SetLauncherPreset(read("getLauncherPreset", 0));
        const jint render = read("getLauncherRenderScale", 0);
        if (render >= 50 && render <= 200) Get().render_percent = uint32_t(render);
        const jint mods = read("getLauncherModsMode", -1);
        if (mods == 0 || mods == 1) game::Opt().enable_mods = mods == 1;
        env->DeleteLocalRef(cls);
    }
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(activity);
}

void Load() {
    std::filesystem::path path = ExeDir() / kGame.settings;
    toml::table t;
    try {
        t = toml::parse_file(path.string());
    } catch (const toml::parse_error&) {
        LOGI("settings: defaults (no readable settings file)");
        ReadLauncherSettings();
        PushOrientation();
        return;
    }
    Settings& s = Get();
    if (auto v = t["render_percent"].value<int64_t>()) s.render_percent = uint32_t(*v);
    if (auto v = t["fps_cap"].value<int64_t>()) s.fps_cap = *v == 30 ? 30 : 60;
    if (auto v = t["vsync"].value<bool>()) s.vsync = *v;
    if (auto v = t["aniso"].value<int64_t>()) s.aniso = uint32_t(*v);
    if (auto v = t["join_ip"].value<std::string>()) s.join_ip = *v;
    if (auto v = t["relay_addr"].value<std::string>()) s.relay_addr = *v;
    if (auto v = t["online_lan"].value<bool>()) s.online_lan = *v;
    if (auto v = t["room_name"].value<std::string>()) s.room_name = *v;
    for (const Option& o : kGame.options) {
        if (o.flag) {
            if (auto v = t[o.key].value<bool>()) *o.flag = *v;
        } else if (o.value) {
            if (auto v = t[o.key].value<int64_t>()) *o.value = uint32_t(*v);
        }
    }
    if (kGame.load) kGame.load(&t);
    ReadLauncherSettings();
    LOGI("settings: loaded %s", path.string().c_str());
    PushOrientation();
}

void Save() {
    toml::table t;
    const Settings& s = Get();
    t.insert("render_percent", int64_t(s.render_percent));
    t.insert("fps_cap", int64_t(EffectiveFpsCap()));
    t.insert("vsync", s.vsync);
    t.insert("aniso", int64_t(s.aniso));
    t.insert("join_ip", s.join_ip);
    t.insert("relay_addr", s.relay_addr);
    t.insert("online_lan", s.online_lan);
    t.insert("room_name", s.room_name);
    for (const Option& o : kGame.options) {
        if (o.flag)
            t.insert(o.key, *o.flag);
        else if (o.value)
            t.insert(o.key, int64_t(*o.value));
    }
    if (kGame.save) kGame.save(&t);
    std::filesystem::path path = ExeDir() / kGame.settings;
    std::ofstream out(path);
    if (out) {
        out << t;
        LOGI("settings: saved %s", path.string().c_str());
    }
    PushOrientation();
}

namespace {

std::string Property(const char* name) {
    char v[PROP_VALUE_MAX] = {};
    __system_property_get(name, v);
    return v;
}

}  // namespace

void LogSystem() {
    LOGR("%ls (%s), build %s (%s)", kGame.title, IMAGE_XBE, BUILD_VERSION, BUILD_COMMIT);
    LOGR("THXC Android compatibility runtime, based on the THPS4 Android host");
    LOGR("device: %s %s, Android %s (API %s)", Property("ro.product.manufacturer").c_str(),
         Property("ro.product.model").c_str(), Property("ro.build.version.release").c_str(),
         Property("ro.build.version.sdk").c_str());
}

Mode Desktop() {
    const SDL_DisplayMode* m = SDL_GetDesktopDisplayMode(SDL_GetPrimaryDisplay());
    if (!m) return {0, 0};
    return {uint32_t(m->w), uint32_t(m->h)};
}

Mode Output() {
#if defined(MULTIGAME_THAW)
    // SDL's desktop mode can retain a different orientation/resolution. Render at the
    // actual drawable height; the renderer publishes it when its swapchain is made.
    const uint64_t size = render_output_size.load(std::memory_order_relaxed);
    if (size) return {uint32_t(size >> 32), uint32_t(size)};
#endif
    return Desktop();
}

bool Widescreen() {
    // 3:2 or wider and the console reports a widescreen TV (app.h); the host runs landscape, so
    // the long edge is the width. Without a display answer yet, a phone in landscape is wide.
    Mode o = Output();
    if (!o.width || !o.height) return true;
    uint32_t w = o.width > o.height ? o.width : o.height;
    uint32_t h = o.width > o.height ? o.height : o.width;
    return w * 2 >= h * 3;
}

// dynamic resolution (section 222): while the option is on, Pace
// walks this effective percent between 50 and the player's own
// render percent, judged on the frames' real work time - down in
// 5-point steps when the work crowds the frame budget, back up
// when there is clear headroom. 0 = not engaged.
std::atomic<uint32_t> g_dyn_percent{0};

// how much bigger (or smaller) than the guest's frame the renderer draws it: the output's
// height at the render percent, SSAA doubling it for the presenter to average back down
float RenderScale(uint32_t guest_height) {
    uint32_t percent = Get().render_percent;
    if (game::Opt().dyn_res) {
        const uint32_t eff = g_dyn_percent.load();
        if (eff && eff < percent) percent = eff;
    }
    float h = Output().height * (percent / 100.0f);
    if (game::Opt().anti_aliasing == game::kAaSsaa) h *= 2.0f;
    return guest_height ? std::max(h / guest_height, 0.1f) : 1.0f;
}

int Instance() { return 0; }  // a second copy for system-link tests is a PC concept

// no splash beside the exe and no relaunch handover on Android
void SplashFirstFrame() {}
bool HandingOver() { return false; }
void FinishHandover() {}

std::recursive_mutex& UiLock() {
    static std::recursive_mutex m;
    return m;
}

// The guest advances once per frame. Only the presentation can be reduced.
uint32_t EffectiveFpsCap() {
    return Get().fps_cap == 30 ? 30 : 60;
}

void Pace() {
    using clock = std::chrono::steady_clock;
    static clock::time_point next = clock::now();
    // dynamic resolution (section 222): the work time of the frame
    // that just finished - from the end of the last Pace to this
    // entry, so the pacing sleep itself never counts as headroom -
    // feeds a slow average; every 45 frames the effective percent
    // steps 5 points toward holding the frame budget
    static clock::time_point work_start{};
    static double work_ema_ms = 0.0;
    static uint32_t dyn_frames = 0;
    {
        const auto entry = clock::now();
        if (work_start.time_since_epoch().count()) {
            const double ms = std::chrono::duration<double, std::milli>(entry - work_start).count();
            work_ema_ms = work_ema_ms ? work_ema_ms * 0.95 + ms * 0.05 : ms;
        }
        if (!game::Opt().dyn_res) {
            g_dyn_percent.store(0);
            dyn_frames = 0;
        } else if (++dyn_frames >= 45) {
            dyn_frames = 0;
            constexpr double period = 1000.0 / 60.0;
            const uint32_t user = Get().render_percent;
            uint32_t eff = g_dyn_percent.load();
            if (!eff || eff > user) eff = user;
            if (work_ema_ms > period * 0.95 && eff > 50) eff = eff > 55 ? eff - 5 : 50;
            else if (work_ema_ms < period * 0.75 && eff < user) eff = std::min(eff + 5, user);
            g_dyn_percent.store(eff);
        }
    }
    const auto now = clock::now();
    constexpr auto period = std::chrono::nanoseconds(1000000000ull / 60);
    next += period;
    if (next < now - period) next = now;
    while (clock::now() + std::chrono::milliseconds(2) < next) std::this_thread::sleep_for(std::chrono::milliseconds(1));
    while (clock::now() < next) std::this_thread::yield();
    work_start = clock::now();
}

}  // namespace app

extern "C" JNIEXPORT void JNICALL
Java_com_thxc_recomp_MainActivity_nativeSetLauncherPreset(JNIEnv*, jclass, jint preset) {
    controls::SetLauncherPreset(preset);
}


extern "C" JNIEXPORT void JNICALL
Java_com_thxc_recomp_MainActivity_nativeSetTouchTheme(JNIEnv*, jclass, jint theme) {
    ApplyTouchTheme(theme);
}
