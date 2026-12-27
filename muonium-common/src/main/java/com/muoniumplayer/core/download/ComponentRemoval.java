package com.muoniumplayer.core.download;

import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.management.FontAssetDownload;
import com.muoniumplayer.core.ncm.lxsource.ClosureCompilerDownload;
import com.muoniumplayer.core.ncm.music.CacheGuard;
import com.muoniumplayer.core.ncm.netease.ZstdNativeDownload;
import com.muoniumplayer.core.settings.UserStorage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Defer changes to loaded libraries until the next launch with no other participating clients. */
public final class ComponentRemoval {
    private static final Path STATE = UserStorage.component("runtime/management",
            ComponentStorage.state("storage/components")).toPath().toAbsolutePath().normalize();
    private static final Set<String> disabled = ConcurrentHashMap.newKeySet();
    private static final Set<String> pending = ConcurrentHashMap.newKeySet();
    private static CacheGuard session;
    private static final String KEY = "component-use";
    private ComponentRemoval() {}

    public static boolean disabled(String id) { return disabled.contains(id); }
    static boolean pending(String id) { return pending.contains(id); }
    static boolean available() { return session != null; }
    public static String modelId(FoliaModelManager.Kind kind) {
        return "folia-" + kind.name().toLowerCase(Locale.ROOT);
    }

    private static List<Path> targets(String id) {
        return switch (id) {
            case "fonts" -> List.of(FontAssetDownload.cachedFile("notosanskr_regular.ttf").toPath(),
                    FontAssetDownload.cachedFile("notosanskr_bold.ttf").toPath());
            case "closure" -> List.of(ClosureCompilerDownload.cachedFile().toPath());
            case "zstd" -> List.of(ZstdNativeDownload.cachedFile().toPath());
            case "qishui" -> List.of(ComponentStorage.backend().toPath());
            default -> {
                for (var kind : FoliaModelManager.Kind.values()) {
                    if (modelId(kind).equals(id) && FoliaModelManager.directory().equals(FoliaModelManager.defaultDirectory()))
                        yield List.of(FoliaModelManager.path(kind).toPath());
                }
                yield List.of();
            }
        };
    }

    static boolean removable(String id) {
        if (!available()) return false;
        List<Path> files = targets(id);
        if (files.isEmpty()) return false;
        if (id.equals("qishui")) return Files.isRegularFile(files.get(0).resolve("pack.files.txt"), LinkOption.NOFOLLOW_LINKS);
        if (id.endsWith("runtime")) return Files.isRegularFile(files.get(0).resolve(".mp-files"), LinkOption.NOFOLLOW_LINKS);
        return true;
    }

    static synchronized void begin() {
        if (session != null) return;
        try {
            Files.createDirectories(STATE);
            if (!STATE.toRealPath().equals(STATE)) throw new IOException("Unsafe state directory");
            try (var lease = CacheGuard.writer(STATE, KEY)) {
                var ids = new ArrayList<>(List.of("closure","fonts","zstd","qishui"));
                for (var kind : FoliaModelManager.Kind.values()) ids.add(modelId(kind));
                for (String id : ids) {
                    Path marker = STATE.resolve(id + ".disabled");
                    if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) continue;
                    disabled.add(id);
                    if (Files.exists(STATE.resolve(id + ".pending"))) pending.add(id);
                }
                if (!pending.isEmpty()) CacheGuard.unused(STATE, KEY, () -> {
                    for (String id : Set.copyOf(pending)) {
                        try {
                            List<Path> files = targets(id);
                            if (files.isEmpty()) continue;
                            Path request = STATE.resolve(id + ".pending");
                            if (!Files.isRegularFile(request, LinkOption.NOFOLLOW_LINKS) || Files.size(request) > 8192) continue;
                            String saved = Files.readString(request);
                            if (!saved.equals("1") && !saved.equals(scope(files))) continue;
                            for (Path target : files) remove(target.toAbsolutePath().normalize(), id);
                            Files.deleteIfExists(STATE.resolve(id + ".pending"));
                            pending.remove(id);
                        } catch (IOException | RuntimeException locked) {
                            System.err.println("[Music] Component removal deferred: " + id);
                        }
                    }
                    return true;
                });
                session = CacheGuard.pin(STATE, KEY);
            }
        } catch (IOException | RuntimeException blocked) {
            System.err.println("[Music] Component maintenance unavailable");
        }
    }

    static void remove(Path path, String id) throws IOException {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return;
        if (!path.toRealPath().equals(path)) throw new IOException("Linked component");
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.delete(path);
            return;
        }
        // Only the managed installation tree. Never recurse through user-selected model folders.
        Path manifest = path.resolve(id.equals("qishui") ? "pack.files.txt" : ".mp-files");
        if (!Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) throw new IOException("No installation receipt");
        List<String> entries = new ArrayList<>(Files.readAllLines(manifest));
        if (id.equals("qishui")) entries.addAll(List.of("server-memory-v1.mjs", "pack.version"));
        List<Path> validated = new ArrayList<>();
        for (String entry : entries) {
            if (entry.isBlank()) continue;
            Path file = path.resolve(entry).normalize();
            if (!file.startsWith(path) || file.equals(path) || file.equals(manifest)) throw new IOException("Invalid receipt");
            if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) continue;
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file))
                throw new IOException("Unsafe component file");
            validated.add(file);
        }
        for (Path file : validated) Files.deleteIfExists(file);
        Files.deleteIfExists(manifest);
    }

    /** Preserve an existing installation until the staged one has been fully checked. */
    public static void installRuntime(Path staged, Path target) throws IOException {
        if (!staged.getParent().equals(target.getParent()) || Files.isSymbolicLink(staged)
                || Files.isSymbolicLink(target) || !Files.isRegularFile(staged.resolve(".mp-files"), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid runtime staging directory");
        Path previous = target.resolveSibling("." + target.getFileName() + ".previous-" + UUID.randomUUID());
        boolean replacing = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
        if (replacing) Files.move(target, previous);
        try {
            Files.move(staged, target);
        } catch (IOException failure) {
            if (replacing) {
                try { Files.move(previous, target); }
                catch (IOException restore) { failure.addSuppressed(restore); }
            }
            throw failure;
        }
        if (replacing && Files.isRegularFile(previous.resolve(".mp-files"), LinkOption.NOFOLLOW_LINKS)) {
            try { remove(previous, "folia-runtime"); }
            catch (IOException deferred) { System.err.println("[Music] Previous runtime retained"); }
        }
    }

    public static void recordRuntime(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            List<String> files = paths.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .map(p -> root.relativize(p).toString()).toList();
            Files.write(root.resolve(".mp-files"), files, StandardOpenOption.CREATE_NEW);
        }
    }

    public static synchronized int scheduleModels() throws IOException {
        int count = 0;
        for (var kind : FoliaModelManager.Kind.values()) {
            String id = modelId(kind);
            if (disabled(id) || !removable(id) || !FoliaModelManager.path(kind).exists()) continue;
            toggle(id);
            count++;
        }
        return count;
    }

    private static String scope(List<Path> paths) {
        return paths.stream().map(p -> p.toAbsolutePath().normalize().toString())
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    static synchronized void toggle(String id) throws IOException {
        if (!disabled(id) && !removable(id)) throw new IOException("Component is managed externally");
        try (var lease = CacheGuard.writer(STATE, KEY)) {
            Path request = STATE.resolve(id + ".pending");
            Path off = STATE.resolve(id + ".disabled");
            if (disabled.contains(id)) {
                Files.deleteIfExists(request);
                Files.deleteIfExists(off);
                disabled.remove(id);
                pending.remove(id);
            } else {
                Files.writeString(off, "1", StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
                Files.writeString(request, scope(targets(id)), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
                pending.add(id);
                disabled.add(id);
            }
        }
    }
}
