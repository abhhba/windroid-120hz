"""Measure a visible WinDroid Mobile scene on PLK110 using actual presentation times.

Open the named scene before starting the test. No device settings, tracing properties,
data files or windows are changed by this script apart from the specified swipes.
"""
import argparse
import json
from pathlib import Path
import re
import statistics
import subprocess


SCENES = {
    "start": (("from-tiles", "1080 1438 181 1438 1030"), ("to-tiles", "186 1444 1070 1444 1030")),
    "list": (("up", "696 2070 696 710 1030"), ("down", "696 705 696 2090 1030")),
    "settings": (("up", "695 1790 695 1440 1030"), ("down", "695 1440 695 1790 1030")),
}
ACTIVITY = "run.w10m.app.phone/run.w10m.app.MainActivity"


def presented(text):
    stamps = {int(row[1]) for line in text.splitlines()
              if len(row := line.split()) == 3 and row[1].isdigit() and 0 < int(row[1]) < 2**62}
    return sorted(stamps)


def stats(intervals):
    if len(intervals) < 2:
        raise ValueError("Too few frames. Check that the specified Windows scene is visible.")
    p95 = statistics.quantiles(intervals, n=100, method="inclusive")[94]
    return dict(n=len(intervals), fps=round(1000 / statistics.mean(intervals), 1),
                p50=round(statistics.median(intervals), 2), p95=round(p95, 2),
                worst=round(max(intervals), 2),
                over42=round(100 * sum(ms > 42 for ms in intervals) / len(intervals), 1))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="ADB serial of the attached PLK110")
    parser.add_argument("--scene", required=True, choices=SCENES)
    parser.add_argument("--pairs", type=int, default=4, choices=range(1, 21), metavar="1..20")
    parser.add_argument("--output", type=Path, help="Write measured intervals and statistics as JSON")
    args = parser.parse_args()

    def shell(command):
        return subprocess.check_output(["adb", "-s", args.serial, "shell", command],
                                       encoding="utf-8", errors="replace", timeout=25).strip()

    if shell("getprop ro.product.model") != "PLK110" or "1272x2772" not in shell("wm size"):
        raise SystemExit("Requires the PLK110 at 1272 × 2772")
    focus = f"dumpsys window | grep mCurrentFocus | grep -F '{ACTIVITY}' >/dev/null || exit 12; "
    pid = shell(focus + "pidof libpocketnt.so")
    if not pid.isdigit():
        raise SystemExit("Expected one running guest")
    layer = re.search(r"[a-f0-9]+ SurfaceView\[" + re.escape(ACTIVITY) + r"\]\(BLAST\)#\d+",
                      shell("dumpsys SurfaceFlinger --list"))
    if not layer:
        raise SystemExit("Cannot find the WinDroid SurfaceView")
    query = f'dumpsys SurfaceFlinger --latency "{layer[0]}"'
    guard = focus + f'test "$(pidof libpocketnt.so)" = "{pid}" || exit 14; '
    records = []
    for _ in range(args.pairs):
        for action, gesture in SCENES[args.scene]:
            before, after = shell(guard + query + "; echo NEXT; " + guard +
                                  "input swipe " + gesture + "; sleep .24; " + query).split("NEXT")
            previous = max(presented(before), default=0)
            samples = [t for t in presented(after) if t > previous]
            if not samples:
                raise SystemExit("No newly presented frames")
            # Stay within SurfaceFlinger's 128-frame ring, including at 120 Hz.
            active = [t for t in samples if 200_000_000 <= samples[-1] - t <= 850_000_000]
            intervals = [(j-i)/1e6 for i, j in zip(active, active[1:])]
            row = dict(action=action, gesture=gesture, stats=stats(intervals), dt=intervals)
            records.append(row)
            print(action, row["stats"], flush=True)
            if args.output:
                args.output.write_text(json.dumps(records, indent=2), encoding="utf-8")
    print("all", stats([ms for row in records for ms in row["dt"]]))


if __name__ == "__main__":
    main()
