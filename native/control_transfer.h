#pragma once

#include <string>

namespace control_transfer {
const char* CurrentGame();
bool CopyTo(const char* destination, const std::string& code, int theme);
bool LoadFrom(const char* source);
void ApplyQueued();
}
