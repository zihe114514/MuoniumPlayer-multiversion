package com.muoniumplayer;

import com.muoniumplayer.testsupport.ProjectPaths;
import com.google.gson.Gson;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Compile the known JDK-only parts with neither the host nor Gradle's test classpath. */
class DesktopBoundaryTest {
    @Test
    void playerAlgorithmsAndUiMotionCompileWithoutMinecraft(@TempDir Path temp) throws Exception {
        Path source = ProjectPaths.sharedJava();
        Path core = source.resolve("com/muoniumplayer/core");
        Path empty = Files.createDirectory(temp.resolve("empty"));
        var args = new ArrayList<>(List.of("--release", "17", "-proc:none", "-encoding", "UTF-8",
                "-classpath", empty.toString(), "-sourcepath", empty.toString(), "-d", temp.toString()));
        for (String path : List.of("download/AudioDownloadProgress", "music/TrackIds",
                "ncm/music/cache/CacheFileNames", "ncm/music/library/LocalAudioFiles")) {
            args.add(core.resolve(path + ".java").toString());
        }
        args.add(core.resolveSibling("host/PlayerWindow.java").toString());
        args.add(core.resolveSibling("host/PlayerControls.java").toString());
        args.add(source.resolve("repackage/com/jsyn/util/FourierMath.java").toString());
        for (String name : List.of("LyricLine", "LyricDuetGroups", "LyricGraphemeTimeline", "LyricViewState")) {
            args.add(core.resolve("lyrics/" + name + ".java").toString());
        }
        for (String name : List.of("PlaybackClock", "PlaybackWatchdog")) {
            args.add(core.resolveSibling("playback").resolve(name + ".java").toString());
        }
        for (String name : List.of("PlaybackSpeedMath", "SelectionSignal", "IntegratedLoudnessMeter",
                "SpectrumCapture", "SpectrumTransform")) {
            args.add(core.resolve("ncm/music/" + name + ".java").toString());
        }
        for (String name : List.of("ClassicLyricPointer", "PlayerIslandMotion", "PlayerOpeningReveal",
                "TrackNavigationMotion")) {
            args.add(core.resolve("screens/ncm/" + name + ".java").toString());
        }
        try (var motion = Files.list(core.resolve("rendering/ui/motion"))) {
            motion.filter(p -> p.toString().endsWith(".java")).sorted().map(Path::toString).forEach(args::add);
        }
        var errors = new ByteArrayOutputStream();
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertEquals(0, result, errors::toString);
    }

    @Test
    void lyricFormatsCompileWithOnlyGson(@TempDir Path temp) throws Exception {
        Path core = ProjectPaths.sharedJava().resolve("com/muoniumplayer/core");
        Path gson = Path.of(Gson.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var args = new ArrayList<>(List.of("--release", "17", "-proc:none", "-encoding", "UTF-8",
                "-classpath", gson.toString(), "-sourcepath", temp.toString(), "-d", temp.toString()));
        for (String name : List.of("Lyric", "LyricLine", "LyricWord", "LyricParser")) {
            args.add(core.resolve("music/source/" + name + ".java").toString());
        }
        try (var files = Files.list(core.resolve("lyrics"))) {
            files.filter(p -> p.toString().endsWith(".java")).sorted().map(Path::toString).forEach(args::add);
        }
        var errors = new ByteArrayOutputStream();
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertEquals(0, result, errors::toString);
    }
}
