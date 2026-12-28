#pragma once
#include "thps3-scene.h"
#include <bit>
#include <algorithm>
#include <cmath>
#include <vector>
#include "gpu/texture.h"
#include "kernel/kernel.h"
#include "kernel/memory.h"

namespace thps3 {
// Keep state across DMA kicks. A single menu frame spans several submissions.
struct MenuLayer {
    Scene scene;
    std::vector<uint32_t> image = std::vector<uint32_t>(640 * 480, 0u);
    std::vector<uint8_t> pixels;
    uint32_t texture = 0, format = 0, palette = 0, control = 0, primitive = 0;
    uint32_t lastTexture = 0, lastPalette = 0, lastFormat = 0, pitch = 0;
    unsigned quads = 0;
    bool hasScore = false;
    int left = 640, top = 480, right = 0, bottom = 0;

    void Clear() {
        scene.Clear();
        std::fill(image.begin(), image.end(), 0u);
        lastPalette = 0;
        quads = 0;
        hasScore = false;
        left = 640;
        top = 480;
        right = bottom = 0;
    }

    void Consume(uint32_t begin, uint32_t end) {
        using kernel::R32;
        if (begin < mem::kContiguousBase || end > mem::kContiguousBase + mem::kPhysicalSize ||
            begin >= end || end - begin > 0x80000) return;
        for (uint32_t p = begin; p + 4 <= end;) {
            const uint32_t header = R32(p);
            p += 4;
            const uint32_t count = (header >> 18) & 2047, method = header & 0x1ffc;
            if ((header & 0xa0030003) || count * 4 > end - p) break;
            const uint32_t data = p;
            p += count * 4;
            if (!count) continue;
            if (method == 0x1b00 && count >= 2) {
                texture = R32(data);
                format = R32(data + 4);
            }
            if (method == 0x1b20) palette = R32(data) & ~63u;
            if (method == 0x1b0c) control = R32(data);
            if (method == 0x17fc) primitive = R32(data);
            scene.Command(method, data, count, texture, format, palette, control);
            if (method != 0x1818 || primitive != 5 || count % 42 || !(control & 0x40000000) ||
                ((format >> 8) & 255) != 11 || !palette || palette > mem::kPhysicalSize - 1024) continue;
            gpu::TextureDesc desc;
            desc.format = 11;
            desc.width = 1u << ((format >> 20) & 15);
            desc.height = 1u << ((format >> 24) & 15);
            if (desc.width > 1024 || desc.height > 1024 ||
                texture > mem::kPhysicalSize - desc.width * desc.height) continue;
            if (lastTexture != texture || lastPalette != palette || lastFormat != format) {
                lastTexture = texture;
                lastPalette = palette;
                lastFormat = format;
                const auto* ram = mem::Base() + mem::kContiguousBase;
                gpu::DecodeLevel(desc, 0, 0, ram + texture,
                                 reinterpret_cast<const uint32_t*>(ram + palette), pixels, pitch);
            }
            for (uint32_t q = data; q < p; q += 42 * 4) {
                auto value = [q](unsigned i) { return std::bit_cast<float>(R32(q + i * 4)); };
                const float x0 = value(0), y0 = value(1), x1 = value(14), y1 = value(15);
                if (!(x0 >= -640 && x1 <= 1280 && y0 >= -480 && y1 <= 960 && x0 < x1 && y0 < y1 &&
                      value(7) == x0 && value(8) == y1)) continue;
                if (x1 <= 0 || y1 <= 0 || x0 >= 640 || y0 >= 480) continue;
                // The Foundry HUD keeps the score at the upper left during pause.
                // Keep its full canvas stable when pause text or trick names appear.
                if (x0 >= 48 && x0 < 80 && y0 >= 30 && y0 < 55 && x1 < 100 && y1 < 65)
                    hasScore = true;
                const uint32_t tint = R32(q + 16);
                for (int y = std::max(0, int(std::ceil(y0))); y < std::min(480.f, y1); ++y) {
                    float v = std::lerp(value(6), value(20), (y-y0)/(y1-y0));
                    if (!(v >= 0 && v < 1)) continue;
                    for (int x = std::max(0, int(std::ceil(x0))); x < std::min(640.f, x1); ++x) {
                        float u = std::lerp(value(5), value(19), (x-x0)/(x1-x0));
                        if (!(u >= 0 && u < 1)) continue;
                        auto src = pixels.data() + unsigned(v * desc.height) * pitch + unsigned(u * desc.width) * 4;
                        auto dst = reinterpret_cast<uint8_t*>(&image[y * 640 + x]);
                        // Straight alpha for Bitmap.setPixels on the separate HUD plane.
                        if (!src[3]) continue;
                        const unsigned oldAlpha = dst[3] * (255-src[3]) / 255;
                        for (int c = 0; c < 3; ++c) {
                            unsigned color = src[c] * ((tint >> (8*c)) & 255) / 255;
                            dst[c] = (color * src[3] + dst[c] * oldAlpha) / (src[3]+oldAlpha);
                        }
                        dst[3] = src[3]+oldAlpha;
                    }
                }
                left = std::min(left, std::max(0, int(x0)));
                top = std::min(top, std::max(0, int(y0)));
                right = std::max(right, std::min(640, int(std::ceil(x1))));
                bottom = std::max(bottom, std::min(480, int(std::ceil(y1))));
                ++quads;
            }
        }
    }
};
}
