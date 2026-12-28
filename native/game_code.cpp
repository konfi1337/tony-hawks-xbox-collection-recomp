#include "game_code.h"

#include <SDL3/SDL_system.h>
#include <dlfcn.h>
#include <filesystem>

#include "core/log.h"
#include "xdk/hle.h"

#ifdef MULTIGAME_THPS4
extern const char kImageSha1[] = "22607a9c6da95813884139e8a20971c4c3d23517";
const uint32_t X86CodeBase = 0x11000;
const uint32_t X86CodeEnd = 0x18E840;
const uint32_t X86ImageBase = 0x10000;
const uint32_t X86ImageEnd = 0x30B280;
const uint32_t X86EntryPoint = 0x103F0F;
const uint32_t X86KernelThunk = 0x18E840;
#elif defined(MULTIGAME_THAW)
extern const char kImageSha1[] = "19dccfbd7851c5e72eab56e1ffc290061d1c6b71";
const uint32_t X86CodeBase = 0x11000;
const uint32_t X86CodeEnd = 0x362524;
const uint32_t X86ImageBase = 0x10000;
const uint32_t X86ImageEnd = 0x52E120;
const uint32_t X86EntryPoint = 0x260612;
const uint32_t X86KernelThunk = 0x362540;
#elif defined(MULTIGAME_THUG)
extern const char kImageSha1[] = "0a694b81011fc07b8249e325c36f2265abc59d89";
extern const char kThugEuropeSha1[] = "9eb7d67d3452dd3f47e62aad3df78a4b64aba820";
const uint32_t X86CodeBase = 0x11000;
const uint32_t X86CodeEnd = 0x37FA54;
const uint32_t X86ImageBase = 0x10000;
const uint32_t X86ImageEnd = 0x382260;
const uint32_t X86EntryPoint = 0x177C54;
const uint32_t X86KernelThunk = 0x208160;
#else
extern const char kImageSha1[] = "ec5d4d231368411e8ac4c0700597b5e8fa28f752";

const uint32_t X86CodeBase = 0x11000;
const uint32_t X86CodeEnd = 0x259AB8;
const uint32_t X86ImageBase = 0x10000;
const uint32_t X86ImageEnd = 0x3C3F20;
const uint32_t X86EntryPoint = 0x1C31E3;
const uint32_t X86KernelThunk = 0x259AC0;
#endif

namespace {
void* module = nullptr;
const X86FuncMapping* mappings = nullptr;
const uint32_t* continuations = nullptr;

void* Required(const char* name) {
    dlerror();
    void* address = dlsym(module, name);
    if (const char* error = dlerror()) LOGE("Code symbol %s: %s", name, error);
    return address;
}

#define STRING_INNER(value) #value
#define STRING(value) STRING_INNER(value)
}

namespace gamecode {

bool Load() {
    const char* storage = SDL_GetAndroidInternalStoragePath();
    if (!storage) return false;
#ifdef MULTIGAME_THPS4
    const auto path = std::filesystem::path(storage) / "thps4" / "libthps4_guest.so";
#elif defined(MULTIGAME_THAW)
    const auto path = std::filesystem::path(storage) / "thaw" / "libthaw_guest.so";
#elif defined(MULTIGAME_THUG)
    const auto path = std::filesystem::path(storage) / "thug" / "libthug_guest.so";
#else
    const auto path = std::filesystem::path(storage) / "libthug2_guest.so";
#endif
    module = dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!module) {
        LOGE("Could not load generated game code: %s", dlerror());
        return false;
    }
    mappings = static_cast<const X86FuncMapping*>(Required("X86FuncMappings"));
    continuations = static_cast<const uint32_t*>(Required("X86Continuations"));
    return mappings && continuations;
}

const X86FuncMapping* Mappings() { return mappings; }
const uint32_t* Continuations() { return continuations; }

}  // namespace gamecode

#define FORWARD_GUEST(symbol, address) \
    X86_FUNC(symbol) { \
        static auto* original = reinterpret_cast<X86Func*>(Required(STRING(symbol))); \
        if (!original) x86_trap(ctx, address, "original function unavailable"); \
        original(ctx, base); \
    }
#define FORWARD_ORIGINAL(name) FORWARD_GUEST(GUEST_ORIG(name), SYM(name))

#ifdef MULTIGAME_THPS4
#include "guest_forwards.h"
#endif

#if SYM(BinkGetSummary)
FORWARD_ORIGINAL(BinkGetSummary)
#endif
#if SYM(BinkDoFrame)
FORWARD_ORIGINAL(BinkDoFrame)
#endif
#if SYM(BinkNextFrame)
FORWARD_ORIGINAL(BinkNextFrame)
#endif
#if SYM(XLaunchNewImageA)
FORWARD_ORIGINAL(XLaunchNewImageA)
#endif
FORWARD_ORIGINAL(Lock2DSurface)
FORWARD_ORIGINAL(D3DDevice_SetLight)
FORWARD_ORIGINAL(D3DDevice_LightEnable)
