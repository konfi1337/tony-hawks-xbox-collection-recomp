"""Extract and verify the ARM64 compiler tools from the SCDA source release."""
import hashlib
import pathlib
import shutil
import sys
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
MAIN = ROOT / "app/src/main"
EXPECTED = "793b2a102e8636f81fb895d997925d292d1413d9ca5970e6d24ca6f694683250"
TOOLS = {
    "libc++_compil.so", "libclang-cpp.so", "libffi.so", "libiconv.so", "libLLVM.so",
    "libprobe_clang.so", "libprobe_lld.so", "libtz.so", "libxml2.so", "libzstd.so",
}

archive = pathlib.Path(sys.argv[1])
with archive.open("rb") as source:
    if hashlib.file_digest(source, "sha256").hexdigest() != EXPECTED:
        raise SystemExit("Unexpected compiler APK digest")

with zipfile.ZipFile(archive) as source:
    arm64 = MAIN / "jniLibs/arm64-v8a"
    arm64.mkdir(parents=True, exist_ok=True)
    for name in sorted(TOOLS):
        (arm64 / name).write_bytes(source.read(f"lib/arm64-v8a/{name}"))
    name = "assets/compiler/arm64-v8a/libunwind.a"
    (MAIN / name).parent.mkdir(parents=True, exist_ok=True)
    (MAIN / name).write_bytes(source.read(name))

compiler = MAIN / "assets/compiler"
(compiler / "include/cpu").mkdir(parents=True, exist_ok=True)
for path in ("x86_context.h", "x86_ops.h"):
    shutil.copyfile(ROOT / "sdk/runtime/cpu" / path, compiler / "include/cpu" / path)
(compiler / "config").mkdir(parents=True, exist_ok=True)
shutil.copyfile(ROOT / "config/game.toml", compiler / "config/game.toml")
shutil.copytree(ROOT / "config/xdk/5849", compiler / "config/xdk/5849", dirs_exist_ok=True)
