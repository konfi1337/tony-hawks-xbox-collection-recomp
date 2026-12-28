#!/usr/bin/env python3
"""Stage the pinned upstream THPS4 host, without its pre-built guest or script patches."""

from pathlib import Path
import re
import shutil
import sys
from image_symbols import write_image_symbols

upstream, destination, config_path, sdk_d3d8, shared_menu = (Path(arg) for arg in sys.argv[1:])

# Keep the adapter local to our build. Upstream's tree stays pristine.
for tree in ("native", "src"):
    shutil.copytree(upstream / tree, destination / tree, dirs_exist_ok=True,
                    ignore=shutil.ignore_patterns("translation.cpp", "sigcheck.cpp", "*_linux.cpp"))
for stale in ("src/common/translation.cpp", "native/sigcheck.cpp"):
    (destination / stale).unlink(missing_ok=True)

def replace(text, old, new):
    if old not in text:
        raise ValueError(f"THPS4 host source changed near {old!r}")
    return text.replace(old, new, 1)

# Keep the six synchronous submission sites in the pinned renderer observable.
vk = destination / "native/vulkan.cpp"
text = replace(vk.read_text(), '#include "gpu/backend.h"', '#include "gpu/backend.h"\n#include "vulkan_sample.h"')
for anchor, reason in [
    ("void Flush() override { ", "Flush"),
    ("    ", "Init"),
    ("        ", "Upload"),
    ("    ", "Read"),
    ("if (need < kUploadSize / 4 && CurrentFrame().used + need > kUploadSize) ", "Draw"),
    ("    ", "Scale"),
]:
    text = replace(text, anchor + "Submit(true, false);", anchor + f"SubmitSync(Cause::{reason});")
if "Submit(true, false);" in text:
    raise ValueError("Unclassified THPS4 sync submission")
text = replace(text, "    void Submit(bool wait, bool present);", """    using Cause = VulkanSample::Cause;
    VulkanSample sample_;
    void SubmitSync(Cause cause) {
        ++sample_.causes_[size_t(cause)];
        ++sample_.sample_waits_;
        Submit(true, false);
    }
    void Submit(bool wait, bool present);""")
text = replace(text, "    void ResetFrame(Frame& f);", "    void ResetFrame(Frame& f, bool synchronous = false);")
text = replace(text, "VulkanBackend::ResetFrame(Frame& f)", "VulkanBackend::ResetFrame(Frame& f, bool synchronous)")
text = replace(text, "        ResetFrame(f);", "        ResetFrame(f, true);")
text = replace(text, "    WaitValue(f.value);", """    auto start = VulkanSample::Clock::now();
    WaitValue(f.value);
    (synchronous ? sample_.sync_ms_ : sample_.recycle_ms_) +=
        std::chrono::duration<double, std::milli>(VulkanSample::Clock::now() - start).count();""")
for method, counter in [("Draw", "++sample_.sample_draws_;"), ("Upload", "sample_.upload_sample_ += size;")]:
    pos = text.index("{", text.index("VulkanBackend::" + method + "(")) + 1
    text = text[:pos] + "\n    " + counter + text[pos:]
text = replace(text, "    if (el >= 0.5) {", """    sample_.Present(now, presents_, el, gpu_ns_);
    if (el >= 0.5) {""")
text = replace(text, "    void Flush() override {", """    // Draw and texture inputs have been copied to frame-owned allocations by
    // the time this command executes. GPU-only images stay ordered on one
    // queue. Sync reads them synchronously. RecordLate is the only asynchronous
    // copy that can become visible to guest code, so honor its exact fence.
    uint64_t late_value_ = 0;
    void WaitGuestIdle() override {
        ++sample_.idle_requests;
        if (!late_value_) return;
        if (late_value_ > value_) {
            Flush();
        } else {
            auto start = VulkanSample::Clock::now();
            WaitValue(late_value_);
            sample_.sync_ms_ += std::chrono::duration<double, std::milli>(VulkanSample::Clock::now() - start).count();
        }
        late_value_ = 0;
    }
    void Flush() override {""")
text = replace(text, "l.fence[slot] = value_ + 1;", "late_value_ = l.fence[slot] = value_ + 1;")
# Never let the upstream loader scan shared storage for a driver.
def replace_region(source, first, after, replacement=""):
    start = source.index(first)
    return source[:start] + replacement + source[source.index(after, start):]

text = replace_region(text, "// The GPU driver dispatch", "// the system driver. vkGetDeviceProcAddr", "// Use Vulkan from\n")
text = replace(text, "inline void* g_driver_lib = nullptr;", "")
text = replace_region(text, "inline bool g_driver_custom", "inline std::string g_driver_summary")
text = replace_region(text, "    if (g_driver_lib)", "    g_driver_summary =")
text = replace_region(text, "// choose the driver:", "// ImGui's backend")
text = replace_region(text, "    void TeardownPartial();", "\n")
text = replace_region(text, "void VulkanBackend::TeardownPartial()", "bool VulkanBackend::Init(")
text = replace_region(text, "    if (!OpenDriver())", "    alloc_.Init(pd_, dev_);",
                      "    if (!UseSystemDriver() || !CreateInstance() || !CreateSurface() || !PickDevice() || !CreateDevice()) return false;\n")
text = replace_region(text, "// The instance is made through", "bool VulkanBackend::CreateInstance()")
text = replace(text, "if (!g_driver_custom) LOGR(", "LOGR(")
text = replace_region(text, "    if (g_driver_custom) {", "if (!SDL_Vulkan_CreateSurface(host::Window()", "    ")
vk.write_text(text)

# The older SDK calls a menu automation hook superseded by THPS4's own bridge.
d3d8 = replace(sdk_d3d8.read_text(), "    menutouch::AutoJoinFrame(ctx);\n", "")
d3d8 = replace(d3d8, '#include "common/bridge.h"', '#include "common/bridge.h"\n#include "common/autosave.h"')
d3d8 = replace(d3d8, "    PortBridgePumpSave();", "    PortBridgePumpSave();\n    autosave::Pump(ctx);")
kick = d3d8.index("HLE_STDCALL(D3D_KickOffAndWaitForIdle, 0)")
d3d8 = d3d8[:kick] + replace(d3d8[kick:], "g_backend->Flush();", "g_backend->WaitGuestIdle();")
(destination / "d3d8.cpp").write_text(d3d8)

render = destination / "src/d3d/render_thread.cpp"
text = replace(render.read_text(), "RecordLate, Flush,", "RecordLate, GuestIdle, Flush,")
text = replace(text, "    void Flush() override {", """    void WaitGuestIdle() override {
        // Even a partially recorded batch can still reference guest memory.
        cur_->cmds.push_back(Cmd{Op::GuestIdle});
        Wait(Submit(), WaitFor::Flush, "guest idle");
    }

    void Flush() override {""")
text = replace(text, "            case Op::Flush:", """            case Op::GuestIdle: inner_->WaitGuestIdle(); break;
            case Op::Flush:""")
render.write_text(text)


main = destination / "native/main.cpp"
text = main.read_text()
text = replace(text, "ImGui::CreateContext();", "ImGui::CreateContext();\n    touch::InitLabelFont();")
text = replace(text, '#include "sigcheck.h"', '#include "game_code.h"\n#include "control_transfer.h"')
text = replace(text, "    app::Load();", "    app::Load();\n    touch::LoadLauncherTheme();\n    control_transfer::ApplyQueued();")
a = text.index("    // a re-signed copy")
b = text.index("    app::GameFiles game;", a)
text = text[:a] + text[b:]
text = replace(text, "    input::Init();", """    if (!gamecode::Load()) {
        SDL_ShowSimpleMessageBox(SDL_MESSAGEBOX_ERROR, "THPS4",
                                 "Could not load code generated from your Xbox copy.", g_window);
        return 1;
    }
    input::Init();""")
main.write_text(text)

host = destination / "native/host.h"
host_text = replace(host.read_text(), '"/storage/emulated/0/THPS4"', '"/storage/emulated/0/THXC/THPS4"')
host_text = replace(host_text, "namespace touch {", """namespace controls { enum class TouchTheme : uint8_t; }
namespace touch {
void InitLabelFont();
void ExitToLauncher();
const char* ThemeLabel(controls::TouchTheme theme);
controls::TouchTheme CurrentTheme();
void SetTheme(controls::TouchTheme theme);
void RestoreTheme(controls::TouchTheme theme);
void LoadLauncherTheme();""")
host.write_text(host_text)

info = destination / "src/common/game_info.cpp"
text = replace(info.read_text(), '.settings = "settings.toml"', '.settings = "thps4-settings.toml"')
text = replace(text, '#include "common/controls.h"', '#include "common/controls.h"\n#include "common/autosave.h"\n#include "host.h"')
text = replace(text, "    // the pre-game launcher's lists", "    touch::RestoreTheme(controls::Prof().touch_theme);\n    // the pre-game launcher's lists")
text = replace(text, '    if (auto v = t["mods_order"]', '    autosave::SetEnabled(o.autosave);\n    if (auto v = t["mods_order"]')
text = replace(text, '    t.insert_or_assign("controls", controls::ToCode(p));', """    controls::Profile saved = p;
    saved.touch_theme = touch::CurrentTheme();
    t.insert_or_assign("controls", controls::ToCode(saved));""")
text = replace(text, '        {"sensor_landscape",', '        {"autosave", &game::Opt().autosave, nullptr},\n        {"sensor_landscape",')
info.write_text(text)

options = destination / "src/common/options.h"
text = replace(options.read_text(), "    bool sensor_landscape", "    bool autosave = false;\n    bool sensor_landscape")
options.write_text(text)

hooks = destination / "src/game/hooks.cpp"
text = replace(hooks.read_text(), "void NoteLiveScript(uint32_t obj) { g_live_script = obj; }",
               "void NoteLiveScript(uint32_t obj) { g_live_script = obj; }\n"
               "uint32_t LatestLiveScript() { return g_live_script; }")
hooks.write_text(text)

# Keep stick clicks available to the guest. The Activity handles menu shortcuts.
pad_input = destination / "native/input.cpp"
text = replace_region(pad_input.read_text(), "            // L3+R3 together", "            // the panel's sensitivity")
text = replace_region(text, "    int first_slot =", "\n")
text = replace_region(text, "        if (a.first_slot", "\n")
pad_input.write_text(text)

menu = destination / "src/common/menu.cpp"
text = replace(menu.read_text(), '#include "common/controls.h"',
               '#include "common/controls.h"\n#include "common/autosave.h"\n#include "control_transfer.h"')
shared = shared_menu.read_text()
text = replace_region(text, "bool GearButton(", "bool g_just_opened",
                      shared[shared.index("// Theme-aware settings icon"):shared.index("bool g_just_opened")])
start = shared.index("void PageTouch(Options& o)")
end = shared.index("// The port's own mini player", start)
touch_page = shared[start:end].replace("THUG2 control code", "THPS4 control code").replace("kontrol THUG2", "kontrol THPS4").replace("control THUG2", "control THPS4").replace("controle THUG2", "controle THPS4")
a = text.index("void PageTouch(Options& o)")
b = text.index("// The port's own mini player", a)
tap = next(line for line in text[a:b].splitlines() if "Tap menu items to choose" in line)
touch_page = touch_page.replace("\n}\n", "\n" + tap + "\n}\n")
text = text[:a] + touch_page + text[b:]
start = shared.index("void PageAbout() {")
end = shared.index("// the panel:", start)
about = shared[start:end].replace("Tony Hawk's Underground 2", "Tony Hawk’s Xbox Collection / THPS4")
about = replace(about, '    ImGui::Spacing();', """    if (ImGui::Button("THPS4 Android / UnknuwProjects", ImVec2(-1, 58)))
        SDL_OpenURL("https://github.com/UnknuwProjects/THPS4-Port-Android");
    ImGui::Spacing();
    ImGui::Checkbox(L("Dump textures as PNG", "Dump tekstur sebagai PNG",
                      "Volcar texturas como PNG", "Exportar texturas como PNG"), &game::Opt().dump_textures);
    ImGui::TextDisabled("%s", app::TextureModSummary().c_str());
    ImGui::Spacing();""")
about = replace(about, '    ImGui::Separator();', """    if (auto_save && autosave::LastStatus() == autosave::Status::Unavailable)
        Hint(L("Autosave is unavailable in this game session.", "Simpan otomatis tidak tersedia.",
               "El autoguardado no está disponible.", "O salvamento automático não está disponível."));
    ImGui::Separator();""")
a = text.index("void PageAbout() {")
b = text.index("// the panel:", a)
text = text[:a] + about + text[b:]
text = replace_region(text, '    Hint(L("Custom driver:', "\n")
# Use the common menu actions, controller visibility and shortcut hints.
for first, last in [('        if (ImGui::Button(L("Save", "Simpan", "Guardar", "Salvar"), ImVec2(200, 64)))', '        ImGui::PopStyleColor(4);'),
                    ('    if (Opt().panel_toggle)', '    if (Opt().show_fps)'),
                    ('    ImGui::TextDisabled("%s", L("Open/close: the gear', '\n')]:
    marker = '        const float action = ' if 'Simpan' in first else ('    if (controls::menu_requested' if 'panel_toggle' in first else '    ImGui::TextDisabled("%s", L("Menu: gear')
    start = shared.index(marker)
    text = replace_region(text, first, last, shared[start:shared.index(last, start)])
menu.write_text(text)

files = destination / "native/game_files.cpp"
text = files.read_text()
text = replace(text, '#include "image_symbols.h"', '''#include "image_symbols.h"
#include "xbox_image.h"
#include <SDL3/SDL_system.h>
#include <jni.h>''')
# Retain the SHA implementation, file reader and mod helpers.
start = text.index("// the THPS4 folders on each SD card")
end = text.index("// the game's data folder beside the xbe", start)
text = text[:start] + text[end:]
start = text.index("std::string Utf8(")
end = text.index("\n}  // namespace", text.index("int Search(GameFiles& game)", start))
text = text[:start] + '''std::string LaunchPath(const char* method) {
    auto* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
    if (!env) return {};
    auto activity = static_cast<jobject>(SDL_GetAndroidActivity());
    if (!activity) return {};
    jclass cls = env->GetObjectClass(activity);
    jmethodID getter = cls ? env->GetMethodID(cls, method, "()[B") : nullptr;
    auto value = getter ? static_cast<jbyteArray>(env->CallObjectMethod(activity, getter)) : nullptr;
    std::string path;
    if (value && !env->ExceptionCheck()) {
        jsize size = env->GetArrayLength(value);
        if (size > 0 && size <= 4096) {
            path.resize(size);
            env->GetByteArrayRegion(value, 0, size, reinterpret_cast<jbyte*>(path.data()));
        }
        env->DeleteLocalRef(value);
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        path.clear();
    }
    if (cls) env->DeleteLocalRef(cls);
    env->DeleteLocalRef(activity);
    return path;
}

bool Search(GameFiles& game) {
    fs::path directory = LaunchPath("getGameDirectory");
    fs::path image = LaunchPath("getGameImagePath");
    std::vector<uint8_t> xbe;
    std::unique_ptr<kernel::Disc> disc;
    if (directory.empty()) return false;
    if (image.empty()) {
        fs::path executable = LaunchPath("getGameExecutable");
        if (executable.empty() || !HasGameData(directory) || !ReadHostFile(executable, xbe))
            return false;
    } else {
        disc = std::make_unique<kernel::Disc>();
        std::string error;
        if (!xbox_image::ReadGame(*disc, image, xbe, error)) {
            LOGE("THPS4 disc: %s", error.c_str());
            return false;
        }
    }
    if (Sha1(xbe) != kImageSha1) return false;
    game = {std::move(directory), std::move(xbe)};
    kernel::MountDisc(std::move(disc));
    return true;
}
''' + text[end:]
# The original archives are read from the user's game. No replacement scripts are shipped.
a = text.index("namespace {\n\n// the game's own qb.prx")
b = text.index("bool FindGame(GameFiles& game)", a)
text = text[:a] + "void PrepareTranslation() {}\n\n" + text[b:]
a = text.index("bool FindGame(GameFiles& game)")
b = text.index("\n}  // namespace app", a)
text = text[:a] + '''bool FindGame(GameFiles& game) {
    if (!Search(game)) {
        SDL_ShowSimpleMessageBox(SDL_MESSAGEBOX_ERROR, "THPS4",
                                 "The selected Xbox files could not be opened.", host::Window());
        return false;
    }
    g_game_dir = game.dir;
    fs::path mods_dir;
    if (!FindChild(g_game_dir, "mods", mods_dir)) mods_dir = g_game_dir / "Mods";
    SetTextureModDirs({(mods_dir / "Textures").string()}, (fs::path(host::kShared) / "Textures" / "Dump").string());
    LoadMods();
    PrepareSoundtrack();
    mymusic::Start((fs::path(host::kShared) / "Music").string());
    return true;
}
''' + text[b:]
files.write_text(text)

# Redirect upstream's profile guards to the originals in the generated guest.
hooks = (destination / "src/game/hooks.cpp").read_text()
guards = re.findall(r"^PROFILE_GUARD\(sub_([0-9A-Fa-f]{8}),", hooks, re.MULTILINE)
if not guards:
    raise ValueError("THPS4 profile guards could not be located")
(destination / "guest_forwards.h").write_text("".join(
    f"FORWARD_GUEST(__imp__sub_{address}, 0x{address})\n" for address in guards))

write_image_symbols(config_path, destination / "image_symbols.h")
