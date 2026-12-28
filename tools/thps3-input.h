#pragma once
#include <atomic>
#include <cstring>

namespace thps3 {
constexpr uint32_t gamepadType = 0x1DD340;
static uint32_t padHandle;
#ifdef __ANDROID__
static std::atomic<uint32_t> buttons{0};
static std::atomic<uint32_t> pressed{0};
static std::atomic<uint64_t> axes{0};
void SetAxes(uint64_t value) { axes.store(value); }

void SetButtons(int mask) {
    if (mask < 0) {
        buttons.store(0);
        pressed.store(0);
        return;
    }
    const uint32_t old = buttons.exchange(mask);
    // Keep short taps until at least one guest poll.
    pressed.fetch_or(mask & ~old);
}
#endif

static input::Pad ReadPad() {
#ifdef __ANDROID__
    input::Pad pad{};
    pad.connected = true;
    const auto mask = pressed.exchange(0) | buttons.load();
    pad.buttons = mask & 0xff;
    const auto sticks=axes.load();
    pad.lx=int16_t(sticks); pad.ly=int16_t(sticks>>16);
    pad.rx=int16_t(sticks>>32); pad.ry=int16_t(sticks>>48);
    for (unsigned i = 0; i < 8; ++i)
        pad.analog[i] = mask & (0x100u << i) ? 255 : 0;
    return pad;
#else
    return input::Poll(0);
#endif
}
}

// XDK 4039 XInputOpen. The game's pad manager requests each port at A507A.
ORIGINAL(__imp__sub_001DF486);
X86_FUNC(sub_001DF486) {
    if (kernel::R32(ctx.esp + 4) != thps3::gamepadType) {
        __imp__sub_001DF486(ctx, base);
        return;
    }
    const auto port = kernel::R32(ctx.esp + 8);
    if (!port && !thps3::padHandle) thps3::padHandle = mem::AllocSystem(0xB0);
    kernel::Return(ctx, port == 0 ? thps3::padHandle : 0, 4);
}

ORIGINAL(__imp__sub_001DF4FB);
X86_FUNC(sub_001DF4FB) {
    const auto handle = kernel::R32(ctx.esp + 4);
    if (handle && handle != thps3::padHandle) {
        __imp__sub_001DF4FB(ctx, base);
        return;
    }
    kernel::Return(ctx, 0, 1);
}

// XInputGetState. A5420 consumes the 22-byte Xbox report.
ORIGINAL(__imp__sub_001DF507);
X86_FUNC(sub_001DF507) {
    if (!thps3::padHandle || kernel::R32(ctx.esp + 4) != thps3::padHandle) {
        __imp__sub_001DF507(ctx, base);
        return;
    }
    const auto pad = thps3::ReadPad();
    static input::Pad previous{};
    static uint32_t packet = 0;
    if (previous.connected != pad.connected || previous.buttons != pad.buttons ||
        std::memcmp(previous.analog, pad.analog, sizeof(pad.analog)) ||
        previous.lx != pad.lx || previous.ly != pad.ly || previous.rx != pad.rx || previous.ry != pad.ry) {
        previous = pad;
        ++packet;
        LOG_FIRST(24, "XInput pad %u: %02X A=%u B=%u", packet, pad.buttons, pad.analog[0], pad.analog[1]);
    }
    const uint32_t state = kernel::R32(ctx.esp + 8);
    kernel::W32(state, packet);
    kernel::W16(state + 4, pad.buttons);
    std::memcpy(kernel::HostPtr(state + 6), pad.analog, 8);
    kernel::W16(state + 14, pad.lx);
    kernel::W16(state + 16, pad.ly);
    kernel::W16(state + 18, pad.rx);
    kernel::W16(state + 20, pad.ry);
    kernel::Return(ctx, 0, 2);
}

ORIGINAL(__imp__sub_001DF578);
X86_FUNC(sub_001DF578) {
    if (!thps3::padHandle || kernel::R32(ctx.esp + 4) != thps3::padHandle) {
        __imp__sub_001DF578(ctx, base);
        return;
    }
    const auto feedback = kernel::R32(ctx.esp + 8);
    if (feedback) kernel::W32(feedback, 0);
    kernel::Return(ctx, 0, 2);
}
