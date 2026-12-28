#pragma once

#include <filesystem>
#include <string>
#include <vector>

#include "kernel/disc.h"

namespace xbox_image {

bool ReadGame(kernel::Disc& disc, const std::filesystem::path& path, std::vector<uint8_t>& xbe,
              std::string& error);

}  // namespace xbox_image
