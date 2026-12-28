#pragma once

#include "cpu/x86_context.h"

namespace gamecode {
bool Load();
const X86FuncMapping* Mappings();
const uint32_t* Continuations();
}
