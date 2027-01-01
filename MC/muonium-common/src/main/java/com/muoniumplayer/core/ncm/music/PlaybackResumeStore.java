package com.muoniumplayer.core.ncm.music;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.library.LibraryTrackJson;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.JsonConfigStorage;
import com.muoniumplayer.party.MpPartyClient;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import com.muoniumplayer.core.settings.ResumeFiles;
import com.muoniumplayer.core.ncm.music.queue.PlaybackQueue;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static com.muoniumplayer.core.ncm.music.PlaybackPerformance.Count;
import static com.muoniumplayer.core.ncm.music.PlaybackPerformance.Metric;

/** Only queue references are captured on interaction. A single writer owns all persistence. */
public final class PlaybackResumeStore {
    static final int VERSION = 1;
    static final int MAX_QUEUE = 1_000; // Legacy, unversioned queue window
    static final long HEARTBEAT_MILLIS = 15_000L;
    static final long MIN_INTERVAL_MILLIS = 5_000L;
    private static final int WINDOW = 9;
    private static final Object LOCK = new Object();
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final ScheduledThreadPoolExecutor WRITER = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "muonium-playback-resume");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    static { WRITER.setRemoveOnCancelPolicy(true); }
    private static ScheduledFuture<?> scheduled;
    private static ScheduledFuture<?> trailing;
    private static ScheduledFuture<?> queueEdit;
    private static long sequence;
    private static long lastRequest;
    private static File requestedFile;
    private static Image captured; // guarded by the play-next ledger
    private static Save written;   // writer thread only

    private PlaybackResumeStore() {}

    public static final class Snapshot {
        public final List<Music> queue;
        public final int index;
        public final long positionMillis;
        public final CloudMusic.PlayMode playMode;
        public final PlayList context;
        final int pendingCount;
        final JsonObject head;
        List<Integer> order = List.of();

        Snapshot(List<Music> queue, int index, long positionMillis, CloudMusic.PlayMode mode, PlayList context) {
            this(queue, index, positionMillis, mode, context, 0, null);
        }

        Snapshot(List<Music> queue, int index, long positionMillis, CloudMusic.PlayMode mode, PlayList context,
                 int pendingCount, JsonObject head) {
            this.queue = queue;
            this.index = index;
            this.positionMillis = positionMillis;
            this.playMode = mode;
            this.context = context;
            this.pendingCount = pendingCount;
            this.head = head;
        }

        boolean hasArchive() { return head != null && head.has("queueId"); }
    }

    static Snapshot capture(List<Music> queue, int index, long positionMillis,
                            CloudMusic.PlayMode mode, PlayList context) {
        synchronized (CloudMusic.playNextLedger) {
            int size = queue == null ? 0 : queue.size();
            int current = Math.max(0, Math.min(index, size - 1));
            int first = Math.max(0, Math.min(current - MAX_QUEUE / 2, size - MAX_QUEUE));
            int end = first + Math.min(size, MAX_QUEUE);
            List<Music> tracks = new ArrayList<>(end - first);
            int relative = 0;
            for (int i = first; i < end; i++) {
                Music track = queue.get(i);
                if (track == null) continue;
                if (i < current) relative++;
                tracks.add(track);
            }
            return new Snapshot(tracks, Math.max(0, Math.min(relative, tracks.size() - 1)),
                    positionMillis, mode, context);
        }
    }

    private static final class Image {
        final File file = ConfigPaths.PLAYBACK_RESUME;
        final List<Music> owner;
        final long version;
        final List<Music> tracks;
        final List<Integer> order;
        boolean archived;
        String archiveId; // allocated only on the writer

        Image(List<Music> queue) {
            owner = queue;
            if (queue instanceof PlaybackQueue owned) {
                version = owned.version();
                tracks = owned.snapshotEntries();
                order = owned.orderSnapshot();
            } else {
                version = -1;
                tracks = new ArrayList<>(queue);
                order = List.of();
            }
        }

        boolean matches(List<Music> queue) {
            if (!file.equals(ConfigPaths.PLAYBACK_RESUME) || owner != queue || tracks.size() != queue.size()) return false;
            if (queue instanceof PlaybackQueue owned) return version == owned.version();
            int i = 0;
            for (Music track : queue) if (track != tracks.get(i++)) return false;
            return true;
        }
    }

    static void adoptRestored(PlaybackQueue queue, Snapshot full) {
        if (full.head == null || queue.size() != readLong(full.head, "size", -1)) return;
        synchronized (CloudMusic.playNextLedger) {
            captured = new Image(queue);
            captured.archiveId = string(full.head, "queueId");
            captured.archived = captured.archiveId != null;
        }
    }

    private record Save(File file, Image image, int index, int queued, long position,
                        CloudMusic.PlayMode mode, PlayList context, long duration, long time) {
        boolean unchanged(Save last) {
            return last != null && file.equals(last.file) && image == last.image && index == last.index
                    && queued == last.queued && position == last.position && mode == last.mode
                    && context == last.context && duration == last.duration;
        }
    }

    public static void requestSave(List<Music> queue, int index, long positionMillis,
                                   CloudMusic.PlayMode mode, PlayList context, long minimumIntervalMillis) {
        if (queue == null || queue.isEmpty() || personalFmActive() || MpPartyClient.inRoom()) return;
        File file = ConfigPaths.PLAYBACK_RESUME;
        long now = System.nanoTime();
        boolean heartbeat = minimumIntervalMillis >= HEARTBEAT_MILLIS;
        synchronized (LOCK) {
            if (heartbeat && file.equals(requestedFile)
                    && now - lastRequest < TimeUnit.MILLISECONDS.toNanos(HEARTBEAT_MILLIS)) return;
        }
        try {
            synchronized (CloudMusic.playNextLedger) {
                if (CloudMusic.pendingArchive(queue)) return;
                if (index < 0 || index >= queue.size() || queue.get(index) == null) return;
                if (queue == CloudMusic.playList && (index != CloudMusic.curIdx
                        || queue.get(index) != CloudMusic.currentlyPlaying)) return;
                if (captured == null || !captured.matches(queue)) captured = new Image(queue);
                int queued = queue == CloudMusic.playList ? CloudMusic.playNextLedger.pendingRun(queue, index) : 0;
                Save event = new Save(file, captured, index, queued, Math.max(0, positionMillis), mode, context,
                        queue.get(index).getDuration(), System.currentTimeMillis());
                synchronized (LOCK) {
                    long delay = 0;
                    if (file.equals(requestedFile) && minimumIntervalMillis > 0 && !heartbeat) {
                        // A leading write plus a trailing write: never drop the last seek.
                        delay = Math.max(0, TimeUnit.MILLISECONDS.toNanos(minimumIntervalMillis) - (now - lastRequest));
                    }
                    if (delay == 0) lastRequest = now;
                    requestedFile = file;
                    if (trailing != null) trailing.cancel(false);
                    long ticket = ++sequence;
                    if (delay > 0) {
                        trailing = WRITER.schedule(() -> {
                            synchronized (LOCK) {
                                if (sequence != ticket) return;
                                lastRequest = System.nanoTime();
                                trailing = null;
                            }
                            save(event, file);
                        }, delay, TimeUnit.NANOSECONDS);
                    } else {
                        scheduleNow(event, file);
                    }
                }
            }
        } finally {
            PlaybackPerformance.elapsed(Metric.RESUME_CAPTURE, now);
        }
    }

    private static void scheduleNow(Save event, File file) {
        if (scheduled != null) scheduled.cancel(false);
        scheduled = WRITER.schedule(() -> save(event, file), 0, TimeUnit.NANOSECONDS);
    }

    static void queueEdited() {
        synchronized (LOCK) {
            if (queueEdit != null) queueEdit.cancel(false);
            queueEdit = WRITER.schedule(CloudMusic::saveQueueEdit, 250, TimeUnit.MILLISECONDS);
        }
    }

    public static void requestClear() {
        synchronized (CloudMusic.playNextLedger) {
            captured = null;
            synchronized (LOCK) {
                ++sequence;
                if (trailing != null) trailing.cancel(false);
                if (queueEdit != null) queueEdit.cancel(false);
                requestedFile = ConfigPaths.PLAYBACK_RESUME;
                lastRequest = 0;
                scheduleNow(null, requestedFile);
            }
        }
    }

    private static void save(Save event, File file) {
        try {
            if (!file.equals(ConfigPaths.PLAYBACK_RESUME)) return;
            if (event == null) {
                written = null;
                com.muoniumplayer.core.settings.UserStorage.clearResume(ConfigPaths.PLAYBACK_RESUME.toPath());
            } else if (event.file.equals(ConfigPaths.PLAYBACK_RESUME)
                    && !personalFmActive() && !MpPartyClient.inRoom()) {
                if (event.unchanged(written)) Count.RESUME_SKIPPED.mark();
                else persist(event);
            }
        } catch (Throwable failure) {
            Count.RESUME_FAILURES.mark();
            System.err.println("[Music] Resume write failed: " + failure.getClass().getSimpleName());
        }
    }

    static void flushPending() throws InterruptedException, java.util.concurrent.ExecutionException {
        WRITER.submit(() -> { }).get();
    }

    public static void noteTrackEvent(List<Music> queue, int index, long positionMillis,
                                      CloudMusic.PlayMode mode, PlayList context) {
        requestSave(queue, index, positionMillis, mode, context, 0L);
        try { flushPending(); }
        catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); }
        catch (java.util.concurrent.ExecutionException failure) { Count.RESUME_FAILURES.mark(); }
    }

    public static void noteSeekThrottled(List<Music> queue, int index, long positionMillis,
                                         CloudMusic.PlayMode mode, PlayList context) {
        requestSave(queue, index, positionMillis, mode, context, MIN_INTERVAL_MILLIS);
    }

    public static void noteHeartbeat(List<Music> queue, int index, long positionMillis,
                                     CloudMusic.PlayMode mode, PlayList context) {
        requestSave(queue, index, positionMillis, mode, context, HEARTBEAT_MILLIS);
    }

    public static void clear() {
        requestClear();
        try { flushPending(); }
        catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); }
        catch (java.util.concurrent.ExecutionException failure) { Count.RESUME_FAILURES.mark(); }
    }

    private static void persist(Save event) throws java.io.IOException {
        long started = System.nanoTime();
        Image image = event.image;
        List<Music> queue = image.tracks;
        int first = Math.max(0, Math.min(event.index - WINDOW / 2, queue.size() - WINDOW));
        int end = Math.min(first + WINDOW, queue.size());
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        root.addProperty("savedAt", event.time);
        root.addProperty("index", event.index - first);
        root.addProperty("positionMillis", event.position);
        root.addProperty("playMode", (event.mode == null ? CloudMusic.PlayMode.Sequential : event.mode).name());
        root.addProperty("active", identity(queue.get(event.index)));
        root.addProperty("queued", event.queued);
        root.add("queue", encode(queue, first, end, image.order));
        PlayList context = event.context;
        if (context != null) {
            JsonObject ctx = new JsonObject();
            ctx.addProperty("id", context.getId());
            ctx.addProperty("name", context.getName() == null ? "" : context.getName());
            ctx.addProperty("count", context.getCount());
            MusicPlatform platform = context.getPlatform();
            ctx.addProperty("platform", platform == null ? "" : platform.name());
            String platformPlaylistId = context.getPlatformPlaylistId();
            if (platformPlaylistId != null && !platformPlaylistId.isEmpty()) {
                ctx.addProperty("platformPlaylistId", platformPlaylistId);
            }
            ctx.addProperty("local", context.isLocalPlaylist());
            root.add("context", ctx);
        }
        byte[] archive = null;
        if (queue.size() > WINDOW) {
            if (image.archiveId == null) image.archiveId = UUID.randomUUID().toString();
            root.addProperty("queueId", image.archiveId);
            root.addProperty("first", first);
            root.addProperty("size", queue.size());
            if (!image.archived) {
                JsonObject data = new JsonObject();
                data.addProperty("queueId", image.archiveId);
                data.add("queue", encode(queue, 0, queue.size(), image.order));
                archive = GSON.toJson(data).getBytes(StandardCharsets.UTF_8);
            }
        }
        long bytes = ResumeFiles.write(event.file.toPath(), GSON, root, archive);
        if (bytes > 0) {
            image.archived = image.archiveId != null;
            written = event;
            Count.RESUME_WRITES.mark();
            if (archive != null) Count.QUEUE_WRITES.mark();
            Count.RESUME_BYTES.add(bytes);
        } else Count.RESUME_SKIPPED.mark();
        PlaybackPerformance.elapsed(Metric.RESUME_WRITE, started);
    }

    private static String identity(Music track) {
        return track.getSource().name() + "/" + track.getId() + "/" + track.getSourceId();
    }

    private static JsonArray encode(List<Music> queue, int first, int end, List<Integer> order) {
        JsonArray tracks = new JsonArray();
        for (int i = first; i < end; i++) {
            Music music = queue.get(i);
            if (music == null) {
                tracks.add(com.google.gson.JsonNull.INSTANCE);
                continue;
            }
            JsonObject track = LibraryTrackJson.serializeTrack(music);
            JsonObject metadata = new JsonObject();
            if (order.size() == queue.size()) metadata.addProperty("rank", order.get(i));
            metadata.addProperty("durationMillis", Math.max(0L, music.getDuration()));
            metadata.addProperty("foreignCover", music.isForeignCover());
            if (music.isCrossSourceSwitched()) {
                metadata.addProperty("badge", music.getUnblockedSourceLabel());
                metadata.addProperty("peer", music.getCrossSourcePeerKey());
            }
            track.add("_resume", metadata);
            tracks.add(track);
        }
        return tracks;
    }

    private static boolean personalFmActive() {
        return CloudMusic.isPersonalFmActive();
    }

    public static Snapshot read() {
        Snapshot first = readWindow();
        Snapshot all = complete(first);
        return all == null ? first : all;
    }

    static Snapshot readWindow() {
        try {
            File file = ConfigPaths.PLAYBACK_RESUME;
            if (!file.isFile()) return null;
            JsonObject head = JsonConfigStorage.readObject(file, GSON);
            if (head == null || readLong(head, "version", -1) != VERSION) return null;
            return decode(head, head.getAsJsonArray("queue"), false, null);
        } catch (Exception malformed) {
            return null;
        }
    }

    static Snapshot complete(Snapshot window) {
        if (window == null || !window.hasArchive()) return null;
        long started = System.nanoTime();
        try {
            JsonObject head = window.head;
            JsonObject file = ResumeFiles.readQueue(ConfigPaths.PLAYBACK_RESUME.toPath(), GSON,
                    (int) readLong(head, "queueSlot", -1), string(head, "queueId"));
            if (file == null) return null;
            JsonArray full = file.getAsJsonArray("queue");
            if (full == null || full.size() != readLong(head, "size", -1)) return null;
            return decode(head, full, true, window);
        } catch (Exception malformed) {
            return null;
        } finally {
            PlaybackPerformance.elapsed(Metric.RESTORE_QUEUE, started);
        }
    }

    private static Snapshot decode(JsonObject head, JsonArray raw, boolean full, Snapshot window) {
        if (raw == null || raw.size() == 0) return null;
        int limit = full ? raw.size() : Math.min(raw.size(), MAX_QUEUE);
        int index = readIntClamped(head, "index", 0, 0, limit - 1);
        int first = full ? readIntClamped(head, "first", 0, 0, limit - 1) : 0;
        int selected = Math.min(limit - 1, first + index);
        int pending = readIntClamped(head, "queued", 0, 0, limit - 1);
        List<Music> queue = new ArrayList<>(limit);
        int relative = 0, kept = 0;
        List<Integer> order = new ArrayList<>();
        Music anchor = null;
        for (int slot = 0; slot < limit; slot++) {
            Music track = decodeTrack(raw.get(slot));
            if (track == null) continue;
            JsonObject row = raw.get(slot).getAsJsonObject();
            if (row.has("_resume") && row.get("_resume").isJsonObject()) {
                int rank = readIntClamped(row.getAsJsonObject("_resume"), "rank", -1, -1, 10_000_000);
                if (rank >= 0) order.add(rank);
            }
            if (slot < selected) relative++;
            if (slot == selected) {
                if (full) {
                    Music visible = window.queue.get(window.index);
                    if (!identity(track).equals(identity(visible))) return null;
                    track = visible;
                }
                anchor = track;
            }
            if (slot > selected && slot - selected <= pending) kept++;
            queue.add(track);
        }
        if (queue.isEmpty()) return null;
        String expected = string(head, "active");
        boolean same = anchor != null && (expected == null || expected.equals(identity(anchor)));
        long position = same ? Math.max(0, readLong(head, "positionMillis", 0)) : 0;
        CloudMusic.PlayMode mode = CloudMusic.PlayMode.Sequential;
        try {
            if (head.has("playMode")) mode = CloudMusic.PlayMode.valueOf(string(head, "playMode"));
        } catch (RuntimeException unknown) { /* old or unrecognized mode */ }
        Snapshot result = new Snapshot(queue, Math.min(relative, queue.size() - 1), position, mode, readContext(head),
                same ? kept : 0, head);
        if (order.size() == queue.size()) result.order = List.copyOf(order);
        return result;
    }

    private static Music decodeTrack(JsonElement element) {
        try {
            Music music = LibraryTrackJson.deserializeTrack(element);
            if (music == null) return null;
            JsonElement extra = element.getAsJsonObject().get("_resume");
            if (extra != null && extra.isJsonObject()) {
                JsonObject metadata = extra.getAsJsonObject();
                music.applyDecodedDuration(Math.max(0, readLong(metadata, "durationMillis", 0)));
                JsonElement foreign = metadata.get("foreignCover");
                if (foreign != null && foreign.isJsonPrimitive()) music.setForeignCover(foreign.getAsBoolean());
                String badge = string(metadata, "badge");
                if (badge != null) {
                    music.setUnblockedSourceLabel(badge);
                    music.markCrossSourceSwitched();
                    music.setCrossSourceLandedPlatform(music.getSource());
                    String peer = string(metadata, "peer");
                    if (peer != null) music.setCrossSourcePeerKey(peer);
                }
            }
            return music;
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private static PlayList readContext(JsonObject root) {
        try {
            if (!root.has("context") || !root.get("context").isJsonObject()) return null;
            JsonObject ctx = root.getAsJsonObject("context");
            long id = readLong(ctx, "id", -1L);
            String platformName = string(ctx, "platform");
            if (id < 0L || platformName == null || platformName.isEmpty()) return null;
            MusicPlatform platform;
            try {
                platform = MusicPlatform.valueOf(platformName);
            } catch (Throwable unknown) {
                return null;
            }
            PlayList playlist = new PlayList(id, string(ctx, "name"), "", readIntClamped(ctx, "count", 0, 0, Integer.MAX_VALUE), 0L, null, "", 0L);
            playlist.setPlatform(platform);
            String platformPlaylistId = string(ctx, "platformPlaylistId");
            if (platformPlaylistId != null && !platformPlaylistId.isEmpty()) {
                playlist.setPlatformPlaylistId(platformPlaylistId);
            }
            if (ctx.has("local") && !ctx.get("local").isJsonNull() && ctx.get("local").getAsBoolean()) {
                playlist.setLocalPlaylist(true);
            }
            return playlist;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ─────────────────────────── 小工具 ───────────────────────────

    private static int readIntClamped(JsonObject root, String key, int fallback, int min, int max) {
        try {
            if (!root.has(key) || root.get(key).isJsonNull()) return fallback;
            return Math.max(min, Math.min(max, root.get(key).getAsInt()));
        } catch (Throwable malformed) {
            return fallback;
        }
    }

    private static long readLong(JsonObject root, String key, long fallback) {
        try {
            if (!root.has(key) || root.get(key).isJsonNull()) return fallback;
            return root.get(key).getAsLong();
        } catch (Throwable malformed) {
            return fallback;
        }
    }

    private static String string(JsonObject root, String key) {
        try {
            if (!root.has(key) || root.get(key).isJsonNull()) return null;
            String value = root.get(key).getAsString();
            return value.isEmpty() ? null : value;
        } catch (Throwable malformed) {
            return null;
        }
    }
}
