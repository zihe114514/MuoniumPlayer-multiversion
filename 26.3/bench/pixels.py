"""Numerical comparison of the GPU premultiplied BGRA readbacks. Requires NumPy."""
import argparse
import csv
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import numpy as np

LAB = Path(__file__).resolve().parents[2] / "build/fps263"


def check(series, dest):
    representative = {}
    rows = []
    for name in series:
        for line in (LAB / "series" / name / "runs.jsonl").read_text("utf-8").splitlines():
            run = json.loads(line)
            if not run["case"].startswith("solo-") or "invalid" in run:
                continue
            for ns in [0,1415000000,2852000000,5702000000]:
                path = LAB / "runs" / run["name"] / f"readback-{ns}.bgra"
                side = run["version"]
                group = (run["case"],ns)
                digest = hashlib.sha256(path.read_bytes()).hexdigest()
                representative.setdefault(group, {}).setdefault(side, {})[digest] = path
    dest.mkdir(parents=True, exist_ok=True)
    with ZipFile(dest / "pixels.zip", "w", compression=ZIP_DEFLATED) as out:
        for (case,ns), sides in sorted(representative.items()):
            for choices in sides.values():
                for digest, path in choices.items():
                    out.write(path, f"{path.parent.name}/{path.name}")
            for left, before in sides["a"].items():
                for right, after in sides["b"].items():
                    a = np.fromfile(before,np.uint8).reshape(720*1280,4)
                    b = np.fromfile(after,np.uint8).reshape(720*1280,4)
                    diff = np.abs(a.astype(np.int16) - b)
                    rows.append(dict(backend=case,ns=ns,base=before.parent.name,optimized=after.parent.name,
                                     base_sha256=left,optimized_sha256=right,
                                     before_coverage=int(np.count_nonzero(a[:,3])),
                                     after_coverage=int(np.count_nonzero(b[:,3])),
                                     changed_pixels=int(np.count_nonzero(np.any(diff,axis=1))),
                                     max_channel_delta=int(np.max(diff)),mean_channel_delta=float(np.mean(diff))))
    with (dest / "pixels.csv").open("w",encoding="utf-8-sig",newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)
    print("readbacks", len(rows), "max delta", max(r["max_channel_delta"] for r in rows),
          "max MAE", max(r["mean_channel_delta"] for r in rows))


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("series", nargs="+")
    cli.add_argument("--out", type=Path, required=True)
    options = cli.parse_args()
    check(options.series,options.out)
