#pragma once

#include <cstdint>
#include <cstring>
#include <string_view>

#include "xbe/xbe.h"

// Read-only lookup of a script native in the exact XBE loaded by the runtime.
// A name is accepted only when one {name pointer, translated function} record
// exists. Ambiguous or absent records fail closed.
namespace save_trace {

inline uint32_t Native(const xbe::Image& image, std::string_view name,
                       bool (*translated)(uint32_t)) {
    const auto& file = image.file;
    auto address_at = [&](size_t offset) -> uint32_t {
        if (offset < image.header_size) return image.base + uint32_t(offset);
        for (const auto& section : image.sections)
            if (offset >= section.raw && offset - section.raw < section.rsize)
                return section.va + uint32_t(offset - section.raw);
        return 0;
    };
    uint32_t result = 0;
    for (size_t pos = 0; pos + name.size() < file.size(); ++pos) {
        if (file[pos + name.size()] ||
            std::memcmp(file.data() + pos, name.data(), name.size())) continue;
        const uint32_t string_va = address_at(pos);
        if (!string_va) continue;
        for (size_t record = 0; record + 8 <= file.size(); record += 4) {
            uint32_t pointer, function;
            std::memcpy(&pointer, file.data() + record, 4);
            if (pointer != string_va) continue;
            std::memcpy(&function, file.data() + record + 4, 4);
            if (!address_at(record) || !translated(function)) continue;
            if (result && result != function) return 0;
            result = function;
        }
    }
    return result;
}

}  // namespace save_trace
