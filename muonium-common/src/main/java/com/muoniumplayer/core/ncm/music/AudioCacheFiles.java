package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.settings.ConfigPaths;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Managed audio-cache paths and explicit group invalidation; local music is always read-only. */
final class AudioCacheFiles {
    private AudioCacheFiles() {}

    private static final Pattern TRACK = Pattern.compile("[a-z0-9_]+_[0-9]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private record Slot(File directory, String key, String reported) {}
    private record Hint(String type, long modified) {}
    // Hints never prove a hit: validate the actual file every time, and never cache a miss.
    private static final Map<Slot, Hint> TYPES = new LinkedHashMap<>(256, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Slot, Hint> eldest) {
            return size() > 256;
        }
    };

    static File getDecodedWavFile(File source) {
        File parent = source.getAbsoluteFile().getParentFile();
        String name = source.getName() + ".native-f32.decoded.wav";
        if (!isManagedCacheDirectory(parent)) {
            return new File(new File(ConfigPaths.DECODED_WAV_DIR, stableSidecarKey(source)), name);
        }
        return new File(parent, name);
    }

    private static boolean isManagedCacheDirectory(File directory) {
        if (directory == null) return false;
        try {
            return directory.getCanonicalFile().toPath().startsWith(ConfigPaths.CACHE_DIR.getCanonicalFile().toPath());
        } catch (IOException failure) {
            return false;
        }
    }
    static boolean isManagedCacheFile(File file) {
        if (file == null) return false;
        try {
            return isManagedCacheDirectory(file.getCanonicalFile().getParentFile());
        } catch (IOException failure) { return false; }
    }
    private static String stableSidecarKey(File source) {
        try {
            byte[] identity = source.getCanonicalPath().getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity));
        } catch (IOException failure) {
            throw new IllegalStateException("Unable to resolve audio cache identity", failure);
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static boolean isReusableDecodedWav(File source, File decoded) {
        return NativeAudioPreparation.isReusable(source, decoded);
    }

    static boolean isReusableDecodedWavFast(File source, File decoded) {
        return NativeAudioPreparation.isReusableFast(source, decoded);
    }

    /** Keep the stable key before the first dot for eviction, sidecars and quality changes. */
    static String namedKey(File directory, String key, String stableKey, String name) {
        if (!TRACK.matcher(stableKey).matches()) return key;
        String stored = MediaCache.title(directory.toPath().toAbsolutePath().getParent(), stableKey);
        return readableKey(key, stored.equals(stableKey) ? name : stored);
    }

    static String readableKey(String key, String name) {
        if (name == null || name.isBlank()) return key;
        StringBuilder title = new StringBuilder();
        name.codePoints().limit(38).forEach(cp -> {
            if (Character.isISOControl(cp) || "<>:\"/\\|?*.【】".indexOf(cp) >= 0) title.append(' ');
            else title.appendCodePoint(cp);
        });
        String clean = SPACES.matcher(title.toString().strip()).replaceAll(" ");
        return clean.isBlank() ? key : key + ".【" + clean + "】";
    }

    static File findCachedAudioFile(File directory, String key, String reportedType, String namedKey) {
        File hit = findCachedAudioFile(directory, namedKey, reportedType);
        return hit != null || namedKey.equals(key) ? hit : findCachedAudioFile(directory, key, reportedType);
    }

    static File findCachedAudioFile(File directory, String key, String reportedType) {
        String reported = AudioContainerSupport.normalizeReportedContainer(reportedType);
        Slot slot = new Slot(directory, key, reported);
        long modified = directory.lastModified();
        Hint prior;
        synchronized (TYPES) { prior = TYPES.get(slot); }
        String hint = prior != null && modified != 0 && prior.modified == modified ? prior.type : null;
        File hit = reported == null ? null : candidate(directory, key, reported);
        if (hit == null && hint != null && !hint.equals(reported)) hit = candidate(directory, key, hint);
        if (hit == null) {
            for (String type : AudioContainerSupport.getSupportedContainers()) {
                if (type.equals(reported) || type.equals(hint)) continue;
                hit = candidate(directory, key, type);
                if (hit != null) break;
            }
        }
        synchronized (TYPES) {
            if (hit != null) TYPES.put(slot, new Hint(PlaybackFiles.audioFileExtension(hit.getName()), modified));
            else TYPES.remove(slot);
        }
        return hit;
    }

    private static File candidate(File directory, String key, String type) {
        File candidate = new File(directory, key + "." + type);
        if (!candidate.isFile() || Files.isSymbolicLink(candidate.toPath())) return null;
        if (isReusableDecodedWavFast(candidate, getDecodedWavFile(candidate))) return candidate;
        String actual = AudioContainerSupport.detectContainer(candidate);
        if (!AudioContainerSupport.isSupportedContainer(actual)) return null;
        File normalized = new File(directory, key + "." + actual);
        if (candidate.equals(normalized)) return candidate;
        if (Files.isSymbolicLink(normalized.toPath())) return null;
        if (normalized.isFile() && actual.equals(AudioContainerSupport.detectContainer(normalized))) return normalized;
        moveCacheFile(candidate, normalized);
        return normalized;
    }

    /** Explicit retry / rejected preview invalidates raw source and all products of this managed key. */
    static void invalidateCacheKey(File directory, String key) {
        invalidateCacheKey(directory, key, null);
    }

    static void invalidateCacheKey(File directory, String key, File keep) {
        if (!isManagedCacheDirectory(directory) || key == null || key.isEmpty()
                || key.indexOf('/') >= 0 || key.indexOf('\\') >= 0) return;
        java.util.function.BooleanSupplier invalidate = () -> {
            invalidateFiles(directory, key, keep);
            return true;
        };
        String group = CacheGuard.key(new File(directory, key + ".raw").toPath());
        if (keep != null) CacheGuard.unused(ConfigPaths.CACHE_DIR.toPath(), group, invalidate);
        else CacheGuard.exclusive(ConfigPaths.CACHE_DIR.toPath(), group, invalidate);
    }

    private static void invalidateFiles(File directory, String key, File keep) {
        File[] files = directory.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (!file.equals(keep) && file.isFile()
                    && file.getName().startsWith(key + ".") && isManagedCacheFile(file)) {
                try { Files.deleteIfExists(file.toPath()); }
                catch (IOException failure) {
                    throw new IllegalStateException("Unable to invalidate rejected audio cache: " + file.getName(), failure);
                }
            }
        }
    }

    static void invalidatePlayableAudio(File playable) {
        if (!isManagedCacheFile(playable)) return;
        File original = NativeAudioPreparation.originalSource(playable);
        if (original != null && !isManagedCacheFile(original)) {
            // A local user's source is never removed, even when its decoded copy is rejected.
            CacheGuard.delete(ConfigPaths.CACHE_DIR.toPath(), playable.toPath());
            return;
        }
        File parent = playable.getAbsoluteFile().getParentFile();
        String name = playable.getName();
        int dot = name.indexOf('.');
        if (dot > 0) invalidateCacheKey(parent, name.substring(0, dot));
    }

    static void moveCacheFile(File source, File destination) {
        try {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new IllegalStateException("Unable to finalize music cache file: " + source.getName(), failure);
        }
    }
}
