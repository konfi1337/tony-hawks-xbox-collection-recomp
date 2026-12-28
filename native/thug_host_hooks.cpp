#include <atomic>
#include <chrono>
#include <cstring>
#include <filesystem>
#include <fstream>

#include "app/app.h"
#include "common/autosave.h"
#include "common/balance_cheats.h"
#include "kernel/kernel.h"

// Experimental implementation for the supported THUG executable. A complete
// save/load cycle must still be verified on a device.
namespace {
constexpr uint32_t kCareerMode = 0x129B90;
constexpr uint32_t kSaveToMemoryCard = 0x1256D0;
constexpr uint32_t kGameState = 0x2FD168;
constexpr uint32_t kCareerType = 0xB010F357;
constexpr char kSaveSlots[][15] = {"Android Auto A", "Android Auto B"};
std::atomic<bool> save_enabled{false};
std::atomic<int64_t> save_due_ms{0};
std::atomic<autosave::Status> save_status{autosave::Status::Idle};
thread_local uint32_t save_name = 0;

int64_t NowMs() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}
}

void autosave::SetEnabled(bool enabled) {
    save_enabled.store(enabled);
    if (!enabled) {
        save_due_ms.store(0);
        save_status.store(Status::Idle);
    }
}

autosave::Status autosave::LastStatus() { return save_status.load(); }

void ThugQueueAutosave(X86Context& ctx, uint8_t*) {
    if (save_enabled.load() && !save_name && (ctx.eax & 0xFF))
        save_due_ms.store(NowMs() + 600);
}

bool ThugAutosaveArguments(X86Context& ctx, uint8_t*) {
    if (!save_name) return false;
    kernel::W32(ctx.esp + 0x0C, kCareerType);
    kernel::W32(ctx.esp + 0x1C, save_name);
    kernel::W32(ctx.esp + 0x24, 0);
    return true;
}

void autosave::Pump(X86Context& ctx) {
    if (!save_enabled.load() || save_name) return;
    auto due = save_due_ms.load();
    if (!due || NowMs() < due || !save_due_ms.compare_exchange_strong(due, 0)) return;
    if (!kernel::R32(kGameState) || ctx.esp < 64 ||
        !mem::IsCommitted(ctx.esp - 64) || !mem::IsCommitted(ctx.esp - 1)) {
        save_status.store(Status::Failed);
        return;
    }
    X86Context guest = ctx;
    if (!(kernel::CallGuest(guest, kCareerMode, {0, 0}) & 0xFF)) return;
    const auto marker = app::ExeDir() / "thug-autosave-slot";
    char last = 0;
    { std::ifstream input(marker); input >> last; }
    const size_t slot = last == 'A' ? 1 : 0;
    guest.esp -= 32;
    std::memcpy(kernel::HostPtr(guest.esp), kSaveSlots[slot], sizeof(kSaveSlots[slot]));
    save_name = guest.esp;
    const bool saved = (kernel::CallGuest(guest, kSaveToMemoryCard, {0, 0}) & 0xFF) != 0;
    save_name = 0;
    save_status.store(saved ? Status::Saved : Status::Failed);
    if (!saved) return;
    auto temp = marker;
    temp += ".tmp";
    std::ofstream output(temp, std::ios::trunc);
    output << (slot == 0 ? 'A' : 'B');
    output.close();
    std::error_code ec;
    if (output) std::filesystem::rename(temp, marker, ec);
    if (!output || ec) LOGW("THUG autosave: failed to update slot marker");
}

namespace {
std::atomic<uint32_t> cheat_mask{};

bool Force(const X86Context& ctx, uint32_t flags) {
    return !(ctx.eax & 0xFF) && (cheat_mask.load(std::memory_order_relaxed) & flags);
}

bool ForceWithSavedRegister(X86Context& ctx, uint32_t flag, uint32_t saved) {
    if (!Force(ctx, flag)) return false;
    ctx.esp -= 4;
    kernel::W32(ctx.esp, saved);
    return true;
}
}

void balance_cheats::SetMask(uint32_t mask) { cheat_mask.store(mask, std::memory_order_relaxed); }
void balance_cheats::Pump(X86Context&) {}

bool ThugForceManual(X86Context& ctx, uint8_t*) {
    return Force(ctx, balance_cheats::Manual | balance_cheats::All);
}

bool ThugForceLip(X86Context& ctx, uint8_t*) {
    return Force(ctx, balance_cheats::Lip | balance_cheats::All);
}

bool ThugForceRail(X86Context& ctx, uint8_t*) {
    return Force(ctx, balance_cheats::Rail | balance_cheats::All);
}

bool ThugForceSkitch(X86Context& ctx, uint8_t*) {
    return Force(ctx, balance_cheats::Skitch | balance_cheats::All);
}

// These retail effects restore the register saved by the reporting block.
bool ThugForceSpecial(X86Context& ctx, uint8_t*) {
    return ForceWithSavedRegister(ctx, balance_cheats::Special, ctx.edi);
}

bool ThugForceMoon(X86Context& ctx, uint8_t*) {
    return ForceWithSavedRegister(ctx, balance_cheats::Moon, ctx.esi);
}
