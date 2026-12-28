# Tony Hawk’s Xbox Collection Recomp (THXC)

<img src="app/src/main/res/drawable-nodpi/thxc_icon.webp" alt="THXC app icon" width="112">

THXC is an Android launcher and runtime for five Tony Hawk games from the original Xbox. It uses game copies supplied by the player. The APK contains no Xbox games or game executables.

## How it works

THXC checks the `default.xbe` inside a selected Xbox image against revisions it supports. On the first launch, an on-device compiler translates that executable into ARM64 code and stores the result in the app’s private storage. The Android host then runs the translated game and provides graphics, input, audio, and file access. Later launches can reuse the generated code until the runtime or translation profile changes.

Compilation does not make every Xbox release compatible: the executable must match a supported revision. Games are not downloaded by the app. Generated game code is not distributed with the APK or source archive.

## Start playing

1. Install a THXC APK on an Android 10 or later ARM64 device. Four games require Vulkan 1.1; THPS3 uses OpenGL ES 3.
2. Provide your own original Xbox game copy as a local, uncompressed ISO or XISO. On the welcome screen or Home, choose **Add games**, grant the requested file access, and select one or more images.
3. Check THXC’s game and revision matches, destination, and required storage. Copy is the default. Moving a local image requires separate confirmation. Duplicates start unchecked.
4. Choose a game on Home and press **Play**. Allow time and free storage for the first compilation. Later launches normally use the compiled result.

Game data is stored under `THXC/<game>/` in shared storage. THPS4 also accepts a checked extracted copy in its game folder or under `assets/`. Close a game before changing its image. On updates, legacy `THUG2/` and `THPS4/` folders move into `THXC/` only when the destination is empty.

THXC 1.0.0 uses the Android package `com.thxc.recomp` and installs alongside earlier beta packages. The two apps have separate settings and app-private data, although they may see the same shared `THXC/` game folders. Before switching, export important saves from the beta and import them in 1.0.0. This is especially important for THPS3, whose saves are app-private.

## Requirements and tested scope

- Android 10 or later and ARM64 (`arm64-v8a`). THUG, THUG2, THPS4, and THAW need Vulkan 1.1 with presentation support. THPS3 uses OpenGL ES 3.
- File access is needed to read and import user-supplied game data. Keep enough space for the image, game files, and generated code. Compilation checks for at least 512 MiB of free internal storage.
- The main physical test device is OnePlus Ace 5 (PKG110). Other devices and GPU families need further testing. Performance and behavior vary by game and device.

| Game | Year | Accepted game files and revision |
| --- | ---: | --- |
| Tony Hawk’s Pro Skater 3 (THPS3) | 2001 | European Xbox ISO/XISO (English, French, German) |
| Tony Hawk’s Pro Skater 4 (THPS4) | 2002 | Checked USA Xbox ISO/XISO or extracted copy |
| Tony Hawk’s Underground (THUG) | 2003 | Two checked XDK 5659 Xbox ISO/XISO revisions |
| Tony Hawk’s Underground 2 (THUG2) | 2004 | Checked Xbox ISO/XISO revision |
| Tony Hawk’s American Wasteland (THAW) | 2005 | Experimental match for the supplied XDK 5849 Xbox ISO/XISO revision |

Recognition of an image is distinct from testing gameplay. A supported image does not establish a complete playthrough or broad device compatibility.

## Controls, settings, and data

THXC offers touch controls, gamepad modes, eight touch themes, per-game layouts, launcher themes, five launcher languages, playtime totals, and an in-game settings menu. The default launcher background is dark grey. Neon graffiti is available for all five games; Team Hawk and Team Bam stickers are exclusive to THUG2. Layouts can be transferred between games or exported as `.thxc` profiles.

**Quick settings** can export a ZIP of launcher and game settings and import selected sections from a compatible archive. A one-step undo restores the affected settings after an import. A settings ZIP does **not** contain saves, game images, playtime, logs, or custom wallpaper pixels. Export saves separately before uninstalling or clearing app data. This is especially important for THPS3 saves, which are kept in app-private storage.

**Save backups** can export and import game save slots as ZIP files. Imports skip occupied slots. **Manage saves** can export or delete a slot; deletion first creates and verifies a local backup. Exit the game before transferring saves. Experimental autosave options are off by default; keep manual saves and verify that any autosave loads before relying on it.

**Export logs ZIP** prepares recent logs and device details for a bug report. Review the archive for personal paths or details before sharing it. For an issue report, include the app version, device and Android version, game and revision, steps to reproduce, and what happened. Do not attach game files or private saves.

Mods for THUG and THUG2 and THUG2’s online two-player mode are experimental. Mod verification is pending for the public release.

## Build from source

Build on Linux with Git, Ninja, Python 3.11+, JDK 21, and the Android SDK. Set `JAVA_HOME` and `ANDROID_HOME`, then install the pinned packages:

```sh
sdkmanager 'platforms;android-36' 'build-tools;36.0.0' 'ndk;28.2.13676358' 'cmake;3.31.6'
```

Download `scda-debug.apk` from the [SCDA Android compiler release](https://github.com/mogeldev/SCDA-XBERecomp-android/releases/tag/v1.0.0). The staging script verifies its SHA-256 and extracts game-independent ARM64 compiler components and libunwind:

```sh
python3 tools/stage_compiler.py /path/to/scda-debug.apk
```

Sign local builds with your own Android keystore outside the checkout. For a test key:

```sh
keytool -genkeypair -keystore /path/to/thxc-dev.jks -alias thxc \
  -keyalg RSA -keysize 2048 -validity 10000
```

Set `THXC_KEYSTORE` and `THXC_KEY_PASSWORD`. If the alias differs from `thxc`, also set `THXC_KEY_ALIAS`. Build from the repository root:

```sh
bash tools/build-apk.sh
```

The script fetches pinned SDL and native dependencies, builds an Android ARM64 APK, and verifies it. Internet access is required for the first dependency fetch. To create a source archive for the current `VERSION`, run `python3 tools/package-source.py`. An in-place update requires the same package ID and signing certificate as the installed APK; use a separate profile or device for a self-signed build.

## Sources, credits, and licenses

The Android host and controls are adapted from [THPS4-Port-Android](https://github.com/UnknuwProjects/THPS4-Port-Android) at `7627505b8cdbdaa09b6e0f486e06be1a43be123e`. The Xbox runtime and translator are based on [XboxXBERecomp](https://github.com/UnknuwProjects/XboxXBERecomp) at `1ee7d18290fae42e9c1e10c4fc73c3e6c6e8cb12`. The frame and symbol configuration uses [thug2-nx](https://github.com/ip-xc/thug2-nx). The on-device ARM64 compiler and compatibility headers are from [SCDA-XBERecomp-android](https://github.com/mogeldev/SCDA-XBERecomp-android). Third-party notices are in `app/src/main/assets/licenses`; see the corresponding [compiler source archive](https://github.com/mogeldev/SCDA-XBERecomp-android/releases/download/v1.0.0/SCDA-Android-1.0.0-rc.1-corresponding-source.zip).

Developed with assistance from OpenAI Codex.

THXC is distributed under [GPL-3.0](LICENSE); third-party components retain their licenses. Game names and trademarks belong to their owners.
