package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.dto.Music;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static com.muoniumplayer.core.ncm.music.library.LibraryIndex.*;

/** Shared worker-side planning for the native drop handler and the desktop picker. */
record LibraryImport(List<Source> additions, List<PlaylistFiles.Parsed> lists, int skipped) {
    static LibraryImport plan(Snapshot current, List<Path> input, Runnable check) throws IOException {
        Set<Path> files = new LinkedHashSet<>();
        Set<Path> folders = new LinkedHashSet<>();
        List<PlaylistFiles.Parsed> lists = new ArrayList<>();
        int skipped = 0;
        for (Path path : new LinkedHashSet<>(input)) {
            check.run();
            path = path.toAbsolutePath().normalize();
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                folders.add(path);
            } else if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                skipped++;
            } else if (PlaylistFiles.format(path) != null) {
                PlaylistFiles.Parsed parsed;
                try {
                    parsed = PlaylistFiles.read(path, check);
                } catch (IOException invalid) {
                    if (input.size() == 1) throw invalid;
                    skipped++;
                    continue;
                }
                skipped += parsed.skipped();
                if (!parsed.files().isEmpty()) {
                    lists.add(parsed);
                    files.addAll(parsed.files());
                } else skipped++;
            } else if (LocalMusicLibrary.hasAudioExtension(path.getFileName().toString())) {
                files.add(path);
            } else skipped++;
            if (files.size() > PlaylistFiles.MAX_ENTRIES) throw new IOException("一次最多导入 100000 个文件");
        }

        List<Source> roots = new ArrayList<>();
        for (Path folder : folders) roots.add(new Source(folder, true, false));
        List<Source> directories = new ArrayList<>(roots);
        for (Source root : current.sources()) if (!root.single()) directories.add(root);
        for (Path file : files) {
            check.run();
            if (directories.stream().noneMatch(root -> root.owns(file))) roots.add(new Source(file, false, true));
        }
        if (files.isEmpty() && folders.isEmpty()) throw new IOException("没有可导入的本地歌曲或目录");
        return new LibraryImport(List.copyOf(roots), List.copyOf(lists), skipped);
    }

    record Prepared(String name, List<Music> songs) {}

    List<Prepared> resolve(Snapshot data, Runnable check) {
        if (lists.isEmpty()) return List.of();
        Map<Path, Track> byPath = new HashMap<>();
        for (Track track : data.tracks()) if (track.available()) byPath.put(track.path(), track);
        List<Prepared> ready = new ArrayList<>();
        for (var list : lists) {
            List<Music> songs = new ArrayList<>();
            for (Path file : list.files()) {
                check.run();
                Track track = byPath.get(file);
                if (track != null) songs.add(track.music());
            }
            if (!songs.isEmpty()) ready.add(new Prepared(list.name(), songs));
        }
        return ready;
    }
}
