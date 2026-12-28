#pragma once
#include <algorithm>
#include <chrono>
#include <cstdint>
#include "core/log.h"
#include "gpu/backend.h"

namespace gpu {
// Shared with the separately staged THPS4 renderer. Only the render thread
// writes these counters. Guest requests may straddle a sample boundary.
struct VulkanSample {
    using Clock = std::chrono::steady_clock;
    enum class Cause { Flush, Init, Upload, Read, Draw, Scale, Count };
    unsigned idle_requests = 0;
    unsigned causes_[size_t(Cause::Count)]{};
    double sync_ms_ = 0, recycle_ms_ = 0;
    uint64_t upload_sample_ = 0;
    uint64_t sample_start_ = 0, sample_draws_ = 0, sample_waits_ = 0;
    double longest_ms_ = 0;
    Clock::time_point last_present_ = Clock::now();

    void Present(Clock::time_point now, uint64_t presents_, double el, double gpu_ns_) {
        longest_ms_ = std::max(longest_ms_, std::chrono::duration<double, std::milli>(now - last_present_).count());
        last_present_ = now;
        if (el < 0.5) return;
        const auto frames = presents_ - sample_start_;
        auto blocks = g_perf_sync_block.exchange(0);
        auto late = g_perf_sync_late.exchange(0);
        if (longest_ms_ >= 32 || frames / el < 50 || sample_waits_ || idle_requests || presents_ / 120 != sample_start_ / 120)
            LOGI("vulkan: frame %llu, %.1f guest fps, max %.1f ms, %.1f GPU ms/frame, %.0f draws/frame, %llu sync submits | flush=%u init=%u upload=%u read=%u drawOverflow=%u scale=%u kickIdle=%u requests(block/late)=%llu/%llu uploadMiB/frame=%.2f waitMs/frame(sync/recycle)=%.2f/%.2f",
                 (unsigned long long)presents_, frames/el, longest_ms_, gpu_ns_/1e6/frames,
                 double(sample_draws_)/frames, (unsigned long long)sample_waits_,
                 causes_[0], causes_[1], causes_[2], causes_[3], causes_[4], causes_[5], idle_requests,
                 (unsigned long long)blocks, (unsigned long long)late, upload_sample_/1048576.0/frames,
                 sync_ms_/frames, recycle_ms_/frames);
        for (auto& count : causes_) count = 0;
        sync_ms_ = recycle_ms_ = 0;
        idle_requests = 0;
        upload_sample_ = 0;
        sample_start_ = presents_;
        sample_draws_ = sample_waits_ = 0;
        longest_ms_ = 0;
    }
};
}  // namespace gpu
