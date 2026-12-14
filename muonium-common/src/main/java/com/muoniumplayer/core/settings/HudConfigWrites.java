package com.muoniumplayer.core.settings;

import com.google.gson.JsonObject;
import com.muoniumplayer.core.utils.other.multithreading.LatestWork;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

/** 音量拖动只交付最新的独立快照。所有 HUD 写入共用同一临时文件，必须串行替换。 */
final class HudConfigWrites {
    interface Writer {
        void write(JsonObject snapshot) throws IOException;
    }

    private final Writer writer;
    private final LatestWork saves = new LatestWork("Muonium-Volume", 1);
    private final AtomicReference<JsonObject> pending = new AtomicReference<>();

    HudConfigWrites(Writer writer) {
        this.writer = writer;
    }

    void enqueue(JsonObject snapshot) {
        pending.set(snapshot);
        saves.submit(ticket -> flush());
    }

    synchronized void writeNow(JsonObject snapshot) throws IOException {
        pending.set(null);
        writer.write(snapshot);
    }

    synchronized void flush() {
        JsonObject snapshot = pending.getAndSet(null);
        if (snapshot == null) return;
        try {
            writer.write(snapshot);
        } catch (IOException | RuntimeException failure) {
            pending.compareAndSet(null, snapshot);
            System.err.println("[Music] HUD save failed: " + failure.getMessage());
        }
    }
}
