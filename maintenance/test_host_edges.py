from io import BytesIO
from unittest import TestCase
from zipfile import ZipFile

from host_edges import APP_SCREEN, compare_inputs, DESKTOP, LAUNCHER, SCREEN, graph, paths_to_host, report


class HostEdgeTest(TestCase):
    def test_cycles_and_unresolved_signatures(self):
        table = graph(["player.jar -> java.base", "   a.A -> b.B player.jar",
                       "   b.B -> a.A player.jar", "   b.B -> net.minecraft.Screen not found"])
        self.assertEqual(paths_to_host(table, "a.A"), [("a.A", "b.B", "net.minecraft.Screen")])
        self.assertNotIn("player.jar", table)

    def test_direct_and_transitive_edges_are_separate(self):
        desktop = {DESKTOP: {APP_SCREEN, "com.mojang.blaze3d.Foo"}, LAUNCHER: {DESKTOP}, APP_SCREEN: set()}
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
        desktop = {APP_SCREEN: set(), DESKTOP: set(), LAUNCHER: {DESKTOP}}
        with self.assertRaises(ValueError):
            report(game, desktop)
        desktop[DESKTOP].add(APP_SCREEN)
        desktop["net.minecraft.client.Minecraft"] = {"java.lang.Object"}
        self.assertEqual(["net.minecraft.client.Minecraft"], report(game, desktop)["desktopHostClasses"])

    def test_a_module_cannot_link_the_other_product_in_either_direction(self):
        client = {SCREEN: {"com.muoniumplayer.desktop.DesktopWindow"}}
        app = {DESKTOP: {APP_SCREEN}, LAUNCHER: {DESKTOP}, APP_SCREEN: {"com.muoniumplayer.party.MpPartyClient"}}
        result = report(client, app)
        self.assertEqual(1, len(result["gameDesktopReferences"]))
        self.assertEqual(1, len(result["desktopHostReferences"]))
        app[DESKTOP] = {SCREEN}
        with self.assertRaises(ValueError):
            report(client, app)

    @staticmethod
    def package(screen, extra="", content=b"font", leaked="", missing=""):
        data = BytesIO()
        with ZipFile(data, "w") as jar:
            base = screen.replace(".", "/")
            jar.writestr(base + ".class", b"view")
            jar.writestr(base.rsplit("/", 1)[0] + "/HomePanel" + extra + ".class", b"panel")
            jar.writestr("muonium/fonts/music.ttf", content)
            for file in ("muonium/textures/first-light.png", "shaders/fluid/pixi_renderer.sksl"):
                if file != missing:
                    jar.writestr(file, b"asset")
            if screen == APP_SCREEN and missing != "muonium/desktop.version":
                jar.writestr("muonium/desktop.version", b"3.3.0")
            if leaked:
                jar.writestr(leaked, b"unexpected")
        return data

    def test_independent_pages_and_resources_can_diverge(self):
        game = self.package(SCREEN, "$1")
        first = compare_inputs(game, self.package(APP_SCREEN, "$2"))
        self.assertEqual(4, len(first["differentClassEntries"]))
        self.assertEqual(["NCMScreen.class", "PlayerScreen.class"], first["differentTopLevelClasses"])
        self.assertEqual([], first["differentAssets"])
        second = compare_inputs(game, self.package(APP_SCREEN, "Copy", b"changed"))
        self.assertEqual(["muonium/fonts/music.ttf"], second["differentAssets"])
        self.assertEqual(3, len(second["differentTopLevelClasses"]))

    def test_cross_packaging_or_missing_local_assets_is_rejected(self):
        for path in ("fabric.mod.json", SCREEN.replace(".", "/") + ".class"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                compare_inputs(self.package(SCREEN), self.package(APP_SCREEN, leaked=path))
        for path in ("muonium/desktop.version", "muonium/textures/first-light.png"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                compare_inputs(self.package(SCREEN), self.package(APP_SCREEN, missing=path))
        with self.assertRaises(ValueError):
            compare_inputs(self.package(SCREEN, leaked="muonium/desktop.version"), self.package(APP_SCREEN))
