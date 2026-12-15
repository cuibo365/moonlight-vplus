#!/usr/bin/env python3
"""Stage a locally built libeasytier_ffi.so for the `NonRoot` flavor.

Copies the .so plus the LGPL notices into build/strict-stage, writes ffi.sha256 and
prints the exact Gradle flags for that hash. Nothing is committed and no build runs.

    python .github/release/stage-local.py                 # newest of release / ffi-dev
    python .github/release/stage-local.py --profile ffi-dev
    python .github/release/stage-local.py --so <path.so>
"""

from __future__ import annotations

import argparse
import hashlib
import shutil
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]                      # moonlight-vplus/
REPO = ROOT.parent                          # workspace root holding EasyTier/
STAGE = ROOT / "build" / "strict-stage"

sys.path.insert(0, str(HERE))
import strict_easytier as et                # noqa: E402

CANDIDATES = {
    "release": REPO / "EasyTier/target/aarch64-linux-android/release/libeasytier_ffi.so",
    "ffi-dev": REPO / "EasyTier/target/aarch64-linux-android/ffi-dev/libeasytier_ffi.so",
}

# Everything the Kotlin side declares in StrictEasyTierJNI. A missing symbol means the
# .so predates the current lib.rs and would fail with LinkageError on the device.
REQUIRED_SYMBOLS = (
    "run_network_instance",
    "delete_network_instance",
    "patch_network_instance",
    "patch_port_forwards",
    "strict_data_version",
)


def pick(profile: str | None, explicit: str | None) -> tuple[str, Path]:
    if explicit:
        path = Path(explicit).resolve()
        return ("explicit", path)
    if profile:
        return (profile, CANDIDATES[profile])
    existing = [(name, path) for name, path in CANDIDATES.items() if path.is_file()]
    if not existing:
        sys.exit(
            "no .so found; build one first:\n"
            "  EasyTier\\build-fast.bat   (ffi-dev profile)\n"
            "  EasyTier\\build-high.bat   (release profile)"
        )
    return max(existing, key=lambda item: item[1].stat().st_mtime)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--profile", choices=sorted(CANDIDATES), help="which profile output to stage")
    parser.add_argument("--so", help="explicit .so path (overrides --profile)")
    args = parser.parse_args()

    profile, library = pick(args.profile, args.so)
    if not library.is_file():
        sys.exit(f"missing {profile} output: {library}")

    binary = library.read_bytes()
    digest = hashlib.sha256(binary).hexdigest()

    missing = [name for name in REQUIRED_SYMBOLS if name.encode() not in binary]
    if missing:
        sys.exit(
            f"{library.name} ({profile}) lacks {', '.join(missing)}.\n"
            "That .so was built before lib.rs exported them; rebuild before staging."
        )

    pin = et.read_pin(HERE / "strict-easytier-android.json")
    files = et.notice_files(pin)
    files["jniLibs/arm64-v8a/libeasytier_ffi.so"] = binary

    if STAGE.exists():
        shutil.rmtree(STAGE)
    for relative, content in files.items():
        target = STAGE / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(content)
    (STAGE / "ffi.sha256").write_text(digest, encoding="ascii")

    stage = STAGE.as_posix()
    built = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(library.stat().st_mtime))
    print(f"profile : {profile}")
    print(f"so      : {library}")
    print(f"built   : {built}")
    print(f"size    : {len(binary)} bytes")
    print(f"sha256  : {digest}")
    print(f"stage   : {stage}")
    print()
    print("next:")
    print(
        "  gradlew.bat -PstrictEasyTierJniDir="
        f"{stage} -PstrictEasyTierSha256={digest} :app:assembleNonRootDebug"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
