#pragma once

#include_next <app/linknet.h>

// THPS4 upstream's scripted lobby also references additions that aren't in the
// pinned SDK. Keep those signals unavailable in this launcher integration.
namespace linknet {
inline int PingMs() { return -1; }
inline bool LastAd(uint8_t*, uint32_t*) { return false; }
inline uint32_t SessionConnects() { return 0; }
inline uint32_t AdsDelivered() { return 0; }
inline bool HostRoomLan(const char*, uint32_t) { return false; }
}
