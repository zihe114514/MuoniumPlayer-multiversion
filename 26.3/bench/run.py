"""Windows, 26.3 Fabric. The staged fixture never enters the main/test source set."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
LAB = ROOT / "build/fps263"
META = LAB / "meta"
JAVA = Path(os.environ["JAVA_HOME"]) / "bin"
COMMON = ROOT / "muonium-common/src/main/java/com/muoniumplayer"
TREE = HERE.parent / "src/main/java/com/muoniumplayer"
FQ = "com.muoniumplayer.core.lyrics3d.SceneProbe."
HUD = "com.muoniumplayer.core.lyrics3d.HudProbe."
PROFILES = ("pill", "compact", "bounce", "capsule", "liquid", "crystal")
STYLES = [s + ending for s in PROFILES for ending in ("","-3d")]


def text(path):
    return path.read_text(encoding="utf-8-sig")


def write(path, content):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8", newline="\n")


def binary_digest(folder):
    digest = hashlib.sha256()
    for sub in ["classes/com/muoniumplayer", "resources/assets/muonium/shaders", "resources/muonium.mixins.json"]:
        root = folder / sub
        files = [root] if root.is_file() else sorted(p for p in root.rglob("*") if p.is_file())
        for path in files:
            digest.update(path.relative_to(folder).as_posix().encode("utf-8"))
            digest.update(hashlib.sha256(path.read_bytes()).digest())
    return digest.hexdigest()


def once(src, token, replacement):
    if src.count(token) != 1:
        raise ValueError(f"expected one {token!r}, found {src.count(token)}")
    return src.replace(token, replacement)


def prepare(world, options):
    if not (world / "level.dat").is_file() or not options.is_file():
        raise ValueError("provide a closed 26.3 world directory and its options.txt")
    if (META / "Template").exists() or (META / "options.txt").exists():
        raise FileExistsError("benchmark input already frozen")
    if world.resolve() in (META / "Template").resolve().parents:
        raise ValueError("template directory must be outside the source save")
    shutil.copytree(world, META / "Template", ignore=shutil.ignore_patterns("session.lock"))
    shutil.copy2(options, META / "options.txt")


def stage(label, neo=False):
    folder = LAB / "stages" / label
    folder.mkdir(parents=True, exist_ok=False)
    original = text(META / ("neo-runtime.txt" if neo else "runtime-path.txt")).strip().split(os.pathsep)
    if neo:
        launch = json.loads(text(META / "neo-launch.json"))
        if original[:2] != [launch["classes"], launch["resources"]]:
            raise RuntimeError("review NeoForge mod folder order")
    if not Path(original[0]).joinpath("com/muoniumplayer/MuoniumPlayerClient.class").exists():
        raise RuntimeError("run :fabric:exportBench or :neoforge:exportNeo with -I bench/export.gradle first")
    for index, name in enumerate(["classes", "resources"]):
        src = Path(original[index])
        shutil.copytree(src, folder / name)
        original[index] = str(folder / name)
    write(folder / "cp.args", '-classpath\n"' + os.pathsep.join(original).replace("\\", "/") + '"\n')
    patches = {}
    for api, name, hook in [
        ("opengl", "GlSurfaceMixin", "DxSession.afterSwap();"),
        ("vulkan", "VulkanSurfaceMixin", "if (muonium$probe != null) muonium$probe.afterPresent();"),
    ]:
        patches[TREE / f"mixin/{name}.java"] = [(hook, hook + ' ' + FQ + 'present("' + api + '");')]
    # Keep desktop mouse motion out of both measured variants. This Mixin is
    # patched in staging only. Continue rejecting all camera or world drift.
    patches[TREE / "mixin/MouseButtonStateMixin.java"] = [
        ("public class MouseButtonStateMixin {", """public class MouseButtonStateMixin {
    @Inject(method = "turnPlayer(D)V", at = @At("HEAD"), cancellable = true)
    private void muonium$fixedCamera(double delta, CallbackInfo ci) {
        if (System.getProperty("bench.scenes") != null) ci.cancel();
    }""")]
    clock = []
    for ret, method, value in [
        ("PlaybackSnapshot", "current", "sample"), ("PlaybackSnapshot", "getIslandSnapshot", "sample"),
        ("boolean", "hasPlaybackClock", "sample.playing"), ("boolean", "hasLiveTrack", "sample.playing"),
        ("boolean", "isAudibleNow", "sample.playing"), ("long", "positionMsNow", "sample.positionMs"),
        ("long", "durationMsNow", "sample.durationMs")
    ]:
        hook = f"static {ret} {method}() {{"
        clock.append((hook, hook + "\n        var fixture = " + FQ + "sample; if (fixture != null) return " +
                      value.replace("sample", "fixture") + ";"))
    patches[COMMON / "core/ncm/music/PlaybackSnapshots.java"] = clock
    # Do not change the player's saved acknowledgement. Only this staged copy is suppressed.
    hook = "public boolean visible(boolean playing) {"
    patches[COMMON / "core/screens/onboarding/ShortcutGuide.java"] = [
        (hook, hook + ' if (Boolean.getBoolean("bench.hideGuide")) return false;'),
        ("public void draw() {", "public void draw() { " + FQ + "tutorialDraws++;")]
    hook = "private void renderContents() {"
    patches[COMMON / "core/widget/impl/MusicLyricsWidget.java"] = [
        (hook, hook + " " + FQ + "hud();"),
        ("blossomStyle.render(wpsInterface.getX()", HUD + "lyrics(1); blossomStyle.render(wpsInterface.getX()"),
        ("renderAllLyrics(shouldNotDisplayOtherLyrics, songProgress);",
         HUD + "lyrics(0); renderAllLyrics(shouldNotDisplayOtherLyrics, songProgress);")]
    hook = "if (texture != null) {"
    patches[COMMON / "core/widget/impl/MusicInfoWidget.java"] = [(hook, hook + " " + HUD + "coverDrawn();")]
    hook = "int accentColor = NCMTheme.getAccentColor();"
    patches[COMMON / "core/rendering/DownloadDynamicIsland.java"] = [
        (hook, "if (!preview) " + HUD + "island(style.getId()); " + hook)]
    hook = "return SkijaEffects.liquidBackdrop(x, y, width, height, radius, sigma, amount);"
    patches[COMMON / "core/rendering/GlassLook.java"] = [
        (hook, "return " + HUD + "glass(surface, " + hook[7:-1] + ");")]
    hook = "if(!tick()) return;\n            if(fullWidth) {"
    patches[COMMON / "core/rendering/MusicSpectrumRenderer.java"] = [
        ("boolean audible=playback.player!=null", "boolean audible=" + HUD + "spectrumOn() || playback.player!=null"),
        (hook, "if(!tick()) return;\n            " + HUD + "spectrum(fullWidth);\n            if(fullWidth) {")]
    hook = "boolean audible = frameSnapshot.player != null"
    patches[COMMON / "core/rendering/MusicCapsuleCard.java"] = [
        (hook, "boolean audible = " + HUD + "spectrumOn() || frameSnapshot.player != null")]
    hook = "public static Frame requestFrame(long now) {"
    patches[COMMON / "core/ncm/music/AudioSpectrumAnalyzer.java"] = [
        (hook, hook + " if (" + HUD + "spectrumOn()) { var data = " + HUD +
         "bands(BANDS); if (data != null) latest = new Frame(data, now); return latest; }")]
    for kind in ("GlLyricBatch", "DeviceLyricBatch"):
        hook = "if (TRACE && !traced) {"
        patches[COMMON / f"render/skija/{kind}.java"] = [(hook, FQ + "draw(list.quads(), list.runs()); " + hook)]
    hook = "lastDrawnQuads = drawn;"
    present = TREE / "compat/mc/LyricPresentRenderer.java"
    if text(present).count(hook) != 2:
        raise ValueError("check both present consumers")
    patches[present] = []
    hook = "public static void collectWorldLyrics(SubmitNodeCollector collector) {"
    patches[TREE / "compat/mc/WorldLyricsBridge.java"] = [
        (hook, hook + "\n        " + FQ + "begin(); try { measuredCollect(collector); } finally { " + FQ +
         "end(); }\n    }\n    private static void measuredCollect(SubmitNodeCollector collector) {")]
    hook = "presents++;"
    patches[COMMON / "compat/d3d12/CompositionWorker.java"] = [(hook, hook + " " + FQ + "output();")]
    hook = 'if (displayed != layers) System.out.println("[Muonium/DX12] Live layers=" + layers);'
    patches[COMMON / "render/skija/DxSession.java"] = [(hook, "if ((layers & 8) != 0) " + FQ + "dxPresented(); " + hook)]
    probes = [HERE / "SceneProbe.java", HERE / "HudProbe.java"]
    source = list(probes)
    for path, changes in patches.items():
        content = text(path)
        if path == present:
            content = content.replace("lastDrawnQuads = drawn;", FQ + "draw(drawn, segCount); lastDrawnQuads = drawn;")
        for token, replacement in changes:
            content = once(content, token, replacement)
        dst = folder / "src" / path.name
        write(dst, content)
        source.append(dst)
    cp = str(folder / "classes") + os.pathsep + text(META / ("neo-compile.txt" if neo else "compile-path.txt")).strip()
    compile_java(folder, cp, source)
    manifest = dict(revision=subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
                    loader="neoforge" if neo else "fabric", binary=binary_digest(folder),
                    probe=hashlib.sha256(b"".join(file.read_bytes() for file in probes)).hexdigest(),
                    runner=hashlib.sha256(Path(__file__).read_bytes()).hexdigest())
    write(folder / "manifest.json", json.dumps(manifest, indent=2))
    subprocess.run(["git", "diff", "--binary", "--output=" + str(folder / "render.patch"), "HEAD", "--",
                    "26.3/src/main/java", "26.3/fabric/src/main/resources/muonium.mixins.json",
                    "muonium-common/src/main/resources/assets/muonium/shaders",
                    "muonium-common/src/main/java/com/muoniumplayer/core/rendering/rendersystem",
                    "muonium-common/src/main/java/com/muoniumplayer/render",
                    "muonium-common/src/main/java/com/muoniumplayer/compat/d3d12",
                    "muonium-common/src/main/java/com/muoniumplayer/core/lyrics3d",
                    "muonium-common/src/main/java/com/muoniumplayer/core/widget"], cwd=ROOT, check=True)
    print("READY", label, manifest, flush=True)


def compile_java(folder, cp, sources):
    args = ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", str(folder / "classes"), *map(str, sources)]
    write(folder / "compile.args", "\n".join('"' + a.replace("\\", "/") + '"' for a in args) + "\n")
    subprocess.run([JAVA / "javac.exe", "@" + str(folder / "compile.args")], check=True)


def run(args):
    folder = LAB / "stages" / args.label
    manifest = json.loads(text(folder / "manifest.json"))
    neo = manifest.get("loader") == "neoforge"
    launch = json.loads(text(META / ("neo-launch.json" if neo else "launch.json")))
    game = LAB / "runs" / args.run
    game.mkdir(parents=True, exist_ok=False)
    shutil.copytree(META / "Template", game / "saves/Bench", ignore=shutil.ignore_patterns("session.lock"))
    options = text(META / "options.txt")
    for key, value in dict(preferredGraphicsBackend='"' + args.host + '"', enableVsync="false", guiScale="2",
                           maxFps="260", pauseOnLostFocus="false", fullscreen="false", inactivityFpsLimit='"minimized"').items():
        options, n = re.subn("^" + key + ":.*$", key + ":" + value, options, flags=re.MULTILINE)
        if n != 1:
            raise ValueError(key)
    write(game / "options.txt", options)
    env = os.environ.copy()
    for key in ("APPDATA", "LOCALAPPDATA", "USERPROFILE"):
        path = game / "home" / key
        path.mkdir(parents=True)
        env[key] = str(path)
    for key in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"):
        env.pop(key, None)
    if neo:
        def relocate(value):
            return value.replace(launch["classes"], str(folder / "classes")).replace(launch["resources"], str(folder / "resources"))
        vm = [relocate(a) for a in launch["jvm"]]
        env.update({k: relocate(v) for k, v in launch["mods"].items()})
        args_file = text(Path(launch["args"][0].lstrip("@")))
        if "--quickPlaySingleplayer" in args_file:
            raise ValueError("unset MU_QUICKPLAY and re-export the NeoForge launcher")
    else:
        vm = [a for a in launch["jvm"] if not a.startswith("@")]
    if args.profile:
        vm.append("-XX:StartFlightRecording=filename=scene.jfr,settings=profile,dumponexit=true")
    if args.bridge:
        vm.append("-Dmuonium.dx12.composition=false")
    if args.disable_sections:
        vm.append("-Dmuonium.performance.sectionCache=false")
    if args.export_renderer:
        vm += ["-Dmixin.debug.export=true", "-Dmixin.debug.export.filter=net.minecraft.client.renderer.LevelRenderer"]
    cmd = [str(JAVA / "java.exe"), *vm, "@" + str(folder / "cp.args"), "-Xms1536m", "-Xmx3072m",
           "-Duser.home=" + str(game / "home"), "-Dmuonium.storage.mode=portable", "-Dbench.hideGuide=true",
           "-Dmuonium.skija.autoDownload=false", "-Dbench.host=" + args.host, "-Dbench.output=" + args.output,
           "-Dbench.scenes=" + args.scenes, "-Dbench.ms=" + str(args.ms), "-Dbench.warm=" + str(args.warm),
           "-Dbench.settle=" + str(args.settle), "-Dbench.screen=" + str(args.screen).lower(),
           "-Dbench.live=" + str(args.live).lower(),
           launch["main"], *(launch["args"] if neo else []), "--quickPlaySingleplayer", "Bench", "--username", "SceneTest",
           "--width", "1280", "--height", "720"]
    write(game / "config.json", json.dumps(dict(**vars(args), manifest=manifest,
          options_sha=hashlib.sha256(options.encode("utf-8")).hexdigest(),
          run_script=hashlib.sha256(Path(__file__).read_bytes()).hexdigest()), indent=2))
    print("START", args.run, flush=True)
    with (game / "client.log").open("wb") as log:
        status = subprocess.run(cmd, cwd=game, env=env, stdout=log, stderr=subprocess.STDOUT,
                                timeout=240 + (args.ms + args.warm) * len(args.scenes.split(",")) / 1000)
    lines = (game / "client.log").read_text(encoding="utf-8", errors="replace").splitlines()
    for line in lines:
        if re.search(r"BENCH-|Using graphics (backend|device:)|Muonium/DComp|Muonium/DX12|ERROR\]", line):
            print(line[:300])
    if status.returncode or not any("BENCH-DONE" in line for line in lines):
        print("\n".join(lines[-12:]))
        raise RuntimeError("Invalid capture " + args.run)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("label")
    parser.add_argument("--prepare", type=Path, metavar="WORLD")
    parser.add_argument("--options", type=Path, default=HERE.parent / "fabric/run/options.txt")
    parser.add_argument("--stage", action="store_true")
    parser.add_argument("--neoforge", action="store_true", help="stage a NeoForge diagnostic runtime")
    parser.add_argument("--run")
    parser.add_argument("--host", choices=["opengl", "vulkan"], default="opengl")
    parser.add_argument("--output", choices=["host", "dx12", "vulkan"], default="host")
    parser.add_argument("--scenes", default="none,hud,world,both")
    parser.add_argument("--bridge", action="store_true")
    parser.add_argument("--profile", action="store_true")
    parser.add_argument("--screen", action="store_true")
    parser.add_argument("--live", action="store_true", help="leave integrated simulation running")
    parser.add_argument("--export-renderer", action="store_true", help="diagnostic only, export transformed LevelRenderer")
    parser.add_argument("--disable-sections", action="store_true", help="diagnostic only, disable section record reuse")
    parser.add_argument("--ms", type=int, default=30000)
    parser.add_argument("--warm", type=int, default=12000)
    parser.add_argument("--settle", type=int, default=18000)
    opts = parser.parse_args()
    for arg in (opts.label, opts.run):
        if arg and not re.fullmatch(r"[\w-]+", arg):
            parser.error("use simple folder names")
    if opts.ms <= 0 or opts.warm < 0 or opts.settle < 0:
        parser.error("invalid durations")
    scenes = opts.scenes.split(",")
    if not set(scenes) <= {"none", "hud", "world", "both", *STYLES} or len(scenes) != len(set(scenes)):
        parser.error("invalid or duplicate scene name")
    if opts.bridge and (opts.host, opts.output) != ("opengl", "dx12"):
        parser.error("legacy bridge requires OpenGL with DX12")
    if opts.prepare:
        prepare(opts.prepare, opts.options)
    del opts.prepare, opts.options
    if opts.neoforge and not opts.stage:
        parser.error("loader is fixed when creating a stage")
    if opts.stage:
        stage(opts.label, opts.neoforge)
    if opts.run:
        run(opts)
