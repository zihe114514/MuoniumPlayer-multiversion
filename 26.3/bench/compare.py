"""Re-read every interval, validate a balanced block and export paired statistics without client data."""
from collections import defaultdict
import csv
from hashlib import sha256
import json
from pathlib import Path
from statistics import median
import argparse
import zipfile
from metrics import collect, require, GPU
from series import expected_scenes, STYLE_GROUPS, FOCUS
from run import LAB, HERE, text, write

LABEL = {"gl": "OpenGL 跟随", "vk": "Vulkan 跟随", "gl-dx": "OpenGL + 独立 DX12",
         "vk-dx": "Vulkan + 独立 DX12", "gl-vk": "OpenGL + 独立 Vulkan",
         "vk-vk": "Vulkan + 独立 Vulkan", "bridge": "OpenGL + 同步 DX12 互操作",
         "gl-live": "OpenGL 跟随", "vk-live": "Vulkan 跟随",
         "solo-gl": "OpenGL", "solo-vk": "Vulkan", "solo-dx": "DX12"}
for path in ("gl-dx", "gl-vk", "vk-dx", "vk-vk"):
    LABEL[path + "-live"] = LABEL[path]
SCENE = {"none": "无模组界面", "hud": "仅 HUD", "world": "仅 3D 歌词", "both": "HUD + 3D 歌词", "solo": "独立探针"}
STYLE_NAMES = {"pill": "经典胶囊", "compact": "紧凑状态", "bounce": "回弹胶囊", "capsule": "音乐胶囊",
               "liquid": "液态玻璃", "crystal": "琉璃与音乐胶囊"}
for group in FOCUS:
    for path in ("gl", "vk"):
        LABEL[group + "-" + path] = LABEL[path]
for group, styles in STYLE_GROUPS.items():
    for path in ("gl","vk","gl-dx","gl-vk","vk-dx","vk-vk"):
        LABEL[group+"-"+path] = LABEL[path]
    for style in styles:
        SCENE[style] = STYLE_NAMES[style.split("-")[0]] + (" + 3D" if style.endswith("-3d") else "")
QUANTITIES = ("fps", "p50_ms", "p95_ms", "p99_ms", "max_ms", "work_p50_us", "work_p95_us",
              "allocation_mean_B", "dx_present_pct", "host_pct", "fallback_pct", "live_pct", "independent_pct",
              "glass_card", "glass_island", "glass_lyrics", "avg_quads", "avg_batches", "overlay_fps",
              "overlay_p50_ms", "overlay_p95_ms", "overlay_p99_ms", "hud_redraws")


def csvfile(path, rows):
    with path.open("w", encoding="utf-8-sig", newline="") as out:
        writer = csv.DictWriter(out, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)


def delta(a, b):
    return (b / a - 1) * 100 if a else 0


def compare(series, preview):
    root = LAB / "series" / series
    plan = json.loads(text(root / "schedule.json"))
    schedule = plan["schedule"]
    rows, invalid, paths = [], [], []
    fixed = {}
    runs = [json.loads(line) for line in text(root / "runs.jsonl").splitlines()]
    i = 0
    for run in runs:
        if "invalid" in run:
            invalid.append(run)
            continue
        folder = LAB / "runs" / run["name"]
        case, version, label, ordinal = schedule[i]
        require([run[k] for k in ("case","version","label","index")] == schedule[i], "wrong order")
        i += 1
        cfg = json.loads(text(folder / "config.json"))
        require(cfg["label"] == label and cfg["run"] == folder.name, "label mismatch")
        metrics = collect(folder)
        expected = expected_scenes(case)
        require([r["scene"] for r in metrics] == expected, "incomplete scene rotation")
        signature = metrics[0]["probe"], cfg.get("options_sha"), cfg.get("run_script"), metrics[0]["case"]
        require(fixed.setdefault(case, signature) == signature, "different inputs for " + case)
        require(len(run["rows"]) == len(metrics) and
                all(all(y[key] == value for key,value in x.items()) for x,y in zip(run["rows"], metrics)),
                "modified measurements")
        for r in metrics:
            rows.append(dict(series=series, block=case, version=version, ordinal=ordinal,
                             utc_start=run["start"], utc_end=run["end"], **r))
        paths.append(folder)
    if not preview:
        require(i == len(schedule), "unfinished series")
    return plan, rows, invalid, paths


def aggregate(rows, preview=False):
    groups = defaultdict(list)
    for row in rows:
        groups[row["block"], row["scene"]].append(row)
    output = []
    for (case, scene), data in groups.items():
        a, b = [[r for r in data if r["version"] == v] for v in ("a","b")]
        if not a or len(a) != len(b):
            if preview:
                continue
            raise ValueError("unbalanced " + case)
        pairs = []
        for j in range(0, len(data), 2):
            pair = sorted(data[j:j+2], key=lambda r: r["version"])
            require([r["version"] for r in pair] == ["a","b"], "non-adjacent pair")
            pairs.append(pair)
        entry = dict(case=case, scene=scene, pairs=len(pairs),
                     fps_wins=sum(y["fps"] > x["fps"] for x,y in pairs),
                     p99_wins=sum(y["p99_ms"] < x["p99_ms"] for x,y in pairs),
                     paired_min_fps_pct=min(delta(x["fps"], y["fps"]) for x,y in pairs),
                     paired_max_fps_pct=max(delta(x["fps"], y["fps"]) for x,y in pairs))
        for field in QUANTITIES:
            x = median(r[field] for r in a)
            y = median(r[field] for r in b)
            entry["before_" + field] = x
            entry["after_" + field] = y
            entry["delta_" + field + "_pct"] = delta(x,y)
        output.append(entry)
    return output


def table(results, kind):
    lines = ["| 路径 | 场景 | 平均 FPS 前 → 后 | 变化 | FPS 改善轮次 | P50 ms | P95 ms | P99 ms |",
             "|---|---|---:|---:|---:|---:|---:|---:|"]
    for r in results:
        case = r["case"]
        family = ("solo" if case.startswith("solo-") else "live" if case.endswith("-live")
                  else "bridge" if case == "bridge" else "ui" if case.startswith("ui-")
                  else "glass" if case.startswith("glass-") else "game" if case in ("gl","vk") or case.split("-", 1)[0] in FOCUS else "independent")
        if kind != family:
            continue
        def pair(field, digits=4):
            return f"{r['before_'+field]:.{digits}f} → {r['after_'+field]:.{digits}f}"
        lines.append(f"| {LABEL[case]} | {SCENE[r['scene']]} | {pair('fps',2)} | {r['delta_fps_pct']:+.2f}% | "
                     f"{r['fps_wins']}/{r['pairs']} | {pair('p50_ms')} | {pair('p95_ms')} | {pair('p99_ms')} |")
    return "\n".join(lines) if len(lines) > 2 else ""


def report(dest, results, rows, invalid, orders):
    content = ["# Minecraft 26.3 Fabric 渲染复测", "",
        f"使用 {GPU}，1280×720，VSync 关闭。正式数据共 {len(rows)} 段，每段按墙钟连续采样至少 30 秒。"
        f"合计 {sum(r['frames'] for r in rows):,} 帧。A 是基线，B 是优化版。各轮执行顺序为 {'、'.join(orders)}。",
        "",
        "所有箭头均从基线指向优化版。每轮平均 FPS 等于帧数除以实际秒数。"
        "P50、P95、P99 是帧间隔毫秒值，升序排序后取向上取整的序位，越低越好。"
        "表中每个数是各自 30 秒结果的中位数。改善轮次按相邻一对 A、B 的平均 FPS 比较。"
        "没有截尾、剔除首尾帧或删除卡顿。逐轮计数、时长、最大帧耗时和配对变化范围见 runs.csv、comparison.csv。"]
    for k, heading, desc in [
        ("solo", "独立 3D 歌词固定探针",
         "预热 8 秒。相同字形图集、51 个字、3 行、2 个倾斜平面和 1 个正面平面。"
         "每个进程在计时前做 4 次 GPU 回读。使用生产投影渲染器 DxLyrics 在三种 Skia 目标上画相同网格。"
         "间隔包括获取缓冲、绘制、提交和 Present 或 Swap。此项只衡量渲染器吞吐，和游戏 FPS 分列。"),
        ("game", "固定世界中的游戏整帧",
         "复制同一单人世界，冻结模拟，固定镜头，保留原版 HUD。进入后等待 18 秒，每个场景再预热 12 秒。"
         "以游戏窗口完成交换或呈现时刻计时。无模组界面和仅 HUD 的 3D 提交为零。"
         "两个歌词场景逐帧检查有效字形。关闭教程仅作用于隔离测试副本。"),
        ("independent", "Windows 独立界面开启时的游戏整帧",
         "前一项为游戏窗口后端，后一项为独立界面设备。游戏负责世界和世界歌词，独立界面通过 DirectComposition 叠加。"),
        ("ui", "扩展 HUD 样式",
         "经典胶囊配经典歌词、默认卡片和全宽频谱。紧凑状态配 Blossom、默认卡片和双翼。"
         "回弹胶囊配经典歌词、透明卡片和双翼。音乐胶囊配 Blossom、默认卡片和全宽频谱。每种组合都另测叠加 3D。"),
        ("glass", "实时玻璃 HUD",
         "液态玻璃主题配 Blossom、液态玻璃信息卡、液态玻璃灵动岛及全宽频谱。"
         "琉璃主题配经典歌词、液态玻璃信息卡、音乐胶囊及双翼频谱。各组件必须有实际绘制记录。"
         "依赖游戏底图时有可能改由游戏合成，下表保留原设置组合，实际路径见后文。"),
        ("bridge", "附加诊断，OpenGL 与同步 DX12 互操作",
         "额外关闭 DirectComposition 进行互操作回归检查。本表不属于独立 Windows 界面的性能结果。"),
        ("live", "正常模拟中的游戏整帧",
         "同一镜头和初始存档，集成服务器继续运行。生物、粒子和区块更新可能造成额外波动。")]:
        value = table(results,k)
        if value:
            content.extend(["","## " + heading,"",desc,"",value])
    routes = [r for r in results if r["case"].startswith(("ui-","glass-")) and r["before_host_pct"] < 100]
    if routes:
        content.extend(["","## 扩展 HUD 的实际合成路径","",
                        "按游戏帧计数。实时交接指游戏窗口线程在 DX12 采样并绘制，交给独立线程呈现。"
                        "游戏合成表示界面已回到游戏设备，独立输出率为零时不能作为独立帧率比较。","",
                        "| 请求组合 | 样式 | 独立绘制占比 | 实时交接占比 | 游戏合成占比 |",
                        "|---|---|---:|---:|---:|"])
        for r in routes:
            p = [f"{r['before_'+v+'_pct']:.1f}% → {r['after_'+v+'_pct']:.1f}%" for v in ("independent","live","fallback")]
            content.append(f"| {LABEL[r['case']]} | {SCENE[r['scene']]} | " + " | ".join(p) + " |")
    independent = [r for r in results if r["before_overlay_fps"] > 0 or r["after_overlay_fps"] > 0]
    if independent:
        content.extend(["", "## 独立界面线程的提交频率","",
                        "下表按独立工作线程的完成时间计数，不能与游戏帧率相加。独立上限设为无限制，HUD 录制保持 60 Hz。"
                        "世界歌词在正常独立模式下仍跟随游戏相机绘制，未把它放入桌面图层。"
                        "旧版 OpenGL 与 DX12 同步互操作通过额外开关单独测试。", "",
                        "| 路径 | 场景 | 提交/秒 前 → 后 | P50 ms | P95 ms | P99 ms |","|---|---|---:|---:|---:|---:|"])
        for r in independent:
            pairs = [f"{r['before_overlay_'+k]:.3f} → {r['after_overlay_'+k]:.3f}" for k in ("fps","p50_ms","p95_ms","p99_ms")]
            content.append(f"| {LABEL[r['case']]} | {SCENE[r['scene']]} | " + " | ".join(pairs) + " |")
    bridge = [r for r in results if r["case"] == "bridge" and r["scene"] in ("world","both")]
    if bridge:
        content.extend(["", "## 同步互操作路径的实际命中情况", "",
                        "分母是全部游戏帧。只有含世界歌词的图层成功经 DX12 交回游戏窗口才计入分子。"
                        "未命中的帧仍计入游戏帧时间，包括触发原生回退的帧。", "",
                        "| 场景 | 优化前 | 优化后 |", "|---|---:|---:|"])
        for r in bridge:
            content.append(f"| {SCENE[r['scene']]} | {r['before_dx_present_pct']:.3f}% | {r['after_dx_present_pct']:.3f}% |")
    content.extend(["","## 数据范围","",
                    "同一份合成播放时钟与自编文字，固定相机、字幕、逐字时间、发光与拖尾。没有音频解码、真实在线音源或光影包。"
                    "实际显示刷新率由显示器和桌面合成器决定。Java 分配量只统计渲染线程。收集阶段或绘制阶段耗时包含线程等待。"
                    "测试未锁定显卡频率，几轮小幅差异不足以说明稳定提升。",
                    "",f"未通过有效性检查的进程共 {len(invalid)} 个。其记录保留在 invalid.json，未混入统计。",""])
    write(dest / "report.md", "\n".join(content))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("names", nargs="+")
    parser.add_argument("--out", type=Path)
    parser.add_argument("--preview", action="store_true")
    args = parser.parse_args()
    rows, paths, invalid, orders = [], [], [], []
    labels = set()
    for name in args.names:
        plan, data, failures, directories = compare(name, args.preview)
        labels.add((plan["before"],plan["after"]))
        orders.append(plan["order"].upper())
        rows.extend(data)
        paths.extend(directories)
        invalid.extend(failures)
    require(len(labels)==1 and len(set(paths))==len(paths), "mixed programs or duplicate recordings")
    results = aggregate(rows, args.preview)
    for item in results:
        print("{case} {scene} {before_fps:.2f}>{after_fps:.2f} {delta_fps_pct:+.2f}% "
              "{fps_wins}/{pairs} P99={delta_p99_ms_pct:+.2f}%".format(**item))
    if not args.out or args.preview:
        return
    dest = args.out
    dest.mkdir(parents=True, exist_ok=False)
    csvfile(dest / "runs.csv", rows)
    csvfile(dest / "comparison.csv", results)
    write(dest / "invalid.json", json.dumps(invalid, indent=2))
    write(dest / "audit.py", text(HERE / "audit.py"))
    report(dest, results, rows, invalid, orders)
    with zipfile.ZipFile(dest / "raw.zip", "w", compression=zipfile.ZIP_DEFLATED, compresslevel=5) as raw:
        for name in args.names:
            for f in ("schedule.json","runs.jsonl"):
                raw.write(LAB / "series" / name / f, "series/" + name + "/" + f)
        for p in paths:
            for f in [p / "config.json", *sorted(p.glob("*.csv"))]:
                raw.write(f, "runs/" + p.name + "/" + f.name)
            log = (p / "client.log").read_text("utf-8",errors="replace")
            proof = [s for s in log.splitlines() if any(t in s for t in ("BENCH-", "FIXED-","Using graphics backend ",
                     "Using graphics device: ", "[Muonium/DComp] attached "))]
            raw.writestr("runs/" + p.name + "/client.log", "\n".join(proof) + "\n")
        for source in sorted(HERE.glob("*")):
            if source.suffix in (".py",".java",".gradle",".md"):
                raw.write(source, "bench/" + source.name)
    write(dest / "sha256.txt", "".join(sha256(p.read_bytes()).hexdigest() + "  " + p.name + "\n"
                                      for p in sorted(dest.iterdir()) if p.is_file()))


if __name__ == "__main__":
    main()
