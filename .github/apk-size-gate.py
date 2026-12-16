#!/usr/bin/env python3
"""Checks the release APK size against warning and failure thresholds and prints a zip breakdown.

Usage: apk-size-gate.py --apk <path> [--warn-bytes 15800000] [--max-bytes 16500000]

The limits rose by about 4.5 MB in Plan 12, for the bundled FFmpeg audio and video decoders (ARM only).
"""
import argparse
import os
import sys
import zipfile


GROUPS = [
    "classes*.dex",
    "lib/*",
    "res/",
    "resources.arsc",
    "assets/",
    "META-INF/",
    "other",
]


def classify(name: str) -> str:
    if name.startswith("classes") and name.endswith(".dex") and "/" not in name:
        return "classes*.dex"
    if name.startswith("lib/"):
        return "lib/*"
    if name.startswith("res/"):
        return "res/"
    if name == "resources.arsc":
        return "resources.arsc"
    if name.startswith("assets/"):
        return "assets/"
    if name.startswith("META-INF/"):
        return "META-INF/"
    return "other"


def format_mib(num_bytes: int) -> str:
    return f"{num_bytes / (1024 * 1024):.2f} MiB"


def main() -> int:
    ap = argparse.ArgumentParser(description="Gate release APK size and report entry breakdown.")
    ap.add_argument("--apk", required=True, help="Path to the APK file")
    ap.add_argument("--warn-bytes", type=int, default=15_800_000, help="Emit ::warning:: above this size")
    ap.add_argument("--max-bytes", type=int, default=16_500_000, help="Emit ::error:: and exit 1 above this size")
    args = ap.parse_args()

    if not os.path.isfile(args.apk):
        print(f"::error::APK file not found: {args.apk}")
        return 1

    total_size = os.path.getsize(args.apk)
    stats = {g: [0, 0, 0] for g in GROUPS}  # [count, compressed, uncompressed]

    try:
        with zipfile.ZipFile(args.apk, "r") as zf:
            for info in zf.infolist():
                g = classify(info.filename)
                stats[g][0] += 1
                stats[g][1] += info.compress_size
                stats[g][2] += info.file_size
    except (zipfile.BadZipFile, OSError) as e:
        print(f"::error::Invalid APK/zip file ({args.apk}): {e}")
        return 1

    print(f"APK: {args.apk}")
    print(f"Total size: {total_size:,} bytes ({format_mib(total_size)})")
    print(f"{'Group':<16} {'Files':>7} {'Compressed':>14} {'Uncompressed':>14}")
    print("-" * 55)
    for g in GROUPS:
        count, comp, uncomp = stats[g]
        print(f"{g:<16} {count:>7} {comp:>14,} {uncomp:>14,}")

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        status = "PASS"
        if total_size > args.max_bytes:
            status = "FAIL"
        elif total_size > args.warn_bytes:
            status = "WARN"
        lines = [
            f"### APK Size Gate ({status})",
            "",
            f"- **File:** `{os.path.basename(args.apk)}`",
            f"- **Total size:** `{total_size:,}` bytes ({format_mib(total_size)})",
            f"- **Thresholds:** warn `{args.warn_bytes:,}` bytes ({format_mib(args.warn_bytes)}), max `{args.max_bytes:,}` bytes ({format_mib(args.max_bytes)})",
            "",
            "| Group | Files | Compressed (bytes) | Uncompressed (bytes) |",
            "| --- | ---: | ---: | ---: |",
        ]
        for g in GROUPS:
            count, comp, uncomp = stats[g]
            lines.append(f"| `{g}` | {count} | {comp:,} | {uncomp:,} |")
        lines.append("")
        with open(summary_path, "a", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")

    if total_size > args.max_bytes:
        print(
            f"::error::APK size {total_size:,} bytes ({format_mib(total_size)}) "
            f"exceeds max limit {args.max_bytes:,} bytes ({format_mib(args.max_bytes)})."
        )
        return 1

    if total_size > args.warn_bytes:
        print(
            f"::warning::APK size {total_size:,} bytes ({format_mib(total_size)}) "
            f"exceeds warning threshold {args.warn_bytes:,} bytes (max {args.max_bytes:,})."
        )
    else:
        print(f"APK size OK: {total_size:,} bytes (warn {args.warn_bytes:,}, max {args.max_bytes:,}).")

    return 0


if __name__ == "__main__":
    sys.exit(main())
