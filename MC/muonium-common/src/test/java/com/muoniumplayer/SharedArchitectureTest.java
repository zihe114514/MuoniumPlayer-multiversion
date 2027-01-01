package com.muoniumplayer;

import com.muoniumplayer.testsupport.ArchitectureScan;
import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedArchitectureTest {
    private static final String SCREEN = "com.muoniumplayer.core.screens.ncm.";

    @Test
    void sharedLayersDoNotAcquireMorePageDependencies() throws IOException {
        Path root = ProjectPaths.repoRoot();
        var baseline = Files.readAllLines(root.resolve("muonium-common/src/test/resources/architecture/shared.tsv"));
        var scan = ArchitectureScan.scan(root);
        var increases = scan.increases(baseline);
        var current = Set.copyOf(scan.baseline());
        var stale = baseline.stream().filter(row -> row.startsWith("edge ") && !current.contains(row)).toList();
        assertTrue(stale.isEmpty(), () -> "移除已失效的依赖例外 " + stale);

        var report = ProjectPaths.versionRoot().resolve("build/architecture/increases.txt");
        Files.createDirectories(report.getParent());
        Files.write(report, increases);
        var edges = increases.stream().filter(s -> s.startsWith("edge ")).toList();
        assertTrue(edges.isEmpty(), () -> "新增反向依赖，请将页面或播放细节移交调用方\n" + String.join("\n", edges));
        current.forEach(SharedArchitectureTest::checkRetiredDependencies);
    }

    // No historic exception remains. Replacing the baseline must not allow a new reverse dependency.
    private static void checkRetiredDependencies(String row) {
        assertFalse(row.startsWith("edge "), row);
    }

    @Test
    void playbackCannotBypassTheViewViaHudWidgets(@TempDir Path root) throws IOException {
        Path source = Files.createDirectories(root.resolve("muonium-common/src/main/java"));
        Path party = Files.createDirectories(root.resolve("mpparty-common/src/main/java"));
        Files.writeString(party.resolve("Room.java"), "class Room {}");
        Files.writeString(source.resolve("Seek.java"), """
                package com.muoniumplayer.core.ncm.music;
                import com.muoniumplayer.core.widget.impl.MusicLyricsWidget;
                class Seek {}
                """);
        assertEquals(List.of("edge com.muoniumplayer.core.ncm.music.Seek -> "
                + "com.muoniumplayer.core.widget.impl.MusicLyricsWidget\t1"), ArchitectureScan.scan(root).baseline());
    }

    @Test
    void movingServicesIntoPlatformPackagesCannotHidePageDependencies(@TempDir Path root) throws IOException {
        Path source = Files.createDirectories(root.resolve("muonium-common/src/main/java"));
        Path party = Files.createDirectories(root.resolve("mpparty-common/src/main/java"));
        Files.writeString(party.resolve("Room.java"), "class Room {}");
        Files.writeString(source.resolve("Login.java"), """
                package com.muoniumplayer.core.ncm.qq;
                import com.muoniumplayer.core.screens.ncm.AccountManagerOverlay;
                class Login {}
                """);
        assertEquals(List.of("edge com.muoniumplayer.core.ncm.qq.Login -> "
                + SCREEN + "AccountManagerOverlay\t1"), ArchitectureScan.scan(root).baseline());
    }

    @Test
    void playerPreferencesCannotDelegateBackToTheScreen(@TempDir Path root) throws IOException {
        Path source = Files.createDirectories(root.resolve("muonium-common/src/main/java"));
        Path party = Files.createDirectories(root.resolve("mpparty-common/src/main/java"));
        Files.writeString(party.resolve("Room.java"), "class Room {}");
        Files.writeString(source.resolve("NCMPlayerConfig.java"), """
                package com.muoniumplayer.core.settings;
                import com.muoniumplayer.core.screens.ncm.NCMScreen;
                class NCMPlayerConfig {}
                """);
        assertEquals(List.of("edge com.muoniumplayer.core.settings.NCMPlayerConfig -> "
                + SCREEN + "NCMScreen\t1"), ArchitectureScan.scan(root).baseline());
    }

    @Test
    void explicitPathsAndSizeGrowthAreComparedByOwner(@TempDir Path root) throws IOException {
        Path ui = Files.createDirectories(root.resolve("muonium-common/src/main/java"));
        Path party = Files.createDirectories(root.resolve("mpparty-common/src/main/java"));
        Files.writeString(party.resolve("Room.java"), "package com.muoniumplayer.party; class Room {}");
        Path widget = ui.resolve("Widget.java");
        String prefix = """
                package com.muoniumplayer.core.rendering.ui;
                // com.muoniumplayer.core.screens.X ignored;
                class Widget {
                    String s = "com.muoniumplayer.core.screens.Page";
                    void draw() {
                """;
        Files.writeString(widget, prefix + "\n".repeat(81) + "} }");
        var initial = ArchitectureScan.scan(root).baseline();
        assertEquals(1, initial.size());
        assertTrue(initial.get(0).startsWith("method "));
        Files.writeString(widget, prefix.replace("class Widget", """
                import static com.muoniumplayer.core.screens.Page.show;
                class Widget""") + "\n".repeat(601) + "com.muoniumplayer.core.ncm.music.CloudMusic.next(); } }");
        var scan = ArchitectureScan.scan(root);
        var changes = scan.increases(initial);
        assertEquals(4, changes.size());
        assertTrue(changes.stream().anyMatch(s -> s.startsWith("file ")));
        assertTrue(changes.stream().anyMatch(s -> s.startsWith("method ")));
        assertEquals(2, changes.stream().filter(s -> s.startsWith("edge ")).count());
        assertEquals(List.of(), scan.increases(scan.baseline()));
    }
}
