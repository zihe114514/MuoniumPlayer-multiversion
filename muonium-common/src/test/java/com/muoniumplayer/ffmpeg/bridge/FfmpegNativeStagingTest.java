package com.muoniumplayer.ffmpeg.bridge;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class FfmpegNativeStagingTest {
    @TempDir Path temp;
    @Test void stagesWholeCohortAndRepairsCorruptCopyWithoutChangingSource() throws Exception {
        Path source = Files.createDirectory(temp.resolve("installed"));
        Files.write(source.resolve("libavutil.so"), new byte[] {1, 2, 3});
        Files.write(source.resolve("libjniavutil.so"), new byte[] {4, 5, 6});
        Path blocked = Files.write(temp.resolve("not-a-directory"), new byte[] {9});
        Path actual = FfmpegNativeStaging.stage(source, List.of(blocked, temp.resolve("private")), "android-arm64");
        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(actual.resolve("libavutil.so")));
        Files.write(actual.resolve("libavutil.so"), new byte[] {7});
        assertEquals(actual, FfmpegNativeStaging.stage(source, List.of(temp.resolve("private")), "android-arm64"));
        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(actual.resolve("libavutil.so")));
        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(source.resolve("libavutil.so")));
    }
    @Test void namespaceCandidatesPreferMappedJvmAndExcludeExternalStorage() {
        List<Path> roots = FfmpegNativeStaging.candidateRoots(Map.of("java.io.tmpdir", "/storage/emulated/0/tmp"),
                Map.of("FCL_NATIVEDIR", "/data/user/0/launcher/native"), "/data/user/0/launcher/jvm/lib/server");
        assertEquals(Path.of("/data/user/0/launcher/jvm/lib/server").toAbsolutePath(), roots.get(0));
        assertEquals(2, roots.size());
        assertEquals("/data/user/0/jre/lib/server", FfmpegNativeStaging.jvmDirectory("1-2 r-xp 0 0 0 /data/user/0/jre/lib/server/libjvm.so"));
    }
    @Test void desktopKeepsVerifiedInstallDirectory() throws Exception {
        assertEquals(temp, FfmpegNativeStaging.prepare(temp, "linux-x86_64"));
    }

    @Test void stagesEmbeddedWindowsNativesFromNonFileProtocolWithoutRewritingValidFiles() throws Exception {
        assertTrue(FfmpegRuntimeImpl.needsEmbeddedStagingProtocol("union"));
        assertTrue(FfmpegRuntimeImpl.needsEmbeddedStagingProtocol("jij"));
        assertFalse(FfmpegRuntimeImpl.needsEmbeddedStagingProtocol("jar"));
        assertFalse(FfmpegRuntimeImpl.needsEmbeddedStagingProtocol("FILE"));
        assertFalse(FfmpegRuntimeImpl.needsEmbeddedStagingProtocol(null));

        byte[] avutilBytes = new byte[] {10, 20, 30, 40};
        byte[] javacppBytes = new byte[] {50, 60, 70};
        String avutilHash = sha256Hex(avutilBytes);
        String javacppHash = sha256Hex(javacppBytes);
        String manifest = """
                {
                  "schemaVersion": 1,
                  "platform": "windows-x86_64",
                  "files": {
                    "ffmpeg/windows-x86_64/jniavutil.dll": {
                      "bytes": %d,
                      "sha256": "%s"
                    },
                    "javacpp/windows-x86_64/jnijavacpp.dll": {
                      "sha256": "%s",
                      "bytes": %d
                    }
                  }
                }
                """.formatted(avutilBytes.length, avutilHash, javacppHash, javacppBytes.length);
        Map<String, byte[]> resources = Map.of(
                FfmpegNativeStaging.EMBEDDED_WINDOWS_MANIFEST, manifest.getBytes(StandardCharsets.UTF_8),
                "/org/bytedeco/ffmpeg/windows-x86_64/jniavutil.dll", avutilBytes,
                "/org/bytedeco/javacpp/windows-x86_64/jnijavacpp.dll", javacppBytes);

        Path target = temp.resolve("embedded/windows-x86_64");
        AtomicInteger opens = new AtomicInteger();
        FfmpegNativeStaging.ResourceOpener opener = path -> {
            opens.incrementAndGet();
            byte[] payload = resources.get(path);
            return payload == null ? null : new ByteArrayInputStream(payload);
        };

        assertEquals(target, FfmpegNativeStaging.stageEmbedded(target, opener));
        assertEquals(3, opens.get());
        assertArrayEquals(avutilBytes, Files.readAllBytes(target.resolve("jniavutil.dll")));
        assertArrayEquals(javacppBytes, Files.readAllBytes(target.resolve("jnijavacpp.dll")));

        opens.set(0);
        assertEquals(target, FfmpegNativeStaging.stageEmbedded(target, opener));
        assertEquals(1, opens.get(), "Valid cached DLLs must not be reopened or overwritten");

        Files.write(target.resolve("jniavutil.dll"), new byte[] {9, 9, 9, 9});
        opens.set(0);
        assertEquals(target, FfmpegNativeStaging.stageEmbedded(target, opener));
        assertEquals(2, opens.get());
        assertArrayEquals(avutilBytes, Files.readAllBytes(target.resolve("jniavutil.dll")));
    }

    @Test void rejectsUnsafeOrMismatchedEmbeddedManifestEntries() throws Exception {
        assertThrows(IOException.class, () -> FfmpegNativeStaging.parseEmbeddedManifest(
                "{\"files\":{\"../escape.dll\":{\"bytes\":4,\"sha256\":\"" + "0".repeat(64) + "\"}}}"));
        assertThrows(IOException.class, () -> FfmpegNativeStaging.parseEmbeddedManifest(
                "{\"files\":{\"ffmpeg/windows-x86_64/a.dll\":{\"bytes\":4,\"sha256\":\"" + "0".repeat(64)
                        + "\"},\"javacpp/windows-x86_64/a.dll\":{\"bytes\":4,\"sha256\":\"" + "0".repeat(64) + "\"}}}"));

        String manifest = "{\"files\":{\"ffmpeg/windows-x86_64/jniavutil.dll\":{\"bytes\":4,\"sha256\":\""
                + "a".repeat(64) + "\"}}}";
        assertThrows(IOException.class, () -> FfmpegNativeStaging.stageEmbedded(
                temp.resolve("bad"), path -> FfmpegNativeStaging.EMBEDDED_WINDOWS_MANIFEST.equals(path)
                        ? new ByteArrayInputStream(manifest.getBytes(StandardCharsets.UTF_8))
                        : new ByteArrayInputStream(new byte[] {1, 2, 3, 4})));
    }

    @Test void parsesLargeMultiEntryManifestWithoutRegexStackOverflow() throws Exception {
        StringBuilder sb = new StringBuilder("{\"schemaVersion\":1,\"files\":{");
        for (int i = 0; i < 100; i++) {
            if (i > 0) sb.append(',');
            sb.append("\"ffmpeg/windows-x86_64/lib-").append(i).append(".dll\":{\"bytes\":1024,\"sha256\":\"")
                    .append("a".repeat(64)).append("\"}");
        }
        sb.append("}}");
        assertEquals(100, FfmpegNativeStaging.parseEmbeddedManifest(sb.toString()).size());
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
