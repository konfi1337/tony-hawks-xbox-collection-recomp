#include "common/autosave.h"

#include <atomic>
#include <filesystem>
#include <fstream>

#include "app/app.h"
#include "core/log.h"
#include "kernel/kernel.h"

namespace {

constexpr uint32_t kIsCareerMode = 0x166B30;
constexpr uint32_t kSaveToMemoryCard = 0x160810;
constexpr uint32_t kStorySkaterType = 0xB010F357;  // QB key for OptionsAndPros
constexpr uint32_t kGameMode = 0x399D04;
constexpr uint32_t kSkateModule = 0x399D14;
constexpr uint32_t kMemoryCardManager = 0x3A0BE0;
constexpr uint32_t kSaveOutOfSpace = 0x39A470;

constexpr char kSlots[][15] = {"Android Auto A", "Android Auto B"};
std::atomic<bool> g_enabled{false};
std::atomic<bool> g_pending{false};
std::atomic<autosave::Status> g_status{autosave::Status::Idle};
thread_local uint32_t g_save_name = 0;

}  // namespace

void autosave::SetEnabled(bool enabled) {
    g_enabled.store(enabled);
    if (!enabled) {
        g_pending.store(false);
        g_status.store(Status::Idle);
    }
}

autosave::Status autosave::LastStatus() {
    return g_status.load();
}

// Hooks run as the game records a goal or updates the story chapter. The
// writer runs at the next frame boundary, after the script finishes its update.
void Thug2QueueAutosave(X86Context&, uint8_t*) {
    if (g_enabled.load() && !g_save_name) g_pending.store(true);
}

void autosave::Pump(X86Context& ctx) {
    if (g_save_name || !g_enabled.load() || !g_pending.exchange(false)) return;
    if (!kernel::R32(kGameMode) || !kernel::R32(kSkateModule) || !kernel::R32(kMemoryCardManager)) return;

    X86Context guest = ctx;
    if (!(kernel::CallGuest(guest, kIsCareerMode, {0, 0}) & 0xFF)) return;

    // Alternate two real Xbox save slots. Only advance after the game's writer
    // has written and closed its file successfully.
    const auto marker = app::ExeDir() / "autosave-slot";
    char last = 0;
    {
        std::ifstream record(marker);
        record >> last;
    }
    const size_t slot = last == 'A' ? 1 : 0;
    guest.esp -= 32;
    std::memcpy(kernel::HostPtr(guest.esp), kSlots[slot], sizeof(kSlots[slot]));
    g_save_name = guest.esp;
    const bool saved = (kernel::CallGuest(guest, kSaveToMemoryCard, {0, 0}) & 0xFF) != 0;
    g_save_name = 0;
    g_status.store(saved ? Status::Saved : Status::Failed);
    if (!saved) {
        LOGI("autosave: Xbox writer could not save %s", kSlots[slot]);
        return;
    }

    auto temp = marker;
    temp += ".tmp";
    std::ofstream record(temp, std::ios::trunc);
    record << (slot == 0 ? 'A' : 'B');
    record.close();
    std::error_code ec;
    if (record) std::filesystem::rename(temp, marker, ec);
    if (!record || ec) LOGI("autosave: could not record which slot was saved");
    LOGI("autosave: saved %s", kSlots[slot]);
}

// Skip reading the three QB arguments only for a port-owned save request.
bool Thug2AutosaveArguments(X86Context& ctx, uint8_t*) {
    if (!g_save_name) return false;
    kernel::W32(ctx.esp + 0x0C, kStorySkaterType);
    kernel::W32(ctx.esp + 0x20, g_save_name);
    kernel::W32(ctx.esp + 0x24, 0);  // savevaultdata
    kernel::G<uint8_t>(kSaveOutOfSpace) = 0;
    return true;
}
