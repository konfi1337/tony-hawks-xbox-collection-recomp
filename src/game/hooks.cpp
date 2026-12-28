// THUG2 hooks for default.xbe. A strong definition replaces the recompiled function at that address, for example:
//
// #include "xdk/hle.h"
//
// X86_EXTERN_FUNC(__imp__sub_00012345);
// X86_FUNC(sub_00012345) {
//     __imp__sub_00012345(ctx, base);  // the original
// }
//
// [[hook]] entries in config/game.toml call the functions below (void name(X86Context&, uint8_t*)).
#include <algorithm>
#include <array>
#include <atomic>
#include <cstring>
#include <mutex>
#include <cstdint>

#include "common/balance_cheats.h"

#include "cpu/x86_context.h"
#include "kernel/kernel.h"

// [[hook]] after 001E5718 (or ecx, 0xF0000000) in Lock2DSurface: the title asked for the write combined view of the
// surface (lock flag 0x40). On the Switch that view at 0xF0000000 is not mapped (Horizon maps physical memory once),
// so the pointer is folded onto the same memory at 0x80000000 before it is stored in the D3DLOCKED_RECT. This is the
// only place in the XBE that makes such a pointer (GRAPHICSMODS.md, "write combined pointers").
void Thug2FoldWriteCombined(X86Context& ctx, uint8_t*) {
#ifdef __SWITCH__
    if (ctx.ecx >= 0xF0000000u) ctx.ecx -= 0x70000000u;
#else
    (void)ctx;
#endif
}

// These hooks select the retail balance-reset branches. They leave the
// retail cheat flags alone, so disabling a port option restores the
// behaviour of the cheat settings already present in the user's game.

namespace {
std::atomic<uint32_t> g_balance_mask{};
std::atomic<balance_cheats::CodeStatus> g_code_status{balance_cheats::CodeStatus::Idle};
std::mutex g_code_mutex;
std::array<char, balance_cheats::kMaxCodeLength + 1> g_code{};
thread_local uint32_t g_injected_code = 0;
thread_local uint32_t g_code_frame = 0;
thread_local bool g_code_accepted = false;

bool ForceCheat(const X86Context& ctx, uint32_t flags) {
    return !(ctx.eax & 0xFF) && (g_balance_mask.load(std::memory_order_relaxed) & flags);
}
}  // namespace

void balance_cheats::SetMask(uint32_t mask) {
    g_balance_mask.store(mask, std::memory_order_relaxed);
}

bool Thug2ForceManual(X86Context& ctx, uint8_t*) {
    return ForceCheat(ctx, balance_cheats::Manual | balance_cheats::All);
}

bool Thug2ForceLip(X86Context& ctx, uint8_t*) {
    return ForceCheat(ctx, balance_cheats::Lip | balance_cheats::All);
}

bool Thug2ForceRail(X86Context& ctx, uint8_t*) {
    return ForceCheat(ctx, balance_cheats::Rail | balance_cheats::All);
}

bool Thug2ForceSkitch(X86Context& ctx, uint8_t*) {
    return ForceCheat(ctx, balance_cheats::Skitch | balance_cheats::All);
}

// Preserve the register that the retail path saves before the flag write.
bool ForceWithSavedRegister(X86Context& ctx, uint32_t flag, uint32_t saved) {
    if (!ForceCheat(ctx, flag)) return false;
    ctx.esp -= 4;
    kernel::W32(ctx.esp, saved);
    return true;
}

bool Thug2ForceSpecial(X86Context& ctx, uint8_t*) {
    return ForceWithSavedRegister(ctx, balance_cheats::Special, ctx.edi);
}

bool Thug2ForceMoonVert(X86Context& ctx, uint8_t*) {
    return ForceWithSavedRegister(ctx, balance_cheats::Moon, ctx.edi);
}

bool Thug2ForceMoonGravity(X86Context& ctx, uint8_t*) {
    return ForceWithSavedRegister(ctx, balance_cheats::Moon, ctx.esi);
}

void balance_cheats::SubmitCode(std::string_view code) {
    constexpr std::string_view space = " \t\r\n";
    const auto start = code.find_first_not_of(space);
    if (start == std::string_view::npos) return;
    code = code.substr(start, code.find_last_not_of(space) - start + 1);
    if (code.size() > kMaxCodeLength || std::any_of(code.begin(), code.end(), [](unsigned char c) {
            return c < 32 || c > 126;
        })) return;

    std::scoped_lock lock(g_code_mutex);
    if (Status() == CodeStatus::Pending) return;
    std::copy(code.begin(), code.end(), g_code.begin());
    g_code[code.size()] = '\0';
    g_code_status.store(CodeStatus::Pending);
}

balance_cheats::CodeStatus balance_cheats::Status() {
    return g_code_status.load();
}

void balance_cheats::Pump(X86Context& ctx) {
    if (Status() != CodeStatus::Pending || g_code_frame) return;
    std::array<char, kMaxCodeLength + 1> code;
    {
        std::scoped_lock lock(g_code_mutex);
        if (!g_code[0]) return;
        code = g_code;
        g_code[0] = '\0';
    }

    constexpr uint32_t kGetArray = 0x411E0;
    constexpr uint32_t kCodeArray = 0x75A23DA4;
    constexpr uint32_t kTryCheatString = 0x159370;
    X86Context guest = ctx;
    if (!kernel::R32(0x399D14) || !kernel::CallGuest(guest, kGetArray, {kCodeArray, 0})) {
        g_code_status.store(CodeStatus::NotReady);
        return;
    }

    // Reserve space above the call's argument block for its input string.
    guest.esp -= 64;
    std::memcpy(kernel::HostPtr(guest.esp), code.data(), code.size());
    g_injected_code = guest.esp;
    g_code_accepted = false;
    kernel::CallGuest(guest, kTryCheatString, {0, 0});
    g_code_frame = 0;
    g_injected_code = 0;
    g_code_status.store(g_code_accepted ? CodeStatus::Accepted : CodeStatus::Rejected);
}

// Replace the QB parameter lookup only for an Android-submitted password.
bool Thug2CodeInput(X86Context& ctx, uint8_t*) {
    if (!g_injected_code) return false;
    kernel::W32(ctx.esp + 4, g_injected_code);
    g_injected_code = 0;
    g_code_frame = ctx.esp;
    return true;
}

void Thug2CodeAccepted(X86Context& ctx, uint8_t*) {
    // The handler saves four registers between its input and success hooks.
    if (g_code_frame && ctx.esp + 16 == g_code_frame) g_code_accepted = true;
}
