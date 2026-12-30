#!/usr/bin/env python3
"""Recompute the PLK110 presentation statistics offline with Python 3.9+."""

import argparse
import json
import math
from pathlib import Path

from measure_phone import stats

HERE = Path(__file__).resolve().parents[1] / "phone/benchmarks"
SCENES = {"start": "Start to apps", "list": "App list", "settings": "Settings"}
RUNS = [
    ("original", "Early CPU / 60 Hz", "#8093b5"),
    ("gpu-copy", "Early GPU / 60 Hz", "#57a7ff"),
    ("release7-120", "phone.7 GPU / 120 Hz", "#55e2c4"),
]


def summarise(samples):
    flat = [v for swipe in samples for v in swipe]
    if not samples or any(len(row) < 2 for row in samples):
        raise ValueError("Missing swipe samples")
    if any(type(dt) not in (int, float) or not math.isfinite(dt) or dt <= 0 for dt in flat):
        raise ValueError("Expected finite positive frame times in milliseconds")
    return {"swipes": len(samples), **stats(flat)}


def chart(results):
    # The chart and the table use the same estimates, without fitting a trend line.
    lines = ['<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 920 394" role="img" aria-labelledby="title desc">',
             '<title id="title">Actual presented frames per second on the OnePlus 15</title>',
             '<desc id="desc">Three swipe scenes on PLK110. Two early 60 Hz runs and the phone.7 build at 120 Hz. Higher is faster.</desc>',
             '<rect width="920" height="394" rx="14" fill="#101a2b"/>',
             '<g font-family="Segoe UI, Helvetica, Arial, sans-serif" fill="#ebf4ff">',
             '<text x="32" y="42" font-size="23" font-weight="600">Presented frames per second</text>',
             '<text x="888" y="41" font-size="15" fill="#aabed9" text-anchor="end">PLK110  /  1272 × 2596</text>']
    for i, (_, label, color) in enumerate(RUNS):
        x = (32, 244, 469)[i]
        lines += [f'<rect x="{x}" y="66" width="12" height="12" fill="{color}"/>',
                  f'<text x="{x+21}" y="78" font-size="16">{label}</text>']
    for hz in range(0, 121, 30):
        x = 190 + hz * 5.25
        lines += [f'<path d="M{x} 108V351" stroke="#30425d"/>',
                  f'<text x="{x}" y="375" font-size="14" text-anchor="middle" fill="#aabed9">{hz}</text>']
    for group, (scene, label) in enumerate(SCENES.items()):
        y = 115 + group * 87
        lines.append(f'<text x="32" y="{y+34}" font-size="18" font-weight="500">{label}</text>')
        for i, (key, _, color) in enumerate(RUNS):
            fps = results[key + "-" + scene]["fps"]
            width = fps * 5.25
            top = y + 22 * i
            lines += [f'<rect x="190" y="{top}" width="{width:.2f}" height="15" rx="2" fill="{color}"/>',
                      f'<text x="{199 + width:.2f}" y="{top+13}" font-size="16" fill="{color}">{fps:.1f}</text>']
    return "\n".join(lines + ["</g>", "</svg>", ""])


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--write", action="store_true", help="Regenerate summary.json and fps.svg")
    args = cli.parse_args()
    raw = json.loads((HERE / "intervals-ms.json").read_text(encoding="utf-8"))
    results = {key: summarise(rows) for key, rows in raw.items()}
    for key, row in results.items():
        print(f"{key:28} {row['n']:5} intervals  {row['fps']:5.1f} FPS  P95 {row['p95']:5.2f} ms")
    for name, text in [("summary.json", json.dumps(results, indent=2) + "\n"), ("fps.svg", chart(results))]:
        path = HERE / name
        if args.write:
            path.write_bytes(text.encode("utf-8"))
        elif path.read_text(encoding="utf-8") != text:
            raise SystemExit(f"{name} is stale. Inspect the capture and regenerate with --write.")


if __name__ == "__main__":
    main()
