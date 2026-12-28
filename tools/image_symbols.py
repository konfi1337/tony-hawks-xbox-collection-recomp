"""Emit the host symbol header from the same profile the XBE translator uses."""
from pathlib import Path
import sys
import tomllib


def write_image_symbols(config_path: Path, output: Path):
    with config_path.open("rb") as f:
        config = tomllib.load(f)
    with (config_path.parent / "xdk" / str(config["xbe"]["xdk"]) / "layout.toml").open("rb") as f:
        layout = tomllib.load(f)
    image_name = Path(config["xbe"]["path"]).name
    lines = ["#pragma once", f'#define IMAGE_XBE "{image_name}"']
    functions = layout.get("symbols", {}) | config["symbols"]
    absent = 0
    for name, address in sorted(functions.items()):
        lines.append(f"#define HAS_{name} {int(address != 0)}")
        if address == 0:
            address = 0xFFFF0000 + absent
            absent += 1
        lines.append(f"#define SYM_{name} {address:08X}")
    for name, address in sorted((layout.get("data", {}) | config["data"]).items()):
        lines += [f"#define HAS_{name} {int(address != 0)}", f"#define SYM_{name} {address:08X}"]
    for name, offset in sorted((layout["layout"] | config.get("layout", {})).items()):
        lines.append(f"#define XDK_{name} 0x{offset:X}")
    abi = dict(layout.get("abi", {})) | config.get("abi", {})
    if abi:
        lines.append("#define IMAGE_ABI(X) " + " \\\n".join(
            f"X({name}, {', '.join(args)})" for name, args in sorted(abi.items())))
    output.write_text("\n".join(lines) + "\n")


if __name__ == "__main__":
    write_image_symbols(Path(sys.argv[1]), Path(sys.argv[2]))
