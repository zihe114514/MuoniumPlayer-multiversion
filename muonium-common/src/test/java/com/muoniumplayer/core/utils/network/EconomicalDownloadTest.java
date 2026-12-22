package com.muoniumplayer.core.utils.network;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class EconomicalDownloadTest {
    @TempDir Path dir;

    @Test void oneResponseWhenRangeIsIgnoredAndNoDuplicateMirrors() throws Exception {
        String old = System.clearProperty(HttpDownloadRace.PROP_ENABLED);
        String stage = System.clearProperty(HttpDownloadRace.PROP_STAGE_MILLIS);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            byte[] bytes = new byte[1024 * 1024];
            new Random(42).nextBytes(bytes);
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            AtomicInteger requests = new AtomicInteger();
            AtomicReference<String> range = new AtomicReference<>();
            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                range.set(exchange.getRequestHeaders().getFirst("Range"));
                exchange.sendResponseHeaders(200, bytes.length);
                try (var output = exchange.getResponseBody()) { output.write(bytes); }
            });
            server.start();
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            var target = dir.resolve("asset.jar").toFile();
            Files.write(HttpDownloadRace.partFile(target, 0).toPath(), Arrays.copyOf(bytes, 99));
            HttpDownloadRace.fetch(List.of(url+"/a",url+"/b",url+"/c"),bytes.length,sha,target,p -> {});
            assertArrayEquals(bytes,Files.readAllBytes(target.toPath()));
            assertEquals(1,requests.get());
            assertEquals("bytes=99-",range.get());
        } finally {
            server.stop(0);
            if(old!=null)System.setProperty(HttpDownloadRace.PROP_ENABLED,old);
            if(stage!=null)System.setProperty(HttpDownloadRace.PROP_STAGE_MILLIS,stage);
        }
    }
}
