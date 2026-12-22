package com.muoniumplayer.core.download;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.security.MessageDigest;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ComponentStorageTest {
    @TempDir Path root;

    @Test void rejectsCorruptionAndReusesVerifiedBytesWithoutDeletingTheOriginal() throws Exception {
        Path old = Files.writeString(root.resolve("old.jar"), "good");
        Path target = root.resolve("shared.jar");
        String pin = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(old)));
        Files.writeString(old, "evil");
        assertFalse(ComponentStorage.reuse(old.toFile(), target.toFile(), 4, pin));
        assertFalse(Files.exists(target));
        Files.writeString(old, "good");
        assertTrue(ComponentStorage.reuse(old.toFile(), target.toFile(), 4, pin));
        assertEquals(-1, Files.mismatch(old, target));
    }

    @Test void installersRecheckInsideTheSharedLease() throws Exception {
        var calls = new AtomicInteger();
        var pool = Executors.newFixedThreadPool(2);
        try {
            var target = root.resolve("file");
            java.util.concurrent.Callable<String> install = () -> {
                try (var lock = ComponentStorage.lock(root.toFile(), "fixture")) {
                    if (Files.notExists(target)) {
                        calls.incrementAndGet();
                        Thread.sleep(80);
                        Files.writeString(target, "installed");
                    }
                    return Files.readString(target);
                }
            };
            var a = pool.submit(install);
            var b = pool.submit(install);
            assertEquals("installed", a.get());
            assertEquals("installed", b.get());
            assertEquals(1, calls.get());
        } finally { pool.shutdownNow(); }
    }
    @Test void componentRemovalIsLimitedToItsInstallationReceipt() throws Exception {
        Path runtime = Files.createDirectory(root.resolve("runtime")).toRealPath();
        Path installed = Files.writeString(runtime.resolve("engine.bin"), "managed");
        ComponentRemoval.recordRuntime(runtime);
        Path extra = Files.writeString(runtime.resolve("notes.txt"), "mine");
        ComponentRemoval.remove(runtime, "folia-runtime");
        assertFalse(Files.exists(installed));
        assertEquals("mine", Files.readString(extra));
        Files.writeString(runtime.resolve(".mp-files"), "../outside");
        Path outside = Files.writeString(root.resolve("outside"), "mine");
        assertThrows(java.io.IOException.class, () -> ComponentRemoval.remove(runtime, "folia-runtime"));
        assertTrue(Files.exists(outside));
    }
}
