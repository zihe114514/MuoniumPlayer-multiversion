package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.dto.Artist;
import com.muoniumplayer.core.ncm.music.dto.Music;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** One page snapshot. Search results always contain original playlist positions, including duplicates. */
final class PlaylistSearchIndex {
    private final List<Music> songs;
    private final Locale locale = Locale.getDefault();
    private String[][] fields;
    private int[] matches;
    private int count;
    private String query = "";
    private int prepared;

    PlaylistSearchIndex(List<Music> songs) {
        this.songs = songs;
        count = songs.size();
    }

    int size() { return count; }

    int original(int row) {
        return query.isEmpty() ? row : matches[row];
    }

    int rowOf(int source) {
        if (source < 0 || source >= songs.size()) return -1;
        if (query.isEmpty()) return source;
        int row = Arrays.binarySearch(matches, 0, count, source);
        return row >= 0 ? row : -1;
    }

    /** Amortize initial normalization while the search field has focus. */
    void prepare(int budget) {
        if (prepared >= songs.size()) return;
        if (fields == null) fields = new String[songs.size()][];
        int end = prepared + Math.min(budget, songs.size() - prepared);
        while (prepared < end) {
            fields[prepared] = fieldsFor(songs.get(prepared), locale);
            prepared++;
        }
    }

    boolean filter(String text) {
        String next = text == null ? "" : text.trim().toLowerCase(locale);
        if (next.equals(query)) return false;
        if (next.isEmpty()) {
            count = songs.size();
        } else if (!songs.isEmpty()) {
            prepare(songs.size());
            if (matches == null) matches = new int[songs.size()];
            boolean narrow = !query.isEmpty() && next.contains(query);
            int limit = narrow ? count : songs.size();
            int found = 0;
            for (int i = 0; i < limit; i++) {
                int source = narrow ? matches[i] : i;
                for (String value : fields[source]) {
                    if (value.contains(next)) {
                        matches[found++] = source;
                        break;
                    }
                }
            }
            count = found;
        }
        query = next;
        return true;
    }

    private static String[] fieldsFor(Music music, Locale locale) {
        List<Artist> artists = music.getArtists();
        int n = artists == null ? 0 : artists.size();
        String[] values = new String[3 + n];
        values[0] = lower(music.getName(), locale);
        values[1] = lower(music.getTranslatedNames(), locale);
        values[2] = music.getAlbum() == null ? "" : lower(music.getAlbum().getName(), locale);
        for (int i = 0; i < n; i++) {
            Artist artist = artists.get(i);
            values[i + 3] = artist == null ? "" : lower(artist.getName(), locale);
        }
        return values;
    }

    private static String lower(String s, Locale locale) {
        return s == null ? "" : s.toLowerCase(locale);
    }
}
