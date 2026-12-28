#include <atomic>
#include <chrono>
#include <cstring>
#include <filesystem>
#include <fstream>

#include "app/app.h"
#include "common/qbkey.h"
#include "kernel/memory.h"

#include "common/autosave.h"
#include "common/balance_cheats.h"
#include "kernel/kernel.h"

// The checked XDK 5849 revision uses these retail natives.
namespace {
constexpr uint32_t kThawGameState = 0x489CF8;
constexpr uint32_t kThawCareer = 0x1C0560;
constexpr uint32_t kThawModeParams = 0x489790;
constexpr uint32_t kThawSave = 0x1CB4C0;
constexpr uint32_t kThawSaveScopeOpen = 0x1C84C0;
constexpr uint32_t kThawSaveScopeClose = 0x1C85E0;
constexpr char kThawSlots[][15] = {"Android Auto A", "Android Auto B"};
std::atomic<bool> thaw_save_enabled{false};
std::atomic<int64_t> thaw_save_due{0};
std::atomic<autosave::Status> thaw_save_status{autosave::Status::Idle};
thread_local bool thaw_saving = false;
thread_local int thaw_last_slot = -1;
thread_local unsigned thaw_retries = 0;

struct ThawSavingGuard {
    ThawSavingGuard() { thaw_saving = true; }
    ~ThawSavingGuard() { thaw_saving = false; }
};

// Retail creates temporary QB pools around saves outside game state 5.
// State 4 needs the same scope before building the script parameters.
struct ThawSaveScope {
    X86Context context;
    explicit ThawSaveScope(const X86Context& ctx) : context(ctx) {
        context.eax = 0;
        kernel::CallGuest(context, kThawSaveScopeOpen, {0});
    }
    ~ThawSaveScope() { kernel::CallGuest(context, kThawSaveScopeClose, {0}); }
    ThawSaveScope(const ThawSaveScope&) = delete;
    ThawSaveScope& operator=(const ThawSaveScope&) = delete;
};

int64_t ThawNowMs() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}
}

void autosave::SetEnabled(bool enabled) {
    thaw_save_enabled.store(enabled);
    if (!enabled) {
        thaw_save_due.store(0);
        thaw_save_status.store(Status::Idle);
    }
}

autosave::Status autosave::LastStatus() { return thaw_save_status.load(); }

// The hook runs after GoalManager_WinGoal returns its success flag in AL.
void ThawQueueAutosave(X86Context& ctx, uint8_t*) {
    if ((ctx.eax & 0xFF) && thaw_save_enabled.load() && !thaw_saving) {
        thaw_retries = 0;
        thaw_save_due.store(ThawNowMs() + 600);
    }
}

void autosave::Pump(X86Context& ctx) {
    if (!thaw_save_enabled.load() || thaw_saving) return;
    auto due = thaw_save_due.load();
    if (!due || ThawNowMs() < due || !thaw_save_due.compare_exchange_strong(due, 0)) return;
    if (ctx.esp < 768 || !mem::IsCommitted(ctx.esp - 768) || !mem::IsCommitted(ctx.esp - 1)) {
        thaw_save_status.store(Status::Failed);
        return;
    }
    // State 4 selects the retail story-save branch. The career native also
    // reads the global mode parameters, which can be absent during boot.
    if (kernel::R32(kThawGameState) != 4) return;
    const uint32_t mode = kernel::R32(kThawModeParams);
    if (!mode || !mem::IsCommitted(mode + 4) || !mem::IsCommitted(mode + 7)) return;
    X86Context guest = ctx;
    if (!(kernel::CallGuest(guest, kThawCareer, {0, 0}) & 0xFF)) return;
    guest = ctx;
    const auto marker = app::ExeDir() / "thaw-autosave-slot";
    if (thaw_last_slot < 0) {
        char last = 0;
        { std::ifstream input(marker); input >> last; }
        thaw_last_slot = last == 'A' ? 0 : last == 'B' ? 1 : 2;
    }
    const size_t slot = thaw_last_slot == 0 ? 1 : 0;
    bool saved;
    {
        ThawSavingGuard guard;
        ThawSaveScope scope(ctx);
        guest.esp -= 160;
        const uint32_t params = guest.esp, type = params + 16, name = params + 32, text = params + 48;
        std::memset(kernel::HostPtr(params), 0, 80);
        kernel::W32(params + 4, type);
        kernel::W32(type, 0x1A00);
        kernel::W32(type + 4, QbKey("Type"));
        kernel::W32(type + 8, 0xB010F357);
        kernel::W32(type + 12, name);
        kernel::W32(name, 0x0600);
        kernel::W32(name + 4, QbKey("Name"));
        kernel::W32(name + 8, text);
        std::memcpy(kernel::HostPtr(text), kThawSlots[slot], sizeof(kThawSlots[slot]));
        saved = (kernel::CallGuest(guest, kThawSave, {params, 0}) & 0xFF) != 0;
    }
    thaw_save_status.store(saved ? Status::Saved : Status::Failed);
    if (!saved) {
        if (thaw_save_enabled.load() && ++thaw_retries < 3) {
            int64_t empty = 0;
            thaw_save_due.compare_exchange_strong(empty, ThawNowMs() + 1000);
        } else {
            thaw_retries = 0;
        }
        return;
    }
    thaw_retries = 0;
    thaw_last_slot = int(slot);
    auto temp = marker;
    temp += ".tmp";
    std::ofstream output(temp, std::ios::trunc);
    output << (slot == 0 ? 'A' : 'B');
    output.close();
    std::error_code ec;
    if (output) std::filesystem::rename(temp, marker, ec);
    if (!output || ec) LOGW("THAW autosave: failed to update slot marker");
    LOGI("THAW autosave: saved %s", kThawSlots[slot]);
}

namespace {
using namespace balance_cheats;

std::atomic<uint32_t> cheat_mask{};
std::atomic<uint32_t> reported{};
constexpr uint32_t kMoonSuppressed = 1u << 7;

void Report(uint32_t flag, const char* name, bool suppressed = false) {
    if (!(reported.load(std::memory_order_relaxed) & flag) &&
        !(reported.fetch_or(flag, std::memory_order_relaxed) & flag))
        LOGI("THAW cheat %s: %s", suppressed ? "suppressed" : "active", name);
}

bool Force(const X86Context& ctx, Flag flag, const char* name) {
    if ((ctx.eax & 0xFF) || !(cheat_mask.load(std::memory_order_relaxed) & flag)) return false;
    Report(flag, name);
    return true;
}
}

void balance_cheats::SetMask(uint32_t mask) {
    const auto previous = cheat_mask.exchange(mask, std::memory_order_relaxed);
    if (previous != mask) {
        reported.store(0, std::memory_order_relaxed);
        LOGI("THAW cheat settings: manual=%d lip=%d rail=%d skitch=%d all=%d special=%d moon=%d",
             bool(mask & Manual), bool(mask & Lip), bool(mask & Rail), bool(mask & Skitch),
             bool(mask & All), bool(mask & Special), bool(mask & Moon));
    }
}
void balance_cheats::Pump(X86Context&) {}

void ThawCenterBalance(X86Context& ctx, uint8_t*) {
    const uint32_t mask = cheat_mask.load(std::memory_order_relaxed);
    if (!(mask & (All | Manual | Lip | Rail | Skitch))) return;

    // ESI is the balance state. The same mode checksums select the game's
    // normal bail behavior immediately after this hook.
    const uint32_t mode = kernel::R32(kernel::R32(ctx.esi + 0x08) + 0x18);
    Flag flag;
    const char* name;
    switch (mode) {
        case 0xEF24413B:  // manual
        case 0x0AC90769:  // nosemanual
            flag = Manual;
            name = "manual";
            break;
        case 0xA549B57B:  // lip
            flag = Lip;
            name = "lip";
            break;
        case 0x255ED86F:  // grind
        case 0x8D10119D:  // slide
            flag = Rail;
            name = "rail";
            break;
        case 0x3506CE64:  // skitch
            flag = Skitch;
            name = "skitch";
            break;
        default: return;
    }
    if (!(mask & (All | flag))) return;

    // The following retail comparison and HUD read the centered lean.
    // Clear the accumulated velocity so it starts from zero too.
    kernel::W32(ctx.esi + 0x30, 0);
    kernel::W32(ctx.esi + 0x34, 0);
    Report(flag, name);
}

bool ThawForceSpecial(X86Context& ctx, uint8_t*) {
    return Force(ctx, Special, "special");
}

void ThawFilterMoon(X86Context& ctx, uint8_t*) {
    if (!(ctx.eax & 0xFF) || (cheat_mask.load(std::memory_order_relaxed) & Moon)) return;
    // The following retail TEST reads AL, leaving the career profile intact.
    ctx.eax &= 0xFFFFFF00;
    Report(kMoonSuppressed, "moon gravity", true);
}

bool ThawForceMoon(X86Context& ctx, uint8_t*) {
    return Force(ctx, Moon, "moon gravity");
}

bool ThawForceMoonMultiplier(X86Context& ctx, uint8_t*) {
    if (!Force(ctx, Moon, "moon gravity")) return false;
    // The effect's first call expects the retail physics script checksum.
    ctx.ecx = 0x6775E538;
    return true;
}
