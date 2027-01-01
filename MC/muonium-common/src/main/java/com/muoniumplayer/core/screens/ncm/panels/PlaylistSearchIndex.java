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
    private int[] order;
    private int[] rank;

    enum Sort {
        ORIGINAL("原始顺序"), REVERSE("倒序"), NAME("按歌名"), DURATION("按时长");
        final String label;
        Sort(String label) { this.label = label; }
    }

    /** 排序只改变可见行映射，保留真实歌单的下标、重复曲目和播放上下文。 */
    void sort(Sort sort) {
        order = rank = null;
        if (sort == Sort.ORIGINAL) return;
        int size = songs.size();
        order = new int[size];
        rank = new int[size];
        if (sort == Sort.REVERSE) {
            for (int i = 0; i < size; i++) order[i] = size - 1 - i;
        } else {
            Integer[] indices = new Integer[size];
            for (int i = 0; i < size; i++) indices[i] = i;
            if (sort == Sort.NAME) {
                Arrays.sort(indices, java.util.Comparator.comparing(i -> songs.get(i).getName(),
                        java.util.Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
            } else {
                Arrays.sort(indices, java.util.Comparator.comparingLong(i -> songs.get(i).getDuration()));
            }
            for (int i = 0; i < size; i++) order[i] = indices[i];
        }
        for (int i = 0; i < size; i++) rank[order[i]] = i;
    }

    PlaylistSearchIndex(List<Music> songs) {
        this.songs = songs;
        count = songs.size();
    }

    // Share only completed immutable field tables and permutations across worker requests.
    PlaylistSearchIndex derive(Sort prior, Sort requested, String text) {
        PlaylistSearchIndex next = new PlaylistSearchIndex(songs);
        if (prepared == songs.size() && locale.equals(next.locale)) {
            next.fields = fields;
            next.prepared = prepared;
        }
        if (prior == requested) {
            next.order = order;
            next.rank = rank;
        } else next.sort(requested);
        next.filter(text);
        return next;
    }

    int size() { return count; }

    int original(int row) {
        int position = query.isEmpty() ? row : matches[row];
        return order == null ? position : order[position];
    }

    int rowOf(int source) {
        if (source < 0 || source >= songs.size()) return -1;
        if (rank != null) source = rank[source];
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
                int position = narrow ? matches[i] : i;
                int source = order == null ? position : order[position];
                for (String value : fields[source]) {
                    if (value.contains(next)) {
                        matches[found++] = position;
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
