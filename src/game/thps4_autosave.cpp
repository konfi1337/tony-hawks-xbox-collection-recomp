#include "common/autosave.h"

#include <SDL3/SDL_timer.h>

#include <atomic>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <string_view>

#include "app/app.h"
#include "common/qbkey.h"
#include "core/log.h"
#include "kernel/kernel.h"

namespace dispatch { X86Func* Find(uint32_t address); }
namespace game::text { uint32_t LatestLiveScript(); }

namespace {

// The USA Xbox image registers {name pointer, handler} records here.
constexpr uint32_t kScriptNatives = 0x1B2838;
constexpr uint32_t kCareerSaveType = 0xB010F357; // OptionsAndPros
constexpr uint64_t kSettleTimeMs = 600;
constexpr uint64_t kMaxWaitMs = 8000;
constexpr char kSlots[][15] = {"Android Auto A", "Android Auto B"};

std::atomic<bool> enabled{false};
std::atomic<uint64_t> queued_at{0};
std::atomic<uint32_t> win_goal{0};
std::atomic<autosave::Status> status{autosave::Status::Idle};
uint32_t career_mode = 0;
uint32_t save_to_memory_card = 0;
bool natives_checked = false;

bool Mapped(uint32_t address, uint32_t size) {
    return address != 0 && size != 0 && address <= UINT32_MAX - size &&
           mem::IsCommitted(address) && mem::IsCommitted(address + size - 1);
}

bool FindScriptNatives() {
    for (uint32_t entry = kScriptNatives; entry < kScriptNatives + 16384; entry += 8) {
        if (!Mapped(entry, 8)) break;
        const uint32_t name = kernel::R32(entry);
        const uint32_t function = kernel::R32(entry + 4);
        if (name < X86ImageBase || name > X86ImageEnd - 48 || !Mapped(name, 48)) continue;
        const auto* key = static_cast<const char*>(kernel::HostPtr(name));
        const auto* terminator = static_cast<const char*>(std::memchr(key, '\0', 48));
        if (!terminator) continue;
        if (!dispatch::Find(function)) continue;
        const std::string_view native(key, size_t(terminator - key));
        if (native == "GoalManager_WinGoal") win_goal.store(function, std::memory_order_relaxed);
        if (native == "IsCareerMode") career_mode = function;
        if (native == "SaveToMemoryCard") save_to_memory_card = function;
        if (career_mode && save_to_memory_card && win_goal.load(std::memory_order_relaxed)) return true;
    }
    return false;
}

uint32_t PrepareSaveParams(uint32_t address, size_t slot) {
    const uint32_t type = address + 16, name = address + 32, filename = address + 48;
    std::memset(kernel::HostPtr(address), 0, 64);
    kernel::W32(address, type);
    kernel::W32(type, 0x0D); // Checksum component
    kernel::W32(type + 4, QbKey("Type"));
    kernel::W32(type + 8, kCareerSaveType);
    kernel::W32(type + 12, name);
    kernel::W32(name, 3); // String component
    kernel::W32(name + 4, QbKey("Name"));
    kernel::W32(name + 8, filename);
    std::memcpy(kernel::HostPtr(filename), kSlots[slot], sizeof(kSlots[slot]));
    return address;
}

}  // namespace

namespace autosave {

void SetEnabled(bool on) {
    enabled.store(on);
    if (!on) {
        queued_at.store(0);
        status.store(Status::Idle);
    }
}

Status LastStatus() { return status.load(); }

void OnThps4ScriptReturn(uint32_t address, uint32_t result) {
    if ((result & 0xFF) && enabled.load(std::memory_order_relaxed)
        && address == win_goal.load(std::memory_order_relaxed)) {
        queued_at.store(SDL_GetTicks() + kSettleTimeMs);
    }
}

void Pump(X86Context& ctx) {
    if (!enabled.load()) return;
    if (!natives_checked) {
        if (!Mapped(kScriptNatives, 8)) return;
        natives_checked = true;
        if (!FindScriptNatives()) LOGW("THPS4 autosave: career callbacks unavailable");
    }
    if (!career_mode || !save_to_memory_card || !win_goal.load(std::memory_order_relaxed)) {
        status.store(Status::Unavailable);
        return;
    }

    auto scheduled = queued_at.load();
    const auto now = SDL_GetTicks();
    if (!scheduled || now < scheduled) return;
    const auto script = game::text::LatestLiveScript();
    if (!Mapped(script, 0x3A4) || !kernel::R32(script + 0x394) || !kernel::R32(script + 0x3A0)) {
        if (now - scheduled > kMaxWaitMs && queued_at.compare_exchange_strong(scheduled, 0))
            status.store(Status::Failed);
        return;
    }
    if (!queued_at.compare_exchange_strong(scheduled, 0)) return;

    X86Context guest = ctx;
    if (!(kernel::CallGuest(guest, career_mode, {0, script}) & 0xFF)) return;
    if (guest.esp < 128 || !Mapped(guest.esp - 128, 128)) {
        status.store(Status::Failed);
        return;
    }

    const auto marker = app::ExeDir() / "thps4-autosave-slot";
    char last = 0;
    {
        std::ifstream saved_slot(marker);
        saved_slot >> last;
    }
    const size_t slot = last == 'A' ? 1 : 0;
    guest.esp -= 64;
    const uint32_t params = PrepareSaveParams(guest.esp, slot);
    const bool saved = (kernel::CallGuest(guest, save_to_memory_card, {params, script}) & 0xFF) != 0;
    status.store(saved ? Status::Saved : Status::Failed);
    if (!saved) return;

    auto temp = marker;
    temp += ".tmp";
    std::ofstream record(temp, std::ios::trunc);
    record << (slot == 0 ? 'A' : 'B');
    record.close();
    std::error_code ec;
    if (record) std::filesystem::rename(temp, marker, ec);
    LOGI("THPS4 autosave: saved %s", kSlots[slot]);
}

}  // namespace autosave
