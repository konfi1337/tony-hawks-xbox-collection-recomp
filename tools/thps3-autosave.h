#pragma once
#include <atomic>
#include "common/autosave.h"

// Only the European XDK 4039 build accepted by RunProbe. The retail writer
// always constructs "/Options and Pros", ignoring the script's Name argument.
// Redirect the local name before the Xbox directory is opened, never a global
// string or a manual request. Loading uses the matching retail reader.
namespace dispatch { X86Func* Find(uint32_t); }
namespace thps3save {
static std::atomic<bool> enabled{false};
static std::atomic<unsigned> delay{0};
static std::atomic<unsigned> retries{0};
static std::atomic<int> restore{-1};
static std::atomic<autosave::Status> status{autosave::Status::Idle};
static thread_local const char* slot = nullptr;
static thread_local bool redirected = false;
static constexpr const char* slots[] = {"/Android Auto A", "/Android Auto B"};
static constexpr uint32_t kCareer = 0x32560, kSave = 0x284C0, kLoad = 0x28D90;

static bool Redirect(X86Context& ctx) {
    auto* name = static_cast<char*>(kernel::HostPtr(kernel::R32(ctx.esp + 4)));
    if (std::memcmp(name, "/Options and Pros", sizeof("/Options and Pros")) != 0) {
        kernel::Return(ctx, 0, 2);
        return false;
    }
    std::strcpy(name, slot);
    redirected = true;
    return true;
}
}

ORIGINAL(__imp__sub_00011C40);
X86_FUNC(sub_00011C40) {
    if (thps3save::slot && kernel::R32(ctx.esp) == 0x28B4B && !thps3save::Redirect(ctx)) return;
    __imp__sub_00011C40(ctx, base);
}
ORIGINAL(__imp__sub_00011D30);
X86_FUNC(sub_00011D30) {
    if (thps3save::slot && kernel::R32(ctx.esp) == 0x28F30 && !thps3save::Redirect(ctx)) return;
    __imp__sub_00011D30(ctx, base);
}

// These two script parameter lookups use thiscall and pop three arguments.
ORIGINAL(__imp__sub_0009D8D0);
X86_FUNC(sub_0009D8D0) {
    if (thps3save::slot && (kernel::R32(ctx.esp) == 0x28519 || kernel::R32(ctx.esp) == 0x28DE3)) {
        kernel::Return(ctx, 0, 3);  // leave the optional Name at its default
        return;
    }
    __imp__sub_0009D8D0(ctx, base);
}
ORIGINAL(__imp__sub_0009CAB0);
X86_FUNC(sub_0009CAB0) {
    if (thps3save::slot && (kernel::R32(ctx.esp) == 0x2852F || kernel::R32(ctx.esp) == 0x28DF9)) {
        kernel::W32(kernel::R32(ctx.esp + 8), 0xB010F357);  // OptionsAndPros
        kernel::Return(ctx, 1, 3);
        return;
    }
    __imp__sub_0009CAB0(ctx, base);
}

// SetGoal and the score-goal path converge on the same retail bit setter.
// Queue only a new bit. Give the goal script time to finish granting rewards.
ORIGINAL(__imp__sub_000CD560);
X86_FUNC(sub_000CD560) {
    using namespace thps3save;
    uint32_t word = 0, mask = 0;
    if (enabled && !slot && (kernel::R32(ctx.esp) == 0x31B34 || kernel::R32(ctx.esp) == 0xB605E)) {
        uint32_t goal = kernel::R32(ctx.esp + 4), level = kernel::R32(ctx.ecx + 0x138);
        if (goal < 64 && level < 32 && kernel::R32(ctx.esp + 8) == UINT32_MAX) {
            word = ctx.ecx + 4 + 8 * level + 4 * (goal / 32);
            mask = (1u << (goal % 32)) & ~kernel::R32(word);
        }
    }
    __imp__sub_000CD560(ctx, base);
    if (mask && (kernel::R32(word) & mask) && enabled) {
        retries = 0;
        delay = 40;
    }
}

namespace autosave {
void SetEnabled(bool value) {
    thps3save::enabled = value;
    if (!value) {
        thps3save::delay = 0;
        thps3save::retries = 0;
        thps3save::restore = -1;
        thps3save::status = Status::Idle;
    }
}
Status LastStatus() { return thps3save::status; }
void RequestLoad(int index) {
    if (index == 0 || index == 1) thps3save::restore = index;
}

void Pump(X86Context& ctx) {
    using namespace thps3save;
    if (slot) return;
    int index = restore.exchange(-1);
    const bool load = index >= 0;
    if (!load) {
        unsigned left = delay.load();
        if (!left || !delay.compare_exchange_strong(left, left - 1) || left != 1 || !enabled) return;
    }
    if (harness::g_frames < 120 || !kernel::R32(0x3653DC) ||
        dispatch::Find(0x11C40) != sub_00011C40 || dispatch::Find(0x11D30) != sub_00011D30 ||
        dispatch::Find(0x9D8D0) != sub_0009D8D0 || dispatch::Find(0x9CAB0) != sub_0009CAB0 ||
        !dispatch::Find(kSave) || !dispatch::Find(kLoad) || !dispatch::Find(kCareer)) {
        status = Status::Unavailable;
        return;
    }
    X86Context guest = ctx;
    const bool career = (kernel::CallGuest(guest, kCareer, {0, 0}) & 255) != 0;
    if (load ? (career || menu.hasScore) : !career) {
        if (load) status = Status::Unavailable;
        return;
    }
    const auto marker = runDir / "thps3-autosave-slot";
    if (!load) {
        char last = 0;
        std::ifstream(marker) >> last;
        index = last == 'A' ? 1 : 0;
    }
    bool ok;
    {
        auto& hdd = kernel::G<uint8_t>(0x2946A8);
        struct Scope {
            uint8_t& drive;
            uint8_t previous;
            ~Scope() { drive = previous; thps3save::slot = nullptr; }
        } scope{hdd, hdd};
        hdd = 1;
        slot = slots[index];
        redirected = false;
        guest = ctx;
        ok = (kernel::CallGuest(guest, load ? kLoad : kSave, {0, 0}) & 255) && redirected;
    }
    LOGI("THPS3 autosave: %s %s result=%d", load ? "load" : "write", slots[index], ok);
    if (!ok) {
        status = Status::Failed;
        // Retry transient write failures on the game thread. The slot marker
        // advances only after a successful write.
        if (!load && enabled && retries.load() < 3) {
            ++retries;
            delay = 120;
        }
        return;
    }
    if (load) { delay = 0; status = Status::Loaded; return; }
    auto tmp = marker;
    tmp += ".tmp";
    std::ofstream out(tmp, std::ios::trunc);
    out << (index ? 'B' : 'A');
    out.close();
    std::error_code ec;
    if (out) std::filesystem::rename(tmp, marker, ec);
    status = out && !ec ? Status::Saved : Status::Failed;
}
}
