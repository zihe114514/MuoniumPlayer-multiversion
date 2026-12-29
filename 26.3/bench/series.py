"""Run complete A/B blocks serially, using one fresh process per measurement."""
import argparse
import datetime
import json
import re
import subprocess
import sys
from metrics import collect
from run import HERE, LAB, STYLES, write, text

CASES = {
    "gl": ["opengl", "host"], "vk": ["vulkan", "host"],
    "gl-dx": ["opengl", "dx12"], "vk-dx": ["vulkan", "dx12"],
    "gl-vk": ["opengl", "vulkan"], "vk-vk": ["vulkan", "vulkan"],
    "bridge": ["opengl", "dx12", "--bridge"],
    "gl-live": ["opengl", "host", "--live"], "vk-live": ["vulkan", "host", "--live"],
    "solo-gl": ["opengl"], "solo-vk": ["vulkan"], "solo-dx": ["dx12"]
}


BASIC = list(CASES)
for path in ("gl-dx", "gl-vk", "vk-dx", "vk-vk"):
    CASES[path + "-live"] = [*CASES[path], "--live"]
FOCUS = {"lyrics": ["world", "both"], "active": ["hud", "world", "both"]}
for group, scenes in FOCUS.items():
    for path in ("gl", "vk"):
        CASES[group + "-" + path] = [*CASES[path], "--scenes", ",".join(scenes)]
STYLE_GROUPS = {"ui": STYLES[:8], "glass": STYLES[8:]}
for group, scenes in STYLE_GROUPS.items():
    for path in ("gl","vk","gl-dx","gl-vk","vk-dx","vk-vk"):
        CASES[group + "-" + path] = [*CASES[path], "--scenes", ",".join(scenes)]


def expected_scenes(case):
    if case.startswith("solo-"):
        return ["solo"]
    group = case.split("-", 1)[0]
    return FOCUS.get(group, STYLE_GROUPS.get(group, ["none", "hud", "world", "both"]))


def execute(label, name, case, log):
    host, *other = CASES[case]
    cmd = [sys.executable, "-B"]
    if not other:
        cmd += [HERE / "solo.py", label, "--backend", host]
    else:
        cmd += [HERE / "run.py", label, "--host", host, "--output", *other]
    cmd += ["--run", name]
    with log.open("wb") as out:
        result = subprocess.run(cmd, stdout=out, stderr=subprocess.STDOUT)
    if result.returncode:
        why = re.search(r"BENCH-INVALID ([^\n\r]+)", log.read_text("utf-8", errors="replace"))
        raise ValueError(why[1][:240] if why else "process or scene failure")
    return collect(LAB / "runs" / name)


def series(opts):
    schedule = []
    for case in opts.cases:
        for i, label in enumerate(opts.order):
            schedule.append((case, label, opts.before if label == "a" else opts.after, i + 1))
    root = LAB / "series" / opts.name
    plan = dict(name=opts.name, before=opts.before, after=opts.after, order=opts.order, retries=opts.retries,
                cases=opts.cases, schedule=[list(s) for s in schedule])
    done, pending = 0, 0
    if opts.resume:
        if json.loads(text(root / "schedule.json")) != plan:
            raise ValueError("different inputs for an existing schedule")
        if (root / "runs.jsonl").exists():
            for line in text(root / "runs.jsonl").splitlines():
                r = json.loads(line)
                if (r["case"],r["version"],r["label"],r["index"]) != schedule[done]:
                    raise ValueError("run order changed before restart")
                if "rows" in r:
                    done += 1
                    pending = 0
                else:
                    pending = r["attempt"]
    else:
        root.mkdir(parents=True, exist_ok=False)
        write(root / "schedule.json", json.dumps(plan, indent=2))
    for case, letter, label, index in schedule[done:]:
        first = pending + 1
        pending = 0
        while (LAB / "runs" / f"{opts.name}-{case}-{index}{letter}-{first}").exists():
            # A process stopped before the result was written. Keep its files and mark it explicitly.
            name = f"{opts.name}-{case}-{index}{letter}-{first}"
            stamp = datetime.datetime.now(datetime.timezone.utc).isoformat()
            with (root / "runs.jsonl").open("a", encoding="utf-8") as stream:
                stream.write(json.dumps(dict(name=name,case=case,version=letter,label=label,index=index,
                    attempt=first,start=None,end=stamp,invalid="interrupted before validation")) + "\n")
            first += 1
        for trial in range(first, first + opts.retries + 1):
            name = f"{opts.name}-{case}-{index}{letter}-{trial}"
            record = dict(name=name, case=case, version=letter, index=index, label=label, attempt=trial,
                          start=datetime.datetime.now(datetime.timezone.utc).isoformat())
            print("START", name, record["start"], flush=True)
            try:
                rows = execute(label, name, case, root / (name + ".log"))
                record["rows"] = rows
                print("OK", name, " ".join(f"{r['scene']}={r['fps']:.2f}" for r in rows), flush=True)
            except (ValueError, OSError) as exc:
                record["invalid"] = str(exc)
                print("INVALID", name, exc, flush=True)
            record["end"] = datetime.datetime.now(datetime.timezone.utc).isoformat()
            with (root / "runs.jsonl").open("a", encoding="utf-8") as stream:
                stream.write(json.dumps(record) + "\n")
            if "rows" in record:
                break
        else:
            raise SystemExit("No valid capture for " + case + " " + letter)


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("name")
    cli.add_argument("before")
    cli.add_argument("after")
    cli.add_argument("--cases", choices=CASES, nargs="+", default=BASIC)
    cli.add_argument("--order", default="abba")
    cli.add_argument("--resume", action="store_true", help="continue the identical schedule after a stopped process")
    cli.add_argument("--retries", type=int, default=1)
    args = cli.parse_args()
    if not re.fullmatch("[a-z0-9-]+", args.name) or not re.fullmatch("[ab]+", args.order):
        cli.error("invalid name or order")
    if len(set(args.cases)) != len(args.cases):
        cli.error("repeated case")
    if args.retries < 0:
        cli.error("negative retries")
    if args.before == args.after:
        cli.error("specify different labels")
    for recipe in set(len(CASES[c]) > 1 for c in args.cases):
        sources = []
        for stage in [args.before, args.after]:
            path = LAB / "stages" / stage
            sources.append(json.loads(text(path / "manifest.json"))["probe"] if recipe else text(path / "solo/source.sha"))
        if sources[0] != sources[1]:
            cli.error("different measurement code")
    series(args)
