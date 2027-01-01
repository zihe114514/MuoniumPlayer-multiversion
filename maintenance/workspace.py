"""Read-only local inventory. No traversal of ignored directories or user profiles."""

from collections import Counter
import json
from pathlib import Path
import subprocess

from targets import ROOT, inventory


GROUPS = {
    "player": {"muonium-common", "mpparty-common"},
    "mirror": {"mpserver-core"},
    "native": {"native", "muonium-native"},
    "build": {"gradle", ".github", "maintenance", "build-all.bat", "bump-version.bat"},
    "documentation": {"docs", "assets", "AGENTS.md", "README.md", "README.preview.md", "LICENSE", "NOTICE"},
    "private-tools": {"tools"},
    "user-data": {"config", "MuoniumPlayer", "run"},
    "artifacts": {"build", "logs", "dist", "交付"},
    "reference": {"_folia_ref", "_mcref", "api-enhanced", "gamdl", "go-music-dl",
                  ".codex-reference", "_vr-vivecraft-analysis"},
    "preserve": {"_trash", ".recover-backup", ".scratch", "_scratch", ".scratch-log", "_legacy-git"},
    "local-environment": {".idea", ".claude", ".codex", ".zcode", ".wrangler"},
    "desktop": {"desktop"},
    "git": {".git", ".gitignore", ".gitattributes"},
}


def category(name, trees):
    if name in trees:
        return "minecraft"
    for group, names in GROUPS.items():
        if name in names:
            return group
    if name.startswith(".ci-artifacts-") or name.endswith(".log"):
        return "artifacts"
    return "local-review"


def git(root, *args):
    raw = subprocess.check_output(["git", "--no-optional-locks", *args], cwd=root)
    return raw.decode("utf-8").split("\0")


def worktrees(fields):
    row = {}
    for field in fields:
        key, _, value = field.partition(" ")
        if not key:
            if row:
                yield row
                row = {}
        elif key in {"worktree", "HEAD", "branch"}:
            row[key] = value
        elif key in {"locked", "prunable", "detached", "bare"}:
            row[key] = True
    if row:
        yield row


def report(root):
    trees = {t[1] for t in inventory(root)}
    counts = Counter(Path(f).parts[0] for f in git(root, "ls-files", "-z") if f)
    entries = {p.name for p in root.iterdir()} | counts.keys()
    local = ["build-all.ps1", "bump-version.ps1", "sync-mpserver-core.ps1",
             "diff-shared-java.ps1", "make-opensource.py"]
    return {
        "roots": [{"name": name, "category": category(name, trees), "tracked": counts[name]}
                  for name in sorted(entries)],
        "localTools": {name: (root / "tools" / name).is_file() for name in local},
        "worktrees": list(worktrees(git(root, "worktree", "list", "--porcelain", "-z"))),
    }


if __name__ == "__main__":
    print(json.dumps(report(ROOT), ensure_ascii=False, indent=2))
