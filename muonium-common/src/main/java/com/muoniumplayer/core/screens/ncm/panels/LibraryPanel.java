package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.library.*;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.screens.ncm.*;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.*;

import static com.muoniumplayer.core.screens.ncm.SPlayerButton.Variant.*;
import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;
import static com.muoniumplayer.core.screens.ncm.panels.DropdownMenu.Item;
import static com.muoniumplayer.core.screens.ncm.panels.LibraryQuery.*;

public final class LibraryPanel extends NCMPanel {
    private final MusicLibrary library = MusicLibrary.instance();
    private final DropdownMenu menu = new DropdownMenu();
    private final SmartPlaylistEditor editor = new SmartPlaylistEditor(menu, () -> change(Tab.SMART, null));
    private List<SmartPlaylist> custom;
    private Map<String, SmartPlaylist.Listen> plays;
    private LibraryFiles.Duplicates duplicates;
    private Object choices;
    private final PanelItemEntrance.RevealQueue reveal = new PanelItemEntrance.RevealQueue();
    private final PlaylistViewport tracks = new PlaylistViewport(reveal, this::song);
    private final LibraryRows rows = new LibraryRows(this::open, this::actions, menu);
    private final SPlayerSearchField search = new SPlayerSearchField();
    private final List<SPlayerButton> tabs = new ArrayList<>();
    private final SPlayerButton[] overview = {
            new SPlayerButton(() -> SPlayerIcons.MUSIC, () -> library.snapshot().tracks().size() + " 首歌曲", SECONDARY),
            new SPlayerButton(() -> SPlayerIcons.HEART, () -> library.favorites().size() + " 项收藏", SECONDARY),
            new SPlayerButton(() -> SPlayerIcons.FOLDER, () -> library.snapshot().sources().size() + " 个来源", SECONDARY)
    };
    private final SPlayerButton add = SPlayerButton.pill(SPlayerIcons.PLUS, "添加", PRIMARY);
    private final SPlayerButton sort = SPlayerButton.icon(SPlayerIcons.SLIDERS, SECONDARY);
    private final SPlayerButton createRule = SPlayerButton.pill(SPlayerIcons.PLUS, "新建智能歌单", SECONDARY);
    private final SPlayerButton scan = SPlayerButton.icon(SPlayerIcons.REFRESH, SECONDARY);
    private final SPlayerButton back = SPlayerButton.icon(SPlayerIcons.CHEVRON_LEFT, GHOST);
    private final SPlayerButton prev = SPlayerButton.icon(SPlayerIcons.CHEVRON_LEFT, SECONDARY);
    private final SPlayerButton next = SPlayerButton.icon(SPlayerIcons.CHEVRON_RIGHT, SECONDARY);
    private final SPlayerButton play = SPlayerButton.icon(SPlayerIcons.PLAY, SECONDARY);
    private final Map<Tab, Double> offsets = new EnumMap<>(Tab.class);
    private final Map<Tab, String> searches = new EnumMap<>(Tab.class);
    private Tab tab = Tab.HOME;
    private Group group;
    private Filter filter = Filter.ALL;
    private Order order = Order.NEW;
    private int page;
    private Result result;
    private final TrackBatch batch = new TrackBatch(null);
    private final SPlayerButton select = SPlayerButton.icon(SPlayerIcons.CHECK_SQUARE, SECONDARY)
            .active(batch::isActive).primaryTint(true);
    private PlayList playlist;
    private LibraryIndex.Snapshot seen;
    private Set<String> starred;
    private long revision, due, playlistRevision;
    private final SPlayerButton export = SPlayerButton.icon(SPlayerIcons.LIST_MUSIC, SECONDARY);
    private boolean running, dirty, active;
    private String error;
    private double offset;

    @Override public void onInit() {
        setNavigationKey("nav:library");
        getChildren().clear();
        tabs.clear();
        addChild(tracks, rows, search, add, sort, scan, back, prev, next, play, select);
        addChild(overview);
        overview[0].onPrimaryClick(() -> change(Tab.SONGS, null));
        overview[1].onPrimaryClick(() -> change(Tab.STARS, null));
        overview[2].onPrimaryClick(() -> change(Tab.FOLDERS, null));
        tracks.setSpacing(0).setUniformVerticalItemHeight(30);
        for (Tab target : Tab.values()) {
            SPlayerButton button = new SPlayerButton(null, () -> target.label, GHOST)
                    .active(() -> tab == target).primaryTint(true);
            button.onPrimaryClick(() -> change(target, null));
            tabs.add(button);
            addChild(button);
        }
        search.setTextChangedCallback(value -> {
            page = 0;
            request(0, 140);
        });
        add.onPrimaryClick(() -> menu.show(this::addItems, add));
        scan.onPrimaryClick(() -> {
            if (library.busy()) menu.show(this::scanItems, scan);
            else library.refresh();
        });
        sort.onPrimaryClick(() -> menu.show(this::options, sort));
        back.onPrimaryClick(() -> change(tab, null));
        prev.onPrimaryClick(() -> turn(-1));
        next.onPrimaryClick(() -> turn(1));
        select.onPrimaryClick(() -> {
            if (batch.isActive()) menu.show(this::batchItems, select);
            else batch.enter();
        });
        play.onPrimaryClick(() -> {
            if (playlist != null && !playlist.musics.isEmpty()) TrackMenu.play(playlist.musics.get(0), playlist, 0);
        });
        createRule.onPrimaryClick(() -> edit(null));
        export.setTooltip("导出筛选结果中的全部本地曲目").onPrimaryClick(this::exportView);
        addChild(createRule, export, editor, menu);
        request(offset, 0);
    }

    private MusicWidget song(int index) {
        MusicWidget row = new MusicWidget(playlist.musics.get(index), playlist, index, MusicWidget.RowLayout.COMPACT);
        row.setShouldOverrideMouseCursor(true);
        row.setContextMenuHost(menu);
        row.setBatch(batch);
        return row;
    }

    public boolean acceptsDrop() {
        return editor.isHidden() && !menu.isOpen();
    }

    private void exportView() {
        var snapshot = seen;
        var context = new SmartPlaylist.Context(starred, library.rules().plays(), System.currentTimeMillis());
        var query = new LibraryQuery(tab, group, search.text().strip().toLowerCase(Locale.ROOT), order, filter, 0);
        LibraryPicker.export(group == null ? tab.label : group.title(), () -> query.exportSongs(snapshot, context));
    }

    private List<Item> batchItems() {
        var songs = playlist.musics;
        List<Item> items = new ArrayList<>();
        items.add(Item.item(SPlayerIcons.CHECK, "全选本页 / 清空", () -> batch.toggleAll(songs)));
        items.add(Item.item(SPlayerIcons.CHECK_SQUARE, "反选", () -> batch.invert(songs)));
        if (!batch.isEmpty()) {
            var selected = batch.selectedIn(songs);
            items.add(Item.item(SPlayerIcons.LIST_MUSIC, "下一首播放", () -> batch.playNext(songs)));
            items.add(Item.item(SPlayerIcons.LIST_MUSIC, "导出选中歌曲", () -> LibraryPicker.export("选中歌曲", () -> selected)));
            var keys = selected.stream().map(song -> song.getSourceId()).toList();
            items.add(Item.item(SPlayerIcons.HEART, tab == Tab.STARS ? "取消收藏" : "收藏选中歌曲", () -> {
                library.favorite(keys, tab != Tab.STARS);
                batch.exit();
            }));
            var lists = LocalPlaylistStore.list().stream().map(list -> Item.item(
                    SPlayerIcons.LIST_MUSIC, list.getName(), () -> {
                        LocalPlaylistStore.edit(() -> LocalPlaylistStore.addTracks(list, selected),
                                (count, failure) -> DownloadDynamicIsland.showModelOperationResult("资料库",
                                        failure == null ? "已添加 " + count + " 首" : "添加失败", failure == null));
                        batch.exit();
                    })).toArray(Item[]::new);
            if (lists.length > 0) items.add(Item.submenu(SPlayerIcons.PLUS, "添加到歌单", lists));
        }
        items.add(Item.separated(SPlayerIcons.CLOSE, "退出多选", batch::exit));
        return items;
    }

    private List<Item> addItems() {
        return List.of(Item.item(SPlayerIcons.FOLDER, "添加文件夹（含子目录）", () -> LibraryPicker.choose(false, true)),
                Item.item(SPlayerIcons.FOLDER, "仅添加当前目录", () -> LibraryPicker.choose(false, false)),
                Item.item(SPlayerIcons.MUSIC, "添加音乐文件", () -> LibraryPicker.choose(true, false)),
                Item.separated(SPlayerIcons.PLUS, "新建歌单", () -> NCMScreen.getInstance().openPlaylistCreate()),
                Item.item(SPlayerIcons.SLIDERS, "新建智能歌单", () -> edit(null)),
                Item.item(SPlayerIcons.LIST_MUSIC, "导入歌单文件", LibraryPicker::playlists),
                Item.item(SPlayerIcons.LINK, "从链接导入", () -> NCMScreen.getInstance().openPlaylistImport()));
    }

    private List<Item> scanItems() {
        return List.of(Item.item(library.paused() ? SPlayerIcons.PLAY : SPlayerIcons.PAUSE,
                        library.paused() ? "继续扫描" : "暂停扫描", library::pause),
                Item.item(SPlayerIcons.CLOSE, "取消本次扫描", library::cancel));
    }

    private List<Item> options() {
        Item[] filters = Arrays.stream(Filter.values()).map(value -> Item.item(
                value == filter ? SPlayerIcons.CHECK : SPlayerIcons.MUSIC, value.label,
                () -> { filter = value; page = 0; request(0, 0); })).toArray(Item[]::new);
        Item[] orders = Arrays.stream(Order.values()).map(value -> Item.item(
                value == order ? SPlayerIcons.CHECK : SPlayerIcons.SORT_NAME, value.label,
                () -> { order = value; page = 0; request(0, 0); })).toArray(Item[]::new);
        return List.of(Item.submenu(SPlayerIcons.SLIDERS, "筛选", filters),
                Item.submenu(SPlayerIcons.SORT_NAME, "排序", orders));
    }

    private void edit(SmartPlaylist rule) {
        change(Tab.SMART, null);
        editor.edit(rule);
    }

    private void open(Group target) {
        if (target.action() != null) {
            if (library.busy() || !library.ready()) {
                DownloadDynamicIsland.showModelOperationResult("资料库", "请等待当前任务完成", false);
                return;
            }
            switch (target.action()) {
                case RESCAN -> library.refresh();
                case REBUILD -> NCMScreen.getInstance().openConfirmation("重新读取所有音乐文件？",
                        "这会重新解析标签和文件指纹，保留歌单、收藏及失效记录。", "重建", library::rebuild);
                case CHECK -> library.findDuplicates();
            }
            return;
        }
        if (target.playlist() != null) NCMScreen.getInstance().setCurrentPanel(new PlaylistPanel(target.playlist()));
        else change(tab, target);
    }

    private List<Item> actions(Group target) {
        List<Item> actions = new ArrayList<>();
        actions.add(Item.item(SPlayerIcons.LIBRARY, "打开", () -> open(target)));
        if (target.rule() != null) {
            var rule = target.rule();
            actions.add(Item.item(SPlayerIcons.PENCIL, rule.builtin() ? "复制为自定义歌单" : "编辑规则", () -> edit(rule)));
            if (!rule.builtin()) actions.add(Item.submenu(SPlayerIcons.TRASH, "删除规则",
                    Item.item(SPlayerIcons.CHECK, "确认删除", () -> library.rules().save(rule, true))));
        } else if (target.playlist() != null) {
            PlayList list = target.playlist();
            if (list.isLocalPlaylist()) actions.add(Item.item(SPlayerIcons.LIST_MUSIC, "导出本地曲目",
                    () -> LibraryPicker.export(list.getName(), list::getMusics)));
            actions.add(Item.submenu(SPlayerIcons.TRASH, list.isLocalPlaylist() ? "删除歌单" : "移除链接",
                    Item.item(SPlayerIcons.CHECK, "确认移除", () -> remove(list))));
        } else if (target.managed()) {
            var source = target.source();
            if (!source.single()) actions.add(Item.item(SPlayerIcons.FOLDER,
                    source.recursive() ? "改为仅此目录" : "包含子目录",
                    () -> library.add(List.of(new LibraryIndex.Source(source.path(), !source.recursive(), false)))));
            actions.add(Item.submenu(SPlayerIcons.MINUS, "停止管理", Item.item(SPlayerIcons.CHECK,
                    "保留原文件并移出", () -> library.remove(source))));
        }
        return actions;
    }

    private void remove(PlayList list) {
        if (list.isLocalPlaylist()) {
            LocalPlaylistStore.edit(() -> {
                LocalPlaylistStore.remove(list);
                return true;
            }, (ok, failure) -> removed(failure));
        } else {
            MultiThreadingUtil.runAsync(() -> {
                try {
                    ImportedPlaylistStore.remove(list);
                    MultiThreadingUtil.runOnMainThread(() -> removed(null));
                } catch (RuntimeException failure) {
                    MultiThreadingUtil.runOnMainThread(() -> removed(failure));
                }
            });
        }
    }

    private void removed(Throwable failure) {
        request(0, 0);
        if (failure != null) DownloadDynamicIsland.showModelOperationResult("资料库", "移除失败，请重试", false);
    }

    private boolean songView() {
        return tab == Tab.HOME || tab == Tab.SONGS || tab == Tab.STARS || group != null;
    }

    private double scroll() { return songView() ? tracks.actualScrollOffset : rows.actualScrollOffset; }

    private void change(Tab target, Group detail) {
        if (group == null) {
            offsets.put(tab, scroll());
            searches.put(tab, search.text());
        }
        editor.setHidden(true);
        if (target == Tab.TOOLS || target == Tab.SMART || tab == Tab.TOOLS || tab == Tab.SMART) filter = Filter.ALL;
        tab = target;
        group = detail;
        page = 0;
        search.setText(detail == null ? searches.getOrDefault(tab, "") : "");
        request(detail == null ? offsets.getOrDefault(tab, 0.0) : 0, 0);
    }

    @Override public boolean dismissLocalAction() {
        if (!editor.isHidden()) {
            change(Tab.SMART, null);
            return true;
        }
        if (batch.isActive()) {
            batch.exit();
            return true;
        }
        if (group == null) return false;
        change(tab, null);
        return true;
    }

    private void turn(int direction) {
        page += direction;
        request(0, 0);
    }

    private void request(double restore, long delay) {
        revision++;
        offset = restore;
        due = System.nanoTime() + delay * 1_000_000;
        dirty = true;
        error = null;
    }

    private void query() {
        dirty = false;
        running = true;
        long ticket = revision;
        var snapshot = seen;
        var favorites = starred;
        var query = new LibraryQuery(tab, group, search.text().strip().toLowerCase(Locale.ROOT),
                tab == Tab.HOME ? Order.NEW : order, tab == Tab.HOME ? Filter.ALL : filter, page);
        MultiThreadingUtil.runAsync(() -> {
            try {
                Result data = query.run(snapshot, favorites);
                MultiThreadingUtil.runOnMainThread(() -> finish(ticket, data, null));
            } catch (RuntimeException failure) {
                MultiThreadingUtil.runOnMainThread(() -> finish(ticket, null, failure));
            }
        });
    }

    private void finish(long ticket, Result data, RuntimeException failure) {
        running = false;
        if (revision != ticket || !NCMScreen.getInstance().isContentPanelActive(this)) {
            dirty = true;
            return;
        }
        if (failure != null) {
            error = "查询失败 · " + failure.getMessage();
            return;
        }
        batch.exit();
        result = data;
        page = data.page();
        playlist = new PlayList(0L, group == null ? tab.label : group.title(), "", data.songs().size(), 0L, null, "", 0L);
        playlist.setPlatform(MusicPlatform.LOCAL);
        playlist.musics = data.songs();
        playlist.musicsQueried = playlist.musicsLoaded = true;
        batch.bindPlaylist(playlist);
        tracks.replace(playlist, playlist.musics);
        tracks.scrollToOffsetImmediately(offset);
        rows.replace(data.rows(), offset);
        reveal.restart();
    }

    @Override public void onRender(double mouseX, double mouseY) {
        boolean showing = NCMScreen.getInstance().isContentPanelActive(this);
        if (showing && (!active || playlistRevision != library.playlistRevision() || seen != library.snapshot() || starred != library.favorites()
                || choices != LibraryAttachments.revision() || duplicates != library.duplicates() || custom != library.rules().custom()
                || tab == Tab.SMART && plays != library.rules().plays())) {
            if (group != null && group.members() != null && duplicates != library.duplicates()) change(Tab.TOOLS, null);
            playlistRevision = library.playlistRevision();
            duplicates = library.duplicates();
            custom = library.rules().custom();
            plays = library.rules().plays();
            choices = LibraryAttachments.revision();
            LibraryCovers.sync(library.snapshot(), choices);
            seen = library.snapshot();
            starred = library.favorites();
            request(dirty ? offset : scroll(), 0);
        }
        active = showing;
        if (showing && dirty && !running && System.nanoTime() >= due) query();
        reveal.beginFrame();
        reveal.setAnimationsSuppressed(tracks.isScrollActive());
        layout();
        super.onRender(mouseX, mouseY);
    }

    private void layout() {
        double edge = px(16), w = getWidth() - edge * 2, h = px(32), gap = px(6);
        double right = getWidth() - edge;
        double top = px(10);
        add.setBounds(right - px(82), top, px(82), h);
        scan.setBounds(right - px(88) - h, top, h, h);
        double searchWidth = Math.max(px(45), Math.min(search.layoutWidth(System.nanoTime()), w * .32));
        search.setHidden(!editor.isHidden());
        search.setBounds(scan.getRelativeX() - gap - searchWidth, top, searchWidth, SPlayerSearchField.height());
        text(textXl(), "资料库", getX() + edge, getY() + px(26), Math.max(1, search.getRelativeX() - edge - gap),
                a(onSurface(), 1, getAlpha()));
        double step = w / tabs.size();
        for (int i = 0; i < tabs.size(); i++) tabs.get(i).setBounds(edge + step * i, px(50), step - 1, h);
        int index = tab.ordinal();
        fill(getX() + edge + step * (index + .25), getY() + px(83), step * .5, px(3), px(2), a(primary(), 1, getAlpha()));
        createRule.setHidden(tab != Tab.SMART || group != null || !editor.isHidden())
                .setBounds(right - px(134), px(94), px(134), h);
        if (!editor.isHidden()) {
            export.setHidden(true);
            tracks.setHidden(true);
            rows.setHidden(true);
            for (var button : overview) button.setHidden(true);
            back.setHidden(true);
            sort.setHidden(true);
            play.setHidden(true);
            select.setHidden(true);
            next.setHidden(true);
            prev.setHidden(true);
            editor.setBounds(edge, px(94), w, getHeight() - px(100));
            return;
        }
        boolean waiting = running || dirty || result == null || error != null;
        boolean songs = songView();
        boolean pages = !waiting && songs && tab != Tab.HOME && result.total() > PAGE;
        double y = px(94);
        boolean showOverview = tab == Tab.HOME && getHeight() > px(300);
        for (int i = 0; i < overview.length; i++) {
            overview[i].setHidden(!showOverview).setBounds(edge + i * (w + gap) / 3, y, (w - gap * 2) / 3, px(48));
        }
        if (showOverview) y += px(58);
        back.setHidden(group == null).setBounds(edge, y, h, h);
        sort.setHidden(!songs || tab == Tab.HOME || tab == Tab.SMART).setBounds(right - h, y, h, h);
        play.setHidden(!songs || waiting || result.songs().isEmpty()).setBounds(right - (tab == Tab.HOME ? h : h * 2), y, h, h);
        select.setHidden(!songs || waiting || result.songs().isEmpty()).setBounds(right - h * (tab == Tab.HOME ? 2 : 3), y, h, h);
        next.setHidden(!pages).setBounds(right - h * 4, y, h, h);
        prev.setHidden(!pages).setBounds(right - h * 5, y, h, h);
        if (pages) {
            next.disabled(() -> (page + 1) * PAGE >= result.total());
            prev.disabled(() -> page == 0);
        }
        boolean canExport = songs && tab != Tab.HOME && !waiting && result.total() > 0;
        export.setHidden(!canExport).setBounds(right - h * (pages ? 6 : 4), y, h, h);
        double left = edge + (group == null ? 0 : h);
        double space = right - left - (pages ? 5 : songs ? 3 : 0) * h - (canExport ? h : 0);
        String heading = group != null ? group.title() : tab == Tab.HOME ? "最近添加" : tab.label;
        String summary = waiting ? "正在整理…" : result.total() + (songs ? " 首" : " 项");
        if (!waiting && tab == Tab.HOME && result.total() > 30) summary = "最新 30 首";
        if (pages) summary = (page + 1) + "/" + ((result.total() + PAGE - 1) / PAGE) + " 页 · " + summary;
        if (!waiting && result.missing() > 0) summary += " · " + result.missing() + " 失效";
        if (songs && tab != Tab.HOME && tab != Tab.SMART) summary += " · " + filter.label + " · " + order.label;
        text(textSm(true), heading + "   " + summary, getX() + left, getY() + y + h * .5,
                Math.max(1, space), a(onSurface(), 1, getAlpha()));
        String status = library.status();
        if (!library.busy() && tab == Tab.TOOLS && group != null) {
            status = group.category() == Filter.MISSING ? "右键失效歌曲 → 重新定位文件" : "右键歌曲 → 本地文件信息";
        }
        if (library.busy()) status += " · 点击刷新按钮可暂停或取消";
        if (batch.isActive()) status = "已选 " + batch.size() + " 首 · 再次点击多选按钮操作";
        if (library.paused()) status = "已暂停 · " + status;
        if (status.isEmpty()) status = "拖入歌曲、目录或歌单 · 右键歌曲可在线补全信息";
        text(textXs(false), status, getX() + edge, getY() + getHeight() - px(14), w, a(onSurfaceVariant(), .85, getAlpha()));
        double start = y + px(38), height = Math.max(1, getHeight() - start - px(30));
        tracks.setHidden(waiting || !songs).setBounds(edge, start, w, height);
        rows.setHidden(waiting || songs).setBounds(edge, start, w, height);
        if (error != null || (!waiting && result.total() == 0)) {
            String empty = error != null ? error : !search.text().isBlank() || songs && tab != Tab.HOME && filter != Filter.ALL ? "没有匹配的结果"
                    : tab == Tab.SMART || tab == Tab.TOOLS ? "没有符合条件的歌曲"
                    : tab == Tab.STARS ? "右键歌曲，选择「收藏到资料库」"
                    : tab == Tab.LISTS ? "点击「添加」新建歌单或导入链接"
                    : "拖入音乐、文件夹或 M3U / M3U8 / PLS 歌单";
            textCentered(textBase(false), empty, getX() + edge, getY() + start + height * .45,
                    w, a(onSurfaceVariant(), 1, getAlpha()));
        }
    }
}
