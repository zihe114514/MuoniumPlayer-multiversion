package com.muoniumplayer.core.settings;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class HudConfigWritesTest {
    private static JsonObject snapshot(int number) {
        JsonObject object = new JsonObject();
        object.addProperty("number", number);
        return object;
    }

    @Test void dragCollapsesWhileDiskIsBusyAndFlushKeepsTheFinalVolume() throws Exception {
        List<Integer> saved = new CopyOnWriteArrayList<>();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        HudConfigWrites writes = new HudConfigWrites(data -> {
            started.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("timeout");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            saved.add(data.get("number").getAsInt());
        });
        try {
            writes.enqueue(snapshot(0));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            for (int i = 1; i <= 500; i++) writes.enqueue(snapshot(i));
            assertTrue(saved.isEmpty());
        } finally {
            release.countDown();
        }
        writes.flush();
        assertEquals(List.of(0, 500), saved);
    }

    @Test void presetSupersedesQueuedSnapshotsAndReportsIoErrors() throws Exception {
        List<Integer> saved = new CopyOnWriteArrayList<>();
        AtomicBoolean fail = new AtomicBoolean();
        HudConfigWrites writes = new HudConfigWrites(data -> {
            if (fail.get()) throw new IOException("simulated storage failure");
            saved.add(data.get("number").getAsInt());
        });
        synchronized (writes) {
            writes.enqueue(snapshot(10));
            writes.writeNow(snapshot(20));
        }
        writes.flush();
        assertEquals(List.of(20), saved);
        fail.set(true);
        assertThrows(IOException.class, () -> writes.writeNow(snapshot(30)));
    }
}
