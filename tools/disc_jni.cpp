#include <jni.h>

#include "xbox_image.h"

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_thxc_recomp_XboxImage_readExecutable(JNIEnv* env, jclass, jbyteArray path) {
    const auto length = env->GetArrayLength(path);
    if (length <= 0 || length > 4096) return nullptr;

    try {
        std::string filename(size_t(length), '\0');
        env->GetByteArrayRegion(path, 0, length, reinterpret_cast<jbyte*>(filename.data()));
        if (env->ExceptionCheck() || filename.find('\0') != std::string::npos) return nullptr;
        kernel::Disc disc;
        std::vector<uint8_t> xbe;
        std::string error;
        if (!xbox_image::ReadGame(disc, filename, xbe, error)) return nullptr;
        jbyteArray result = env->NewByteArray(jsize(xbe.size()));
        if (result) env->SetByteArrayRegion(result, 0, jsize(xbe.size()),
                                            reinterpret_cast<const jbyte*>(xbe.data()));
        return result;
    } catch (const std::exception&) {
        return nullptr;
    }
}

// Validate imported layouts with the exact codec used by the game editor.
#include "../src/common/controls.h"

extern "C" JNIEXPORT jstring JNICALL
Java_com_thxc_recomp_LayoutFile_normalize(JNIEnv* env, jclass, jstring input) {
    if (!input || env->GetStringLength(input) > 406) return nullptr;
    const char* chars = env->GetStringUTFChars(input, nullptr);
    if (!chars) return nullptr;
    std::string code(chars);
    env->ReleaseStringUTFChars(input, chars);
    controls::Profile profile = controls::DefaultProfile();
    if (!code.empty() && !controls::FromCode(code, profile)) return nullptr;
    return env->NewStringUTF(controls::ToCode(profile).c_str());
}

#include <toml++/toml.hpp>

// Validate a settings document before it can replace a live runtime file.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_thxc_recomp_SettingsImport_validToml(JNIEnv* env, jclass, jbyteArray input) {
    const auto length = env->GetArrayLength(input);
    if (length > 1024 * 1024) return false;
    try {
        std::string text(size_t(length), '\0');
        env->GetByteArrayRegion(input, 0, length, reinterpret_cast<jbyte*>(text.data()));
        if (env->ExceptionCheck() || text.find('\0') != std::string::npos) return false;
        const auto table = toml::parse(text);
        if (table.empty()) return false;
        for (auto&& [key, value] : table) {
            if (value.is_integer()) {
                auto i = value.as_integer()->get();
                if (i < 0 || i > UINT32_MAX) return false;
                if (key == "render_percent" && (i < 50 || i > 200)) return false;
            } else if (!value.is_boolean() && !value.is_string()) return false;
            if (key == "autosave" && !value.is_boolean()) return false;
            if (key == "controls") {
                controls::Profile profile = controls::DefaultProfile();
                if (!value.is_string() || !controls::FromCode(value.as_string()->get(), profile)) return false;
            }
        }
        return true;
    } catch (const std::exception&) {
        return false;
    }
}
