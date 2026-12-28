#pragma once
#include <dlfcn.h>
#include <jni.h>
#include <android/log.h>
#include <condition_variable>
#include <mutex>
#include "thps3-gles.h"

void thps3::Scene::BeginBatch() { gpu.batch(*this); }
void thps3::Scene::Submit(Point p, Point q, Point r) { gpu.triangle(p,q,r); }

constexpr auto guestName = "libthps3_guest.so";
const uint32_t X86CodeBase = 0x11000, X86CodeEnd = 0x3DE104, X86EntryPoint = 0xEE78B;
static void* module;
// Only the latest complete frame is needed. The guest owns the drawing buffer.
static std::mutex frameMutex;
static std::condition_variable resumeGuest;
static bool paused = false;
static bool pending = false;
static std::array<jint, 5> bounds;
static std::vector<uint32_t> front(640 * 480);
static std::vector<uint32_t> sceneFront(thps3::Scene::width * thps3::Scene::height);
static float displayAspect = 16.f / 9;

static void PublishMenu(thps3::MenuLayer& layer) {
    std::lock_guard lock(frameMutex);
    front.swap(layer.image);
    if (!layer.scene.accelerated) sceneFront.swap(layer.scene.color);
    layer.scene.aspect = displayAspect;
    bounds = layer.hasScore ? std::array<jint, 5>{0, 0, 640, 480}
                            : std::array<jint, 5>{layer.left, layer.top, layer.right, layer.bottom};
    bounds[4]=layer.scene.accelerated;
    pending = true;
}

static void WaitWhilePaused() {
    std::unique_lock lock(frameMutex);
    resumeGuest.wait(lock, [] { return !paused; });
}

extern "C" JNIEXPORT void JNICALL
Java_com_thxc_recomp_Thps3Activity_setPaused(JNIEnv*, jclass, jboolean value) {
    std::lock_guard lock(frameMutex);
    paused = value;
    if (!paused) resumeGuest.notify_one();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_thxc_recomp_Thps3Activity_readFrame(JNIEnv* env, jclass, jintArray pixels, jintArray rect, jintArray scene, jfloat aspect) {
    std::lock_guard lock(frameMutex);
    if (aspect >= 1 && aspect <= 4) displayAspect = aspect;
    if (!pending) return false;
    if (!bounds[4]) env->SetIntArrayRegion(scene, 0, sceneFront.size(), reinterpret_cast<const jint*>(sceneFront.data()));
    if (bounds[2]>bounds[0] && bounds[3]>bounds[1])
        env->SetIntArrayRegion(pixels, 0, front.size(), reinterpret_cast<const jint*>(front.data()));
    env->SetIntArrayRegion(rect, 0, bounds.size(), bounds.data());
    pending = false;
    return true;
}

namespace gamecode {
const X86FuncMapping* Mappings() {
    return static_cast<const X86FuncMapping*>(dlsym(module, "X86FuncMappings"));
}
const uint32_t* Continuations() {
    return static_cast<const uint32_t*>(dlsym(module, "X86Continuations"));
}
}

#define ORIGINAL(symbol) DEFINE_ORIGINAL(symbol)
#define DEFINE_ORIGINAL(symbol) \
    X86_FUNC(symbol) { \
        static auto* fn = reinterpret_cast<X86Func*>(dlsym(module, #symbol)); \
        if (!fn) x86_trap(ctx, 0, "missing guest implementation"); \
        fn(ctx, base); \
    }

static std::string ReadString(JNIEnv* env, jstring input) {
    const char* chars = env->GetStringUTFChars(input, nullptr);
    if (!chars) return {};
    std::string value(chars);
    env->ReleaseStringUTFChars(input, chars);
    return value;
}

static int RunProbe(const std::filesystem::path& image);
extern "C" JNIEXPORT jboolean JNICALL
Java_com_thxc_recomp_Thps3Activity_boot(JNIEnv* env, jclass, jstring dir, jstring image) {
    runDir = ReadString(env, dir);
    module = dlopen((runDir / guestName).c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!module || !gamecode::Mappings() || !gamecode::Continuations()) return false;
    setenv("THPS3_TRACE_GPU", "1", 1);
    setenv("THPS3_SKIP_MOVIES", "1", 1);
    return RunProbe(ReadString(env, image)) == 0;
}
