package com.muoniumplayer.core.audio.ffmpeg;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The runtime must not inherit another mod's JavaCPP/FFmpeg classes from FML's layer class loader.
 * The test classpath itself contains a copy, so a parent-first loader would fail this test.
 */
class FfmpegRuntimeClassLoaderTest {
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
    }
}
