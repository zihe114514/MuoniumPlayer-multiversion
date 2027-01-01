package com.muoniumplayer.player;

import com.muoniumplayer.core.ncm.music.SmtcNativeBridge;

import com.muoniumplayer.settings.ConfigPaths;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

public final class ExternalMediaService {
    private ExternalMediaService() {}
    private record Command(String key, String data, long a, long b, byte[] image) {}
    private record Art(String name, byte[] bytes) {}
    private static final LinkedBlockingDeque<Command> OUTBOX = new LinkedBlockingDeque<>(128);
    private static final AtomicReference<String> result = new AtomicReference<>();
    private static volatile ExternalSnapshot latest = ExternalSnapshot.NONE;
    private static volatile Art art;
    private static volatile long sampled;
    private static volatile boolean mirror, publish, ready, failed;
    private static volatile int generation;
    private static volatile String error = "";
    private static volatile String pin = "";
    private static Thread worker;

    public static synchronized void requestStart(String reason) {
        mirror = true;
        start();
    }

    public static synchronized void setPublishDesired(boolean value) {
        if (publish == value) return;
        publish = value;
        if (value) start();
        else sendPublishOff();
    }

    private static synchronized void start() {
        if (worker != null || failed || !SmtcPlatform.WINDOWS || !(mirror || publish)) return;
        worker = new Thread(ExternalMediaService::run, "Muonium-SMTC");
        worker.setDaemon(true);
        worker.start();
    }

    public static synchronized void stop() {
        mirror = false;
        latest = ExternalSnapshot.NONE;
        art = null;
    }
    public static synchronized void retry() {
        failed = false;
        error = "";
        start();
        send("use", pin, 0, 0);
    }

    private static void run() {
        try {
            SmtcNativeLoader.load(ConfigPaths.SMTC_DIR.toPath());
            SmtcNativeBridge.initialize();
            try {
                generation++;
                ready = true;
                loop();
            } finally {
                ready = false;
                SmtcNativeBridge.shutdown();
            }
        } catch (Exception | LinkageError ex) {
            error = ex.toString();
            failed = true;
            System.err.println("[SMTC] " + ex);
        } finally {
            synchronized (ExternalMediaService.class) {
                OUTBOX.clear();
                latest = ExternalSnapshot.NONE;
                art = null;
                worker = null;
                start();
            }
        }
    }

    private static void loop() throws InterruptedException {
        ByteBuffer buffer = ByteBuffer.allocateDirect(1024 * 1024).order(ByteOrder.LITTLE_ENDIAN);
        boolean active = false;
        long nextSample = 0;
        while (publish || mirror) {
            Command cmd = OUTBOX.poll(40, TimeUnit.MILLISECONDS);
            if (cmd != null) dispatch(cmd);
            if (active != mirror) {
                active = mirror;
                SmtcNativeBridge.command("use", active ? pin : "", 0, 0, null);
                if (!active) SmtcNativeBridge.command("detach", "", 0, 0, null);
                nextSample = 0;
            }
            long key = SmtcNativeBridge.pump();
            if (key != 0 && publish && !ExternalPlayback.isMirroring()) {
                String action = key > 0 ? "seek" : switch ((int) key) {
                    case -1 -> "play";
                    case -2 -> "pause";
                    case -3 -> "stop";
                    case -4 -> "next";
                    default -> "prev";
                };
                SmtcPublisher.enqueueCommand(action, key > 0 ? Long.toString(key - 1) : "");
            }
            if (!active) continue;
            long now = System.nanoTime();
            try {
                if (SmtcNativeBridge.snapshot(buffer.clear(), now >= nextSample)) {
                    ExternalSnapshot snapshot = decode(buffer);
                    if (mirror) {
                        sampled = System.nanoTime();
                        latest = snapshot;
                        error = "";
                    }
                    nextSample = now + 2_000_000_000L;
                }
            } catch (IllegalStateException ex) {
                latest = ExternalSnapshot.NONE;
                error = ex.getMessage();
                nextSample = now + 2_000_000_000L;
            }
        }
    }

    private static String text(ByteBuffer buffer) {
        int bytes = Math.multiplyExact(buffer.getInt(), 2);
        String value = StandardCharsets.UTF_16LE.decode(buffer.slice(buffer.position(), bytes)).toString();
        buffer.position(buffer.position() + bytes);
        return value;
    }

    static ExternalSnapshot decode(ByteBuffer b) {
        int count = b.getInt();
        if (count == 0) {
            art = null;
            return ExternalSnapshot.NONE;
        }
        List<String> sessions = new ArrayList<>();
        for (int i = 0; i < count; i++) sessions.add(text(b));
        String app = text(b), title = text(b), artist = text(b), album = text(b);
        String subtitle = text(b), albumArtist = text(b);
        long track = b.getLong();
        String state = text(b);
        long revision = b.getLong();
        String name = revision == 0 ? "" : "art-%016x.png".formatted(((long) generation << 32) ^ revision);
        if (revision == 0) art = null;
        else if (art == null || !art.name.equals(name)) art = new Art(name, SmtcNativeBridge.art());
        long position = b.getLong(), duration = b.getLong();
        float rate = b.getFloat();
        String repeat = text(b);
        boolean shuffle = b.getInt() != 0;
        int caps = b.getInt();
        return new ExternalSnapshot(true, app, title, artist, album, subtitle, albumArtist, track,
                state, name, position, duration, rate, repeat, shuffle, (caps & 1) != 0,
                (caps & 2) != 0, (caps & 4) != 0, (caps & 8) != 0, (caps & 16) != 0,
                (caps & 32) != 0, "", System.currentTimeMillis(), b.getFloat(), b.getInt(),
                List.copyOf(sessions));
    }

    static byte[] artwork(String name) {
        Art current = art;
        return current != null && current.name.equals(name) ? current.bytes : null;
    }

    private static void dispatch(Command cmd) {
        boolean publication = cmd.key.startsWith("pub");
        if (publication ? !publish && !cmd.key.equals("pubOff") : !mirror) return;
        try {
            if (SmtcNativeBridge.command(cmd.key, cmd.data, cmd.a, cmd.b, cmd.image)) return;
            if (cmd.key.equals("pubOn")) SmtcPublisher.enqueueCommand("denied", "");
        } catch (Exception ex) {
            System.err.println("[SMTC] " + cmd.key + " " + ex);
        }
        if (!publication) result.set(cmd.key);
    }

    private static synchronized void send(String key, String data, long a, long b) {
        if (key.equals("pubTime") || key.equals("vol") || key.equals("seek")) {
            OUTBOX.removeIf(old -> old.key.equals(key));
        }
        if (!OUTBOX.offerLast(new Command(key, data, a, b, null))) {
            if (key.startsWith("pub")) generation++;
            else result.set(key);
        }
    }

    public static void sendCommand(String key) { send(key, "", 0, 0); }
    public static void seekTo(long ms) { send("seek", "", Math.max(0, ms), 0); }
    public static void sendVolume(float level) {
        if (Float.isFinite(level)) send("vol", "", Math.round(Math.max(0, Math.min(1, level)) * 10000), 0);
    }
    public static String drainCommandResult() { return result.getAndSet(null); }
    public static int helperGeneration() { return generation; }
    public static void sendPublishAppId(String id, String display, String icon) {
        send("pubIcon", Objects.toString(icon, ""), 0, 0);
    }
    public static void sendPublishOn() { sendCommand("pubOn"); }
    public static void sendPublishOff() { sendCommand("pubOff"); }
    public static void sendPublishMeta(String fields) { send("pubMeta", fields, 0, 0); }
    public static void sendPublishState(String state) { send("pubState", state, 0, 0); }
    public static void sendPublishTimeline(long position, long duration) { send("pubTime", "", position, duration); }
    public static synchronized void sendPublishArt(byte[] image) {
        OUTBOX.removeIf(old -> old.key.equals("pubArt"));
        if (!OUTBOX.offerLast(new Command("pubArt", "", 0, 0, image))) generation++;
    }
    public static void sendUseSession(String id) {
        pin = Objects.toString(id, "").trim();
        send("use", pin, 0, 0);
    }
    public static ExternalSnapshot snapshot() { return latest; }
    public static boolean isSnapshotFresh() { return System.nanoTime() - sampled < 5_000_000_000L; }
    public static boolean isRunning() { return ready; }
    public static String statusLabel() {
        if (!SmtcPlatform.WINDOWS) return "仅 Windows";
        if (!error.isEmpty()) return error;
        if (!ready) return "正在初始化";
        return latest.hasSession() ? "已接管 · " + appLabel(latest.app()) : "暂无媒体会话";
    }
    static String appLabel(String rawApp) {
        if (rawApp == null || rawApp.trim().isEmpty()) return "外部播放器";
        String value = rawApp.trim();
        int brace = value.indexOf('}');
        if (brace >= 0 && brace + 1 < value.length()) value = value.substring(brace + 1);
        int slash = Math.max(value.lastIndexOf('\\'), value.lastIndexOf('/'));
        if (slash >= 0 && slash + 1 < value.length()) value = value.substring(slash + 1);
        int bang = value.indexOf('!');
        if (bang > 0) value = value.substring(0, bang);
        // SMTC 给的常常是进程名：CloudMusic.exe 去掉后缀就是网易云客户端的目录名，读得通。
        int dot = value.lastIndexOf('.');
        if (dot > 0 && value.length() - dot <= 5) value = value.substring(0, dot);
        value = value.trim();
        if (value.isEmpty()) return "外部播放器";
        return value.length() > 18 ? value.substring(0, 18) + "…" : value;
    }
}
