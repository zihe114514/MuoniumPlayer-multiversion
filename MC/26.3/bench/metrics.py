"""Validate raw timestamps before computing wall-clock throughput and nearest-rank frame times."""
import csv
import json
import re
import sys
from pathlib import Path

RUNS = Path(__file__).resolve().parents[2] / "build/fps263/runs"
CAMERA = "BENCH-CAMERA 34.3460 85.6200 -356.8170 30.000 8.000"
GPU = "NVIDIA GeForce GTX 1650"
STYLES = {
    "pill": (0,0,0,0,"VELVET_ROSE"), "compact": (1,0,2,1,"VELVET_ROSE"),
    "bounce": (0,2,7,1,"VELVET_ROSE"), "capsule": (1,0,8,0,"VELVET_ROSE"),
    "liquid": (1,1,6,0,"LIQUID_GLASS"), "crystal": (0,1,8,1,"CRYSTAL")
}


def require(ok, why):
    if not ok:
        raise ValueError(why)


def rank(values, p):
    return values[(len(values) * p + 99) // 100 - 1]


def measure(folder, scene, strict=True):
    config = json.loads((folder / "config.json").read_text("utf-8"))
    solo = scene == "solo"
    variant = scene not in {"world", "both", "none", "hud", "solo"}
    has_world = scene in ("world", "both") or scene.endswith("-3d")
    ui = scene in ("hud", "both") or variant
    hits = {}
    if variant:
        with (folder / (scene + "-hud.csv")).open(encoding="utf-8", newline="") as source:
            data = next(csv.DictReader(source))
            hits = {key: (value if key == "theme" else int(value)) for key,value in data.items()}
    case = config["backend"] if solo else config["host"] + "-" + ("bridge" if config["bridge"] else config["output"])
    log = (folder / "client.log").read_text("utf-8", errors="replace")
    if config.get("live"):
        case += "-live"
    if strict and "live" in config:
        sim = "live" if config["live"] else "frozen"
        require("BENCH-SIM " + sim + " ok=true" in log, "simulation mode changed")
        require(not config.get("export_renderer") and not config.get("disable_sections"), "diagnostic flags")
    if strict:
        require(config["ms"] == 30000 and config["warm"] == (8000 if solo else 12000), "nonstandard duration")
        require(GPU in log, "wrong graphics device")
        if solo:
            require("FIXED-GPU " + GPU in log, "wrong device")
        else:
            require(not config["screen"] and not config["profile"] and config["settle"] == 18000,
                    "instrumented or different warmup")
            require(CAMERA in log, "wrong initial camera")
            require("BENCH-DONE tutorialDraws=0" in log and "BENCH-INVALID" not in log, "unfinished or tutorial drawn")
            host = "OpenGL" if config["host"] == "opengl" else "Vulkan"
            require("Using graphics backend " + host in log and "Using graphics device: " + GPU in log, "wrong host")
            expected = {"host": host + " · 跟随游戏", "vulkan": "DirectComposition · 1280 × 720 · Vulkan",
                        "dx12": "DirectComposition · 1280 × 720 · Direct3D 12"}[config["output"]]
            if config["bridge"]:
                expected = "Direct3D 12 · 1280 × 720"
            if variant:
                identity = tuple(hits[k] for k in ("osd","card","island","spectrum","theme"))
                require(identity == STYLES[scene.removesuffix("-3d")], "different HUD configuration")
                require("BENCH-HUD " + scene + " " + ",".join(map(str,hits.values())) in log, "missing HUD verification")
                if hits["fallback_frames"] or hits["live_frames"]:
                    require(config["output"] != "host" and hits["card"] == 1 and not config["bridge"],
                            "unexpected special mode")
                    if hits["live_frames"]:
                        require(config["host"] == "opengl" and config["output"] == "dx12", "unexpected live handoff")
                        expected = "DirectComposition · 1280 × 720"
                    else:
                        expected = host + " · 本帧含游戏合成图层"
            require(re.search(r"BENCH-START " + scene + r" (?:at=\d+ )?" + re.escape(expected), log),
                    "output route differs from observed mode")
            if config["output"] != "host" and not config["bridge"] and not (variant and hits["fallback_frames"]):
                api = "Vulkan" if config["output"] == "vulkan" else "DX12"
                require("attached 1280x720 probe=false renderer=" + api + " gpu=" + GPU in log, "wrong Windows output")
    dt, work, allocated = [], [], []
    visible = hud = quads = batches = last = dx = 0
    with (folder / (scene + ".csv")).open(encoding="utf-8", newline="") as f:
        rows = csv.reader(f)
        names = next(rows)
        require(names[:4] == ["frame", "end_ns", "interval_ns", "render_alloc_B"], "unexpected schema")
        for index, row in enumerate(rows, 1):
            frame, end, interval, alloc, cost, *counts = map(int, row)
            require(frame == index and interval > 0 and last + interval == end, "missing or inconsistent interval")
            require(alloc >= 0 and cost >= 0, "missing allocation or timer")
            dt.append(interval)
            allocated.append(alloc)
            work.append(cost)
            if not solo:
                n, calls, redraw = counts[:3]
                if len(counts) == 4:
                    dx += int(counts[3] > 0)
                quads += n
                batches += calls
                visible += n > 0
                hud += redraw
            last = end
    n = len(dt)
    require(n > 0 and last - dt[-1] < config["ms"] * 10**6 <= last, "truncated or extended recording")
    outputs = []
    if not solo:
        stamps = (folder / (scene + "-overlay.csv")).read_text("utf-8").splitlines()
        outputs = list(map(int, stamps[1:]))
        if strict:
            require(visible == (n if has_world else 0), "unexpected 3D submission coverage")
            if variant:
                require(sum(hits[k] for k in ("host_frames","fallback_frames","live_frames","independent_frames")) == n,
                        "missing route telemetry")
                require(all(hits[k] > 0 for k in ("cover_draws","island_draws","spectrum_draws",
                        "blossom_draws" if hits["osd"] else "classic_draws")), "not all HUD components drew")
                require(hits["classic_draws"] + hits["blossom_draws"] == hud
                        and hits["cover_draws"] == hud and hits["spectrum_draws"] == hud, "incomplete HUD redraw")
                require(max(hits[k] for k in ("host_frames","fallback_frames","live_frames","independent_frames")) == n,
                        "presentation route changed mid-sample")
                if hits["card"] == 1:
                    require(hits["card_frost"] and hits["island_frost"] and
                            (not hits["osd"] or hits["lyric_frost"]), "glass fallback")
            require(hud > 0 if ui else hud == 0, "unexpected HUD redraw count")
            if "dx_world_present" in names:
                require(dx > 0 if config["bridge"] and visible else dx == 0, "wrong DX12 world path")
            independent = config["output"] != "host" and not config["bridge"]
            if variant and hits["fallback_frames"] == n:
                require(not outputs, "unexpected worker output on game-only glass path")
            else:
                require(len(outputs) >= 1 if ui and independent else not outputs, "wrong independent output")
            require(all(a < b for a, b in zip(outputs, outputs[1:])), "overlapping output timestamps")
            require(re.search(fr"BENCH-RESULT {scene} {n} {last} \S+ visible={visible} hud={hud} outputs={len(outputs)} ", log),
                    "log and measurements disagree")
    elif strict:
        require(f"FIXED-DONE {case} 1280 x 720 glyphs=51 elapsed={last} n={n} " in log, "wrong workload")
    outputs = [at for at in outputs if 0 < at <= last]
    gaps = sorted(b-a for a, b in zip(outputs, outputs[1:]))
    dt.sort()
    work.sort()
    allocated.sort()
    return dict(name=folder.name, label=config["label"], case=case, scene=scene,
                probe=config["probe"] if solo else config["manifest"]["probe"],
                frames=n, elapsed_s=last/1e9, fps=n*1e9/last,
                **{f"p{p}_ms": rank(dt, p)/1e6 for p in (50, 95, 99)},
                max_ms=max(dt)/1e6, over_16ms=sum(t > 16666667 for t in dt),
                work_p50_us=rank(work, 50)/1e3, work_p95_us=rank(work, 95)/1e3,
                allocation_median_B=rank(allocated, 50), allocation_mean_B=sum(allocated)/n,
                visible_frames=visible, hud_redraws=hud, avg_quads=quads/n, avg_batches=batches/n,
                dx_present_pct=dx * 100/n,
                host_pct=hits.get("host_frames", 0)*100/n,
                fallback_pct=hits.get("fallback_frames", 0)*100/n,
                live_pct=hits.get("live_frames", 0)*100/n,
                independent_pct=hits.get("independent_frames", 0)*100/n,
                classic=hits.get("classic_draws",0), blossom=hits.get("blossom_draws",0),
                card=hits.get("cover_draws",0), island=hits.get("island_draws",0), spectrum=hits.get("spectrum_draws",0),
                glass_card=hits.get("card_frost",0), glass_island=hits.get("island_frost",0),
                glass_lyrics=hits.get("lyric_frost",0),
                overlay_fps=len(outputs)*1e9/last,
                **{f"overlay_p{p}_ms": rank(gaps,p)/1e6 if gaps else 0 for p in (50,95,99)})


def collect(folder, strict=True):
    config = json.loads((folder / "config.json").read_text("utf-8"))
    return [measure(folder, s, strict) for s in config.get("scenes", "solo").split(",")]


if __name__ == "__main__":
    for arg in sys.argv[1:]:
        for directory in sorted(RUNS.glob(arg)):
            rows = collect(directory, "--preview" not in sys.argv)
            for r in rows:
                print(("{name} {scene} fps={fps:.2f} ms={p50_ms:.4f}/{p95_ms:.4f}/{p99_ms:.4f} "
                       "work={work_p50_us:.1f}us alloc={allocation_mean_B:.0f}B overlay={overlay_fps:.1f}").format(**r))
