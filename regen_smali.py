# -*- coding: utf-8 -*-
"""Compile java/com/kugou/parallel/*.java -> dex -> smali and copy into a decoded APK tree.

Required environment:
  ANDROID_JAR   path to android.jar (API 34 recommended)
  D8            path to d8 / d8.bat (or make it available in PATH)

Optional environment:
  APKTOOL_JAR   path to apktool.jar        (default: <repo>/tools/apktool.jar)
  DECODED_DIR   apktool decoded directory  (default: <repo>/decoded)
  SMALI_REL     destination relative to DECODED_DIR
                (default: smali_classes15/com/kugou/parallel)

The decoded APK and apktool.jar are intentionally NOT included in this repository.
"""
import glob
import os
import shutil
import subprocess
import sys
import zipfile

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAVA = os.path.join(BASE, "java")
OUT = os.path.join(JAVA, "out")
DEX = os.path.join(JAVA, "dex")
SMALI = os.path.join(JAVA, "smali_out")
JAR_OUT = os.path.join(JAVA, "out.jar")

ANDROID_JAR = os.environ.get("ANDROID_JAR", "")
D8 = os.environ.get("D8", "") or shutil.which("d8") or shutil.which("d8.bat") or ""
APKTOOL = os.environ.get("APKTOOL_JAR", os.path.join(BASE, "tools", "apktool.jar"))
DECODED = os.environ.get("DECODED_DIR", os.path.join(BASE, "decoded"))
SMALI_REL = os.environ.get(
    "SMALI_REL", os.path.join("smali_classes15", "com", "kugou", "parallel")
)
DST = os.path.join(DECODED, SMALI_REL)

log = []


def fail(msg):
    os.makedirs(os.path.join(BASE, "build"), exist_ok=True)
    with open(os.path.join(BASE, "build", "pipeline_err.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(log + [msg]))
    print(msg)
    sys.exit(1)


def run(cmd, shell=False):
    p = subprocess.run(cmd, shell=shell, capture_output=True)
    log.append("$ " + (cmd if isinstance(cmd, str) else " ".join(cmd)))
    log.append(p.stdout.decode("utf-8", "replace")[-3000:])
    log.append(p.stderr.decode("utf-8", "replace")[-3000:])
    log.append("EXIT=%d" % p.returncode)
    return p.returncode


if not ANDROID_JAR or not os.path.isfile(ANDROID_JAR):
    fail("Please set ANDROID_JAR to a valid android.jar (API 34 recommended).")
if not D8:
    fail("Please set D8 to d8 / d8.bat from Android SDK build-tools.")
if not os.path.isfile(APKTOOL):
    fail("apktool.jar not found. Set APKTOOL_JAR or put it at tools/apktool.jar.")
if not os.path.isdir(DECODED):
    fail("Decoded directory not found. Decode your own APK first or set DECODED_DIR.")

shutil.rmtree(OUT, ignore_errors=True)
os.makedirs(OUT, exist_ok=True)
sources = sorted(glob.glob(os.path.join(JAVA, "com", "kugou", "parallel", "*.java")))
if not sources:
    fail("No Java sources found under java/com/kugou/parallel/.")

rc = run(
    [
        "javac",
        "-encoding",
        "UTF-8",
        "-source",
        "1.8",
        "-target",
        "1.8",
        "-nowarn",
        "-cp",
        ANDROID_JAR,
        "-d",
        OUT,
    ]
    + sources
)
if rc != 0:
    fail("javac failed. See build/pipeline_err.txt for details.")

shutil.rmtree(DEX, ignore_errors=True)
os.makedirs(DEX, exist_ok=True)
if os.path.exists(JAR_OUT):
    os.remove(JAR_OUT)
with zipfile.ZipFile(JAR_OUT, "w") as zf:
    for root, _dirs, files in os.walk(OUT):
        for fn in files:
            if fn.endswith(".class"):
                fp = os.path.join(root, fn)
                zf.write(fp, os.path.relpath(fp, OUT).replace("\\", "/"))

cmdline = '"%s" --lib "%s" --min-api 24 --output "%s" "%s"' % (
    D8,
    ANDROID_JAR,
    DEX,
    JAR_OUT,
)
r = subprocess.run(cmdline, shell=True, capture_output=True)
log.append(
    "d8 rc=%d %s %s"
    % (
        r.returncode,
        r.stdout.decode("utf-8", "replace")[-1500:],
        r.stderr.decode("utf-8", "replace")[-1500:],
    )
)
if r.returncode != 0:
    fail("d8 failed. See build/pipeline_err.txt for details.")

shutil.rmtree(SMALI, ignore_errors=True)
os.makedirs(SMALI, exist_ok=True)
rc = run(
    [
        "java",
        "-cp",
        APKTOOL,
        "com.android.tools.smali.baksmali.Main",
        "disassemble",
        os.path.join(DEX, "classes.dex"),
        "-o",
        SMALI,
    ]
)
if rc != 0:
    fail("baksmali failed. See build/pipeline_err.txt for details.")

src_smali = os.path.join(SMALI, "com", "kugou", "parallel")
if not os.path.isdir(src_smali):
    fail("baksmali produced no com/kugou/parallel output.")

if not os.path.isdir(os.path.dirname(DST)):
    fail("Destination parent does not exist: " + os.path.dirname(DST) + ". Check SMALI_REL.")
if os.path.isdir(DST):
    shutil.rmtree(DST)
shutil.copytree(src_smali, DST)
n = len(os.listdir(DST))
log.append("copied %d smali files to %s" % (n, DST))
os.makedirs(os.path.join(BASE, "build"), exist_ok=True)
with open(os.path.join(BASE, "build", "pipeline_ok.txt"), "w", encoding="utf-8") as f:
    f.write("\n".join(log))
print("OK", n)