package com.muoniumplayer.library;

import com.muoniumplayer.player.model.Music;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.Consumer;

/** Immutable, lightweight scan results. Only the scan worker touches the filesystem. */
public final class LibraryIndex {
    private static final int MAGIC = 0x4D554C02;
    // 低两位仍为内嵌封面和歌词。按曲目标记，暂时离线的文件在重新可读时再校正。
    private static final int FLAC_DURATION_CHECKED = 1 << 8;
    public record Source(Path path, boolean recursive, boolean single) {
        public Source {
            path = path.toAbsolutePath().normalize();
        }

        public boolean owns(Path file) {
            return single ? path.equals(file) : recursive ? file.startsWith(path) : path.equals(file.getParent());
        }
    }

    public record Track(Path path, long size, long modified, long added, String title,
                        String artist, String album, long duration, boolean available,
                        String key, String sample, String fileKey, int embedded, long sidecars) {
        public Track(Path path, long size, long modified, long added, String title,
                     String artist, String album, long duration, boolean available) {
            this(path, size, modified, added, title, artist, album, duration, available,
                    LibraryLocations.key(path), "", "", 0, 0);
        }

        public boolean hasCover() { return LibraryAttachments.selected(key, true) != null || ((embedded | sidecars) & LibraryAssets.ART) != 0; }
        public boolean hasLyrics() { return LibraryAttachments.selected(key, false) != null || ((embedded | sidecars) & LibraryAssets.WORDS) != 0; }

        Track identify(String identity, long time) {
            return new Track(path, size, modified, time, title, artist, album, duration, available,
                    identity, sample, fileKey, embedded, sidecars);
        }

        Track assets(long stamp) {
            return stamp == sidecars ? this : new Track(path, size, modified, added, title, artist, album, duration,
                    available, key, sample, fileKey, embedded, stamp);
        }

        public Music music() {
            LocalAudioMetadata.Result tags = new LocalAudioMetadata.Result();
            tags.title = title;
            tags.artist = artist;
            tags.album = album;
            tags.durationMillis = duration;
            return LocalMusicLibrary.fromIndex(key(), path.getFileName().toString(), tags);
        }

        Track online(boolean value) {
            return value == available ? this : new Track(path, size, modified, added, title, artist, album, duration, value,
                    key, sample, fileKey, embedded, sidecars);
        }
    }

    public record Snapshot(List<Source> sources, List<Track> tracks) {
        public Snapshot {
            sources = List.copyOf(sources);
            tracks = List.copyOf(tracks);
        }
    }

    public record Progress(int found, int changed, int errors, String lastError) {}
    private final Path file;

    LibraryIndex(Path file) {
        this.file = file;
    }

    /** Seed an empty shared library once. Validate the staged index and keep the original intact. */
    void importPrevious(Path old) throws IOException {
        Path marker = old.resolveSibling("." + old.getFileName() + ".shared");
        if (!Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS)
                || !old.toRealPath().equals(old.toAbsolutePath().normalize())
                || Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            Path temp = Files.createTempFile(file.getParent(), ".library-import-", ".part");
            try {
                Files.copy(old, temp, StandardCopyOption.REPLACE_EXISTING, LinkOption.NOFOLLOW_LINKS);
                if (!Files.isRegularFile(temp, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid library index");
                new LibraryIndex(temp).read();
                Files.move(temp, file);
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) Files.createFile(marker);
    }

    Snapshot read() throws IOException {
        if (Files.notExists(file)) return new Snapshot(List.of(), List.of());
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            int version = in.readInt();
            if (version != MAGIC && version != 0x4D554C01) throw new IOException("无法识别资料库索引");
            List<Source> roots = new ArrayList<>();
            for (int i = count(in); i > 0; --i)
                roots.add(new Source(Path.of(in.readUTF()), in.readBoolean(), in.readBoolean()));
            List<Track> tracks = new ArrayList<>();
            for (int i = count(in); i > 0; --i) {
                var track = new Track(Path.of(in.readUTF()), in.readLong(), in.readLong(), in.readLong(),
                        in.readUTF(), in.readUTF(), in.readUTF(), in.readLong(), in.readBoolean());
                if (version == MAGIC) track = new Track(track.path, track.size, track.modified, track.added,
                        track.title, track.artist, track.album, track.duration, track.available, in.readUTF(),
                        in.readUTF(), in.readUTF(), in.readInt(), in.readLong());
                tracks.add(track);
            }
            if (in.read() != -1) throw new IOException("资料库索引长度异常");
            return new Snapshot(roots, tracks);
        }
    }

    private static int count(DataInputStream input) throws IOException {
        int count = input.readInt();
        if (count < 0) throw new IOException("资料库索引计数异常");
        return count;
    }

    void write(Snapshot data) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), "library-", ".part");
        try {
            try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                out.writeInt(MAGIC);
                out.writeInt(data.sources.size());
                for (Source source : data.sources) {
                    out.writeUTF(source.path.toString());
                    out.writeBoolean(source.recursive);
                    out.writeBoolean(source.single);
                }
                out.writeInt(data.tracks.size());
                for (Track t : data.tracks) {
                    out.writeUTF(t.path.toString());
                    out.writeLong(t.size);
                    out.writeLong(t.modified);
                    out.writeLong(t.added);
                    out.writeUTF(t.title);
                    out.writeUTF(t.artist);
                    out.writeUTF(t.album);
                    out.writeLong(t.duration);
                    out.writeBoolean(t.available);
                    out.writeUTF(t.key);
                    out.writeUTF(t.sample);
                    out.writeUTF(t.fileKey);
                    out.writeInt(t.embedded);
                    out.writeLong(t.sidecars);
                }
            }
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static Snapshot scan(Snapshot before, List<Source> sources, Runnable checkpoint, Consumer<Progress> publish) {
        return scan(before, sources, checkpoint, publish, false);
    }

    static Snapshot scan(Snapshot before, List<Source> sources, Runnable checkpoint, Consumer<Progress> publish,
                         boolean rebuild) {
        Scan scan = new Scan(checkpoint, publish);
        scan.rebuild = rebuild;
        for (Track track : before.tracks) scan.previous.put(track.path, track);
        Set<Path> files = new HashSet<>();
        List<Source> folders = new ArrayList<>();
        for (Source root : sources) {
            checkpoint.run();
            if (root.single) files.add(root.path);
            else folders.add(root);
            scan.root = root.path;
            try {
                Files.walkFileTree(root.path, Set.of(), root.single ? 0 : root.recursive ? Integer.MAX_VALUE : 1, scan);
            } catch (IOException | SecurityException failure) {
                scan.error(root.path);
            }
        }
        List<Track> missing = new ArrayList<>();
        for (Track old : scan.previous.values()) {
            checkpoint.run();
            if (files.contains(old.path) || folders.stream().anyMatch(folder -> folder.owns(old.path)))
                missing.add(old);
        }
        for (int i = 0; i < scan.tracks.size(); i++) {
            checkpoint.run();
            Track track = scan.tracks.get(i);
            long stamp = LibraryAssets.stamp(track.path, scan.nearby, files.contains(track.path));
            scan.tracks.set(i, track.assets(stamp));
        }
        List<Track> result = LibraryFiles.reconcile(scan.tracks, missing, scan.fresh);
        publish.accept(scan.progress());
        return new Snapshot(sources, result);
    }

    private static final class Scan extends SimpleFileVisitor<Path> {
        final Map<Path, Track> previous = new LinkedHashMap<>();
        final Map<Path, Long> nearby = new HashMap<>();
        final Set<Path> fresh = new HashSet<>();
        boolean rebuild;
        final Set<Path> visited = new HashSet<>();
        final List<Track> tracks = new ArrayList<>();
        final Runnable checkpoint;
        final Consumer<Progress> publish;
        Path root;
        int changed, errors;
        String lastError = "";

        Scan(Runnable checkpoint, Consumer<Progress> publish) {
            this.checkpoint = checkpoint;
            this.publish = publish;
        }

        Progress progress() {
            return new Progress(visited.size(), changed, errors, lastError);
        }

        void error(Path path) {
            errors++;
            lastError = path.getFileName() == null ? path.toString() : path.getFileName().toString();
        }

        @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
            checkpoint.run();
            if (!dir.equals(root) && hidden(dir)) return FileVisitResult.SKIP_SUBTREE;
            return FileVisitResult.CONTINUE;
        }

        private boolean hidden(Path path) {
            try {
                return path.getFileName().toString().startsWith(".") || Files.isHidden(path);
            } catch (IOException | SecurityException failure) {
                error(path);
                return true;
            }
        }

        @Override public FileVisitResult visitFileFailed(Path file, IOException ex) {
            checkpoint.run();
            error(file);
            return FileVisitResult.CONTINUE;
        }

        @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            checkpoint.run();
            if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;
            if (LibraryAssets.relevant(file)) {
                if (attrs.size() > 0) nearby.put(file, attrs.lastModifiedTime().toMillis() + 31 * attrs.size() + 1);
                return FileVisitResult.CONTINUE;
            }
            String name = file.getFileName().toString();
            if (!LocalAudioFiles.hasAudioExtension(name)
                    || (!file.equals(root) && hidden(file)) || !visited.add(file)) return FileVisitResult.CONTINUE;
            boolean flac = name.regionMatches(true, name.length() - 5, ".flac", 0, 5);
            Track old = previous.get(file);
            long modified = attrs.lastModifiedTime().toMillis();
            if (old == null) fresh.add(file);
            if (!rebuild && old != null && (attrs.size() == 0 || !old.sample.isEmpty())
                    && modified == old.modified && attrs.size() == old.size) {
                if (flac && (old.embedded & FLAC_DURATION_CHECKED) == 0) {
                    try {
                        long duration = LocalAudioMetadata.refreshFlacDuration(file.toFile(), old.duration);
                        old = new Track(file, old.size, modified, old.added, old.title, old.artist, old.album,
                                duration, true, old.key, old.sample, old.fileKey,
                                old.embedded | FLAC_DURATION_CHECKED, old.sidecars);
                        changed++;
                    } catch (IOException | SecurityException failure) {
                        error(file);
                    }
                }
                tracks.add(old.online(true));
            } else {
                LocalAudioMetadata.Result tags = LocalAudioMetadata.read(file.toFile());
                if (tags == null) tags = new LocalAudioMetadata.Result();
                String title = tags.title.isBlank() ? name.substring(0, name.lastIndexOf('.')) : tags.title;
                String sample = "";
                try {
                    sample = LibraryFiles.sample(file, attrs.size());
                } catch (IOException | SecurityException failure) {
                    error(file);
                }
                int flags = (tags.coverImage == null ? 0 : LibraryAssets.ART)
                        | (tags.lyrics.isBlank() ? 0 : LibraryAssets.WORDS)
                        | (flac ? FLAC_DURATION_CHECKED : 0);
                tracks.add(new Track(file, attrs.size(), modified, old == null ? System.currentTimeMillis() : old.added,
                        limit(title), limit(tags.artist), limit(tags.album), tags.durationMillis, true,
                        old == null ? LibraryLocations.key(file) : old.key, sample,
                        fileIdentity(attrs), flags, 0));
                changed++;
            }
            previous.remove(file);
            if ((visited.size() & 63) == 0) publish.accept(progress());
            return FileVisitResult.CONTINUE;
        }

        private static String fileIdentity(BasicFileAttributes attrs) {
            if (attrs.fileKey() != null) return "id:" + limit(attrs.fileKey().toString());
            // Windows directory enumeration may omit fileKey. Creation time is only
            // accepted together with size, modified time and three matching samples.
            if (File.separatorChar == '\\' && attrs.creationTime().toMillis() > 0)
                return "created:" + attrs.creationTime();
            return "";
        }

        private static String limit(String value) {
            return value.length() <= 4096 ? value : value.substring(0, 4096);
        }
    }
}
