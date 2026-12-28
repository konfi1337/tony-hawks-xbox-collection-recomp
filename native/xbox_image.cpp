#include "xbox_image.h"

namespace xbox_image {

bool ReadGame(kernel::Disc& disc, const std::filesystem::path& path, std::vector<uint8_t>& xbe,
              std::string& error) {
    std::error_code ec;
    const auto size = std::filesystem::file_size(path, ec);
    if (ec) {
        error = "cannot read the size of the image";
        return false;
    }
    if (!disc.Open(path, error)) return false;
    const auto* data = disc.Find("data");
    const auto* entry = disc.Find("default.xbe");
    if (!entry || entry->dir || entry->size < 4 || entry->size > 16u * 1024 * 1024) {
        error = "the image needs a valid default.xbe";
        return false;
    }
    if (!data || !data->dir || data->children.empty()) {
        error = "the image needs a non-empty data folder";
        return false;
    }
    std::vector<const kernel::Disc::Entry*> pending{disc.Find(std::string_view{})};
    while (!pending.empty()) {
        const auto* dir = pending.back();
        pending.pop_back();
        for (const auto& file : dir->children) {
            if ((!file.dir || file.size) && (file.offset > size || file.size > size - file.offset)) {
                error = "the image is truncated";
                return false;
            }
            if (file.dir) pending.push_back(&file);
        }
    }
    if (!disc.Load("default.xbe", xbe)) {
        error = "default.xbe cannot be read";
        return false;
    }
    return true;
}

}  // namespace xbox_image
