#!/usr/bin/env python3
"""Package the Android sources and build files for the version in VERSION."""

from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile
import argparse
import re

ROOT = Path(__file__).resolve().parents[1]
ROOT_FILES = (
    ".gitignore", ".gitattributes", "CMakeLists.txt", "LICENSE", "README.md", "VERSION",
    "app/build.gradle", "app/src/main/AndroidManifest.xml",
    "build.gradle", "gradle.properties", "gradlew", "settings.gradle",
    "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties",
    "sdk/LICENSE", "sdk/SDK_VERSION",
    "app/src/main/assets/compiler/include/freestanding/cmath",
    "app/src/main/assets/compiler/include/freestanding/cstdint",
    "app/src/main/assets/compiler/include/freestanding/cstring",
    "app/src/main/assets/compiler/include/freestanding/limits",
    "app/src/main/assets/compiler/include/freestanding/type_traits",
)
SOURCE_DIRS = (
    "app/src/main/assets/compiler/config", "app/src/main/assets/compiler/include",
    "app/src/main/assets/launcher", "app/src/main/assets/licenses", "app/src/main/assets/touch",
    "app/src/main/java", "app/src/main/res", "cmake", "config", "native", "sdk", "src", "tools",
)
SOURCE_SUFFIXES = {
    ".c", ".cmake", ".cpp", ".h", ".inc", ".java", ".jpg", ".md", ".png", ".py",
    ".sh", ".toml", ".txt", ".webp", ".xml",
}


def source_files() -> list[Path]:
    files = [ROOT / name for name in ROOT_FILES]
    for name in SOURCE_DIRS:
        directory = ROOT / name
        if directory.is_symlink() or not directory.is_dir():
            raise SystemExit(f"Missing source directory: {name}")
        for path in directory.rglob("*"):
            if not path.is_file() or path.is_symlink():
                continue
            if path.suffix in SOURCE_SUFFIXES:
                files.append(path)
    for path in files:
        if path.is_symlink() or not path.is_file() or not path.resolve().is_relative_to(ROOT):
            raise SystemExit(f"Invalid source file: {path}")
    return sorted(files)


def main() -> None:
    version = (ROOT / "VERSION").read_text(encoding="utf-8").strip()
    if not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9.-]*", version):
        raise SystemExit("Invalid release version")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=ROOT / "out", help="destination directory")
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    name = f"thxc-{version}-source"
    output = args.out / (name + ".zip")
    temporary = output.with_suffix(".tmp")
    try:
        with ZipFile(temporary, "w", compression=ZIP_DEFLATED) as archive:
            for path in source_files():
                archive.write(path, f"{name}/{path.relative_to(ROOT).as_posix()}")
        with ZipFile(temporary) as archive:
            damaged = archive.testzip()
            if damaged:
                raise SystemExit(f"Damaged archive entry: {damaged}")
        temporary.replace(output)
    finally:
        temporary.unlink(missing_ok=True)
    print(output.resolve())


if __name__ == "__main__":
    main()
