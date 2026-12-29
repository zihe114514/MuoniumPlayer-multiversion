"""Offline verification. Only Python's standard library is needed. No game launch or extraction."""
import argparse
import csv
import io
import json
import math
from pathlib import Path
from statistics import median
from zipfile import ZipFile


def check(ok, description):
    if not ok:
        raise ValueError(description)


def verify(folder):
    with (folder / "runs.csv").open(encoding="utf-8-sig", newline="") as stream:
        rows = list(csv.DictReader(stream))
    with (folder / "comparison.csv").open(encoding="utf-8-sig", newline="") as stream:
        groups = list(csv.DictReader(stream))
    check(bool(rows) and len(set((r["name"],r["scene"]) for r in rows)) == len(rows), "empty or duplicate samples")
    frames = presents = 0
    inputs = {}
    programs = {}
    expected = set()
    with ZipFile(folder / "raw.zip") as archive:
        for r in rows:
            name = f"runs/{r['name']}/{r['scene']}.csv"
            expected.add(name)
            config = json.loads(archive.read(name.rsplit("/",1)[0] + "/config.json"))
            check(config["run"] == r["name"] and config["label"] == r["label"], name + " build")
            check(config["ms"] == 30000 and config["warm"] == (8000 if r["scene"] == "solo" else 12000),
                  name + " timing")
            signature = r["probe"], config.get("options_sha"), config.get("run_script"), r["case"]
            check(inputs.setdefault(r["block"], signature) == signature, name + " inputs")
            if "manifest" in config:
                build = config["manifest"]
                check(r["probe"] == build["probe"] and build["loader"] == "fabric", name + " harness")
                check(programs.setdefault(r["version"], build["binary"]) == build["binary"], name + " binary")
            else:
                check(config["probe"] == r["probe"], name + " fixed harness")
            values, last = [], 0
            visible = hud = dx = 0
            with io.TextIOWrapper(archive.open(name), encoding="utf-8", newline="") as stream:
                for n, interval in enumerate(csv.DictReader(stream), 1):
                    end, dt = int(interval["end_ns"]), int(interval["interval_ns"])
                    check(n == int(interval["frame"]) and dt > 0 and end == last + dt, name + " continuity")
                    if "quads" in interval:
                        visible += int(interval["quads"]) > 0
                        hud += int(interval["hud_redraw"])
                        dx += int(interval.get("dx_world_present",0)) > 0
                    values.append(dt)
                    last = end
            check(len(values) == int(r["frames"]) and last - values[-1] < 30_000_000_000 <= last,
                  name + " wrong recording duration")
            check(abs(len(values)*1e9/last - float(r["fps"])) < 1e-8, name + " FPS")
            check(abs(last / 1e9 - float(r["elapsed_s"])) < 1e-8, name + " elapsed")
            check(visible == int(r["visible_frames"]) and hud == int(r["hud_redraws"]), name + " draw coverage")
            check(dx * 100 / len(values) == float(r["dx_present_pct"]), name + " DX world coverage")
            if r["scene"] != "solo":
                lines = archive.read(name[:-4] + "-overlay.csv").decode().splitlines()
                check(lines[0] == "present_ns", name + " worker clock")
                stamps = [v for v in map(int, lines[1:]) if 0 < v <= last]
                gaps = sorted(y-x for x,y in zip(stamps, stamps[1:]))
                check(not gaps or gaps[0] > 0, name + " worker order")
                check(len(stamps)*1e9/last == float(r["overlay_fps"]), name + " worker rate")
                for pct in (50,95,99):
                    measured = gaps[math.ceil(len(gaps)*pct/100)-1] / 1e6 if gaps else 0
                    check(measured == float(r[f"overlay_p{pct}_ms"]), name + " worker percentile")
                presents += len(stamps)
                if r["scene"] not in ("none","hud","world","both"):
                    telemetry = archive.read(name[:-4]+"-hud.csv").decode().splitlines()
                    hits = next(csv.DictReader(telemetry))
                    for key in ("host","fallback","live","independent"):
                        check(int(hits[key+"_frames"])*100/len(values) == float(r[key+"_pct"]), name + " route")
                    for field,key in (("card","cover_draws"),("classic","classic_draws"),("island","island_draws"),
                                      ("blossom","blossom_draws"),("spectrum","spectrum_draws"),("glass_card","card_frost"),
                                      ("glass_island","island_frost"),("glass_lyrics","lyric_frost")):
                        check(int(hits[key]) == int(r[field]), name + " " + field)
            frames += len(values)
            values.sort()
            for pct in (50,95,99):
                measured = values[math.ceil(len(values) * pct / 100) - 1] / 1e6
                check(measured == float(r[f"p{pct}_ms"]), name + " percentile")
        actual = {n for n in archive.namelist() if n.startswith("runs/") and n.endswith(".csv")
                  and not n.endswith(("-overlay.csv", "-hud.csv"))}
        check(expected == actual, "extra or missing samples")
    check(set((r["block"], r["scene"]) for r in rows) == set((g["case"],g["scene"]) for g in groups), "coverage")
    for group in groups:
        for side, version in [("before","a"),("after","b")]:
            selected = [r for r in rows if r["version"] == version and r["block"] == group["case"]
                        and r["scene"] == group["scene"]]
            check(len(selected) == int(group["pairs"]), "unbalanced series")
            for metric in ("fps","p50_ms","p95_ms","p99_ms",
                           "overlay_fps","overlay_p50_ms","overlay_p95_ms","overlay_p99_ms"):
                check(float(group[side+"_"+metric]) == median(float(r[metric]) for r in selected), "summary " + metric)
    print(f"Verified {frames:,} intervals and {presents:,} worker presents in {len(rows)} samples, {len(groups)} cases.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("folder", nargs="?", type=Path, default=Path(__file__).resolve().parent)
    verify(parser.parse_args().folder)
