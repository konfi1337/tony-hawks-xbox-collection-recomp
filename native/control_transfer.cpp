#include "control_transfer.h"
#ifdef MULTIGAME_THPS3
#include "thps3-ui.h"
#endif

#include <SDL3/SDL_system.h>
#include <jni.h>

#include "app/app.h"
#include "common/controls.h"
#include "common/options.h"
#include "core/log.h"
#include "host.h"

namespace control_transfer {
namespace {

struct Activity {
#ifdef MULTIGAME_THPS3
    JNIEnv* env = thps3ui::env;
    jobject object = env ? env->NewLocalRef(thps3ui::view) : nullptr;
#else
    JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
    jobject object = env ? static_cast<jobject>(SDL_GetAndroidActivity()) : nullptr;
#endif
    jclass type = object ? env->GetObjectClass(object) : nullptr;

    ~Activity() {
        if (!env) return;
        if (env->ExceptionCheck()) env->ExceptionClear();
        if (type) env->DeleteLocalRef(type);
        if (object) env->DeleteLocalRef(object);
    }

    jmethodID Method(const char* name, const char* signature) const {
        return type ? env->GetMethodID(type, name, signature) : nullptr;
    }
};

std::string Read(const char* name) {
    Activity a;
    auto method = a.Method("readControlTransfer", "(Ljava/lang/String;)Ljava/lang/String;");
    if (!method) return {};
    jstring source = a.env->NewStringUTF(name);
    if (!source) return {};
    auto result = static_cast<jstring>(a.env->CallObjectMethod(a.object, method, source));
    a.env->DeleteLocalRef(source);
    if (a.env->ExceptionCheck() || !result) return {};
    std::string value;
    if (const char* chars = a.env->GetStringUTFChars(result, nullptr)) {
        value.assign(chars);
        a.env->ReleaseStringUTFChars(result, chars);
    }
    a.env->DeleteLocalRef(result);
    return value;
}

bool Queue(const char* destination, const std::string& payload) {
    Activity a;
    auto method = a.Method("queueControlTransfer", "(Ljava/lang/String;Ljava/lang/String;)Z");
    if (!method) return false;
    jstring game = a.env->NewStringUTF(destination);
    jstring value = game ? a.env->NewStringUTF(payload.c_str()) : nullptr;
    bool queued = value && a.env->CallBooleanMethod(a.object, method, game, value);
    if (value) a.env->DeleteLocalRef(value);
    if (game) a.env->DeleteLocalRef(game);
    return queued && !a.env->ExceptionCheck();
}

void Complete(const std::string& payload, const std::string& code) {
    Activity a;
    auto method = a.Method("completeControlTransfer", "(Ljava/lang/String;Ljava/lang/String;)V");
    if (!method) return;
    jstring before = a.env->NewStringUTF(payload.c_str());
    jstring saved = before ? a.env->NewStringUTF(code.c_str()) : nullptr;
    if (saved) {
        a.env->CallVoidMethod(a.object, method, before, saved);
        a.env->DeleteLocalRef(saved);
    }
    if (before) a.env->DeleteLocalRef(before);
}

bool Decode(const std::string& payload, controls::Profile& profile) {
    const auto separator = payload.find(':');
    if (separator != 1 && separator != 2) return false;
    const auto theme = payload.substr(0, separator);
    const std::string code = payload.substr(separator + 1);
    if (theme != "-1" && (theme.size() != 1 || theme[0] < '0' || theme[0] > '7')) return false;
    profile = controls::DefaultProfile();
    if (!code.empty() && !controls::FromCode(code, profile)) return false;
    if (theme != "-1") profile.touch_theme = controls::kTouchThemes[theme[0] - '0'];
    return true;
}

void Apply(const std::string& payload, const controls::Profile& profile) {
    controls::Prof() = profile;
    game::Options& options = game::Opt();
    options.pad_sens = profile.pad_sens;
    options.touch_cam_sens = profile.touch_cam_sens;
    options.dynamic_stick = profile.dynamic_stick;
    options.invert_stick_y = profile.invert_stick_y;
    options.invert_camera_x = profile.invert_camera_x;
    options.invert_camera_y = profile.invert_camera_y;
    touch::SetTheme(profile.touch_theme);
    app::Save();
    Complete(payload, controls::ToCode(profile));
}

}  // namespace

const char* CurrentGame() {
#if defined(MULTIGAME_THPS3)
    return "THPS3";
#elif defined(MULTIGAME_THPS4)
    return "THPS4";
#elif defined(MULTIGAME_THAW)
    return "THAW";
#elif defined(MULTIGAME_THUG)
    return "THUG";
#else
    return "THUG2";
#endif
}

bool CopyTo(const char* destination, const std::string& code, int theme) {
    return Queue(destination, std::to_string(theme) + ":" + code);
}

bool LoadFrom(const char* source) {
    const auto payload = Read(source);
    controls::Profile profile;
    if (!Decode(payload, profile) || !Queue("", payload)) return false;
    Apply(payload, profile);
    return true;
}

void ApplyQueued() {
    const auto payload = Read("");
    if (payload.empty()) return;
    controls::Profile profile;
    if (Decode(payload, profile)) Apply(payload, profile);
    else LOGW("controls: could not read queued control profile");
}

}  // namespace control_transfer
