"""Run from the repo root after exporting and staging the two classpaths."""
from run import HERE, ROOT, JAVA, LAB, META, text, write
from pathlib import Path
import hashlib
import subprocess
import os
import argparse
import json
import re

parser = argparse.ArgumentParser()
parser.add_argument("label")
parser.add_argument("--run")
parser.add_argument("--compile", action="store_true")
parser.add_argument("--backend", choices=["opengl","dx12","vulkan"], default="dx12")
parser.add_argument("--ms", type=int, default=30000)
parser.add_argument("--warm", type=int, default=8000)
opts = parser.parse_args()
for name in [opts.label, opts.run]:
    if name and not re.fullmatch(r"[\w-]+", name):
        parser.error("use simple folder names")
stage = LAB / "stages" / opts.label
dst = stage / "solo"
cp = text(stage / "cp.args").splitlines()[1].strip('"')
fonts = ROOT / "muonium-common/src/test/resources"
cp = os.pathsep.join([str(dst), str(fonts), cp]).replace("\\", "/")
if opts.compile:
    dst.mkdir(exist_ok=True)
    write(dst / "cp.args", '-classpath\n"' + cp + '"\n')
    subprocess.run([JAVA / "javac.exe", "-encoding", "UTF-8", "-proc:none",
                    "@" + str(dst / "cp.args"), "-d", str(dst), HERE / "FixedLyrics.java"], check=True)
    write(dst / "source.sha",hashlib.sha256((HERE/"FixedLyrics.java").read_bytes()).hexdigest())
if opts.run:
    game = LAB / "runs" / opts.run
    game.mkdir(parents=True, exist_ok=False)
    options = dict(**vars(opts), probe=text(dst/"source.sha"))
    write(game / "config.json",json.dumps(options,indent=2))
    with (game / "client.log").open("wb") as log:
        result = subprocess.run([JAVA / "java.exe", "@" + str(dst / "cp.args"),
                                 "--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow",
                                 "-Dmuonium.skija.autoDownload=false", "-Xms512m", "-Xmx512m",
                                 "-Dbench.warm=" + str(opts.warm), "-Dbench.ms=" + str(opts.ms),
                                 "com.muoniumplayer.compat.d3d12.FixedLyrics", opts.backend], cwd=game,
                                 stdout=log, stderr=subprocess.STDOUT, timeout=90+(opts.warm+opts.ms)/1000)
    output = (game / "client.log").read_text(encoding="utf-8",errors="replace")
    print(output[-1400:], flush=True)
    if result.returncode or "FIXED-DONE" not in output:
        raise RuntimeError(opts.run + " did not complete")
