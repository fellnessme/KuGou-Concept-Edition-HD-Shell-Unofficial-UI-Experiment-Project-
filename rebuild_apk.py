# -*- coding: utf-8 -*-
"""Build, optimize and sign the APK from a decoded apktool project.

No keystore, password or original APK is bundled. Provide your own via env/args.

Example (PowerShell):
  $env:KEYSTORE = "C:\\keys\\my-release.keystore"
  $env:KEY_ALIAS = "myalias"
  $env:KEYSTORE_PASS = "***"
  $env:KEY_PASS = "***"          # optional, defaults to KEYSTORE_PASS
  python scripts\\rebuild_apk.py --decoded decoded --out build\\app-release.apk
"""
import argparse
import os
import shutil
import subprocess
import sys

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
VALIDATE = os.path.join(BASE, "scripts", "optimize_zip.py")


def run(cmd, env=None):
    print("$ " + " ".join(cmd))
    p = subprocess.run(cmd, env=env)
    if p.returncode != 0:
        sys.exit(p.returncode)


def main():
    ap = argparse.ArgumentParser(description="Build and sign the modified APK.")
    ap.add_argument(
        "--decoded",
        default=os.environ.get("DECODED_DIR", os.path.join(BASE, "decoded")),
        help="apktool decoded directory",
    )
    ap.add_argument(
        "--apktool",
        default=os.environ.get("APKTOOL_JAR", os.path.join(BASE, "tools", "apktool.jar")),
        help="path to apktool.jar",
    )
    ap.add_argument(
        "--apksigner",
        default=os.environ.get("APKSIGNER", "") or shutil.which("apksigner") or "",
        help="path to apksigner (Android SDK build-tools)",
    )
    ap.add_argument(
        "--keystore",
        default=os.environ.get("KEYSTORE", ""),
        help="your signing keystore path (required)",
    )
    ap.add_argument(
        "--alias",
        default=os.environ.get("KEY_ALIAS", ""),
        help="key alias inside the keystore (required)",
    )
    ap.add_argument(
        "--out",
        default=os.environ.get("OUT_APK", os.path.join(BASE, "build", "app-release.apk")),
        help="final signed APK path",
    )
    args = ap.parse_args()

    if not os.path.isdir(args.decoded):
        sys.exit("decoded directory not found: " + args.decoded)
    if not os.path.isfile(args.apktool):
        sys.exit("apktool.jar not found: " + args.apktool)
    if not args.apksigner or not os.path.isfile(args.apksigner):
        sys.exit("apksigner not found. Put Android build-tools in PATH or set APKSIGNER.")
    if not args.keystore or not os.path.isfile(args.keystore):
        sys.exit("keystore not found. Set KEYSTORE or pass --keystore.")
    if not args.alias:
        sys.exit("key alias is required. Set KEY_ALIAS or pass --alias.")
    ks_pass = os.environ.get("KEYSTORE_PASS", "")
    key_pass = os.environ.get("KEY_PASS", "") or ks_pass
    if not ks_pass:
        sys.exit("KEYSTORE_PASS environment variable is required.")

    build_dir = os.path.join(BASE, "build")
    os.makedirs(build_dir, exist_ok=True)
    unsigned = os.path.join(build_dir, "app-unsigned.apk")
    optimized = os.path.join(build_dir, "app-optimized.apk")
    for f in (unsigned, optimized, args.out):
        if os.path.exists(f):
            os.remove(f)

    run(
        [
            "java",
            "-Xmx3g",
            "-jar",
            args.apktool,
            "b",
            args.decoded,
            "-o",
            unsigned,
            "--use-aapt2",
        ]
    )
    run([sys.executable, VALIDATE, unsigned, optimized])

    env = os.environ.copy()
    env["KEYSTORE_PASS"] = ks_pass
    env["KEY_PASS"] = key_pass
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    run(
        [
            args.apksigner,
            "sign",
            "--ks",
            args.keystore,
            "--ks-key-alias",
            args.alias,
            "--ks-pass",
            "env:KEYSTORE_PASS",
            "--key-pass",
            "env:KEY_PASS",
            "--out",
            args.out,
            optimized,
        ],
        env=env,
    )
    run([args.apksigner, "verify", "--verbose", args.out], env=env)
    print("BUILD_OK -> " + args.out)


if __name__ == "__main__":
    main()