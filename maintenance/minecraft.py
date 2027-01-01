"""Run a tree's own wrapper using a stable Minecraft/version-independent folder lookup."""

import argparse
import os
import subprocess
import sys
from pathlib import Path

from targets import ROOT, inventory


def plan(rows, target, task):
    projects = {}
    for key, directory, _, _, _ in rows:
        if target not in ("all", key):
            continue
        loader = key.split("/")[1]
        if target == "all" and task == "test" and loader not in ("fabric", "client"):
            continue
        projects.setdefault(directory, []).append(f":{loader}:{task}")
    if not projects:
        raise ValueError(f"Unknown Minecraft target: {target}")
    return projects


def run(root, directory, tasks, options):
    tree = root / directory
    command = ([str(tree / "gradlew.bat")] if os.name == "nt" else ["sh", str(tree / "gradlew")])
    command += [*tasks, "--console=plain", "--max-workers=2", "--continue"]
    if options.offline:
        command.append("--offline")
    print(f"\n[{directory}] {' '.join(command)}", flush=True)
    if options.plan:
        return 0
    # Let Gradle select the daemon and toolchain from this tree. The launcher can be set separately.
    env = os.environ.copy()
    if options.jdk:
        env["JAVA_HOME"] = str(options.jdk.resolve(strict=True))
        env["PATH"] = str(Path(env["JAVA_HOME"]) / "bin") + os.pathsep + env["PATH"]
    return subprocess.run(command, cwd=tree, env=env).returncode


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target", help="e.g. 26.3/fabric, 1.20.1/forge, 1.7.10/client, all")
    parser.add_argument("task", choices=("test", "build"))
    parser.add_argument("--plan", action="store_true", help="Print the resolved wrapper commands only")
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--jdk", type=Path, help="Gradle launcher JDK, not the target Java release")
    args = parser.parse_args()
    try:
        projects = plan(inventory(ROOT), args.target, args.task)
        failures = []
        for directory, tasks in projects.items():
            result = run(ROOT, directory, tasks, args)
            print(f"[{directory}] {'plan' if args.plan else 'exit ' + str(result)}", flush=True)
            if result:
                failures.append(directory)
        if failures:
            sys.exit("Failed Gradle projects: " + ", ".join(failures))
    except (OSError, ValueError, KeyError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
