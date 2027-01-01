"""Check interval tails and consistency within a 30 s window, without dropping slow frames."""
import argparse
import csv
from pathlib import Path
from zipfile import ZipFile


def measure(directory):
    with (directory / "runs.csv").open("r", encoding="utf-8-sig", newline="") as f:
        inputs = list(csv.DictReader(f))
    groups = {}
    with ZipFile(directory / "raw.zip") as archive:
        for sample in inputs:
            if sample["scene"] == "solo":
                continue
            # Frame completions in (0,5], (5,10], ... (25,30]. The frame crossing
            # 30.0 seconds still counts in the full-run FPS and all percentiles.
            counts = [0] * 6
            path = "runs/{name}/{scene}.csv".format(**sample)
            with archive.open(path) as raw:
                next(raw)
                for record in raw:
                    end = int(record.split(b",", 2)[1])
                    if 0 < end <= 30_000_000_000:
                        counts[(end - 1) // 5_000_000_000] += 1
            if int(sample["frames"]) - sum(counts) not in (0, 1):
                raise ValueError("Missing or repeated completions: " + path)
            key = (sample["series"], sample["block"], sample["scene"], (int(sample["ordinal"]) + 1) // 2)
            pair = groups.setdefault(key, {})
            if sample["version"] in pair:
                raise ValueError("Duplicate run " + path)
            pair[sample["version"]] = (sample, [count / 5 for count in counts])
    results = []
    for (series, case, scene, ix), pair in groups.items():
        a, x = pair["a"]
        b, y = pair["b"]
        result = dict(series=series, case=case, scene=scene, pair=ix,
                      before_fps=float(a["fps"]), after_fps=float(b["fps"]),
                      before_p95_ms=float(a["p95_ms"]), after_p95_ms=float(b["p95_ms"]),
                      before_p99_ms=float(a["p99_ms"]), after_p99_ms=float(b["p99_ms"]),
                      before_slowest_5s=min(x), after_slowest_5s=min(y),
                      faster_windows=sum(t > s for s,t in zip(x,y)),
                      fps_and_tails=int(float(b["fps"]) > float(a["fps"])
                          and float(b["p95_ms"]) < float(a["p95_ms"])
                          and float(b["p99_ms"]) < float(a["p99_ms"])))
        for slot, (v, w) in enumerate(zip(x,y), 1):
            result["before_5s_" + str(slot)] = v
            result["after_5s_" + str(slot)] = w
        results.append(result)
    if not results:
        raise ValueError("No game measurements")
    with (directory / "stability.csv").open("w", encoding="utf-8-sig", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(results[0]))
        writer.writeheader()
        writer.writerows(results)
    print("FPS higher, P95 and P99 lower", sum(d["fps_and_tails"] for d in results), "/", len(results))
    for r in results:
        if r["fps_and_tails"]:
            print(r["case"], r["scene"], r["faster_windows"], "/ 6")


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("directory", type=Path)
    measure(p.parse_args().directory)
