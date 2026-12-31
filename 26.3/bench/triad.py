"""Compare a baseline, the preceding build and a candidate in the same series of launches."""
import argparse
import datetime
import hashlib
import json
import os
import re
from pathlib import Path
from run import HERE, LAB, binary_digest, text, write
from series import CASES, execute, expected_scenes
from metrics import require


def stamp():
    return datetime.datetime.now(datetime.timezone.utc).isoformat()


def overlaps(folder, rows, start, end, daemon_dir):
    """Check only timestamped Gradle busy/idle events. Keep frame data independent of this check."""
    if daemon_dir is None:
        return []
    earliest = datetime.datetime.fromisoformat(start).timestamp()
    latest = datetime.datetime.fromisoformat(end).timestamp()
    log = (folder / "client.log").read_text("utf-8", errors="replace")
    intervals = []
    for row in rows:
        if row["scene"] == "solo":
            intervals.append((earliest, latest))
        else:
            at = re.search(r"BENCH-START " + re.escape(row["scene"]) + r" at=(\d+)", log)
            require(at is not None, "sample clock missing")
            a = int(at[1]) / 1000
            intervals.append((a, a + row["elapsed_s"]))
    detected = []
    for path in daemon_dir.glob("*/daemon-*.out.log"):
        if path.stat().st_mtime < earliest:
            continue
        open_at = None
        events = []
        with path.open("rb") as stream:
            for line in stream:
                if b"Marking the daemon as " not in line:
                    continue
                match = re.match(rb"^(\d\d\d\d-\d\d-\d\dT[\d:.]+(?:[+-]\d\d:?\d\d)?) ", line)
                if not match:
                    continue
                when = datetime.datetime.fromisoformat(match[1].decode()).timestamp()
                if b"Marking the daemon as busy" in line:
                    open_at = when
                if b"Marking the daemon as idle" in line and open_at is not None:
                    events.append((open_at, when))
                    open_at = None
        if open_at is not None:
            events.append((open_at, latest))
        for a, b in intervals:
            for x, y in events:
                duration = min(b, y) - max(a, x)
                if duration > 0:
                    detected.append([round(x,3), round(y,3), round(duration,3)])
    return detected


def pair_views(root, plan, history):
    # Retain physical process names, order and timestamps. The candidate appears in
    # both views but is never counted twice within a single comparison.
    for ref, suffix in (("a","base"),("b","prev")):
        dest = root.parent / (root.name + "-" + suffix)
        dest.mkdir(exist_ok=True)
        order = "".join("a" if c == ref else "b" for c in plan["order"] if c in (ref,"c"))
        selected = [i for i,c in enumerate(plan["order"],1) if c in (ref, "c")]
        schedule = []
        data = []
        for case, letter, label, original in plan["schedule"]:
            if letter in (ref, "c"):
                schedule.append([case, "a" if letter == ref else "b", label, selected.index(original)+1])
        for entry in history:
            if entry["version"] in (ref, "c"):
                record = dict(entry, physical_index=entry["index"], index=selected.index(entry["index"])+1,
                              version="a" if entry["version"] == ref else "b")
                data.append(record)
        view = dict(name=dest.name, before=plan["labels"][ref], after=plan["labels"]["c"], order=order,
                    cases=plan["cases"], schedule=schedule, source_series=root.name, source_order=plan["order"])
        write(dest/"schedule.json", json.dumps(view, indent=2))
        write(dest/"runs.jsonl","".join(json.dumps(r)+"\n" for r in data))


def main():
    cli = argparse.ArgumentParser()
    cli.add_argument("name")
    cli.add_argument("baseline")
    cli.add_argument("previous")
    cli.add_argument("candidate")
    cli.add_argument("--cases", nargs="+", required=True, choices=CASES)
    cli.add_argument("--order", default="abccba", choices=["abccba","cbaabc","abc","cba"])
    cli.add_argument("--resume", action="store_true")
    cli.add_argument("--retries", type=int, default=2)
    cli.add_argument("--gradle-home", type=Path, default=os.getenv("GRADLE_USER_HOME"))
    opts = cli.parse_args()
    labels = dict(a=opts.baseline, b=opts.previous, c=opts.candidate)
    require(len(set(labels.values())) == 3 and len(set(opts.cases)) == len(opts.cases), "duplicate")
    require(all(re.fullmatch("[a-zA-Z0-9_-]+", x) for x in [opts.name,*labels.values()]),"invalid label")
    monitor = opts.gradle_home / "daemon" if opts.gradle_home else None
    if monitor is not None:
        require(monitor.is_dir(),"missing Gradle daemon records")
    root = LAB / "series" / opts.name
    runner = hashlib.sha256((HERE / "run.py").read_bytes()).hexdigest()
    probes, binaries = set(), {}
    for label in labels.values():
        stage = LAB / "stages" / label
        manifest = json.loads(text(stage/"manifest.json"))
        require(manifest["runner"] == runner and manifest["loader"] == "fabric", "different harness")
        require(manifest["binary"] == binary_digest(stage), "stage changed")
        probes.add((manifest["probe"],text(stage/"solo/source.sha") if any(x.startswith("solo-") for x in opts.cases) else ""))
        binaries[label] = manifest["binary"]
    require(len(probes)==1, "measurement code changed")
    schedule = [[case,letter,labels[letter],i] for case in opts.cases for i,letter in enumerate(opts.order,1)]
    plan = dict(name=opts.name, order=opts.order, cases=opts.cases, schedule=schedule,
                labels=labels, binaries=binaries, check_builds=monitor is not None)
    root.mkdir(exist_ok=opts.resume, parents=True)
    if (root/"schedule.json").exists():
        require(json.loads(text(root/"schedule.json")) == plan,"schedule changed")
    else:
        write(root/"schedule.json",json.dumps(plan,indent=2))
    log = root/"runs.jsonl"
    entries = [json.loads(line) for line in text(log).splitlines()] if log.exists() else []

    def append(r):
        entries.append(r)
        with log.open("a",encoding="utf-8") as stream:
            stream.write(json.dumps(r)+"\n")
        pair_views(root,plan,entries)

    for case,letter,label,index in schedule:
        prior = [r for r in entries if r["case"] == case and r["index"] == index]
        if any("rows" in r for r in prior):
            continue
        attempts = len(prior)
        for _ in range(opts.retries+1):
            attempts += 1
            while True:
                name = f"{opts.name}-{case}-{index}{letter}-{attempts}"
                r = dict(name=name,case=case,index=index,label=label,version=letter,attempt=attempts,start=stamp())
                if not (LAB/"runs"/name).exists():
                    break
                append(dict(r,start=None,end=stamp(),invalid="earlier process interrupted before validation"))
                attempts += 1
            print("START",name,r["start"],flush=True)
            try:
                rows = execute(label,name,case,root/(name+".log"))
                require([row["scene"] for row in rows] == expected_scenes(case), "wrong workload")
                r["end"] = stamp()
                collisions = overlaps(LAB/"runs"/name,rows,r["start"],r["end"],monitor)
                if collisions:
                    r["collisions"] = collisions
                    raise ValueError("timed sample overlapped a build")
                r["rows"] = rows
                print("OK",name," ".join(f"{row['scene']}={row['fps']:.2f}" for row in rows),flush=True)
            except (ValueError,OSError) as failure:
                r.update(invalid=str(failure),end=stamp())
                print("INVALID",name,failure,flush=True)
            append(r)
            if "rows" in r:
                break
        else:
            raise SystemExit("incomplete case "+case)
    print("COMPLETE",opts.name,len(schedule),flush=True)


if __name__ == "__main__":
    main()
