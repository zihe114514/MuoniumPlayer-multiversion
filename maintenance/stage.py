"""Prepare an isolated, local Minecraft build tree without touching signed outputs."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import tempfile

from targets import ROOT, inventory
from workspace import git


def build_inputs(root, targets):
    trees = {directory for _, directory, *_ in targets}
    roots = trees | {"muonium-common", "mpparty-common", "mpserver-core", "gradle", "native",
                     "AGENTS.md", "LICENSE", "NOTICE", ".gitattributes", ".gitignore", "maintenance"}
    inputs = set()
    for name in git(root, "ls-files", "-z", "--", *sorted(roots)):
        if name and (root / name).exists():
            inputs.add(name)
    # Pick up new source files in a dirty checkout, never untracked profiles or downloads.
    for name in git(root, "ls-files", "--others", "--exclude-standard", "-z", "--", *sorted(roots)):
        if name.startswith("maintenance/") and name.endswith((".py", ".md")):
            inputs.add(name)
        elif "/src/" in name and name.endswith((".java", ".tsv")):
            inputs.add(name)
    for key, folder, *_ in targets:
        loader = key.partition("/")[2]
        if loader != "client":
            inputs.add(f"{folder}/libs/{loader}/MuoniumIRC.jar")
    inputs.add("native/d3d12/build/muonium_d3d12.dll")
    if (root / "tools/make_lucide_icons.py").is_file():
        inputs.add("tools/make_lucide_icons.py")
    return sorted(inputs)


def stage(root, parent):
    root = root.resolve(strict=True)
    parent = parent.resolve(strict=True)
    if parent.is_relative_to(root):
        raise ValueError("Use a local scratch directory outside the repository")
    targets = list(inventory(root))
    inputs = build_inputs(root, targets)
    for name in inputs:
        source = root / name
        if not source.is_file() or source.resolve() != source:
            raise ValueError(f"Missing or redirected input: {name}")
    dest = Path(tempfile.mkdtemp(prefix="MuonMC-", dir=parent))
    manifest = {}
    for name in inputs:
        target = dest / name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy(root / name, target)
        manifest[name] = hashlib.sha256(target.read_bytes()).hexdigest()
    if list(inventory(dest)) != targets:
        raise ValueError(f"Isolated checkout has a different project matrix: {dest}")
    (dest / "build-inputs.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf8")
    return dest


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("parent", type=Path, help="Existing private local directory outside this checkout")
    args = parser.parse_args()
    print(stage(ROOT, args.parent))
