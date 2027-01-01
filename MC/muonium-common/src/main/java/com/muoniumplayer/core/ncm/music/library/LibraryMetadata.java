package com.muoniumplayer.core.ncm.music.library;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.switching.TrackMatching;
import com.muoniumplayer.core.settings.JsonConfigStorage;
import com.muoniumplayer.core.settings.UserStorage;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

import static com.muoniumplayer.core.ncm.music.library.LibraryIndex.*;

/** User-confirmed label corrections are separate from audio tags and playback identity. */
public final class LibraryMetadata {
    private static final Pattern PATH = Pattern.compile("(?i)(?:[a-z]:[/\\\\]|file:|[/\\\\]{2}|(?:^|\\s)[/\\\\]|[\\r\\n])");
    private final Gson gson = new Gson();
    private File file;
    private volatile Map<String, Details> choices = Map.of();
    private String error = "";

    public record Details(String title, String artist, String album, long duration) {
        public Details {
            title = clean(title);
            artist = clean(artist);
            album = clean(album);
            duration = Math.max(0, duration);
        }

        private static String clean(String value) {
            if (value == null || value.equalsIgnoreCase("Unknown")) return "";
            return value.substring(0, Math.min(value.length(), 512)).replaceAll("\\p{Cntrl}", " ").strip();
        }

        public Track apply(Track local) {
            String filename = local.path().getFileName().toString();
            int dot = filename.lastIndexOf('.');
            boolean fallback = dot > 0 && filename.substring(0, dot).equalsIgnoreCase(local.title());
            return new Track(local.path(), local.size(), local.modified(), local.added(),
                    fallback && !title.isBlank() ? title : local.title(),
                    local.artist().isBlank() || "Unknown".equalsIgnoreCase(local.artist()) ? artist : local.artist(),
                    local.album().isBlank() ? album : local.album(),
                    local.duration() > 0 ? local.duration() : duration, local.available(),
                    local.key(), local.sample(), local.fileKey(), local.embedded(), local.sidecars());
        }
    }

    public static String keyword(Track track) {
        String value = TrackMatching.searchQuery(track.title(),
                "Unknown".equalsIgnoreCase(track.artist()) ? "" : track.artist());
        return safeKeyword(value) ? value : safeKeyword(track.title()) ? track.title() : "";
    }

    public static boolean safeKeyword(String value) {
        return value != null && !value.isBlank() && value.length() <= 160 && !PATH.matcher(value).find()
                && !value.contains("\\") && !value.contains("/");
    }

    public static List<Details> candidates(Track local, List<Music> results) {
        Map<Details, Double> scores = new LinkedHashMap<>();
        for (Music result : results) {
            if (result == null || result.isLocal()) continue;
            Details details = new Details(result.getName(), result.getArtistsName(),
                    result.getAlbum() == null ? "" : result.getAlbum().getName(), result.getDuration());
            if (details.title.isBlank() || details.apply(local).equals(local)) continue;
            double score = TrackMatching.acceptanceScore(local.title(), local.artist(), local.duration(),
                    details.title, details.artist, details.duration);
            scores.putIfAbsent(details, score);
        }
        return scores.entrySet().stream().sorted(Map.Entry.<Details, Double>comparingByValue().reversed())
                .limit(20).map(Map.Entry::getKey).toList();
    }

    void load() {
        try {
            File target = UserStorage.file("userdata", "library_metadata.json");
            if (target.isFile()) {
                Map<String, Details> entries = new HashMap<>();
                for (var entry : JsonConfigStorage.readObject(target, gson).entrySet())
                    entries.put(entry.getKey(), gson.fromJson(entry.getValue(), Details.class));
                choices = Map.copyOf(entries);
            }
            file = target;
        } catch (IOException | RuntimeException failure) {
            error = "补全记录读取失败 · " + failure.getMessage();
        }
    }

    boolean contains(String key) { return choices.containsKey(key); }

    void update(String key, Details details) throws IOException {
        if (file == null) throw new IOException(error);
        var next = new HashMap<>(choices);
        if (details == null) next.remove(key);
        else next.put(key, details);
        JsonObject data = new JsonObject();
        next.forEach((id, value) -> data.add(id, gson.toJsonTree(value)));
        JsonConfigStorage.writeObject(file, gson, data);
        choices = Map.copyOf(next);
    }

    Snapshot apply(Snapshot raw) {
        if (choices.isEmpty()) return raw;
        List<Track> tracks = new ArrayList<>(raw.tracks().size());
        for (Track track : raw.tracks()) {
            Details selected = choices.get(track.key());
            tracks.add(selected == null ? track : selected.apply(track));
        }
        return new Snapshot(raw.sources(), tracks);
    }
}
