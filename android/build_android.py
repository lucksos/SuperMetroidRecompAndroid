#!/usr/bin/env python3
"""Build the Android APK from this checkout and your own Super Metroid ROM.

Steps, each skipped when already up to date:
  1. check the submodules (snesrecomp, recomp-ui and the framework's own),
  2. fetch the pinned SDL2 source and its Java glue (same as fetch_sdl.sh),
  3. generate the recompiled C from the ROM into <build-dir>/generated, with
     the framework's own generator (the same step tools/build_game.py runs),
  4. run Gradle with that generated directory.

The ROM is only read on this computer. It is never copied into the APK: the
app asks for it on first launch.

Example (Windows, PowerShell):
  python android\\build_android.py --rom "D:\\ROMs\\Super Metroid.sfc" `
      --build-dir D:\\SNESDev\\sm-android --cache D:\\SNESDev\\cache
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request

ANDROID = Path(__file__).resolve().parent
TITLE = ANDROID.parent
ENGINE = TITLE / "snesrecomp"

SDL_VERSION = "2.32.8"
SDL_SHA256 = "0ca83e9c9b31e18288c7ec811108e58bac1f1bb5ec6577ad386830eac51c787e"
SDL_URL = (f"https://github.com/libsdl-org/SDL/releases/download/"
           f"release-{SDL_VERSION}/SDL2-{SDL_VERSION}.tar.gz")


def run(argv, *, cwd, env=None):
    print("+ " + subprocess.list2cmdline([str(v) for v in argv]), flush=True)
    subprocess.run([str(v) for v in argv], cwd=cwd, env=env, check=True)


def ensure_submodules():
    if (ENGINE / "cmake" / "SnesGame.cmake").is_file() and \
            (ENGINE / "external" / "shared-cores" / "recomp-input-core").is_dir() and \
            any((ENGINE / "external" / "shared-cores" / "recomp-input-core").iterdir()):
        return
    run(["git", "submodule", "update", "--init", "--recursive"], cwd=TITLE)


def _sdl_header_version(header: Path) -> str:
    fields = {}
    for line in header.read_text(errors="replace").splitlines():
        parts = line.split()
        if len(parts) == 3 and parts[0] == "#define" and parts[1] in (
                "SDL_MAJOR_VERSION", "SDL_MINOR_VERSION", "SDL_PATCHLEVEL"):
            fields[parts[1]] = parts[2]
    return ".".join(fields.get(k, "?") for k in
                    ("SDL_MAJOR_VERSION", "SDL_MINOR_VERSION", "SDL_PATCHLEVEL"))


def sync_java_glue(source: Path, target: Path):
    """Mirror SDL's org.libsdl.app sources. A file whose text only differs in
    line endings (a Windows checkout) is left alone, so Git shows no change."""
    wanted = {p.relative_to(source) for p in source.rglob("*") if p.is_file()}
    if target.exists():
        for path in target.rglob("*"):
            if path.is_file() and path.relative_to(target) not in wanted:
                path.unlink()
    for rel in sorted(wanted):
        src, dst = source / rel, target / rel
        new = src.read_bytes()
        if dst.is_file() and dst.read_bytes().replace(b"\r\n", b"\n") == new.replace(b"\r\n", b"\n"):
            continue
        dst.parent.mkdir(parents=True, exist_ok=True)
        dst.write_bytes(new)


def ensure_sdl():
    sdl = ANDROID / "app" / "jni" / "SDL"
    version_h = sdl / "include" / "SDL_version.h"
    if version_h.is_file() and _sdl_header_version(version_h) == SDL_VERSION:
        print(f"SDL {SDL_VERSION} already present")
        return
    with tempfile.TemporaryDirectory() as tmp:
        archive = Path(tmp) / "SDL2.tar.gz"
        print(f"downloading {SDL_URL}")
        with urllib.request.urlopen(SDL_URL) as response, archive.open("wb") as out:
            shutil.copyfileobj(response, out)
        digest = hashlib.sha256(archive.read_bytes()).hexdigest()
        if digest != SDL_SHA256:
            raise ValueError(f"SDL2 archive checksum mismatch: {digest}")
        with tarfile.open(archive) as tar:
            if sys.version_info >= (3, 12):
                tar.extractall(tmp, filter="data")
            else:
                tar.extractall(tmp)
        if sdl.exists():
            shutil.rmtree(sdl)
        shutil.move(str(Path(tmp) / f"SDL2-{SDL_VERSION}"), str(sdl))
    # The C source and org.libsdl.app Java glue must come from one release.
    sync_java_glue(sdl / "android-project" / "app" / "src" / "main" / "java" / "org",
                   ANDROID / "app" / "src" / "main" / "java" / "org")
    print(f"SDL {SDL_VERSION} ready")


def generate(rom: Path, build_dir: Path, cache: Path, cmake: str, jobs: int) -> tuple[Path, Path]:
    """Generate the program C exactly as tools/build_game.py does, without
    also configuring and compiling the desktop executable."""
    sys.path.insert(0, str(ENGINE / "tools"))
    import build_game  # the framework's own build entry

    metadata = json.loads((TITLE / "title.json").read_text(encoding="utf-8"))
    for directory in (build_dir, cache, cache / "tmp", cache / "cargo", cache / "downloads"):
        directory.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ, TEMP=str(cache / "tmp"), TMP=str(cache / "tmp"),
               TMPDIR=str(cache / "tmp"), XDG_CACHE_HOME=str(cache),
               CARGO_HOME=os.environ.get("CARGO_HOME", str(cache / "cargo")),
               CARGO_BUILD_JOBS=str(jobs), PYTHONDONTWRITEBYTECODE="1")
    python = build_game.build_python(TITLE, cache, cmake, env)
    generated = (build_dir / metadata.get("generated_dir", "generated")).resolve()
    receipt = build_dir / "generation-input.sha256"
    key = build_game.generation_key(TITLE, rom, metadata)
    if receipt.is_file() and receipt.read_text().strip() == key and \
            (generated / "dispatch_v2.c").is_file():
        print(f"generated C is up to date: {generated}")
        return generated, python
    run([python, "-B", ENGINE / "tools" / "regen_project.py", "--project-root", TITLE,
         "--rom", rom, "--cfg-dir", metadata.get("cfg_dir", "recomp"),
         "--out-dir", generated, "--funcs-h", generated / "funcs.h", "--no-tests"],
        cwd=TITLE, env=env)
    receipt.write_text(key + "\n", encoding="ascii")
    return generated, python


def gradle(generated: Path, python: Path, task: str, profile: str, engine_path: str):
    wrapper = ANDROID / ("gradlew.bat" if os.name == "nt" else "gradlew")
    if not wrapper.is_file():
        wrapper = Path(shutil.which("gradle") or "gradle")
    elif os.name != "nt":
        wrapper.chmod(wrapper.stat().st_mode | 0o111)
    run([wrapper, task,
         f"-Psnesrecomp.generatedDir={generated.as_posix()}",
         f"-Psnesrecomp.python={Path(python).as_posix()}",
         f"-Psnesrecomp.profile={profile}",
         f"-Psnesrecomp.enginePath={engine_path}"], cwd=ANDROID)


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--rom", type=Path, required=True, help="your own Super Metroid ROM")
    parser.add_argument("--build-dir", type=Path, required=True,
                        help="where generated C is written (outside the repository)")
    parser.add_argument("--cache", type=Path, required=True,
                        help="shared cache for the analyzer, Cargo and Python")
    parser.add_argument("--task", default="assembleDebug",
                        help="Gradle task (default: assembleDebug)")
    parser.add_argument("--profile", choices=("quick", "release"), default="release")
    parser.add_argument("--engine-path", choices=("hle", "lle"), default="hle")
    parser.add_argument("--jobs", type=int, default=2)
    parser.add_argument("--cmake", default=shutil.which("cmake") or "cmake")
    parser.add_argument("--skip-gradle", action="store_true",
                        help="stop after generating C (e.g. to build from Android Studio)")
    args = parser.parse_args()

    rom, build_dir, cache = (p.expanduser().resolve() for p in (args.rom, args.build_dir, args.cache))
    if not rom.is_file():
        parser.error(f"ROM not found: {rom}")
    if build_dir.is_relative_to(TITLE):
        parser.error("--build-dir must be outside the repository (generated C is never committed)")

    ensure_submodules()
    ensure_sdl()
    generated, python = generate(rom, build_dir, cache, args.cmake, args.jobs)
    if args.skip_gradle:
        print(f"\nGenerated C: {generated}\nIn Android Studio, add to android/gradle.properties "
              f"or ~/.gradle/gradle.properties:\n  snesrecomp.generatedDir={generated.as_posix()}")
        return
    gradle(generated, python, args.task, args.profile, args.engine_path)
    apk = ANDROID / "app" / "build" / "outputs" / "apk"
    print(f"\nDone. APKs are under {apk}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError) as exc:
        print(f"build_android: {exc}", file=sys.stderr)
        raise SystemExit(1)
