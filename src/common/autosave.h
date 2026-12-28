#pragma once

#include <cstdint>

struct X86Context;

namespace autosave {

enum class Status { Idle, Saved, Failed, Unavailable, Loaded };
void SetEnabled(bool enabled);
Status LastStatus();
void Pump(X86Context& ctx);
#ifdef MULTIGAME_THPS3
void RequestLoad(int index);
#endif
#ifdef MULTIGAME_THPS4
void OnThps4ScriptReturn(uint32_t address, uint32_t result);
#endif

}  // namespace autosave
