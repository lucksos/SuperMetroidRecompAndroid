# Android build

An arm64 Android build of the same native program the desktop releases run.
Play it with a Bluetooth or USB controller or with the on-screen pad.

The ROM is never part of this repository or of the APK. You need your own
dump of Super Metroid (Japan, USA) twice: once on your computer, to generate
the recompiled C, and once on the device, where the app asks for it on first
launch.

## Requirements (Windows)

- Git for Windows, with Git Bash.
- Python 3.11 or newer, as `python` on PATH.
- Rust 1.85 or newer through rustup. It builds the framework's analyzer.
- CMake 3.20 or newer on PATH. The generator uses it to build its Python
  environment.
- Android Studio, or the command-line SDK, with:
  - Android SDK Platform 34,
  - NDK 26.3.11579264,
  - CMake 3.31.6 (from the SDK Manager; the shared cores need 3.24+).
- JDK 17 or 21. Android Studio's bundled JBR works: set `JAVA_HOME` to it
  (for example `C:\Program Files\Android\Android Studio\jbr`).
- `ANDROID_HOME` set to the SDK folder, or an `android/local.properties`
  with `sdk.dir=...`.

Python from the Microsoft Store runs sandboxed and cannot see
`%LOCALAPPDATA%\Android`. With it, keep the SDK somewhere else (for example
`C:\SNESDev\android-sdk`) and point `android/local.properties` at it.

Linux and macOS work the same way with the equivalent packages.

## Build

From a clone with submodules (`git clone --recurse-submodules`, or let the
script run `git submodule update --init --recursive`):

```powershell
python android\build_android.py `
    --rom "D:\ROMs\Super Metroid (Japan, USA) (En,Ja).sfc" `
    --build-dir D:\SNESDev\sm-android `
    --cache D:\SNESDev\cache
```

The script:

1. checks the submodules,
2. downloads the pinned SDL2 source (2.32.8) and its Java glue, verified by
   SHA-256 (the same as `fetch_sdl.sh`),
3. generates the recompiled C from your ROM into `<build-dir>/generated` with
   the framework's generator. This is the step `snesrecomp/tools/build_game.py`
   runs, without also building the desktop program. It is skipped when the ROM
   and generation inputs have not changed,
4. runs `gradlew assembleDebug` with that folder.

The APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`.
Install it with `adb install -r` or copy it to the device.

Keep `--build-dir` and `--cache` outside the repository. The framework also
refuses build and cache folders on `C:` when you run its desktop build on
Windows.

### Android Studio

Run the script once with `--skip-gradle`, then add the printed line to
`android/gradle.properties` (not committed with your path) or
`%USERPROFILE%\.gradle\gradle.properties`:

```
snesrecomp.generatedDir=D:/SNESDev/sm-android/generated
```

and open the `android/` folder.

## First launch

The app opens the system file picker. Choose your ROM. A copied `.smc` with a
512-byte header is accepted. The app checks the SHA-256 against
`rom_identity.txt` and stores the bare image in its private storage. It never
asks for storage permission. To pick a different file later, long-press the
app icon and choose **Change ROM**.

The app copies the repository's `config.ini` into its data folder on first
launch. That copy is the player's afterwards, as on desktop.

## Home screen, mods and on-screen controls

After the ROM is stored, the app opens on a small home screen: **Play**
(focused, so a controller's A starts the game), **Mods**, **On-screen
controls** (Automatic / Always / Off) and **Change ROM**.

**Mods** lists the title's packages from `mods/preloaded` (shipped in the APK
as data) and writes `state.toml` in the format the framework's mod runtime
reads, with its rules: enabling a feature enables what it requires, disabling
one disables its dependents, and features claiming the same plugin are
alternatives. Changes apply the next time the game starts. Display options
(widescreen, aspect ratio, presentation FPS) are in the pause menu's
**Options** tab: Start, then L or R.

The on-screen pad (D-pad, B/A/Y/X, L/R, Select/Start) is drawn over the game.
A touch between two face buttons presses both. In Automatic mode it hides
while a controller is connected or used, and a tap brings it back.

## Entry-level phones

On first launch the app applies phone-friendly defaults once: widescreen at
16:9 (not Fit, which on a 20:9 phone draws about twice the pixels of 4:3);
neighbouring-room gameplay, continuous transitions and the automatic
diagnostic replay off (all but the replay can be turned back on in the pause
menu's Options tab), and the audio buffer is 1024 samples. Native code
is scheduled for Cortex-A53/A55 cores (`-mcpu=cortex-a53`, still plain
ARMv8-A). On an 8x Cortex-A53 phone (MediaTek Helio G35) gameplay with the
desktop defaults ran at 30-36 fps and the audio broke up.

## Controllers

SDL2 reads Bluetooth and USB controllers through Android's input system. It
also reads PlayStation, Switch and Xbox pads through HIDAPI when connected
over USB. The default map is positional, so the bottom face button is SNES B:

| Pad | SNES |
|---|---|
| D-pad | D-pad |
| Bottom / right / left / top face button | B / A / Y / X |
| LB / RB | L / R |
| Back (Select, View) / Start (Menu) | Select / Start |

`[GamepadMap]` in `config.ini` changes it. The save-state slot browser
(Select+R) and the rewind gesture (Select+R3) are the same as on desktop.

The phone's back key needs a second press within two seconds to quit, so a
stray tap does not end the session. A controller button that Android reports
as "back" is never treated as quitting.

## Known gaps

- The battery save is written when the game exits normally, as on desktop. If
  Android kills the app while it is in the background, progress since the
  last normal exit can be lost. Quit the game (back, twice) before leaving
  it in the background for long. The framework needs to write SRAM when the app is backgrounded.
  That belongs in `snesrecomp` (the host's event handling), not in this port.
- The recomp-ui launcher (mods, settings) is desktop-only. In-game pause
  options still work.
- arm64-v8a only.
