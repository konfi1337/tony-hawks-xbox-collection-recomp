#pragma once
#include <atomic>

// European XDK 4039 build only. Force individual retail checks, never write
// the profile or replace the result of unrelated cheat queries.
namespace thps3 {
#ifdef __ANDROID__
static std::atomic<unsigned> cheats{0};
void SetCheats(unsigned flags) {
    cheats.store(flags & 31);
    __android_log_print(ANDROID_LOG_INFO,"THPS3","cheats=%u",flags & 31);
}
#else
static unsigned cheats=[] {
    const char* flags=std::getenv("THPS3_CHEATS");
    return flags ? unsigned(std::atoi(flags)) & 31 : 0u;
}();
#endif
static bool Enabled(unsigned bit) {
    static unsigned seen=0;
    if (!(cheats & bit)) return false;
    if (!(seen & bit)) {
        seen|=bit;
        LOGI("THPS3 cheat applied %u",bit);
#ifdef __ANDROID__
        __android_log_print(ANDROID_LOG_INFO,"THPS3","effect=%u",bit);
#endif
    }
    return true;
}
}

ORIGINAL(__imp__sub_000BA8F0);
X86_FUNC(sub_000BA8F0) {
    const auto caller=kernel::R32(ctx.esp);
    __imp__sub_000BA8F0(ctx,base);
    // C3CDE branches to the same special refill as ToggleAlwaysSpecial.
    // C24DE multiplies the current acceleration by moon_gravity.
    if ((caller==0xC3CDE && thps3::Enabled(8)) ||
        (caller==0xC24DE && thps3::Enabled(16)))
        ctx.eax=(ctx.eax & ~255u)|1;
}

ORIGINAL(__imp__sub_0005BCB0);
X86_FUNC(sub_0005BCB0) {
    // The title's own perfect balance branches clear lean and velocity
    // at +24/+28 on the manual, rail and lip objects respectively.
    auto caller=kernel::R32(ctx.esp);
    if ((caller==0xBFE6A && thps3::Enabled(1)) ||
        (caller==0xBC39B && thps3::Enabled(2)) ||
        (caller==0xBD03A && thps3::Enabled(4))) {
        kernel::W32(ctx.ecx+0x24,0);
        kernel::W32(ctx.ecx+0x28,0);
    }
    __imp__sub_0005BCB0(ctx,base);
}
