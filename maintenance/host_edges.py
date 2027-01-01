"""Audit explicit class-file references, including types introduced by method descriptors."""

from collections import defaultdict, deque
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from zipfile import ZipFile


GAME = ("net.minecraft.", "com.mojang.", "net.fabricmc.", "net.neoforged.", "net.minecraftforge.", "cpw.mods.")
SCREEN = "com.muoniumplayer.core.screens.ncm.NCMScreen"
APP_SCREEN = "com.muoniumplayer.ui.player.PlayerScreen"
GAME_ONLY = GAME + ("com.muoniumplayer.live.", "com.muoniumplayer.party.", "yun.shan.mpsync.",
                    "com.muoniumplayer.compat.mc.", "com.muoniumplayer.core.screens.ncm.",
                    "com.muoniumplayer.core.lyrics3d.")
DESKTOP_ONLY = ("com.muoniumplayer.desktop.", "com.muoniumplayer.app.", "com.muoniumplayer.ui.player.")


DESKTOP = "com.muoniumplayer.desktop.DesktopApplication"
LAUNCHER = "com.muoniumplayer.desktop.DesktopLauncher"


def graph(lines):
    edges = defaultdict(set)
    for line in lines:
        edge = re.match(r"\s+([\w.$]+)\s+->\s+([\w.$]+)", line)
        if edge:
            edges[edge[1]].add(edge[2])
    return edges


def paths_to_host(edges, origin):
    """One shortest internal path per class referencing the game or its vendor libraries."""
    paths = {}
    queue = deque([(origin,)])
    seen = {origin}
    while queue:
        path = queue.popleft()
        current = path[-1]
        for target in sorted(edges.get(current, ())):
            if target.startswith(GAME):
                paths.setdefault(current, path + (target,))
            elif target in edges and target not in seen:
                seen.add(target)
                queue.append(path + (target,))
    return list(paths.values())


def inspect(jar):
    home = os.environ.get("JAVA_HOME")
    jdeps = str(Path(home) / "bin/jdeps") if home else "jdeps"
    result = subprocess.run([jdeps, "-verbose:class", "-filter:none", "--ignore-missing-deps",
                             "--multi-release", "25", str(jar.resolve(strict=True))],
                            stdout=subprocess.PIPE, check=True)
    edges = graph(result.stdout.decode("utf8", errors="replace").splitlines())
    if not edges:
        raise ValueError(f"No class references found in {jar}")
    return edges


def compare_inputs(player, desktop):
    """Check resources independently. Report overlap for review; the UI trees may evolve separately."""
    game_root = "com/muoniumplayer/core/screens/ncm/"
    app_root = "com/muoniumplayer/ui/player/"
    roots = ("assets/muonium/", "muonium/", "shaders/", "com/muoniumplayer/viper/")
    with ZipFile(player) as game, ZipFile(desktop) as app:
        def screens(archive, prefix):
            return {path[len(prefix):] for path in archive.namelist() if path.startswith(prefix) and path.endswith(".class")}

        def assets(archive):
            return {path for path in archive.namelist()
                    if path.startswith(roots) and not path.endswith(("/", ".class"))}

        a, b = screens(game, game_root), screens(app, app_root)
        if screens(app, game_root) or screens(game, app_root):
            raise ValueError("An archive contains the other product's UI")
        if "NCMScreen.class" not in a or "PlayerScreen.class" not in b:
            raise ValueError("Missing a product's own main player screen")
        for archive in (game, app):
            for name in ("muonium/textures/first-light.png", "shaders/fluid/pixi_renderer.sksl"):
                if name not in archive.namelist() or not archive.getinfo(name).file_size:
                    raise ValueError("Missing player resource " + name)
        if "muonium/desktop.version" in game.namelist() or "muonium/desktop.version" not in app.namelist():
            raise ValueError("Desktop version must belong to the desktop package only")
        if any(n in app.namelist() for n in ("fabric.mod.json","META-INF/neoforge.mods.toml","META-INF/mods.toml")):
            raise ValueError("Game loader metadata leaked into the desktop package")
        content = assets(app)
        if not a or not b or not content:
            raise ValueError("Missing player classes or assets")
        both = content & assets(game)
        def shared(item):
            return game.read(item) == app.read(item)
        # Compilers may name anonymous classes differently on different Java targets.
        # Report those too, but compare the public source-level owner independently.
        missing = sorted(a ^ b)
        return {
            "commonPlayerClassEntries": len(a & b),
            "differentClassEntries": missing,
            "differentTopLevelClasses": [item for item in missing if "$" not in item],
            "comparedAssets": len(both),
            "missingAssetsInGame": sorted(content - both),
            "differentAssets": sorted(item for item in both if not shared(item)),
        }


def report(player, desktop):
    if SCREEN not in player or not {APP_SCREEN, DESKTOP, LAUNCHER}.issubset(desktop):
        raise ValueError("Both artifacts must include the player, and the desktop its standalone entry point")
    if APP_SCREEN not in desktop[DESKTOP]:
        raise ValueError("The desktop host must open its own player")
    return {
        "sharedClassNames": sorted(player.keys() & desktop.keys()),
        "directScreenDependencies": sorted(n for n in player[SCREEN] if n.startswith(GAME)),
        "gameDesktopReferences": sorted((n, dep) for n, refs in player.items()
                                        for dep in refs if dep.startswith(DESKTOP_ONLY)),
        "gameDesktopClasses": sorted(c for c in player if c.startswith(DESKTOP_ONLY)),
        "desktopHostClasses": sorted(c for c in desktop if c.startswith(GAME_ONLY)),
        "desktopHostReferences": sorted((n, dep) for n, refs in desktop.items()
                                        for dep in refs if dep.startswith(GAME_ONLY)),
        "transitiveHostPaths": paths_to_host(player, SCREEN),
    }


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("Usage: host_edges.py PLAYER.jar DESKTOP.jar (JDK 25)")
    data = report(inspect(Path(sys.argv[1])), inspect(Path(sys.argv[2])))
    views = compare_inputs(Path(sys.argv[1]), Path(sys.argv[2]))
    data["playerInputs"] = views
    print(json.dumps(data, indent=2))
    if data["gameDesktopReferences"] or data["gameDesktopClasses"]:
        sys.exit("Desktop code leaked into the game")
    if data["directScreenDependencies"] or data["desktopHostReferences"] or data["desktopHostClasses"]:
        sys.exit("Direct host references detected")
