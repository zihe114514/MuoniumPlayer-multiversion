"""Exercise empty/HUD transitions in a private copy of the client. Does not produce benchmark data."""
import argparse
import json
import os
import re
import shutil
from run import LAB, META, HERE, text, write, once, compile_java, binary_digest


def clone(label):
    source = LAB / "stages" / label
    target = LAB / "stages" / ("toggle-" + label)
    manifest = json.loads(text(source / "manifest.json"))
    shutil.copytree(source, target, ignore=shutil.ignore_patterns("solo"))
    write(target / "cp.args", text(target / "cp.args").replace(source.as_posix(), target.as_posix()))
    path = target / "src/SceneProbe.java"
    code = text(HERE / "SceneProbe.java")
    code = once(code, "    public static void output() {", """
    private static volatile long workerFrames;
    private static long beginStep, initialOutputs;
    private static int step;
    private static boolean observed;
    private static final int STEPS = 200;

    private static boolean cycling(long now) {
        if (sceneIndex != 1 || step == STEPS) return false;
        if (!scenes[0].equals("none") || !scenes[1].equals("hud"))
            throw new AssertionError("Run with --scenes none,hud");
        if (beginStep == 0) {
            initialOutputs = workerFrames;
            beginStep = now;
        }
        boolean visible = (step & 1) == 0;
        observed |= nHud != 0;
        nHud = nQuads = nBatches = 0;
        long age = now - beginStep;
        if (age < 200_000_000L) return true;
        if (visible && (!observed || workerFrames - initialOutputs < 2)) {
            if (age < 2_000_000_000L) return true;
            throw new AssertionError("Worker did not wake at " + step);
        }
        if (!visible && observed) throw new AssertionError("Stale HUD at " + step);
        ++step;
        boolean enable = (step & 1) == 0;
        if (step % 20 == 0) System.out.println("HANDOFF cycles=" + step/2 + " presents=" + workerFrames);
        HudConfig.musicInfoEnabled = HudConfig.musicLyricsEnabled = enable;
        var extension = MuoniumPlayerExtension.getInstance();
        extension.musicInfo.setEnabled(enable);
        extension.musicLyrics.setEnabled(enable);
        HudConfig.osdLyricStyle = (step >> 1) & 1;
        SkijaHudCache.invalidate();
        observed = false;
        initialOutputs = workerFrames;
        beginStep = phaseAt = now;
        return true;
    }

    public static void output() {
        workerFrames++;""")
    code = once(code, "        if (start == 0) {", """        if (cycling(now)) return;
        if (start == 0) {""")
    write(path, code)
    compiler = "neo-compile.txt" if manifest["loader"] == "neoforge" else "compile-path.txt"
    cp = str(target / "classes") + os.pathsep + text(META / compiler).strip()
    compile_java(target, cp, [path])
    manifest.update(binary=binary_digest(target), probe="diagnostic-handoff")
    write(target / "manifest.json", json.dumps(manifest, indent=2))


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("stages", nargs="+")
    for stage in cli.parse_args().stages:
        if not re.fullmatch(r"[\w-]+", stage):
            cli.error("invalid stage name")
        clone(stage)
