package com.muoniumplayer.core.audio.ffmpeg;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The FFmpeg runtime must stay a resource loaded by a child class loader, never a nested
 * mod/library JAR: FML puts every nested JAR into the same JPMS layer, and a second module
 * containing org.bytedeco.* (WaterMedia) makes layer creation fail.
 */
class FfmpegRuntimeIsolationStaticTest {
    @Test
    void runtimeStaysOutsideTheFmlModuleLayer() throws IOException {
        Path repo = ProjectPaths.repoRoot();
        String build = Files.readString(repo.resolve("gradle").resolve("ffmpeg-audio.gradle"), StandardCharsets.UTF_8);
        assertTrue(build.contains("META-INF/muonium/ffmpeg"), "运行时应作为资源嵌入 MOD");
        assertTrue(build.contains("processResources"), "资源必须进入主 MOD 的 resources");
        assertTrue(build.contains("from(sourceSets.ffmpegBridge.output)"), "bridge 实现应进入运行时 JAR");
        assertTrue(build.contains("exclude bridgePackage"), "bridge 实现不得留在主 MOD 的类输出");
        assertFalse(build.contains("jarJar(nestedAudio)"), "不得再用 JarJar 嵌套运行时");
        assertFalse(build.contains("include(nestedAudio)"), "不得再用 Loom include 嵌套运行时");
        assertFalse(build.contains("Automatic-Module-Name: muonium.ffmpeg.audio"), "运行时不进入模块层");

        Path shared = ProjectPaths.sharedJava();
        assertTrue(Files.isDirectory(shared.resolve("com/muoniumplayer/ffmpeg/bridge")), "bytedeco 实现必须在 bridge 包");
        assertTrue(Files.exists(shared.resolve("com/muoniumplayer/core/audio/ffmpeg/FfmpegBridge.java")), "子加载器入口必须存在");

        Path facadePackage = shared.resolve("com/muoniumplayer/core/audio/ffmpeg");
        try (Stream<Path> files = Files.walk(facadePackage)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                // FfmpegBridge names the isolated package as a String prefix; it never links against bytedeco.
                if (file.getFileName().toString().equals("FfmpegBridge.java")) continue;
                assertFalse(Files.readString(file, StandardCharsets.UTF_8).contains("org.bytedeco"),
                        "主 MOD 包不得直接引用 bytedeco: " + repo.relativize(file));
            }
        }
    }
}
