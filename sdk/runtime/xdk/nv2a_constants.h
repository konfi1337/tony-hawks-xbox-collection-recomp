#pragma once

#include <array>
#include <bit>
#include <cstdint>

namespace d3d {

// NV097 transform constants are uploaded as four float words per slot.
// THUG2 uses these methods to send bone matrices directly in push buffers.
class VertexConstantUpload {
public:
    bool Apply(uint32_t method, uint32_t word, std::array<std::array<float, 4>, 192>& constants) {
        constexpr uint32_t kSetTransformConstantLoad = 0x1EA4;
        constexpr uint32_t kSetTransformConstant = 0x0B80;
        constexpr uint32_t kEndTransformConstant = 0x0C00;

        if (method == kSetTransformConstantLoad) {
            slot_ = word;
            component_ = 0;
            return true;
        }
        if (method < kSetTransformConstant || method >= kEndTransformConstant) return false;
        if (slot_ < constants.size()) {
            constants[slot_][component_] = std::bit_cast<float>(word);
            if (++component_ == constants[slot_].size()) {
                component_ = 0;
                ++slot_;
            }
        }
        return true;
    }

private:
    uint32_t slot_ = 0;
    uint32_t component_ = 0;
};

}  // namespace d3d
