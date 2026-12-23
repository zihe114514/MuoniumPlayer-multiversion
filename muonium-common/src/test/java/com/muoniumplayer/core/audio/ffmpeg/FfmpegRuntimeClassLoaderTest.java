package com.muoniumplayer.core.audio.ffmpeg;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The runtime must not inherit another mod's JavaCPP/FFmpeg classes from FML's layer class loader.
 * The test classpath itself contains a copy, so a parent-first loader would fail this test.
 */
class FfmpegRuntimeClassLoaderTest {
    @Test
    void streamsBundleAcrossBufferBoundariesAndRepairsSameLengthCorruption(@TempDir Path dir) throws Exception {
        byte[] bundle = new byte[3 * 128 * 1024 + 67];
        new java.util.Random(82).nextBytes(bundle);
        Path resource = Files.write(dir.resolve("embedded"), bundle);
        var url = resource.toUri().toURL();
        Path extracted = FfmpegBridge.extract(url, dir);
        assertArrayEquals(bundle, Files.readAllBytes(extracted));
        var fixed = java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L);
        Files.setLastModifiedTime(extracted, fixed);
        assertEquals(extracted, FfmpegBridge.extract(url, dir));
        assertEquals(fixed, Files.getLastModifiedTime(extracted));
        Files.write(extracted, new byte[bundle.length]);
        assertArrayEquals(bundle, Files.readAllBytes(FfmpegBridge.extract(url, dir)));
        Files.write(extracted, new byte[8]);
        assertArrayEquals(bundle, Files.readAllBytes(FfmpegBridge.extract(url, dir)));
    }

    @Test
    void runtimeUsesItsOwnBytedecoWhenParentLayerHasAnotherCopy() throws Exception {
        FfmpegService service = FfmpegBridge.service();
        ClassLoader runtime = service.getClass().getClassLoader();
        assertNotSame(FfmpegBridge.class.getClassLoader(), runtime, "runtime must use a private loader");
        Class<?> loader = Class.forName("org.bytedeco.javacpp.Loader", false, runtime);
        assertSame(runtime, loader.getClassLoader(),
                "runtime must resolve its own JavaCPP, not another mod's copy visible to the layer loader");
        assertNotNull(runtime.getResource("META-INF/muonium/ffmpeg/windows/build-manifest.json"),
                "runtime resources must be visible from the private loader");
        assertNotNull(runtime.getResource("org/bytedeco/ffmpeg/windows-x86_64/jniavutil.dll"),
                "runtime native resources must be visible from the private loader");
        assertNotNull(runtime.getResource("META-INF/maven/org.bytedeco/ffmpeg/pom.properties"),
                "runtime maven metadata must not be shadowed by another mod's JavaCPP");
        assertNotNull(runtime.getResource("META-INF/muonium/ffmpeg/embedded/android-arm64/muonium-ffmpeg-companion.zip"),
                "the Android slim companion must ship inside the runtime JAR");
        assertNotNull(runtime.getResource("META-INF/muonium/ffmpeg/embedded/android-arm64/build-manifest.json"),
                "the Android companion manifest must be readable by the installer");
    }
}
