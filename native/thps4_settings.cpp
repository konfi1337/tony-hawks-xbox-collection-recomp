#include <atomic>
#include <iterator>

#include <SDL3/SDL_system.h>
#include <jni.h>

#include "common/controls.h"
#include "app/app.h"
#include "host.h"

extern "C" JNIEXPORT void JNICALL
Java_com_thxc_recomp_MainActivity_nativeSetLauncherPreset(JNIEnv*, jclass, jint preset) {
    controls::SetLauncherPreset(preset);
}

namespace {
std::atomic<controls::TouchTheme> current_theme{controls::TouchTheme::Classic};
}

namespace touch {

controls::TouchTheme CurrentTheme() { return current_theme.load(std::memory_order_relaxed); }

void RestoreTheme(controls::TouchTheme theme) {
    current_theme.store(theme, std::memory_order_relaxed);
}

void LoadLauncherTheme() {
    auto* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
    if (!env) return;
    auto activity = static_cast<jobject>(SDL_GetAndroidActivity());
    if (!activity) return;
    jclass cls = env->GetObjectClass(activity);
    if (cls) {
        if (jmethodID preset = env->GetMethodID(cls, "getLauncherPreset", "()I"))
            controls::SetLauncherPreset(env->CallIntMethod(activity, preset));
        if (jmethodID scale = env->GetMethodID(cls, "getLauncherRenderScale", "()I")) {
            int value = env->CallIntMethod(activity, scale);
            if (value >= 50 && value <= 200) app::Get().render_percent = value;
        }
        if (jmethodID resolve = env->GetMethodID(cls, "resolveTouchTheme", "(I)I")) {
            const jint theme = env->CallIntMethod(activity, resolve, jint(CurrentTheme()));
            if (!env->ExceptionCheck() && theme >= 0 && theme < int(std::size(controls::kTouchThemes)))
                RestoreTheme(controls::kTouchThemes[theme]);
        }
        env->DeleteLocalRef(cls);
    }
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(activity);
}

void SetTheme(controls::TouchTheme theme) {
    RestoreTheme(theme);
    auto* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
    if (!env) return;
    auto activity = static_cast<jobject>(SDL_GetAndroidActivity());
    if (!activity) return;
    jclass cls = env->GetObjectClass(activity);
    if (cls) {
        if (jmethodID save = env->GetMethodID(cls, "saveTouchTheme", "(I)V"))
            env->CallVoidMethod(activity, save, jint(theme));
        env->DeleteLocalRef(cls);
    }
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(activity);
}

}  // namespace touch
