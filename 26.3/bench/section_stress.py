"""Make a diagnostic clone for section invalidation checks during movement. Never score this clone."""
import argparse
import json
import os
import re
import shutil
from run import LAB, META, HERE, text, write, once, compile_java, binary_digest


def clone(label):
    source = LAB / "stages" / label
    target = LAB / "stages" / ("stress-" + label)
    manifest = json.loads(text(source / "manifest.json"))
    shutil.copytree(source, target, ignore=shutil.ignore_patterns("solo"))
    original = text(target / "cp.args").replace(source.as_posix(), target.as_posix())
    write(target / "cp.args", "-Dmuonium.performance.verifySections=true\n"
          "-Dmixin.debug.export.filter=net.minecraft.client.renderer.**\n" + original)
    path = target / "src/SceneProbe.java"
    code = text(HERE / "SceneProbe.java")
    code = once(code, "    private static void handle(String actual)", """
    private static int stop;
    private static void move(Minecraft mc, long since) {
        if (!live || !scenes[sceneIndex].equals("none")) throw new AssertionError("Use --live --scenes none");
        int i = (int)(since / 1_400_000_000L);
        if (i <= stop || i > 16) return;
        stop = i;
        var server = mc.getSingleplayerServer();
        if (server == null) throw new AssertionError("Not an isolated world");
        server.execute(() -> {
            var actor = server.getPlayerList().getPlayer("SceneTest");
            if (actor == null) throw new AssertionError("Missing player");
            actor.getAbilities().flying = true;
            actor.onUpdateAbilities();
            double angle = i * Math.PI / 4;
            double radius = i == 16 ? 0 : i <= 8 ? 46 : 112;
            if (!actor.teleportTo(actor.level(), 34.346 + Math.sin(angle) * radius,
                    115 + i % 4, -356.817 + Math.cos(angle) * radius,
                    java.util.Set.of(), (float)((i * 53) % 360), 30f, false))
                throw new AssertionError("Diagnostic move failed");
            System.out.println("SECTION-VIEW " + i);
        });
    }

    private static void handle(String actual)""")
    start = code.index("        if (Math.abs(yaw - cam.yRot())")
    end = code.index("mc.getWindow().getWidth() != 1280", start)
    write(path, code[:start] + "        move(mc, now - phaseAt);\n        if (" + code[end:])
    compiler = "neo-compile.txt" if manifest["loader"] == "neoforge" else "compile-path.txt"
    cp = str(target / "classes") + os.pathsep + text(META / compiler).strip()
    compile_java(target, cp, [path])
    manifest.update(binary=binary_digest(target), probe="diagnostic-moving-camera")
    write(target / "manifest.json", json.dumps(manifest, indent=2))


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("stages", nargs="+")
    for stage in cli.parse_args().stages:
        if not re.fullmatch(r"[\w-]+", stage):
            cli.error("invalid stage name")
        clone(stage)
