"""Check staged development outputs and JUnit reports. Does not verify release signatures."""

import hashlib
import json
from pathlib import Path
import sys
from xml.etree.ElementTree import parse
from zipfile import ZipFile

from targets import inventory


DESCRIPTOR = {"fabric": "fabric.mod.json", "neoforge": "META-INF/neoforge.mods.toml",
              "forge": "META-INF/mods.toml"}


def digest(data):
    return hashlib.sha256(data).hexdigest()


def verify_jar(tree, key, java, version):
    mc, loader = key.split("/")
    name = "lwjgl3ify" if loader == "client" else loader
    jar = tree / loader / "build/libs" / f"MuoniumPlayer-{mc}-{name}-{version}.jar"
    with ZipFile(jar) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError(f"{key}: duplicate archive entries")
        for entry in ("core/settings/NCMPlayerConfig", "core/lyrics/LyricLine", "core/lyrics/LyricParser",
                      "core/screens/ncm/NCMScreen", "host/PlayerWindow", "host/PlayerControls",
                      "playback/PlaybackWatchdog"):
            code = archive.read(f"com/muoniumplayer/{entry}.class")
            if code[:4] != bytes.fromhex("cafebabe") or int.from_bytes(code[6:8], "big") != 44 + int(java):
                raise ValueError(f"{key}: wrong class version for {entry}")
        if any(n.startswith(("com/muoniumplayer/desktop/", "com/muoniumplayer/app/DesktopVersion")) for n in names):
            raise ValueError(f"{key}: desktop sources leaked into the game")
        archive.getinfo("META-INF/muonium/ffmpeg/muonium-ffmpeg-audio.jar")
        if loader == "client":
            archive.getinfo("com/muoniumplayer/chat/ChatClient.class")
        else:
            archive.getinfo(DESCRIPTOR[loader])
            archive.getinfo("com/muoniumplayer/live/PlayerAgentV2.class")
            archive.getinfo("META-INF/muonium/runtime-resources.json")
            folder = "jars" if loader == "fabric" else "jarjar"
            expected = f"META-INF/{folder}/MuoniumIRC.jar"
            embedded = [n for n in names if n.lower().endswith("muoniumirc.jar")]
            if embedded != [expected] or archive.read(expected) != (tree / "libs" / loader / "MuoniumIRC.jar").read_bytes():
                raise ValueError(f"{key}: wrong nested IRC library")
    return {"jar": jar.name, "sha256": digest(jar.read_bytes())}


def verify_tests(directory, loader):
    suites = [parse(file).getroot() for file in directory.glob("TEST-*.xml")]
    totals = {field: sum(int(suite.attrib[field]) for suite in suites)
              for field in ("tests", "skipped", "errors", "failures")}
    if totals["tests"] <= totals["skipped"] or totals["errors"] or totals["failures"]:
        raise ValueError(f"{directory}: missing or unsuccessful tests: {totals}")
    if loader == "fabric":
        for name in ("SharedArchitectureTest", "DesktopBoundaryTest", "PlayerScreenBoundaryTest"):
            if not any(s.get("name", "").endswith("." + name) and int(s.get("tests")) > 0
                       and int(s.get("skipped")) == 0 for s in suites):
                raise ValueError(f"{directory}: missing or skipped {name}")
    return totals


def verify(root):
    manifest = json.loads((root / "build-inputs.json").read_text(encoding="utf8"))
    if not manifest:
        raise ValueError("Empty input manifest")
    for name, expected in manifest.items():
        path = (root / name).resolve(strict=True)
        if not path.is_relative_to(root) or digest(path.read_bytes()) != expected:
            raise ValueError(f"Input changed since staging: {name}")
    for key, folder, java, dependency, version in inventory(root):
        tree = root / folder
        loader = key.split("/")[1]
        result = verify_jar(tree, key, java, version)
        if loader in ("fabric", "client"):
            result["junit"] = verify_tests(tree / loader / "build/test-results/test", loader)
        yield {"target": key, "java": java, "dependency": dependency, **result}


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("Usage: verify_matrix.py STAGED_ROOT")
    print(json.dumps(list(verify(Path(sys.argv[1]).resolve(strict=True))), indent=2))
