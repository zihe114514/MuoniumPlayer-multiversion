package com.muoniumplayer.library;

import com.google.gson.Gson;
import com.muoniumplayer.player.model.Music;
import com.google.gson.JsonObject;
import com.muoniumplayer.settings.JsonConfigStorage;
import com.muoniumplayer.settings.UserStorage;
import com.muoniumplayer.library.LibraryIndex.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** One writer for directory changes. Views only consume committed snapshots. */
public final class MusicLibrary {
    private static final class Holder {
        static final MusicLibrary INSTANCE = new MusicLibrary();
    }

    public static MusicLibrary instance() { return Holder.INSTANCE; }

    private final ScheduledExecutorService scanner = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "Muonium-Library");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private final ExecutorService edits = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Muonium-Favorites");
        thread.setDaemon(true);
        return thread;
    });
    private final LibraryAttachments attachments = new LibraryAttachments(edits);
    public LibraryAttachments attachments() { return attachments; }

    private final LibraryRules rules = new LibraryRules(edits);
    private volatile LibraryFiles.Duplicates duplicates = LibraryFiles.Duplicates.EMPTY;

    public LibraryRules rules() { return rules; }
    public LibraryFiles.Duplicates duplicates() { return duplicates; }

    private final Gson gson = new Gson();
    private LibraryIndex index;
    private final LibraryMetadata metadata = new LibraryMetadata();
    private Snapshot raw = new Snapshot(List.of(), List.of());
    private volatile long playlistRevision;
    private File stars;
    private volatile Snapshot snapshot = new Snapshot(List.of(), List.of());
    private volatile Set<String> favorites = Set.of();
    private volatile boolean ready, busy, paused, canceled;
    private volatile String status = "正在打开资料库";
    private volatile String openError = "";
    private volatile String favoriteError = "";

    private MusicLibrary() {
        scanner.execute(this::load);
        scanner.scheduleWithFixedDelay(() -> {
            if (ready && !busy && !snapshot.sources().isEmpty()) refresh();
        }, 10, 10, TimeUnit.MINUTES);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            cancel();
            scanner.shutdownNow();
            edits.shutdown();
            try {
                edits.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }, "Muonium-LibraryShutdown"));
    }

    private void load() {
        try {
            stars = UserStorage.file("userdata", "library_favorites.json");
            Path path = stars.toPath().resolveSibling("library_v1.idx");
            if (java.nio.file.Files.isSymbolicLink(path)) throw new IOException("索引路径不能是符号链接");
            index = new LibraryIndex(path);
            if (UserStorage.usingSharedSettings() && path.isAbsolute()) {
                try {
                    index.importPrevious(Path.of("config", "muonium", "library_v1.idx"));
                } catch (IOException | RuntimeException failure) {
                    System.err.println("[Music] Previous desktop library retained locally: " + failure.getClass().getSimpleName());
                }
            }
            metadata.load();
            raw = index.read();
            snapshot = metadata.apply(raw);
            LibraryLocations.publish(snapshot);
            if (stars.isFile()) {
                JsonObject object = JsonConfigStorage.readObject(stars, gson);
                favorites = Set.copyOf(object.keySet());
            }
            ready = true;
            status = "";
            if (!snapshot.sources().isEmpty()) refresh();
        } catch (IOException | RuntimeException failure) {
            openError = "资料库读取失败 · " + failure.getMessage();
            status = openError;
        }
    }

    public Snapshot snapshot() { return snapshot; }
    public boolean ready() { return ready; }
    public String openError() { return openError; }
    public boolean busy() { return busy; }
    public boolean paused() { return paused; }
    public String status() {
        if (!attachments.error().isEmpty()) return attachments.error();
        if (!rules.error().isEmpty()) return rules.error();
        return favoriteError.isEmpty() ? status : favoriteError;
    }
    public Set<String> favorites() { return favorites; }

    public void favorite(String key) {
        favorite(List.of(key), null);
    }

    public void favorite(List<String> keys, Boolean desired) {
        if (!ready) return;
        edits.execute(() -> {
            Set<String> next = new HashSet<>(favorites);
            for (String key : keys) {
                if (desired == null ? !next.contains(key) : desired) next.add(key);
                else next.remove(key);
            }
            JsonObject object = new JsonObject();
            for (String path : next) object.addProperty(path, true);
            try {
                JsonConfigStorage.writeObject(stars, gson, object);
                favorites = Set.copyOf(next);
                favoriteError = "";
            } catch (IOException | RuntimeException failure) {
                favoriteError = "收藏保存失败 · " + failure.getMessage();
            }
        });
    }

    public synchronized void pause() {
        if (busy && !canceled) paused = !paused;
        notifyAll();
    }

    public synchronized void cancel() {
        canceled = true;
        paused = false;
        notifyAll();
    }

    private void checkpoint() {
        if (paused) synchronized (this) {
            while (paused && !canceled) {
                try {
                    wait();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException();
                }
            }
        }
        if (canceled || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    public boolean refresh() { return change(List.of(), null); }
    public boolean remove(Source source) { return change(List.of(), source); }
    public boolean add(List<Source> sources) { return change(List.copyOf(sources), null); }

    public boolean rebuild() { return start(() -> scan(List.of(), null, true)); }

    public boolean findDuplicates() {
        return start(() -> {
            scan(List.of(), null, false);
            var result = LibraryFiles.duplicates(snapshot, this::checkpoint, text -> status = text);
            checkpoint();
            duplicates = result;
            status = "相同文件 " + result.exact().size() + " 首 · 疑似版本 " + result.similar().size()
                    + " 首 · 未核对 " + result.errors() + " 首";
        });
    }

    public boolean relocate(Track old, Path destination) {
        return start(() -> {
            var replacement = new Source(destination, false, true);
            Snapshot found = LibraryIndex.scan(new Snapshot(List.of(), List.of()), List.of(replacement),
                    this::checkpoint, ignored -> {});
            if (found.tracks().size() != 1) throw new IOException("请选择可读取的音频文件");
            Track target = found.tracks().get(0);
            Track original = raw.tracks().stream().filter(t -> t.key().equals(old.key())).findFirst()
                    .orElseThrow(() -> new IOException("歌曲已移出资料库"));
            Snapshot result = relink(raw, original, target);
            checkpoint();
            publish(result);
            status = "已重新关联 · " + target.title();
        });
    }

    static Snapshot relink(Snapshot data, Track old, Track target) throws IOException {
        if (old.available() || !data.tracks().contains(old) || java.nio.file.Files.exists(old.path()))
            throw new IOException("文件状态已变化，请刷新");
        if (old.size() != target.size() || !old.sample().isEmpty() && !old.sample().equals(target.sample()))
            throw new IOException("所选文件内容与原记录不符");
        List<Source> sources = new ArrayList<>(data.sources());
        sources.removeIf(root -> root.single() && root.path().equals(old.path()));
        if (sources.stream().noneMatch(root -> root.owns(target.path())))
            sources.add(new Source(target.path(), false, true));
        List<Track> tracks = new ArrayList<>(data.tracks());
        tracks.removeIf(track -> track.path().equals(old.path()) || track.path().equals(target.path()));
        tracks.add(target.identify(old.key(), old.added()));
        return new Snapshot(sources, tracks);
    }

    private boolean change(List<Source> additions, Source removed) {
        return start(() -> scan(additions, removed, false));
    }

    private void scan(List<Source> additions, Source removed, boolean rebuild) throws IOException {
        Snapshot result = prepareScan(additions, removed, rebuild);
        if (rebuild || !result.equals(raw)) publish(result);
    }

    private Snapshot prepareScan(List<Source> additions, Source removed, boolean rebuild) {
        Map<Path, Source> roots = new LinkedHashMap<>();
        for (Source root : snapshot.sources()) roots.put(root.path(), root);
        if (removed != null) roots.remove(removed.path());
        for (Source source : additions) roots.put(source.path(), source);
        Snapshot result = LibraryIndex.scan(raw, List.copyOf(roots.values()), this::checkpoint,
                p -> status = "扫描 " + p.found() + " 首 · 更新 " + p.changed() + " · 异常 " + p.errors()
                        + (p.errors() == 0 ? "" : " · " + p.lastError()), rebuild);
        checkpoint();
        return result;
    }

    private void publish(Snapshot result) throws IOException {
        index.write(result);
        raw = result;
        show(metadata.apply(raw));
    }

    private void show(Snapshot result) {
        LibraryLocations.publish(result);
        duplicates = LibraryFiles.Duplicates.EMPTY;
        snapshot = result;
    }

    public long playlistRevision() { return playlistRevision; }
    public boolean hasMetadata(String key) { return metadata.contains(key); }

    public boolean metadata(Track original, LibraryMetadata.Details details) {
        return start(() -> {
            if (!original.equals(LibraryLocations.track(original.key()))) throw new IOException("歌曲已变化，请重新选择");
            checkpoint();
            metadata.update(original.key(), details);
            show(metadata.apply(raw));
            status = details == null ? "已恢复文件标签" : "已补全资料库信息";
        });
    }

    public boolean importPaths(List<Path> input) {
        var paths = List.copyOf(input);
        return start(() -> {
            status = "正在读取导入内容";
            var plan = LibraryImport.plan(snapshot, paths, this::checkpoint);
            int before = snapshot.tracks().size();
            Snapshot scanned = prepareScan(plan.additions(), null, false);
            var lists = plan.resolve(metadata.apply(scanned), this::checkpoint);
            checkpoint();
            if (!scanned.equals(raw)) publish(scanned);
            if (!lists.isEmpty()) {
                LocalPlaylistStore.submit(() -> {
                    for (var list : lists) LocalPlaylistStore.create(list.name(), list.songs());
                    return true;
                }).join();
                playlistRevision++;
            }
            int requested = plan.lists().stream().mapToInt(list -> list.files().size()).sum();
            int imported = lists.stream().mapToInt(list -> list.songs().size()).sum();
            status = "新增 " + Math.max(0, snapshot.tracks().size() - before) + " 首 · 创建 " + lists.size()
                    + " 张歌单 · 跳过 " + (plan.skipped() + requested - imported) + " 项";
        });
    }

    public boolean export(Path output, Supplier<List<Music>> songs) {
        return start(() -> {
            status = "正在导出本地歌单";
            var result = PlaylistFiles.write(output, songs.get(), this::checkpoint);
            status = "已导出 " + result.written() + " 首 · 跳过 " + result.skipped() + " 首 · " + output.getFileName();
        });
    }

    private interface Job { void run() throws IOException; }

    private synchronized boolean start(Job job) {
        if (!ready || busy) return false;
        paused = canceled = false;
        busy = true;
        status = "正在检查音乐文件";
        scanner.execute(() -> {
            try {
                job.run();
                status = "完成 · " + status;
            } catch (CancellationException canceledScan) {
                status = "已取消 · 保留上次完整结果";
            } catch (IOException | RuntimeException failure) {
                status = "资料库操作失败 · " + failure.getMessage();
            } finally {
                paused = false;
                busy = false;
            }
        });
        return true;
    }

    /** Serialize peer reloads with scans and edits. Do not rescan the filesystem or re-publish the index. */
    public void reloadShared() {
        edits.execute(() -> {
            attachments.read();
            rules.load();
            try {
                File file = UserStorage.file("userdata", "library_favorites.json");
                favorites = file.isFile() ? Set.copyOf(JsonConfigStorage.readObject(file, gson).keySet()) : Set.of();
            } catch (IOException | RuntimeException failure) {
                favoriteError = "收藏同步失败，请检查资料库";
            }
        });
        scanner.execute(() -> {
            if (index == null) return;
            try {
                metadata.load();
                raw = index.read();
                show(metadata.apply(raw));
                playlistRevision++;
                com.muoniumplayer.player.CloudMusic.notifyLibraryChanged();
            } catch (IOException | RuntimeException failure) {
                status = "资料库同步失败，请检查索引";
            }
        });
    }
}
