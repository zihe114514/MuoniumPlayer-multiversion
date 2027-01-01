package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.library.LocalMusicLibrary;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.utils.Location;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/** Dedicated 96px thumbnails. The render thread owns the LRU and all texture operations. */
final class LibraryCovers {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Muonium-Thumbnail");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final Set<Location> pending = new HashSet<>();
    private static final Map<Location, Boolean> cache = new LinkedHashMap<>(256, .75f, true);

    private static long generation;

    static Location location(Music song) {
        return song.isLocal() ? Location.of("muonium/textures/library/" + song.getStableKey() + "/thumb.png")
                : song.getSmallCoverLocation();
    }

    static boolean request(Music music, Location location) {
        Boolean hit = cache.get(location);
        if (hit != null && (!hit || TextureManager.getInstance().getTexture(location) != null)) return true;
        if (pending.contains(location)) return true;
        if (pending.size() >= 24) return false;
        pending.add(location);
        long ticket = generation;
        worker.execute(() -> {
            BufferedImage image = decode(music);
            Textures.enqueueUpload(() -> {
                try {
                    if (ticket != generation) return;
                    if (image != null && TextureManager.getInstance().getTexture(location) == null)
                        Textures.loadTexture(location, image, true, true);
                    cache.put(location, image != null);
                    if (cache.size() > 192) {
                        Location eldest = cache.keySet().iterator().next();
                        if (cache.remove(eldest)) TextureManager.getInstance().deleteTexture(eldest);
                    }
                } finally {
                    pending.remove(location);
                    if (image != null) image.flush();
                }
            });
        });
        return true;
    }

    private static Object index, attachments;

    static void sync(Object snapshot, Object choices) {
        if (index == snapshot && attachments == choices) return;
        attachments = choices;
        index = snapshot;
        generation++;
        for (var entry : cache.entrySet()) {
            if (entry.getValue()) TextureManager.getInstance().deleteTexture(entry.getKey());
        }
        cache.clear();
    }

    private static BufferedImage decode(Music music) {
        try {
            byte[] bytes = LocalMusicLibrary.coverBytes(music);
            if (bytes == null) return null;
            try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(stream);
                if (!readers.hasNext()) return null;
                var reader = readers.next();
                try {
                    reader.setInput(stream, true, true);
                    int size = Math.max(reader.getWidth(0), reader.getHeight(0));
                    if (size <= 0 || size > 32768) return null;
                    int step = (size + 95) / 96;
                    var params = reader.getDefaultReadParam();
                    params.setSourceSubsampling(step, step, 0, 0);
                    return reader.read(0, params);
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | RuntimeException malformedImage) {
            return null;
        }
    }
}
