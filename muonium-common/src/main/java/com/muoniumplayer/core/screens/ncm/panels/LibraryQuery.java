package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.library.LibraryIndex.*;
import com.muoniumplayer.core.ncm.music.library.SmartPlaylist;
import com.muoniumplayer.core.ncm.music.library.MusicLibrary;
import com.muoniumplayer.core.ncm.music.library.LocalPlaylistStore;
import com.muoniumplayer.core.ncm.music.library.ImportedPlaylistStore;

import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/** Pure category queries over a committed index, executed away from the render thread. */
record LibraryQuery(Tab tab, Group group, String text, Order order, Filter filter, int page) {
    static final int PAGE = 1000;
    private static final Pattern ARTISTS = Pattern.compile("\\s*[、,;/]\\s*");

    enum Tab {
        HOME("概览"), SONGS("歌曲"), ALBUMS("专辑"), ARTISTS("艺术家"),
        LISTS("歌单"), SMART("智能"), FOLDERS("文件夹"), STARS("收藏"), TOOLS("维护");
        final String label;
        Tab(String label) { this.label = label; }
    }

    enum Order {
        NEW("最近添加", Comparator.comparingLong(Track::added).reversed()),
        TITLE("歌曲名称", Comparator.comparing(Track::title, String.CASE_INSENSITIVE_ORDER)),
        ARTIST("艺术家", Comparator.comparing(Track::artist, String.CASE_INSENSITIVE_ORDER)),
        ALBUM("专辑", Comparator.comparing(Track::album, String.CASE_INSENSITIVE_ORDER)),
        LENGTH("时长", Comparator.comparingLong(Track::duration).reversed()),
        SIZE("文件大小", Comparator.comparingLong(Track::size).reversed()),
        PATH("文件路径", Comparator.comparing(Track::path));

        final String label;
        final Comparator<Track> comparator;
        Order(String label, Comparator<Track> comparator) {
            this.label = label;
            this.comparator = comparator.thenComparing(Track::path);
        }
    }

    enum Filter {
        ALL("全部"), AVAILABLE("可用"), MISSING("失效"), STARRED("已收藏"), FLAC("FLAC"), MP3("MP3"),
        NO_ART("缺封面"), NO_LYRICS("缺歌词");
        final String label;
        Filter(String label) { this.label = label; }

        boolean accepts(Track t, Set<String> stars) {
            return switch (this) {
                case ALL -> true;
                case AVAILABLE -> t.available();
                case MISSING -> !t.available();
                case NO_ART -> t.available() && !t.hasCover();
                case NO_LYRICS -> t.available() && !t.hasLyrics();
                case STARRED -> stars.contains(t.key());
                case FLAC, MP3 -> t.path().toString().toUpperCase(Locale.ROOT).endsWith("." + label);
            };
        }
    }

    record Group(Tab kind, String title, String detail, Source source, PlayList playlist,
                 SmartPlaylist rule, LibraryCatalog.Action action, Filter category, Set<String> members) {
        Group(Tab kind, String title, String detail, Source source, PlayList playlist) {
            this(kind, title, detail, source, playlist, null, null, null, null);
        }

        Group(Tab kind, String title, String detail, SmartPlaylist rule, LibraryCatalog.Action action, Filter filter) {
            this(kind, title, detail, null, null, rule, action, filter, null);
        }

        boolean managed() { return source != null && !detail.equals("所在目录"); }
    }
    record Row(Group group, int count, Track sample) {}
    record Result(List<Row> rows, List<Music> songs, int total, int page, int missing) {}

    boolean songs() {
        return group != null || tab == Tab.SONGS || tab == Tab.STARS || tab == Tab.HOME;
    }

    Result run(Snapshot snapshot, Set<String> stars) {
        if (tab == Tab.LISTS) {
            List<Row> rows = new ArrayList<>();
            addLists(rows, LocalPlaylistStore.list(), "自建");
            addLists(rows, ImportedPlaylistStore.list(), "链接导入");
            return new Result(rows, List.of(), rows.size(), 0, 0);
        }
        if (tab == Tab.TOOLS && group == null)
            return LibraryCatalog.maintenance(snapshot, MusicLibrary.instance().duplicates(), text);
        if (tab == Tab.SMART) {
            var rules = MusicLibrary.instance().rules();
            var context = new SmartPlaylist.Context(stars, rules.plays(), System.currentTimeMillis());
            if (group != null) return select(snapshot, stars, context);
            List<Row> rows = new ArrayList<>();
            LibraryCatalog.smart(rows, snapshot, context, rules.custom(), text);
            return new Result(rows, List.of(), rows.size(), 0, 0);
        }
        return select(snapshot, stars);
    }

    private void addLists(List<Row> rows, List<PlayList> playlists, String kind) {
        for (PlayList list : playlists) {
            String name = Objects.toString(list.getName(), "");
            if (matches(name)) rows.add(new Row(new Group(Tab.LISTS, name, kind, null, list), list.getCount(), null));
        }
    }

    Result select(Snapshot snapshot, Set<String> stars) {
        return select(snapshot, stars, new SmartPlaylist.Context(stars, Map.of(), System.currentTimeMillis()));
    }

    Result select(Snapshot snapshot, Set<String> stars, SmartPlaylist.Context context) {
        if (!songs()) return groups(snapshot);
        List<Track> selected = sortedTracks(snapshot, stars, context);
        int missing = (int) selected.stream().filter(t -> !t.available()).count();
        int total = selected.size();
        int current = tab == Tab.HOME ? 0 : Math.min(page, Math.max(0, (total - 1) / PAGE));
        int start = current * PAGE;
        List<Music> music = new ArrayList<>();
        for (Track track : selected.subList(start, Math.min(total, start + (tab == Tab.HOME ? 30 : PAGE)))) {
            music.add(track.music());
        }
        return new Result(List.of(), music, total, current, missing);
    }

    List<Music> exportSongs(Snapshot snapshot, SmartPlaylist.Context context) {
        if (!songs()) throw new IllegalStateException("请选择要导出的歌曲列表");
        List<Track> tracks = sortedTracks(snapshot, context.stars(), context);
        return new AbstractList<>() {
            @Override public Music get(int index) { return tracks.get(index).music(); }
            @Override public int size() { return tracks.size(); }
        };
    }

    private List<Track> sortedTracks(Snapshot snapshot, Set<String> stars, SmartPlaylist.Context context) {
        SmartPlaylist rule = group == null ? null : group.rule;
        List<Track> selected = new ArrayList<>();
        for (Track track : snapshot.tracks()) {
            if (tab == Tab.STARS && !stars.contains(track.key())) continue;
            if (!filter.accepts(track, stars) || !belongs(track)) continue;
            if (rule != null && !rule.matches(track, context)) continue;
            if (group != null && group.members != null && !group.members.contains(track.key())) continue;
            if (group != null && group.category != null && !group.category.accepts(track, stars)) continue;
            if (!(matches(track.title()) || matches(track.artist()) || matches(track.album())
                    || matches(track.path().toString()))) continue;
            selected.add(track);
        }
        selected.sort(rule == null ? order.comparator : rule.comparator(context));
        if (rule != null && rule.limit() > 0 && selected.size() > rule.limit()) {
            selected = selected.subList(0, rule.limit());
        }
        return selected;
    }

    private Result groups(Snapshot snapshot) {
        Map<Group, Row> groups = new LinkedHashMap<>();
        List<Group> managed = new ArrayList<>();
        Set<Path> managedFolders = new HashSet<>();
        Map<Path, Group> singles = new HashMap<>();
        if (tab == Tab.FOLDERS && group == null) {
            for (Source root : snapshot.sources()) {
                if (!matches(root.path().toString())) continue;
                Group folder = folder(root);
                groups.put(folder, new Row(folder, 0, null));
                if (root.single()) singles.put(root.path(), folder);
                else {
                    managed.add(folder);
                    if (!root.recursive()) managedFolders.add(root.path());
                }
            }
        }
        for (Track track : snapshot.tracks()) {
            if (tab == Tab.ALBUMS) {
                if (matches(track.album()) || matches(track.artist())) count(groups, album(track), track);
            } else if (tab == Tab.ARTISTS) {
                for (String artist : artists(track))
                    if (matches(artist)) count(groups, new Group(tab, artist, "艺术家", null, null), track);
            } else if (tab == Tab.FOLDERS) {
                Group single = singles.get(track.path());
                if (single != null) count(groups, single, track);
                for (Group root : managed) if (root.source.owns(track.path())) count(groups, root, track);
                Path parent = track.path().getParent();
                if (parent != null && !managedFolders.contains(parent) && matches(parent.toString())) {
                    Group dir = new Group(tab, parent.toString(), "所在目录", new Source(parent, false, false), null);
                    count(groups, dir, track);
                }
            }
        }
        List<Row> rows = new ArrayList<>(groups.values());
        rows.sort(Comparator.comparing((Row row) -> row.group.source != null && !row.group.managed())
                .thenComparing(row -> row.group.title, String.CASE_INSENSITIVE_ORDER));
        return new Result(rows, List.of(), rows.size(), 0, 0);
    }

    private boolean matches(String value) {
        return text.isEmpty() || value.toLowerCase(Locale.ROOT).contains(text);
    }

    private static Group folder(Source root) {
        return new Group(Tab.FOLDERS, root.path().toString(),
                root.single() ? "单独导入" : root.recursive() ? "含子目录" : "仅此目录", root, null);
    }

    private boolean belongs(Track t) {
        if (group == null) return true;
        return switch (tab) {
            case FOLDERS -> group.source.owns(t.path());
            case ALBUMS -> group.equals(album(t));
            case ARTISTS -> artists(t).contains(group.title);
            default -> true;
        };
    }

    private static Set<String> artists(Track t) {
        if (t.artist().isBlank()) return Set.of("Unknown");
        Set<String> names = new LinkedHashSet<>(Arrays.asList(ARTISTS.split(t.artist().trim())));
        names.remove("");
        return names;
    }

    private static Group album(Track t) {
        return new Group(Tab.ALBUMS, t.album().isBlank() ? "未知专辑" : t.album(),
                t.album().isBlank() ? t.path().getParent().toString() : t.artist(), null, null);
    }

    private static void count(Map<Group, Row> groups, Group group, Track track) {
        Row old = groups.get(group);
        groups.put(group, old == null ? new Row(group, 1, track) : new Row(group, old.count + 1, old.sample));
    }
}
