"""Isolated icon stand: renders the PAD launcher's drawable with the module's real material.

Nothing is installed and no launcher is restarted. app_process runs as the regular
`shell` user (no root needed) with three things on CLASSPATH:
  - this test dex (plus the libxposed API classes it links against),
  - the module APK (app/build/outputs/apk/release/app-release.apk by default),
  - the PAD launcher APK (OplusPadLauncher.apk, 16.6.17).
It constructs com.oplus.icons.OplusFastBitmapDrawable from the pad APK, calls the
module's IconGlassHook.drawMaterial() on software and hardware canvases, and saves
native/material PNGs under /data/local/tmp/cherrypick-stand (pulled into --output).

The earlier pad reports showed the material being built but not visible on screen.
This stand answers whether the material pipeline itself works with the pad's
icon classes on a phone. Observed on a CPH2691 (Android 17): yes - material
coverage and mean colour are close to the expected glass, and clearly different
from the native drawable, in all three paths (software, hardware, hardware with
an owner view). So a live-launcher issue lies elsewhere.

Usage:
  python tools/device-tests/run_pad_icon_stand.py --launcher C:/Users/me/Documents/OplusPadLauncher.apk
"""
from pathlib import Path
import argparse
import os
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
DEVICE_DIR = "/data/local/tmp/cherrypick-stand"


def sdk_dir() -> Path:
    for name in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        value = os.environ.get(name)
        if value and Path(value).is_dir():
            return Path(value)
    local = os.environ.get("LOCALAPPDATA")
    if local and (Path(local) / "Android" / "Sdk").is_dir():
        return Path(local) / "Android" / "Sdk"
    raise SystemExit("Android SDK not found; set ANDROID_HOME")


def run(argv, *, allowed=(0,), show=False):
    print("+", " ".join(str(a) for a in argv), flush=True)
    p = subprocess.run([str(a) for a in argv], capture_output=True, text=True, timeout=300)
    if show:
        print(p.stdout, p.stderr)
    if p.returncode not in allowed:
        raise SystemExit("command failed (%s):\n%s\n%s" % (p.returncode, p.stdout, p.stderr))
    return p


def newest(directory: Path):
    return sorted(directory.iterdir(), key=lambda p: p.name)[-1] if directory.is_dir() else None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--launcher", type=Path, required=True, help="OplusPadLauncher.apk (pad launcher)")
    ap.add_argument("--module", type=Path, default=ROOT / "app/build/outputs/apk/release/app-release.apk")
    ap.add_argument("--output", type=Path, default=ROOT / "scratch/pad-icon-stand")
    ap.add_argument("--serial", default=None)
    a = ap.parse_args()
    sdk = sdk_dir()
    adb = sdk / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
    build_tools = sdk / "build-tools"
    bt = sorted(build_tools.iterdir(), key=lambda p: p.name)[-1]
    d8 = bt / ("d8.bat" if os.name == "nt" else "d8")
    android_jar = None
    for name in ("android-37.0", "android-37.0-2", "android-36"):
        cand = sdk / "platforms" / name / "android.jar"
        if cand.is_file():
            android_jar = cand
            break
    if android_jar is None:
        raise SystemExit("no android.jar under SDK platforms")
    javac = None
    if os.environ.get("JAVA_HOME"):
        javac = Path(os.environ["JAVA_HOME"]) / "bin" / ("javac.exe" if os.name == "nt" else "javac")
    if not javac or not javac.is_file():
        javac = shutil.which("javac")
    if not javac:
        raise SystemExit("javac not found; set JAVA_HOME")

    out = a.output.resolve()
    classes = out / "classes"
    dexdir = out / "dex"
    classes.mkdir(parents=True, exist_ok=True)
    dexdir.mkdir(parents=True, exist_ok=True)
    libs = ROOT / "app/libs/libxposed-api-102.0.0.jar"
    if not libs.is_file():
        raise SystemExit("missing " + str(libs))

    run([javac, "-encoding", "UTF-8", "--release", "17", "-cp", android_jar, "-d", classes,
         HERE / "PadIconStand.java"])
    run([d8, "--min-api", "31", "--lib", android_jar, "--output", dexdir,
         classes / "PadIconStand.class", libs])
    adb_prefix = [adb] + (["-s", a.serial] if a.serial else [])
    run(adb_prefix + ["push", dexdir / "classes.dex", DEVICE_DIR + ".dex"], allowed=range(0, 4))
    run(adb_prefix + ["push", a.module.resolve(), DEVICE_DIR + "-module.apk"], allowed=range(0, 4))
    run(adb_prefix + ["push", a.launcher.resolve(), DEVICE_DIR + "-pad.apk"], allowed=range(0, 4))
    classpath = "%s.dex:%s-module.apk:%s-pad.apk" % (DEVICE_DIR, DEVICE_DIR, DEVICE_DIR)
    # app_process can abort while tearing down HWUI after the run; DONE proves the output.
    result = run(adb_prefix + ["shell", "CLASSPATH=%s app_process /system/bin PadIconStand" % classpath],
                 allowed=range(0, 4))
    print(result.stdout)
    if result.stderr.strip():
        print(result.stderr)
    if "DONE" not in result.stdout:
        raise SystemExit("stand did not finish")
    run(adb_prefix + ["pull", DEVICE_DIR, str(out)], allowed=range(0, 4))
    print("PNGs:", out / "cherrypick-stand")


if __name__ == "__main__":
    main()
