from io import BytesIO
from unittest import TestCase
from zipfile import ZipFile

from host_edges import compare_inputs, DESKTOP, LAUNCHER, SCREEN, graph, paths_to_host, report


class HostEdgeTest(TestCase):
    def test_cycles_and_unresolved_signatures(self):
        table = graph(["player.jar -> java.base", "   a.A -> b.B player.jar",
                       "   b.B -> a.A player.jar", "   b.B -> net.minecraft.Screen not found"])
        self.assertEqual(paths_to_host(table, "a.A"), [("a.A", "b.B", "net.minecraft.Screen")])
        self.assertNotIn("player.jar", table)

    def test_direct_and_transitive_edges_are_separate(self):
        desktop = {DESKTOP: {SCREEN, "com.mojang.blaze3d.Foo"}, LAUNCHER: {DESKTOP}, SCREEN: set()}
        player = {SCREEN: {"local.Adapter"}, "local.Adapter": {"net.minecraft.Screen"}}
        result = report(player, desktop)
        self.assertEqual([], result["directScreenDependencies"])
        self.assertEqual(1, len(result["transitiveHostPaths"]))
        self.assertEqual(1, len(result["desktopHostReferences"]))
        player[SCREEN].add("net.minecraft.Screen")
        self.assertEqual(["net.minecraft.Screen"], report(player, desktop)["directScreenDependencies"])

    def test_preview_stubs_and_disconnected_pages_are_rejected(self):
        game = {SCREEN: set()}
        with self.assertRaises(ValueError):
            report(game, {"com.muoniumplayer.desktop.DesktopPreview": set()})
        desktop = {SCREEN: set(), DESKTOP: set(), LAUNCHER: {DESKTOP}}
        with self.assertRaises(ValueError):
            report(game, desktop)
        desktop[DESKTOP].add(SCREEN)
        desktop["net.minecraft.client.Minecraft"] = {"java.lang.Object"}
        self.assertEqual(["net.minecraft.client.Minecraft"], report(game, desktop)["desktopHostClasses"])

    def test_asset_difference_and_compiler_generated_classes_are_distinct(self):
        def package(extra, content):
            data = BytesIO()
            with ZipFile(data, "w") as jar:
                root = "com/muoniumplayer/core/screens/ncm/NCMScreen"
                jar.writestr(root + ".class", b"view")
                jar.writestr(root + extra + ".class", b"sibling")
                jar.writestr("muonium/fonts/music.ttf", content)
            return data

        game = package("$1", b"font")
        first = compare_inputs(game, package("$2", b"font"))
        self.assertEqual(1, first["commonPlayerClassEntries"])
        self.assertEqual(2, len(first["differentClassEntries"]))
        self.assertEqual([], first["differentTopLevelClasses"])
        self.assertEqual([], first["differentAssets"])
        second = compare_inputs(game, package("Copy", b"changed"))
        self.assertEqual(["muonium/fonts/music.ttf"], second["differentAssets"])
        self.assertEqual(1, len(second["differentTopLevelClasses"]))
