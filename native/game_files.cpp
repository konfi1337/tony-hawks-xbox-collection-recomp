// The game on Android: its files or a disc image (.iso) in the THUG2 folder on the phone's storage
// or on an SD card (all files access granted), or in the app's own assets folder. The xbe must be the one this build was
// recompiled from; its sha1 is checked before anything boots.
#include <SDL3/SDL.h>
#include <jni.h>
#include <optional>

#include <algorithm>
#include <cctype>
#include <cstring>
#include <fstream>
#include <set>

#include "app/app.h"
#include "common/mymusic.h"
#include "common/options.h"
#include "common/qbkey.h"
#include "core/log.h"
#include "host.h"
#include "image_symbols.h"
#include "kernel/crypto.h"
#include "kernel/disc.h"
#include "kernel/kernel.h"
#include "xbox_image.h"

extern const char kImageSha1[];  // the xbe recompiled into this library, written by CMake
#ifdef MULTIGAME_THUG
extern const char kThugEuropeSha1[];
#endif

namespace app {

namespace {

namespace fs = std::filesystem;

// the THUG2 folders on each SD card or USB stick Android has mounted, /storage/<volume id>/THXC/THUG2;
// all files access reads them as it does the phone's own storage
std::vector<fs::path> RemovableFolders() {
    std::vector<fs::path> out;
    std::error_code ec, dir_ec;
    for (auto& e : fs::directory_iterator("/storage", ec)) {
        std::string name = e.path().filename().string();
        if (name == "emulated" || name == "self" || !e.is_directory(dir_ec)) continue;
        out.push_back(e.path() / "THXC" / host::kGameFolder);
    }
    if (ec) LOGW("game: /storage cannot be listed: %s", ec.message().c_str());
    std::sort(out.begin(), out.end());
    return out;
}

std::vector<fs::path> AssetFolders() {
    std::vector<fs::path> out = {fs::path(host::kShared), fs::path(host::kShared) / "assets"};
    for (const fs::path& card : RemovableFolders()) {
        out.push_back(card);
        out.push_back(card / "assets");
    }
    out.push_back(ExeDir() / "assets");
    return out;
}

std::string Sha1(const std::vector<uint8_t>& data) {
    alignas(8) uint8_t ctx[128];
    uint8_t digest[20];
    crypto::ShaInit(ctx);
    crypto::ShaUpdate(ctx, data.data(), data.size());
    crypto::ShaFinal(ctx, digest);
    std::string hex;
    for (uint8_t b : digest) {
        hex += "0123456789abcdef"[b >> 4];
        hex += "0123456789abcdef"[b & 15];
    }
    return hex;
}

bool ReadHostFile(const fs::path& path, std::vector<uint8_t>& out) {
    std::ifstream f(path, std::ios::binary);
    if (!f) return false;
    out.assign(std::istreambuf_iterator<char>(f), {});
    return true;
}

std::string Utf8(const wchar_t* w) {
    std::string s;
    for (; w && *w; w++) s += *w < 0x80 ? char(*w) : '?';
    return s;
}

// A missing extra is used by callers outside the launcher. An empty value
// explicitly selects the extracted game, including when an ISO is present.
std::optional<fs::path> LauncherSource() {
    auto* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
    auto activity = static_cast<jobject>(SDL_GetAndroidActivity());
    if (!env || !activity) return std::nullopt;
    std::optional<fs::path> source;
    jclass cls = env->GetObjectClass(activity);
    if (cls) {
        auto method = env->GetMethodID(cls, "getGameImagePath", "()[B");
        if (method) {
            auto bytes = static_cast<jbyteArray>(env->CallObjectMethod(activity, method));
            if (bytes && !env->ExceptionCheck()) {
                std::string path(size_t(env->GetArrayLength(bytes)), '\0');
                if (!path.empty())
                    env->GetByteArrayRegion(bytes, 0, jsize(path.size()), reinterpret_cast<jbyte*>(path.data()));
                if (!env->ExceptionCheck()) source = fs::path(path);
                env->DeleteLocalRef(bytes);
            }
        }
        env->DeleteLocalRef(cls);
    }
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(activity);
    return source;
}

// no game yet: the log says where it goes; this waits a moment before looking again, keeping
// SDL's events moving
void WaitForGame() {
    static bool logged = false;
    if (!logged) {
        std::string cards;
        for (const fs::path& card : RemovableFolders()) cards += ", " + card.string();
        LOGE("game: no game files in %s%s or %s, waiting for them", host::kShared, cards.c_str(),
             (ExeDir() / "assets").string().c_str());
        logged = true;
    }
    for (int i = 0; i < 10; i++) {
        SDL_Event e;
        while (SDL_PollEvent(&e))
            if (e.type == SDL_EVENT_QUIT || e.type == SDL_EVENT_TERMINATING) {
                logx::Flush();
                std::_Exit(0);
            }
        SDL_Delay(100);
    }
}

int Search(GameFiles& game, const std::optional<fs::path>& source) {
    auto consider = [&](const fs::path& assets, const fs::path& name, std::vector<uint8_t> xbe,
                        std::unique_ptr<kernel::Disc> disc) {
        std::string sha = Sha1(xbe);
        bool match = sha == kImageSha1;
#ifdef MULTIGAME_THUG
        // The supported European disc differs in its certificate header;
        // its translated game sections match the original THUG revision.
        match = match || sha == kThugEuropeSha1;
#endif
        LOGR("Game: %s in %s, sha1 %s%s", IMAGE_XBE, name.string().c_str(), sha.c_str(),
             match ? "" : ", another release");
        if (match) {
            game = {assets, std::move(xbe)};
            kernel::MountDisc(std::move(disc));
            return true;
        }
        return false;
    };

    auto openImage = [&](const fs::path& assets, const fs::path& image) {
        auto disc = std::make_unique<kernel::Disc>();
        std::vector<uint8_t> xbe;
        std::string error;
        if (!xbox_image::ReadGame(*disc, image, xbe, error)) {
            LOGW("game: %s: %s", image.string().c_str(), error.c_str());
            return false;
        }
        return consider(assets, image, std::move(xbe), std::move(disc));
    };
    if (source) {
        return !source->empty() && openImage(host::kShared, *source) ? 1 : -1;
    }

    std::error_code ec;
    for (const fs::path& assets : AssetFolders()) {
        if (!fs::is_directory(assets, ec)) continue;
        std::vector<fs::path> isos;
        for (auto& e : fs::directory_iterator(assets, ec)) {
            std::string ext = e.path().extension().string();
            std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) { return char(std::tolower(c)); });
            if ((ext == ".iso" || ext == ".xiso") && e.is_regular_file(ec)) isos.push_back(e.path());
        }
        std::sort(isos.begin(), isos.end());
        for (const auto& image : isos)
            if (openImage(assets, image)) return 1;
    }

    return 0;
}

}  // namespace

namespace {

// the found game's folder, kept so the panel's language switch can rebuild the
// translation without searching again
fs::path g_game_dir;

// one folder level down, any case (a copy off a FAT card may be lower case)
bool FindChild(const fs::path& dir, const char* name, fs::path& out) {
    std::error_code ec;
    for (auto& e : fs::directory_iterator(dir, ec)) {
        std::string n = e.path().filename().string();
        std::transform(n.begin(), n.end(), n.begin(), [](unsigned char c) { return char(std::tolower(c)); });
        if (n == name) {
            out = e.path();
            return true;
        }
    }
    return false;
}

}  // namespace

// ---------------------------------------------------------------------------
// The mod loader (docs/MODS.md). A Mods folder beside the game mirrors the
// disc's layout; every file under data\ in it (or in a pack subfolder that
// holds a data folder) is registered as a memory substitute, so the game
// reads the mod's file instead of its own - replacement textures, decks,
// sounds, models, whole levels. Registered before PrepareTranslation, and
// data\pre\qb.prx is refused outright: that file belongs to the port's own
// in-memory patch (translation, Exit item, Port Settings screen).
// ---------------------------------------------------------------------------

std::string g_mods_summary = "Mods: not scanned yet";  // replaced by the scan, in the boot language
uint32_t g_mods_hash = 0;  // the loaded mod set's fingerprint (section 137), set by LoadMods
std::string g_mods_root;   // the Mods folder LoadMods scanned
std::vector<std::pair<std::string, std::string>> g_pack_dirs;  // enabled packs: (key, folder)

std::string ModKey(const fs::path& rel) {
    std::string key = rel.generic_string();
    for (char& c : key) c = char(std::toupper((unsigned char)c));
    std::replace(key.begin(), key.end(), '/', '\\');
    return key;
}

// the launcher's '|'-separated settings lists (pack order and switches)
std::vector<std::string> SplitList(const std::string& s) {
    std::vector<std::string> out;
    size_t pos = 0;
    while (pos <= s.size()) {
        size_t bar = s.find('|', pos);
        std::string item = s.substr(pos, bar == std::string::npos ? bar : bar - pos);
        if (!item.empty()) out.push_back(item);
        if (bar == std::string::npos) break;
        pos = bar + 1;
    }
    return out;
}

bool PackDisabled(const std::string& key) {
    for (const std::string& d : SplitList(game::Opt().mods_disabled))
        if (d == key) return true;
    return false;
}

// fingerprint mixing (section 137): FNV-1a over labelled parts, and a
// plain CRC-32 for file contents
void FnvBytes(uint32_t& h, const void* data, size_t len) {
    const uint8_t* p = static_cast<const uint8_t*>(data);
    for (size_t i = 0; i < len; i++) {
        h ^= p[i];
        h *= 16777619u;
    }
}
void FnvStr(uint32_t& h, const std::string& s) {
    FnvBytes(h, s.data(), s.size());
    h ^= 0xFF;
    h *= 16777619u;
}
void FnvU32(uint32_t& h, uint32_t v) { FnvBytes(h, &v, sizeof(v)); }
void FnvU64(uint32_t& h, uint64_t v) { FnvBytes(h, &v, sizeof(v)); }
uint32_t ModsCrc32(const uint8_t* data, size_t len) {
    static uint32_t table[256];
    static std::once_flag once;
    std::call_once(once, [] {
        for (uint32_t i = 0; i < 256; i++) {
            uint32_t c = i;
            for (int k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320u ^ (c >> 1) : c >> 1;
            table[i] = c;
        }
    });
    uint32_t crc = 0xFFFFFFFFu;
    for (size_t i = 0; i < len; i++) crc = table[(crc ^ data[i]) & 0xFF] ^ (crc >> 8);
    return crc ^ 0xFFFFFFFFu;
}


// a summary string in the player's language (0 EN, 1 ID, 2 ES, 3 PT-BR)
static const char* Lang4(const char* en, const char* id, const char* es, const char* pt) {
    switch (game::Opt().language) {
        case 1: return id;
        case 2: return es;
        case 3: return pt;
        default: return en;
    }
}

void LoadMods() {
    if (!game::Opt().enable_mods) {
        g_mods_summary = Lang4("Mods: disabled in settings", "Mod: nonaktif di pengaturan", "Mods: desactivados en los ajustes", "Mods: desativados nos ajustes");
        uint32_t h = 2166136261u;
        FnvStr(h, "mods-off");
        g_mods_hash = h;
        LOGI("mods: disabled in settings");
        return;
    }
    if (g_game_dir.empty()) {
        g_mods_summary = Lang4("Mods: not scanned yet", "Mod: belum dipindai", "Mods: aún sin escanear", "Mods: ainda não verificados");
        return;
    }
    fs::path mods;
    if (!FindChild(g_game_dir, "mods", mods)) {
        g_mods_summary = Lang4("Mods: none (no Mods folder beside the game)", "Mod: tidak ada (tidak ada folder Mods di samping game)", "Mods: ninguno (no hay carpeta Mods junto al juego)", "Mods: nenhum (sem pasta Mods ao lado do jogo)");
        uint32_t h = 2166136261u;
        FnvStr(h, "no-mods");
        g_mods_hash = h;
        LOGI("mods: no Mods folder beside the game");
        return;
    }
    g_mods_root = mods.string();
    g_pack_dirs.clear();
    std::error_code ec;
    // the packs: the Mods folder itself ("<loose>") plus each subfolder
    // holding a data folder, a skater.ini or a mod.ini. The launcher's
    // order string names the priority (highest first); registration runs
    // lowest priority first because later registrations win. Packs the
    // launcher switched off are skipped; packs it has never seen keep
    // the old behaviour (name order, under the listed ones).
    std::vector<std::pair<fs::path, std::string>> found{{mods, {}}};
    std::vector<fs::path> packs;
    for (auto& e : fs::directory_iterator(mods, ec)) {
        if (!e.is_directory(ec)) continue;
        fs::path probe;
        if (FindChild(e.path(), "data", probe) || FindChild(e.path(), "skater.ini", probe) ||
            FindChild(e.path(), "mod.ini", probe) || FindChild(e.path(), "textures", probe))
            packs.push_back(e.path());
    }
    std::sort(packs.begin(), packs.end());
    for (const fs::path& p : packs) found.push_back({p, p.filename().string()});
    auto key_of = [](const std::string& display) {
        return display.empty() ? std::string("<loose>") : display;
    };
    std::vector<std::string> order = SplitList(game::Opt().mods_order);
    std::vector<std::pair<fs::path, std::string>> roots, listed;
    for (const auto& r : found) {
        if (PackDisabled(key_of(r.second))) {
            LOGI("mods: pack %s is switched off in the launcher", key_of(r.second).c_str());
            continue;
        }
        if (std::find(order.begin(), order.end(), key_of(r.second)) != order.end())
            listed.push_back(r);
        else
            roots.push_back(r);
    }
    std::sort(listed.begin(), listed.end(), [&](const auto& a, const auto& b) {
        return std::find(order.begin(), order.end(), key_of(a.second)) >
               std::find(order.begin(), order.end(), key_of(b.second));
    });
    roots.insert(roots.end(), listed.begin(), listed.end());
    for (const auto& r : roots)
        if (!r.second.empty()) g_pack_dirs.push_back({key_of(r.second), r.first.string()});

    size_t total = 0;
    int loaded = 0, skipped = 0;
    uint32_t mh = 2166136261u;
    FnvStr(mh, "modset-v1");
    for (const auto& [root, pack] : roots) {
        FnvStr(mh, key_of(pack));
        fs::recursive_directory_iterator it(root, ec), end;
        for (; !ec && it != end; it.increment(ec)) {
            if (!it->is_regular_file(ec)) continue;
            const fs::path file = it->path();
            fs::path rel = file.lexically_relative(root);
            std::string key = ModKey(rel);
            if (key.rfind("DATA\\", 0) != 0) continue;  // only the game's data tree is served
            auto size = fs::file_size(file, ec);
            if (ec || size == 0 || size > 96ull * 1024 * 1024 || total + size > 384ull * 1024 * 1024) {
                skipped++;
                LOGW("mods: skipped %s (%llu bytes)", file.string().c_str(), (unsigned long long)size);
                continue;
            }
            if (key == "DATA\\PRE\\QB.PRX") {
                skipped++;
                LOGI("mods: %s not loaded - qb.prx belongs to the port's own patch", file.string().c_str());
                continue;
            }
            std::vector<uint8_t> bytes;
            if (!ReadHostFile(file, bytes)) {
                skipped++;
                continue;
            }
            total += bytes.size();
            loaded++;
            FnvStr(mh, key);
            FnvU64(mh, bytes.size());
            FnvU32(mh, ModsCrc32(bytes.data(), bytes.size()));
            if (loaded <= 200)
                LOGI("mods: %s (%zu bytes)%s", key.c_str(), bytes.size(),
                     pack.empty() ? "" : (" [pack " + pack + "]").c_str());
            kernel::SetFileSubstitute(rel.generic_string(),
                                      std::make_shared<const std::vector<uint8_t>>(std::move(bytes)));
        }
    }
    // the fingerprint also covers what the substitute loop does not read:
    // skater.ini (character packs) by content, texture replacements by
    // path + size (they change looks, not the simulation)
    for (const auto& [root, pack] : roots) {
        fs::path ini;
        if (FindChild(root, "skater.ini", ini)) {
            std::vector<uint8_t> bytes;
            if (ReadHostFile(ini, bytes)) {
                FnvStr(mh, "skater.ini");
                FnvU32(mh, ModsCrc32(bytes.data(), bytes.size()));
            }
        }
        fs::path tex;
        if (FindChild(root, "textures", tex)) {
            std::error_code tec;
            fs::recursive_directory_iterator tit(tex, tec), tend;
            for (; !tec && tit != tend; tit.increment(tec)) {
                if (!tit->is_regular_file(tec)) continue;
                auto sz = fs::file_size(tit->path(), tec);
                if (tec) continue;
                FnvStr(mh, ModKey(tit->path().lexically_relative(root)));
                FnvU64(mh, sz);
            }
        }
    }
    g_mods_hash = mh ? mh : 1;
    g_mods_summary = std::string(Lang4("Mods: ", "Mod: ", "Mods: ", "Mods: ")) + std::to_string(loaded) + Lang4(" files loaded (", " file termuat (", " archivos cargados (", " arquivos carregados (") +
                     std::to_string(total / (1024 * 1024)) + " MB)" +
                     (roots.size() > 1 ? ", " + std::to_string(roots.size() - 1) + Lang4(" packs", " paket", " paquetes", " pacotes") : "") +
                     (skipped ? ", " + std::to_string(skipped) + Lang4(" skipped", " dilewati", " omitidos", " ignorados") : "");
    LOGI("mods: %s", g_mods_summary.c_str());
    // texture replacements follow the same priority: roots are in
    // registration order (lowest priority first), so walk them backwards;
    // each pack may carry its own Textures folder beside the loose one
    std::vector<std::string> tex_dirs;
    for (auto it = roots.rbegin(); it != roots.rend(); ++it) {
        fs::path tex;
        if (FindChild(it->first, "textures", tex)) tex_dirs.push_back(tex.string());
    }
    if (!tex_dirs.empty())
        app::SetTextureModDirs(tex_dirs, (fs::path(host::kShared) / "Textures" / "Dump").string());
}

std::string ModsSummary() { return g_mods_summary; }

uint32_t ModsSetHash() { return g_mods_hash; }

std::string ModsRoot() {
    if (!g_mods_root.empty()) return g_mods_root;
    if (g_game_dir.empty()) return "";
    fs::path m;
    if (FindChild(g_game_dir, "mods", m)) return m.string();
    return (g_game_dir / "Mods").string();
}

std::vector<std::pair<std::string, std::string>> ModPackDirs() { return g_pack_dirs; }

std::vector<std::string> AllPackKeys() {
    std::vector<std::string> out;
    if (g_mods_root.empty()) return out;
    std::error_code ec;
    for (auto& e : fs::directory_iterator(g_mods_root, ec)) {
        if (!e.is_directory(ec)) continue;
        fs::path probe;
        if (FindChild(e.path(), "data", probe) || FindChild(e.path(), "skater.ini", probe) ||
            FindChild(e.path(), "mod.ini", probe) || FindChild(e.path(), "textures", probe))
            out.push_back(e.path().filename().string());
    }
    std::sort(out.begin(), out.end());
    return out;
}

uint32_t BaseDataHash() {
    static std::once_flag once;
    static uint32_t hash = 0;
    std::call_once(once, [] {
        uint32_t h = 2166136261u;
        FnvStr(h, "basedata-v2");
        std::vector<std::pair<std::string, uint64_t>> manifest;
        if (const auto* disc = kernel::MountedDisc()) {
            using Entry = kernel::Disc::Entry;
            if (const auto* data = disc->Find("data")) {
                std::vector<std::pair<const Entry*, fs::path>> dirs{{data, {}}};
                while (!dirs.empty()) {
                    auto [dir, path] = std::move(dirs.back());
                    dirs.pop_back();
                    for (const auto& entry : dir->children) {
                        auto relative = path / entry.name;
                        if (entry.dir) dirs.emplace_back(&entry, std::move(relative));
                        else manifest.emplace_back(ModKey(relative), entry.size);
                    }
                }
            }
        } else if (!g_game_dir.empty()) {
            fs::path data;
            std::error_code ec;
            if (FindChild(g_game_dir, "data", data) && fs::is_directory(data, ec)) {
                fs::recursive_directory_iterator it(data, ec), end;
                for (; !ec && it != end; it.increment(ec)) {
                    if (!it->is_regular_file(ec)) continue;
                    const auto size = it->file_size(ec);
                    if (!ec) manifest.emplace_back(ModKey(it->path().lexically_relative(data)), size);
                }
            }
        }
        std::sort(manifest.begin(), manifest.end());
        for (const auto& [name, size] : manifest) {
            FnvStr(h, name);
            FnvU64(h, size);
        }
        hash = h ? h : 1;
    });
    return hash;
}

void PrepareTranslation() {}

bool FindGame(GameFiles& game) {
    const auto source = LauncherSource();
    // the activity is up and the player can still be copying the game over: keep looking
    for (;;) {
        int found = Search(game, source);
        if (found) {
            if (found > 0) {
                g_game_dir = game.dir;
                app::SetTextureModDirs({}, (fs::path(host::kShared) / "Textures" / "Dump").string());
                LoadMods();
                PrepareSoundtrack();
                mymusic::Start((fs::path(host::kShared) / "Music").string());
            }
            return found > 0;
        }
        WaitForGame();
    }
}

}  // namespace app
