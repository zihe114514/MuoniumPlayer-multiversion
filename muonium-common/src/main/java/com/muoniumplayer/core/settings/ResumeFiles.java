package com.muoniumplayer.core.settings;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** The small resume document is the commit point. Never replace the queue it currently references. */
public final class ResumeFiles {
    private static final long MAX_BYTES = 256L * 1024 * 1024;

    private ResumeFiles() {}

    private static Path slot(Path path, int number) throws IOException {
        if (!path.equals(ConfigPaths.PLAYBACK_RESUME.toPath()) || (number != 0 && number != 1))
            throw new IOException("Unknown resume queue");
        return path.resolveSibling(path.getFileName() + ".queue" + number);
    }

    static void clearQueues(Path path) throws IOException {
        if (!path.equals(ConfigPaths.PLAYBACK_RESUME.toPath())) return;
        for (int i = 0; i < 2; i++) Files.deleteIfExists(slot(path, i));
    }

    public static JsonObject readQueue(Path path, Gson gson, int number, String id) throws IOException {
        Path file = slot(path, number);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES) return null;
        try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonObject data = gson.fromJson(input, JsonObject.class);
            return data != null && data.has("queueId") && id.equals(data.get("queueId").getAsString()) ? data : null;
        }
    }

    /** Serializing a large queue happens before taking the shared settings lock. */
    public static long write(Path path, Gson gson, JsonObject head, byte[] queue) throws IOException {
        if (!path.equals(ConfigPaths.PLAYBACK_RESUME.toPath()) || Files.isSymbolicLink(path))
            throw new IOException("Unsafe resume target");
        Files.createDirectories(path.getParent());
        long[] bytes = {0};
        UserStorage.locked(path, () -> {
            JsonObject disk = Files.exists(path) ? gson.fromJson(Files.readString(path), JsonObject.class) : new JsonObject();
            if (disk == null || disk.has("version") && disk.get("version").getAsInt() > head.get("version").getAsInt()
                    || disk.has("savedAt") && disk.get("savedAt").getAsLong() > head.get("savedAt").getAsLong()) return;
            if (head.has("queueId")) {
                int previous = disk.has("queueSlot") && disk.get("queueSlot").getAsInt() == 1 ? 1 : 0;
                if (queue != null) {
                    if (queue.length > MAX_BYTES) throw new IOException("Playback queue too large");
                    int next = 1 - previous;
                    UserStorage.publish(slot(path, next), queue);
                    head.addProperty("queueSlot", next);
                    bytes[0] = queue.length;
                } else {
                    // A different instance may have replaced or explicitly cleared this session.
                    if (!head.get("queueId").equals(disk.get("queueId")) || !disk.has("queueSlot")
                            || !Files.isRegularFile(slot(path, previous), LinkOption.NOFOLLOW_LINKS)) return;
                    head.addProperty("queueSlot", previous);
                }
            }
            UserStorage.writeLocked(path, gson, head, disk);
            bytes[0] += gson.toJson(head).getBytes(StandardCharsets.UTF_8).length;
            if (!head.has("queueId") && disk.has("queueId")) clearQueues(path);
        });
        return bytes[0];
    }
}
