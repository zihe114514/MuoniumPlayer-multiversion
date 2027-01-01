"""Report the checked-out Minecraft targets without configuring Gradle or touching dist."""

from pathlib import Path
import re
import sys


ROOT = Path(__file__).resolve().parents[1]
LOADERS = {"fabric": "loader_version", "neoforge": "neoforge_version",
           "forge": "forge_version", "client": "lwjgl3ify_version"}
WRAPPER = ("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar",
           "gradle/wrapper/gradle-wrapper.properties")


def read(path):
    return path.read_text(encoding="utf-8-sig")


def gradle(path):
    # Preserve quoted globs like 'com/example/**' and repository URLs.
    tokens = r"""'(?:\\.|[^'\\])*'|"(?:\\.|[^"\\])*"|/\*.*?\*/|//[^\n]*"""
    return re.sub(tokens, lambda m: " " if m[0].startswith("/") else m[0], read(path), flags=re.S)


def matrix(root):
    # Compare against the repository's existing contract. Never duplicate its tree list here.
    rows = re.findall(r"^\| `([^|`]+)/` \| ([0-9.]+) \| (\d+)[^|]*\| \d+ \| ([^|]+)\|",
                      read(root / "AGENTS.md"), re.M)
    if not rows:
        raise ValueError("Cannot read the version matrix in AGENTS.md")
    expected = {}
    for folder, mc, java, hosts in rows:
        loaders = ("client",) if "lwjgl3ify" in hosts else tuple(s.strip().lower() for s in hosts.split("+"))
        if (folder in expected or len(loaders) != len(set(loaders))
                or any(loader not in LOADERS for loader in loaders)):
            raise ValueError(f"Unknown or duplicate row: {folder} {hosts}")
        expected[folder] = mc, java, loaders
    return expected


def inventory(root):
    expected = matrix(root)
    actual = {p.parent.name for p in root.glob("*/settings.gradle")
              if (p.parent / "gradle.properties").is_file()
              and re.search(r"^minecraft_version\s*=", read(p.parent / "gradle.properties"), re.M)}
    if actual != expected.keys():
        raise ValueError(f"Matrix and Minecraft project directories differ: {sorted(actual ^ expected.keys())}")
    seen = set()
    for folder, (mc, java, loaders) in expected.items():
        tree = root / folder
        props = dict(re.findall(r"^(\w+)[ \t]*=[ \t]*(\S+)", read(tree / "gradle.properties"), re.M))
        if props.get("minecraft_version") != mc:
            raise ValueError(f"{folder}: minecraft_version must match {mc}")
        included = re.findall(r"""^[ \t]*include[ \t]+['"](\w+)['"]\s*$""", gradle(tree / "settings.gradle"), re.M)
        if sorted(included) != sorted(loaders):
            raise ValueError(f"{folder}: settings.gradle includes {included}, expected {loaders}")
        for name in WRAPPER:
            if not (tree / name).is_file():
                raise ValueError(f"{folder}: missing {name}")
        for loader in loaders:
            target = f"{mc}/{loader}"
            if target in seen:
                raise ValueError(f"Duplicate target {target}")
            seen.add(target)
            script = gradle(tree / loader / "build.gradle")
            if re.findall(r"^def targetJavaVersion\s*=\s*(\d+)\s*$", script, re.M) != [java]:
                raise ValueError(f"{target}: check targetJavaVersion against {java}")
            for shared in ("muonium-common", "mpparty-common", "mpserver-core"):
                source = f"../{shared}/src/main/java"
                if not (tree / source).is_dir() or not re.search(
                        r"""['"]""" + re.escape(source) + r"""['"]""", script):
                    raise ValueError(f"{target}: missing source root {source}")
            required = ["mod_version", LOADERS[loader]]
            if loader == "fabric":
                required.append("fabric_version")
            for key in required:
                if not props.get(key):
                    raise ValueError(f"{target}: missing {key} in gradle.properties")
            version = props[LOADERS[loader]]
            dep = f"lwjgl3ify {version}" if loader == "client" else version
            if loader == "fabric":
                dep += " / " + props["fabric_version"]
            yield target, folder, java, dep, props["mod_version"]


if __name__ == "__main__":
    try:
        targets = list(inventory(ROOT))
    except (OSError, KeyError, ValueError) as error:
        sys.exit(f"Target check failed: {error}")
    print(f"{'Target':<24} {'Project':<21} Java   {'Loader / Fabric API':<32} Player")
    for key, directory, release, dependency, player in targets:
        print(f"{key:<24} {directory:<21} {release:<6} {dependency:<32} {player}")
    print(f"{len(set(t[1] for t in targets))} projects, {len(targets)} targets (static checks only)")
