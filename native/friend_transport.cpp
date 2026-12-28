#include "friend_transport.h"

#include <fcntl.h>
#include <netdb.h>
#include <unistd.h>

#include <algorithm>
#include <charconv>
#include <cstring>
#include <random>

namespace friendplay {
namespace {

using namespace std::chrono_literals;
constexpr char kCodeAlphabet[] = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
constexpr size_t kEnvelope = 20;

bool SameEndpoint(const sockaddr_in& a, const sockaddr_in& b) {
    return a.sin_addr.s_addr == b.sin_addr.s_addr && a.sin_port == b.sin_port;
}

bool Resolve(const std::string& address, sockaddr_in& result) {
    std::string host = address;
    unsigned port = 42428;
    if (const auto split = address.find(':'); split != std::string::npos) {
        host = address.substr(0, split);
        auto end = address.data() + address.size();
        const auto parsed = std::from_chars(address.data() + split + 1, end, port);
        if (parsed.ec != std::errc{} || parsed.ptr != end || port == 0 || port > 65535) return false;
    }
    if (host.empty()) return false;
    addrinfo hints{}, *list = nullptr;
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_DGRAM;
    if (getaddrinfo(host.c_str(), std::to_string(port).c_str(), &hints, &list) != 0 || !list) return false;
    result = *reinterpret_cast<const sockaddr_in*>(list->ai_addr);
    freeaddrinfo(list);
    return true;
}

}  // namespace

Transport::~Transport() { Close(); }

bool Transport::Open(const std::string& server, const std::string& code, bool host) {
    Close();
    if (!host) {
        for (char c : code) {
            if (c == ' ' || c == '-') continue;
            if (c >= 'a' && c <= 'z') c -= 'a' - 'A';
            if (!c || !std::strchr(kCodeAlphabet, c)) return false;
            code_ += c;
        }
        if (code_.size() != 8) return false;
    }
    if (!Resolve(server, server_)) return false;
    socket_ = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    if (socket_ < 0) return false;
    const int flags = fcntl(socket_, F_GETFL);
    if (flags < 0 || fcntl(socket_, F_SETFL, flags | O_NONBLOCK) < 0) {
        Close();
        return false;
    }
    std::random_device random;
    for (auto& byte : key_) byte = uint8_t(random());
    if (host) {
        for (size_t i = 0; i < 8; ++i) code_ += kCodeAlphabet[random() & 31];
    }
    host_ = host;
    Pump();
    return true;
}

void Transport::Close() {
    if (socket_ >= 0) close(socket_);
    socket_ = -1;
    server_ = {};
    peer_ = {};
    paired_ = server_reached_ = false;
    code_.clear();
    next_register_ = next_probe_ = last_pong_ = {};
}

void Transport::SendTo(std::span<const uint8_t> packet, const sockaddr_in& endpoint) const {
    sendto(socket_, packet.data(), packet.size(), 0, reinterpret_cast<const sockaddr*>(&endpoint), sizeof(endpoint));
}

void Transport::SendProbe(const char* type, const sockaddr_in& endpoint) const {
    std::array<uint8_t, kEnvelope> packet;
    std::memcpy(packet.data(), type, 4);
    std::copy(token_.begin(), token_.end(), packet.begin() + 4);
    SendTo(packet, endpoint);
}

void Transport::Pump() {
    if (socket_ < 0) return;
    const auto now = Clock::now();
    if (now >= next_register_) {
        std::array<uint8_t, 29> packet;
        std::memcpy(packet.data(), "T2RG", 4);
        packet[4] = host_ ? 1 : 2;
        std::memcpy(packet.data() + 5, code_.data(), 8);
        std::copy(key_.begin(), key_.end(), packet.begin() + 13);
        SendTo(packet, server_);
        next_register_ = now + (paired_ ? 2s : 500ms);
    }
    if (paired_ && peer_.sin_port && now >= next_probe_) {
        SendProbe("T2PB", peer_);
        next_probe_ = now + 250ms;
    }
}

bool Transport::Direct() const {
    return paired_ && last_pong_ != Clock::time_point{} && Clock::now() - last_pong_ < 1200ms;
}

void Transport::Send(std::span<const uint8_t> payload, bool force_relay) {
    if (!paired_ || payload.empty() || payload.size() > kMaxPayload) return;
    std::array<uint8_t, kEnvelope + kMaxPayload> packet;
    std::memcpy(packet.data(), "T2DT", 4);
    std::copy(token_.begin(), token_.end(), packet.begin() + 4);
    std::copy(payload.begin(), payload.end(), packet.begin() + kEnvelope);
    SendTo(std::span(packet).first(kEnvelope + payload.size()), Direct() && !force_relay ? peer_ : server_);
}

size_t Transport::Receive(std::span<uint8_t> payload) {
    if (socket_ < 0) return 0;
    for (int attempt = 0; attempt < 96; ++attempt) {
        std::array<uint8_t, kEnvelope + kMaxPayload + 1> packet;
        sockaddr_in from{};
        socklen_t address_size = sizeof(from);
        const auto len = recvfrom(socket_, packet.data(), packet.size(), 0,
                                  reinterpret_cast<sockaddr*>(&from), &address_size);
        if (len < 0) return 0;
        if (len < int(kEnvelope) || len > int(kEnvelope + kMaxPayload)) continue;
        auto type = [&](const char* name) { return std::memcmp(packet.data(), name, 4) == 0; };
        const bool from_server = SameEndpoint(from, server_);
        if (from_server && (type("T2PR") || type("T2WT"))) {
            if (!std::equal(key_.begin(), key_.end(), packet.begin() + 4)) continue;
            server_reached_ = true;
            if (!type("T2PR") || len != 42) continue;
            sockaddr_in endpoint{};
            endpoint.sin_family = AF_INET;
            std::memcpy(&endpoint.sin_addr.s_addr, packet.data() + 36, 4);
            std::memcpy(&endpoint.sin_port, packet.data() + 40, 2);
            if (paired_ && !std::equal(token_.begin(), token_.end(), packet.begin() + 20)) continue;
            if (!SameEndpoint(endpoint, peer_)) {
                last_pong_ = next_probe_ = {};
                peer_ = endpoint;
            }
            std::copy_n(packet.begin() + 20, token_.size(), token_.begin());
            paired_ = true;
            continue;
        }
        if (!paired_ || !std::equal(token_.begin(), token_.end(), packet.begin() + 4)) continue;
        const bool from_peer = SameEndpoint(from, peer_);
        if (from_peer && len == int(kEnvelope)) {
            if (type("T2PB")) SendProbe("T2PA", peer_);
            else if (type("T2PA")) last_pong_ = Clock::now();
        } else if ((from_server || from_peer) && type("T2DT") && len > int(kEnvelope) &&
                   size_t(len) - kEnvelope <= payload.size()) {
            const size_t size = size_t(len) - kEnvelope;
            std::copy_n(packet.begin() + kEnvelope, size, payload.begin());
            return size;
        }
    }
    return 0;
}

}  // namespace friendplay
