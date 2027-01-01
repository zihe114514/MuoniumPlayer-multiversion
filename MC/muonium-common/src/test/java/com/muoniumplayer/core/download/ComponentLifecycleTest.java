package com.muoniumplayer.core.download;

import com.muoniumplayer.core.utils.network.HttpDownloadRace;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ComponentLifecycleTest {
    @TempDir Path root;

    @Test void verifiedFilesNeverRequestNetworkAndConcurrentRepairFetchesOnce() throws Exception {
        byte[] body = new byte[65536];
        new Random(17).nextBytes(body);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var pool = Executors.newFixedThreadPool(2);
        try {
            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                exchange.sendResponseHeaders(200, body.length);
                try (var out = exchange.getResponseBody()) { out.write(body); }
            });
            server.start();
            var urls = List.of("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            Path target = root.resolve("model.part");
            Files.write(target, body);
            Callable<HttpDownloadRace.Winner> get = () ->
                    HttpDownloadRace.fetch("fixture", urls, body.length, sha, target.toFile(), null);
            get.call();
            assertEquals(0, requests.get());
            Files.move(target, root.resolve("model.part.race0"));
            get.call();
            assertEquals(0, requests.get());
            assertArrayEquals(body, Files.readAllBytes(target));
            Files.write(target, new byte[body.length]);
            assertFalse(ComponentManager.inspect(target.toFile(), body.length, sha));
            var first = pool.submit(get);
            var second = pool.submit(get);
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
            assertEquals(1, requests.get());
            assertTrue(ComponentManager.inspect(target.toFile(), body.length, sha));
            assertArrayEquals(body, Files.readAllBytes(target));
        } finally { pool.shutdownNow(); server.stop(0); }
    }

    @Test void cancelledQueuedTaskReleasesItsSlot() throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        try (var lease = ComponentTransfers.acquire("first", root)) {
            var waiting = pool.submit(() -> {
                try (var second = ComponentTransfers.acquire("second", root)) { return false; }
                catch (InterruptedIOException cancelled) { return true; }
            });
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!ComponentTransfers.active("second") && System.nanoTime() < end) Thread.sleep(5);
            assertTrue(ComponentTransfers.cancel("second"));
            assertTrue(waiting.get(3, TimeUnit.SECONDS));
            assertFalse(ComponentTransfers.active("second"));
        } finally { pool.shutdownNow(); }
    }

    @Test void badReceiptIsRejectedBeforeDeletingAnything() throws Exception {
        Path folder = Files.createDirectory(root.resolve("runtime")).toRealPath();
        Path engine = Files.writeString(folder.resolve("runtime.bin"), "original");
        Files.writeString(folder.resolve(".mp-files"), "runtime.bin\n../outside");
        assertThrows(IOException.class, () -> ComponentRemoval.remove(folder, "folia-runtime"));
        assertEquals("original", Files.readString(engine));
        Path stage = Files.createDirectory(root.resolve("staged"));
        assertThrows(IOException.class, () -> ComponentRemoval.installRuntime(stage, folder));
        assertEquals("original", Files.readString(engine));
    }

    @Test void installingOverLegacyRuntimePreservesUnmanagedFiles() throws Exception {
        Path folder = Files.createDirectory(root.resolve("runtime"));
        Files.writeString(folder.resolve("notes.txt"), "mine");
        Path stage = Files.createDirectory(root.resolve("stage"));
        Files.writeString(stage.resolve("python.exe"), "fixture");
        ComponentRemoval.recordRuntime(stage);
        ComponentRemoval.installRuntime(stage, folder);
        assertEquals("fixture", Files.readString(folder.resolve("python.exe")));
        try (var paths = Files.walk(root)) {
            assertTrue(paths.anyMatch(p -> p.endsWith("notes.txt")));
        }
    }
}
