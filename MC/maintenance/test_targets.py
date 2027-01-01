"""Tiny synthetic checkout, including spaces in a project name and quoted Gradle globs."""

from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase

from targets import inventory


class TargetCheckTest(TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.tree = self.root / "example tree"
        (self.tree / "gradle/wrapper").mkdir(parents=True)
        for name in ("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar",
                     "gradle/wrapper/gradle-wrapper.properties"):
            (self.tree / name).touch()
        (self.root / "AGENTS.md").write_text(
            "| `example tree/` | 1.2 | 17 | 21 | Fabric + Forge | test |\n", encoding="utf8")
        (self.tree / "gradle.properties").write_text(
            "minecraft_version=1.2\nmod_version=3\nloader_version=4\nfabric_version=5\nforge_version=6\n")
        (self.tree / "settings.gradle").write_text("include 'fabric'\ninclude 'forge'\n")
        script = "exclude 'org/example/**'\ndef targetJavaVersion = 17\n"
        for module in ("muonium-common", "mpparty-common", "mpserver-core"):
            (self.root / module / "src/main/java").mkdir(parents=True)
            script += f"rootProject.file('../{module}/src/main/java')\n"
        for loader in ("fabric", "forge"):
            (self.tree / loader).mkdir()
            (self.tree / loader / "build.gradle").write_text(script)

    def test_both_loaders_are_checked_independently(self):
        self.assertEqual([row[0] for row in inventory(self.root)], ["1.2/fabric", "1.2/forge"])
        forge = self.tree / "forge/build.gradle"
        forge.write_text(forge.read_text().replace("= 17", "= 21"))
        with self.assertRaisesRegex(ValueError, "1.2/forge: check targetJavaVersion"):
            list(inventory(self.root))

    def test_commented_source_root_cannot_pass(self):
        fabric = self.tree / "fabric/build.gradle"
        fabric.write_text(fabric.read_text().replace("rootProject.file('../mpserver", "// rootProject.file('../mpserver"))
        with self.assertRaisesRegex(ValueError, "missing source root ../mpserver-core"):
            list(inventory(self.root))

    def test_missing_loader_cannot_pass(self):
        (self.tree / "settings.gradle").write_text("include 'fabric'\n/*\ninclude 'forge'\n*/\n")
        with self.assertRaisesRegex(ValueError, "settings.gradle includes"):
            list(inventory(self.root))

    def test_undeclared_project_is_reported(self):
        extra = self.root / "another"
        extra.mkdir()
        (extra / "settings.gradle").write_text("include 'fabric'\n")
        (extra / "gradle.properties").write_text("minecraft_version=1.3\n")
        with self.assertRaisesRegex(ValueError, "directories differ: .*another"):
            list(inventory(self.root))

    def test_missing_fabric_api_version_is_reported(self):
        props = self.tree / "gradle.properties"
        props.write_text(props.read_text().replace("fabric_version=5", "fabric_version="))
        with self.assertRaisesRegex(ValueError, "1.2/fabric: missing fabric_version"):
            list(inventory(self.root))
