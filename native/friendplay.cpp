#include "friendplay.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <bit>
#include <chrono>
#include <cstdint>
#include <mutex>
#include <optional>
#include <span>
#include <string_view>
#include <thread>
#include <utility>

#include "build_info.h"
#include "common/options.h"
#include "core/input.h"
#include "core/log.h"
#include "friend_transport.h"
#include "host.h"
#include "kernel/kernel.h"
#include "watchdog.h"

namespace friendplay {
namespace {

using Clock = Transport::Clock;
using namespace std::chrono_literals;
constexpr uint32_t kNeutralFrames = 6;
constexpr uint32_t kHistory = 12;
constexpr uint32_t kBuffer = 64;
constexpr size_t kPadBytes = 18;

enum class Command { Create, Join, Ready };
struct Request {
    Command command;
    std::string server, code;
};
std::mutex g_ui_lock;
std::optional<Request> g_request;
Status g_status;
std::atomic<bool> g_leave{false};
std::atomic<bool> g_playing{false};
std::atomic<bool> g_holding{false};
std::mutex g_pad_lock;
std::array<input::Pad, 2> g_pads{};

struct BufferedPad {
    uint32_t frame = UINT32_MAX;
    input::Pad pad{};
};
struct Session {
    Transport transport;
    bool active = false;
    bool host = false;
    bool ready = false;
    bool playing = false;
    uint32_t fingerprint = 0;
    std::optional<uint32_t> peer_fingerprint;
    uint32_t frame = 0;
    Clock::time_point opened{}, next_ready{}, ready_at{};
    std::array<BufferedPad, kBuffer> local{}, remote{};
};
Session g_session;

void Queue(Request req) {
    std::lock_guard lock(g_ui_lock);
    g_request = std::move(req);
}

void Publish(State state) {
    std::lock_guard lock(g_ui_lock);
    g_status = {state, g_session.transport.Code(), g_session.host, g_session.transport.Direct()};
}

void Stop(State state, bool notify) {
    constexpr uint8_t bye[] = {'B'};
    if (notify) g_session.transport.Send(bye, true);
    g_session.transport.Close();
    g_session.active = g_session.ready = g_session.playing = false;
    g_playing.store(false, std::memory_order_release);
    g_holding.store(false, std::memory_order_release);
    Publish(state);
}

uint32_t Fingerprint() {
    uint32_t hash = 2166136261u;
    auto mix = [&](uint32_t part) {
        for (int i = 0; i < 4; ++i) {
            hash = (hash ^ uint8_t(part)) * 16777619u;
            part >>= 8;
        }
    };
    for (unsigned char c : std::string_view(BUILD_VERSION)) hash = (hash ^ c) * 16777619u;
    mix(app::BaseDataHash());
    mix(app::ModsSetHash());
    mix(game::Opt().cheat_mask);
    return hash;
}

void Put32(uint8_t* out, uint32_t value) {
    for (int i = 0; i < 4; ++i) out[i] = uint8_t(value >> (i * 8));
}

uint32_t Get32(const uint8_t* in) {
    uint32_t value = 0;
    for (int i = 0; i < 4; ++i) value |= uint32_t(in[i]) << (i * 8);
    return value;
}

void PutPad(uint8_t* out, const input::Pad& pad) {
    const auto put = [](uint8_t* at, uint16_t value) {
        at[0] = uint8_t(value);
        at[1] = uint8_t(value >> 8);
    };
    put(out, pad.buttons);
    std::copy(std::begin(pad.analog), std::end(pad.analog), out + 2);
    put(out + 10, uint16_t(pad.lx));
    put(out + 12, uint16_t(pad.ly));
    put(out + 14, uint16_t(pad.rx));
    put(out + 16, uint16_t(pad.ry));
}

input::Pad GetPad(const uint8_t* in) {
    const auto get = [](const uint8_t* at) { return uint16_t(uint16_t(at[0]) | (uint16_t(at[1]) << 8)); };
    input::Pad pad{.connected = true, .buttons = uint16_t(get(in) & 0xFF)};
    std::copy_n(in + 2, 8, pad.analog);
    pad.lx = std::bit_cast<int16_t>(get(in + 10));
    pad.ly = std::bit_cast<int16_t>(get(in + 12));
    pad.rx = std::bit_cast<int16_t>(get(in + 14));
    pad.ry = std::bit_cast<int16_t>(get(in + 16));
    return pad;
}

void SendReady() {
    std::array<uint8_t, 5> packet{'R'};
    Put32(packet.data() + 1, g_session.fingerprint);
    g_session.transport.Send(packet, true);
    g_session.next_ready = Clock::now() + 350ms;
}

void SendInput(uint32_t latest, bool force_relay = false) {
    std::array<uint8_t, 9 + kHistory * kPadBytes> packet{'I'};
    Put32(packet.data() + 1, g_session.fingerprint);
    const uint32_t first = latest >= kNeutralFrames + kHistory - 1 ? latest - kHistory + 1 : kNeutralFrames;
    Put32(packet.data() + 5, first);
    for (uint32_t f = first; f <= latest; ++f)
        PutPad(packet.data() + 9 + (f - first) * kPadBytes, g_session.local[f % kBuffer].pad);
    g_session.transport.Send(std::span(packet).first(9 + (latest - first + 1) * kPadBytes), force_relay);
}

void Receive() {
    std::array<uint8_t, Transport::kMaxPayload> payload;
    for (int limit = 0; limit < 128; ++limit) {
        const size_t size = g_session.transport.Receive(payload);
        if (!size) break;
        if (payload[0] == 'B' && size == 1) {
            Stop(State::Ended, false);
            return;
        }
        if (payload[0] == 'R' && size == 5) {
            g_session.peer_fingerprint = Get32(payload.data() + 1);
        } else if (payload[0] == 'I' && size >= 9 + kPadBytes && (size - 9) % kPadBytes == 0) {
            const size_t count = (size - 9) / kPadBytes;
            const uint32_t first = Get32(payload.data() + 5);
            if (count > kHistory || first > g_session.frame + kBuffer - kHistory || first < kNeutralFrames) continue;
            g_session.peer_fingerprint = Get32(payload.data() + 1);
            for (size_t i = 0; i < count; ++i) {
                const uint32_t f = first + uint32_t(i);
                if (f >= g_session.frame) g_session.remote[f % kBuffer] = {f, GetPad(payload.data() + 9 + i * kPadBytes)};
            }
        }
        if (g_session.ready && g_session.peer_fingerprint && *g_session.peer_fingerprint != g_session.fingerprint) {
            Stop(State::Mismatch, false);
            return;
        }
    }
}

void ProcessRequest() {
    std::optional<Request> req;
    {
        std::lock_guard lock(g_ui_lock);
        req.swap(g_request);
    }
    if (!req) return;
    if (req->command == Command::Ready) {
        if (g_session.active && g_session.transport.Paired() && !g_session.ready) {
            g_session.fingerprint = Fingerprint();
            g_session.ready = true;
            g_session.ready_at = Clock::now();
            g_holding.store(true, std::memory_order_release);
            SendReady();
        }
        return;
    }

    Stop(State::Idle, true);
    g_session.host = req->command == Command::Create;
    if (!g_session.transport.Open(req->server, req->code, g_session.host)) {
        Publish(State::Invalid);
        return;
    }
    g_session.frame = 0;
    g_session.local = {};
    g_session.remote = {};
    g_session.peer_fingerprint.reset();
    g_session.opened = Clock::now();
    g_session.active = true;
    Publish(State::Connecting);
}

bool WaitForInput(uint32_t f, uint32_t latest) {
    const auto started = Clock::now();
    auto retry = started + 110ms;
    while (g_session.remote[f % kBuffer].frame != f) {
        if (g_leave.exchange(false)) {
            Stop(State::Idle, true);
            return false;
        }
        g_session.transport.Pump();
        Receive();
        if (!g_session.active) return false;
        const auto now = Clock::now();
        if (now - started >= 8s) {
            Stop(State::Timeout, true);
            return false;
        }
        if (now >= retry) {
            SendInput(latest, true);
            retry = now + 110ms;
            watchdog::Beat();
        }
        std::this_thread::sleep_for(1ms);
    }
    return true;
}

}  // namespace

void Create(std::string server) { Queue({Command::Create, std::move(server), {}}); }
void Join(std::string server, std::string code) { Queue({Command::Join, std::move(server), std::move(code)}); }
void Ready() { Queue({Command::Ready, {}, {}}); }
void Leave() { g_leave.store(true); }

Status GetStatus() {
    std::lock_guard lock(g_ui_lock);
    return g_status;
}

bool Playing() { return g_playing.load(std::memory_order_acquire); }

bool ReadPad(int port, input::Pad& out) {
    if (port < 0 || port > 1) return false;
    if (!Playing()) {
        if (!g_holding.load(std::memory_order_acquire)) return false;
        out = input::Pad{.connected = true};
        return true;
    }
    std::lock_guard lock(g_pad_lock);
    out = g_pads[port];
    return true;
}

void Frame(const input::Pad& local) {
    if (g_leave.exchange(false)) {
        Stop(State::Idle, true);
        std::lock_guard lock(g_ui_lock);
        g_request.reset();
    }
    ProcessRequest();
    if (!g_session.active) return;
    g_session.transport.Pump();
    Receive();
    if (!g_session.active) return;
    if (!g_session.transport.Paired()) {
        const auto timeout = g_session.transport.ServerReached() && g_session.host ? 120s : 18s;
        if (Clock::now() - g_session.opened >= timeout) Stop(State::Timeout, false);
        else Publish(g_session.transport.ServerReached() ? State::Waiting : State::Connecting);
        return;
    }
    if (g_session.ready && Clock::now() >= g_session.next_ready &&
        (!g_session.playing || g_session.frame < 120)) SendReady();
    if (!g_session.playing) {
        if (!g_session.ready || !g_session.peer_fingerprint) {
            if (g_session.ready && Clock::now() - g_session.ready_at >= 120s) Stop(State::Timeout, true);
            else Publish(g_session.ready ? State::Ready : State::Paired);
            return;
        }
        // Xbox CRT random state. Both copies start from the same seed before match selection.
        kernel::W32(0x293BC0, 0x54485547);
        g_session.playing = true;
    }

    const uint32_t f = g_session.frame;
    const uint32_t latest = f + kNeutralFrames;
    g_session.local[latest % kBuffer] = {latest, local};
    SendInput(latest);
    input::Pad player1{.connected = true}, player2{.connected = true};
    if (f >= kNeutralFrames) {
        if (!WaitForInput(f, latest)) return;
        auto& own = g_session.host ? player1 : player2;
        auto& peer = g_session.host ? player2 : player1;
        own = g_session.local[f % kBuffer].pad;
        peer = g_session.remote[f % kBuffer].pad;
        own.connected = peer.connected = true;
    }
    {
        std::lock_guard lock(g_pad_lock);
        g_pads = {player1, player2};
    }
    g_playing.store(true, std::memory_order_release);
    // Keep the title's elapsed game clock on simulation frames. The physical
    // vblank callback still updates the separate counter used by device waits.
    constexpr uint32_t kGameVblanks = 0x3A0B38;
    kernel::W64(kGameVblanks, kernel::R64(kGameVblanks) + 1);
    ++g_session.frame;
    Publish(State::Playing);
}

}  // namespace friendplay

// The retail frame-length update averages render/vblank history. During a
// lockstep match the two simulations must take one identical 60 Hz step.
bool Thug2OnlineFrameLength(X86Context&, uint8_t*) {
    if (!friendplay::Playing()) {
        // Observe the retail clock without overriding offline time or Focus mode.
        static thread_local unsigned samples = 0;
        static thread_local float minScale = 1.f, maxLength = 1.f;
        const float scale = std::bit_cast<float>(kernel::R32(0x291E34));
        const float length = std::bit_cast<float>(kernel::R32(0x3A0AA8));
        minScale = std::min(minScale, scale);
        maxLength = std::max(maxLength, length);
        if (++samples == 30) {
            if (minScale < 0.99f || maxLength > 1.1f)
                LOGI("THUG2 clock: 30 ticks, minimum requested scale %.3f, maximum frame length %.3f", minScale, maxLength);
            samples = 0;
            minScale = maxLength = 1.f;
        }
        return false;
    }
    kernel::W32(0x291E30, kernel::R32(0x291E34));   // apply the requested slomo
    kernel::W32(0x3A0AA8, 0x3F800000);             // smoothed frame length, float 1
    kernel::W64(0x3A0AB0, 0x3FF0000000000000ull);   // raw frame length, double 1
    return true;
}

bool Thug2OnlineGameClock(X86Context&, uint8_t*) {
    return friendplay::Playing();
}
