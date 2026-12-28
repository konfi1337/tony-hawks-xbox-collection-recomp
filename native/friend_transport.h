#pragma once

#include <netinet/in.h>

#include <array>
#include <chrono>
#include <cstdint>
#include <span>
#include <string>

namespace friendplay {

class Transport {
public:
    using Clock = std::chrono::steady_clock;
    static constexpr size_t kMaxPayload = 1000;

    Transport() = default;
    ~Transport();
    Transport(const Transport&) = delete;
    Transport& operator=(const Transport&) = delete;

    bool Open(const std::string& server, const std::string& code, bool host);
    void Close();
    void Pump();
    // Returns one authenticated game packet after processing control datagrams.
    size_t Receive(std::span<uint8_t> payload);
    void Send(std::span<const uint8_t> payload, bool force_relay = false);
    bool Paired() const { return paired_; }
    bool Direct() const;
    bool ServerReached() const { return server_reached_; }
    const std::string& Code() const { return code_; }

private:
    void SendTo(std::span<const uint8_t> packet, const sockaddr_in& endpoint) const;
    void SendProbe(const char* type, const sockaddr_in& endpoint) const;

    int socket_ = -1;
    sockaddr_in server_{}, peer_{};
    std::array<uint8_t, 16> key_{}, token_{};
    std::string code_;
    bool host_ = false, paired_ = false, server_reached_ = false;
    Clock::time_point next_register_{}, next_probe_{}, last_pong_{};
};

}  // namespace friendplay
