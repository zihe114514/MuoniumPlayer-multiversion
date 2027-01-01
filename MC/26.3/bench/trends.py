"""Join the two balanced comparisons of a three-build experiment. No per-frame trimming."""
from collections import defaultdict
import argparse
import csv
from pathlib import Path
from compare import csvfile, delta, LABEL, SCENE
from metrics import require


def records(folder, filename):
    with (folder/filename).open("r", encoding="utf-8-sig", newline="") as source:
        return list(csv.DictReader(source))


def index(folder):
    samples = records(folder, "runs.csv")
    table, stability, timed = {}, defaultdict(list), defaultdict(list)
    for row in records(folder, "comparison.csv"):
        key = row["case"], row["scene"]
        require(key not in table, "duplicate aggregate")
        table[key] = row
    for row in records(folder, "stability.csv"):
        stability[row["case"], row["scene"]].append(row)
    for row in samples:
        timed[row["block"], row["scene"], row["version"]].append(row)
    return table, stability, timed


def stats(table, wins, key):
    record = table[key]
    reps = int(record["pairs"])
    result = dict(delta_fps_pct=float(record["delta_fps_pct"]), pairs=reps,
                  fps_wins=int(record["fps_wins"]), p99_wins=int(record["p99_wins"]),
                  min_change=float(record["paired_min_fps_pct"]), max_change=float(record["paired_max_fps_pct"]))
    if key[1] != "solo":
        require(len(wins[key]) == reps, "unverified windows")
        result.update(joint=sum(int(t["fps_and_tails"]) for t in wins[key]),
                      windows=sum(int(t["faster_windows"]) for t in wins[key]), window_count=reps*6)
    else:
        result.update(joint="", windows="", window_count="")
    return result


def joins(destination, baseline, previous):
    aa, sa, ta = index(baseline)
    bb, sb, tb = index(previous)
    require(aa.keys() == bb.keys(), "different scenarios")
    rows = []
    for key in aa:
        name, scene = key
        cv = ta[name,scene,"b"]
        prev_cv = tb[name,scene,"b"]
        require([r["name"] for r in cv] == [r["name"] for r in prev_cv], "candidate changed")
        a, b = aa[key], bb[key]
        row = dict(case=name, scene=scene, graphics=LABEL[name], content=SCENE[scene])
        for field in ("fps","p50_ms","p95_ms","p99_ms","max_ms","allocation_mean_B","overlay_fps",
                      "overlay_p50_ms","overlay_p95_ms","overlay_p99_ms","independent_pct","live_pct","fallback_pct"):
            require(a["after_"+field] == b["after_"+field], "inconsistent result")
            row["base_"+field] = float(a["before_"+field])
            row["prev_"+field] = float(b["before_"+field])
            row["current_"+field] = float(b["after_"+field])
        for version, matrix, stability in [("base",aa,sa),("prev",bb,sb)]:
            row.update({version+"_"+k:v for k,v in stats(matrix,stability,key).items()})
        rows.append(row)
    destination.mkdir(exist_ok=True, parents=True)
    csvfile(destination/"three-builds.csv",rows)
    grouped = []
    for name in ["gl","vk","gl-vk","vk-vk","gl-dx","vk-dx","gl-live","vk-live","bridge"]:
        selected = [r for r in rows if r["case"] == name]
        if not selected:
            continue
        require({r["scene"] for r in selected} == {"none","hud","world","both"}, "unequal scene weights")
        item = dict(case=name, graphics=LABEL[name])
        for prop, table, variant in [("base",ta,"a"),("prev",tb,"a"),("current",ta,"b")]:
            samples = [v for k,g in table.items() if k[0] == name and k[2] == variant for v in g]
            count = sum(int(x["frames"]) for x in samples)
            duration = sum(float(x["elapsed_s"]) for x in samples)
            item.update({prop+"_frames":count,prop+"_elapsed_s":duration,prop+"_fps":count/duration})
        for version in ("base","prev"):
            item[version+"_change_pct"] = delta(item[version+"_fps"], item["current_fps"])
            item[version+"_faster_scenes"] = sum(r[version+"_delta_fps_pct"]>0 for r in selected)
            item[version+"_repeat_wins"] = sum(r[version+"_pairs"]>=2 and
                    r[version+"_fps_wins"] == r[version+"_pairs"] for r in selected)
            item[version+"_repeat_joint"] = sum(r[version+"_pairs"]>=2 and
                    r[version+"_joint"] == r[version+"_pairs"] for r in selected)
        grouped.append(item)
    if grouped:
        csvfile(destination/"game-fps.csv",grouped)
    print("Validated",len(rows),"scenes and",len(grouped),"complete game routes.")


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("dest", type=Path)
    cli.add_argument("base", type=Path)
    cli.add_argument("prev", type=Path)
    args = cli.parse_args()
    joins(args.dest, args.base, args.prev)
