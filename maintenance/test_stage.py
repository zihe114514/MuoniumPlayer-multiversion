import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase

from stage import build_inputs, stage


class StageTest(TestCase):
    def test_only_build_inputs_and_explicit_local_dependencies_are_selected(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            subprocess.run(["git", "init", "--quiet"], cwd=root, check=True)
            for name in ["muonium-common/src/main/java/Player.java", "26.3/fabric/run/notes.txt",
                         "26.3/fabric/config/auth.json", "26.3/fabric/build/libs/old.jar",
                         "26.3/gradle.properties", "dist/old.jar", "tools/private.ps1"]:
                path = root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.touch()
            subprocess.run(["git", "add", "26.3/gradle.properties"], cwd=root, check=True)
            names = build_inputs(root, [("26.3/fabric", "26.3"), ("1.7.10/client", "legacy")])
            self.assertEqual(names, ["26.3/gradle.properties", "26.3/libs/fabric/MuoniumIRC.jar",
                                     "muonium-common/src/main/java/Player.java",
                                     "native/d3d12/build/muonium_d3d12.dll"])

    def test_scratch_must_be_outside_the_checkout(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            with self.assertRaisesRegex(ValueError, "outside"):
                stage(root, root)
