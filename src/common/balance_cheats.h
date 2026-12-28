#pragma once

#include <cstdint>
#include <string_view>

struct X86Context;

namespace balance_cheats {

enum Flag : uint32_t {
    Manual = 1u << 0,
    Lip = 1u << 1,
    Rail = 1u << 2,
    All = 1u << 3,
    Skitch = 1u << 4,
    Special = 1u << 5,
    Moon = 1u << 6,
};

void SetMask(uint32_t mask);

constexpr int kMaxCodeLength = 24;
enum class CodeStatus { Idle, Pending, Accepted, Rejected, NotReady };
void SubmitCode(std::string_view code);
CodeStatus Status();
void Pump(X86Context& ctx);

}  // namespace balance_cheats
