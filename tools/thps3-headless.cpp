// THPS3 menu runtime shared by the Linux probe and Android.
#include <array>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <fstream>
#include <thread>

#include "app/app.h"
#include "common/mymusic.h"
#include "core/input.h"
#include "core/log.h"
#include "cpu/x86_ops.h"
#include "friendplay.h"
#include "game_code.h"
#include "kernel/crypto.h"
#include "kernel/kernel.h"
#include "kernel/memory.h"
#include "watchdog.h"
#include "xbox_image.h"
#include "thps3-menu.h"
#include "harness.h"

const app::GameInfo app::kGame{
    .title = L"Tony Hawk’s Pro Skater 3",
    .short_title = L"THPS3",
    .name = L"THPS3",
    .log = "thps3",
    .settings = "thps3.toml",
};

static std::filesystem::path runDir;
#ifdef __ANDROID__
#include "thps3-android.h"
#else
#define ORIGINAL(symbol) X86_FUNC(symbol)
namespace gamecode {
const X86FuncMapping* Mappings() { return X86FuncMappings; }
const uint32_t* Continuations() { return X86Continuations; }
}

#endif

#include "thps3-input.h"
#include "thps3-cheats.h"

static thps3::MenuLayer menu;
#include "thps3-autosave.h"
#ifdef __ANDROID__
// Career starts a loading worker that also submits DMA and swaps. Only the
// original producer owns the EGL context, scene batches and HUD buffer.
static bool DisplayThread() {
    static const auto owner = std::this_thread::get_id();
    return owner == std::this_thread::get_id();
}
#endif

// European perspective camera update calls FC2D2 for the view matrix,
// then FB64B for the six visibility planes and eight frustum corners.
// Widen only that second calculation. Scene::Raster handles projection.
ORIGINAL(__imp__sub_000FB64B);
X86_FUNC(sub_000FB64B) {
#ifdef __ANDROID__
    if (!DisplayThread()) {
        __imp__sub_000FB64B(ctx, base);
        return;
    }
#endif
    const uint32_t windowX = kernel::R32(ctx.esp + 4) + 0x68;
    const uint32_t saved = kernel::R32(windowX);
    const float scale = std::max(1.f, menu.scene.aspect * 0.75f);
    kernel::W32(windowX, std::bit_cast<uint32_t>(std::bit_cast<float>(saved) * scale));
    __imp__sub_000FB64B(ctx, base);
    kernel::W32(windowX, saved);
}

ORIGINAL(__imp__sub_0018DF10);
X86_FUNC(sub_0018DF10) {
    __imp__sub_0018DF10(ctx, base);
    // XDK 4039 SetVerticalBlankCallback (189C80) writes device + 25AC.
    // The title's 16740 callback increments the two 64-bit counters used
    // by the script clock. The diagnostic display has no interrupt source.
    if (std::getenv("THPS3_TRACE_GPU")) {
        const uint32_t device = kernel::R32(0x19A440);
        if (device && kernel::R32(device + 0x25AC) == 0x16740) {
            LOG_FIRST(1, "THPS3: delivering VBlank on display swap");
            kernel::CallGuest(ctx, 0x16740, {0});
        }
    }
#ifdef __ANDROID__
    if (!DisplayThread()) {
        static thread_local bool reported=false;
        if (!reported) {
            __android_log_print(ANDROID_LOG_INFO,"THPS3","Loading swap skipped on secondary thread");
            reported=true;
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(16));
        return;
    }
#endif
    const auto frame = ++harness::g_frames;
    autosave::Pump(ctx);
    if (frame % 300 == 0) {
        LOGI("THPS3 live frame %lu: %u quads, %u triangles, score=%d",
             static_cast<unsigned long>(frame), menu.quads, menu.scene.triangles, menu.hasScore);
#ifdef __ANDROID__
        __android_log_print(ANDROID_LOG_INFO, "THPS3", "frame=%lu triangles=%u score=%d gpu=%d",
                            static_cast<unsigned long>(frame), menu.scene.triangles, menu.hasScore, menu.scene.accelerated);
#endif
    }
    if (menu.quads || menu.scene.triangles) {
#ifdef __ANDROID__
        if (!menu.scene.accelerated || thps3::gpu.present(menu.scene.aspect))
            PublishMenu(menu);
#else
        if (frame % 30 == 0 && std::getenv("THPS3_DUMP_FRAMES")) {
            LOGI("THPS3 capture %lu: score=%d", static_cast<unsigned long>(frame), menu.hasScore);
            LOGI("THPS3 scene: %u triangles", menu.scene.triangles);
            std::ofstream view(runDir / ("scene-" + std::to_string(frame) + ".ppm"), std::ios::binary);
            view << "P6\n" << menu.scene.width << " " << menu.scene.height << "\n255\n";
            for (auto color : menu.scene.color) {
                view.put(color >> 16);
                view.put(color >> 8);
                view.put(color);
            }
            std::ofstream file(runDir / ("frame-" + std::to_string(frame) + ".ppm"), std::ios::binary);
            file << "P6\n640 480\n255\n";
            for (auto color : menu.image) {
                file.put(color >> 16);
                file.put(color >> 8);
                file.put(color);
            }
        }
#endif
        menu.Clear();
    }
#ifdef __ANDROID__
    WaitWhilePaused();
    menu.scene.accelerated=thps3::gpu.begin();
    if (!menu.scene.accelerated) menu.scene.Clear();
#endif
    using namespace std::chrono;
    static thread_local auto next = steady_clock::now();
    next = std::max(next + microseconds(16667), steady_clock::now());
    std::this_thread::sleep_until(next);
}

// XDK 4039 XMountUtilityDrive, matching the runtime's directory-backed XAPI mount.
X86_FUNC(sub_000EC220) {
    const bool mounted = kernel::CreateSymbolicLink("\\??\\Z:", "\\Device\\Harddisk0\\Partition5");
    kernel::Return(ctx, mounted, 1);
}

// Diagnostic only. Shadow registers allow startup tracing without a hardware GPU.
ORIGINAL(__imp__sub_001DE029);
X86_FUNC(sub_001DE029) {
    if (std::getenv("THPS3_TRACE_GPU")) {
        static const bool mapped = mem::Commit(0xFED00000, 0x1000) &&
                                   mem::Commit(0xFEF00000, 0x1000) &&
                                   mem::Commit(0xFEC00000, 0x1000) &&
                                   mem::Commit(0xFE800000, 0x80000) &&
                                   mem::Commit(0xFD000000, 0x801000);
        if (!mapped) std::abort();
        kernel::W32(0xFE820010, 0x80); // Audio FIFO space polled at 1A0448.
        kernel::W32(0xFEC00130, 0x100); // Codec ready bit tested at 1A1625.
    }
    __imp__sub_001DE029(ctx, base);
}

ORIGINAL(__imp__sub_0018F9C0);
X86_FUNC(sub_0018F9C0) {
    const uint32_t device = ctx.ecx;
    const uint32_t flags = kernel::R32(device + 8);
    if (!std::getenv("THPS3_TRACE_GPU") || (flags & 0x2000) || kernel::R32(0x1971A0)) {
        __imp__sub_0018F9C0(ctx, base);
        return;
    }
    // The guest waits at 18FA00 for bit 16 to clear before writing DMA PUT.
    const uint32_t cursor = kernel::R32(device + ((flags & 4) ? 0x4D4 : 0));
    const uint32_t channel = kernel::R32(device + 0x23E4);
    // The guest wraps the 512 KiB ring using a jump packet at the end of the last segment.
#ifdef __ANDROID__
    // Keep advancing the shared ring for loading frames so the display
    // thread never replays their packets when gameplay resumes.
    static std::mutex ring;
    std::lock_guard guard(ring);
    static const uint32_t firstCursor = cursor;
    static uint32_t previous = cursor;
    if (DisplayThread()) {
#else
    static thread_local const uint32_t firstCursor = cursor;
    static thread_local uint32_t previous = cursor;
#endif
    if (cursor < previous) {
        menu.Consume(previous, firstCursor + 0x80000);
        previous = firstCursor;
    }
    menu.Consume(previous, cursor);
#ifdef __ANDROID__
    }
#endif
    previous = cursor;
    LOG_FIRST(4, "THPS3 trace: DMA channel %08X cursor %08X", channel, cursor);
    kernel::W32(channel + 0x40, cursor & 0x03FFFFFF);
    kernel::W32(channel + 0x44, cursor & 0x03FFFFFF); // Simulate GET for tracing only.
    kernel::W32(device + 0x2C, cursor);
    const uint32_t fence = kernel::R32(device + 0x34);
    if (fence >= mem::kContiguousBase && fence < mem::kContiguousBase + mem::kPhysicalSize)
        kernel::W32(fence, kernel::R32(device + 0x30));
    kernel::Return(ctx, 0, 0);
}

// A plain memory write keeps the interrupt bit set and recursively re-enters
// the handler at 1917DB. The trace has no GPU to raise interrupts.
ORIGINAL(__imp__sub_001951EC);
X86_FUNC(sub_001951EC) {
    if (std::getenv("THPS3_TRACE_GPU") && kernel::R32(ctx.ecx) == 0xFD000000)
        kernel::W32(0xFD400100, 0);
    __imp__sub_001951EC(ctx, base);
}

// With no consumer, expose the idle FIFO state tested at 191FE8.
ORIGINAL(__imp__sub_00191FE2);
X86_FUNC(sub_00191FE2) {
    if (std::getenv("THPS3_TRACE_GPU") && kernel::R32(ctx.ecx) == 0xFD000000) {
        kernel::W32(0xFD003214, kernel::R32(0xFD003214) | 0x10);
        kernel::W32(0xFD002400, kernel::R32(0xFD002400) | 0x10);
        kernel::W32(0xFD003220, kernel::R32(0xFD003220) & ~0x10u);
    }
    __imp__sub_00191FE2(ctx, base);
}

ORIGINAL(__imp__sub_00189CA0);
X86_FUNC(sub_00189CA0) {
    if (!std::getenv("THPS3_TRACE_GPU")) {
        __imp__sub_00189CA0(ctx, base);
        return;
    }
    LOG_FIRST(1, "THPS3 trace: simulating display event at device + 25B0");
    std::this_thread::sleep_for(std::chrono::milliseconds(16));
    kernel::Return(ctx, 0, 0);
}

ORIGINAL(__imp__sub_0019C14C);
X86_FUNC(sub_0019C14C) {
    const uint32_t output = kernel::R32(ctx.esp + 8);
    __imp__sub_0019C14C(ctx, base);
    LOG_FIRST(1, "THPS3 DirectSoundCreate: HRESULT %08X interface %08X", ctx.eax,
              output ? kernel::R32(output) : 0);
}

// The reset at 1A18BD requires hardware to clear bit 1 before the first read.
ORIGINAL(__imp__sub_001A18A0);
X86_FUNC(sub_001A18A0) {
    if (!std::getenv("THPS3_TRACE_GPU")) {
        __imp__sub_001A18A0(ctx, base);
        return;
    }
    LOG_FIRST(1, "THPS3 trace: skipping audio channel reset, no audio output");
    kernel::Return(ctx, 0, 0);
}

// The silent probe has no APU interrupt to release a pending voice at 19DAAD.
ORIGINAL(__imp__sub_0019DAA2);
X86_FUNC(sub_0019DAA2) {
    if (std::getenv("THPS3_TRACE_GPU")) {
        const uint32_t state = kernel::R32(ctx.ecx + 0x90);
        if ((state & 0x10000001) == 0x10000001) {
            LOG_FIRST(4, "THPS3 trace: completing silent audio wait %08X", state);
            kernel::W32(ctx.ecx + 0x90, state & ~0x10000000u);
        }
    }
    __imp__sub_0019DAA2(ctx, base);
}

ORIGINAL(__imp__sub_00067440);
X86_FUNC(sub_00067440) {
    if (!std::getenv("THPS3_SKIP_MOVIES")) {
        __imp__sub_00067440(ctx, base);
        return;
    }
    LOG_FIRST(8, "THPS3 trace: skipping movie %s", kernel::ReadCString(kernel::R32(ctx.esp + 4), 128).c_str());
    kernel::Return(ctx, 0, 0);
}

// The probe supplies the hooks normally provided by the Android host.
void mymusic::NoteGameWadRead(uint32_t) {}
void watchdog::Beat() {}
bool friendplay::Playing() { return false; }
void friendplay::Frame(const input::Pad&) {}
namespace input {
Pad RealPoll(int port) { return Poll(port); }
}

#ifndef __ANDROID__
static int RunProbe(const std::filesystem::path& image);
int main(int argc, char** argv) {
    if (argc != 2) {
        std::fprintf(stderr, "usage: thps3-headless <matching Xbox ISO or XISO>\n");
        return 2;
    }

    runDir = std::filesystem::canonical("/proc/self/exe").parent_path();
    return RunProbe(argv[1]);
}
#endif

static int RunProbe(const std::filesystem::path& image) {
    auto disc = std::make_unique<kernel::Disc>();
    std::vector<uint8_t> xbe;
    std::string error;
    if (!xbox_image::ReadGame(*disc, image, xbe, error)) {
        std::fprintf(stderr, "%s\n", error.c_str());
        return 1;
    }
    constexpr std::array<uint8_t, 20> expected{
        0x2f, 0x6d, 0x23, 0xfe, 0xf2, 0x35, 0x8d, 0x8c, 0xa9, 0x04,
        0x07, 0x38, 0xe2, 0x59, 0x94, 0x96, 0xa9, 0x15, 0x74, 0xf3,
    };
    alignas(uint64_t) uint8_t hash_context[116]{};
    std::array<uint8_t, 20> actual{};
    crypto::ShaInit(hash_context);
    crypto::ShaUpdate(hash_context, xbe.data(), xbe.size());
    crypto::ShaFinal(hash_context, actual.data());
    if (actual != expected) {
        std::fprintf(stderr, "default.xbe does not match the THPS3 European profile\n");
        return 1;
    }
    kernel::MountDisc(std::move(disc));

    logx::Init((runDir / "logs").string(), app::kGame.log);
    if (!kernel::Boot(std::move(xbe), "default.xbe", (runDir / "disc").string(), (runDir / "hdd").string()))
        return 1;
#ifdef __ANDROID__
    return 0;
#else
    for (;;) {
        std::this_thread::sleep_for(std::chrono::seconds(1));
        logx::Flush();
    }
#endif
}
