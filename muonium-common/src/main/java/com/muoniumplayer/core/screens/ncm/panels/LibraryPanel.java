package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.library.*;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;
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
    private final SPlayerContentSlot slot = new SPlayerContentSlot();
    private final LibraryEmptyView empty = new LibraryEmptyView();
    private final LibraryNotice notice = new LibraryNotice(library);
    private final Body body = new Body();
    private final SPlayerTabs tabs = new SPlayerTabs()
            .tabs(Arrays.stream(Tab.values()).map(t -> t.label).toArray(String[]::new))
            .onSelect(index -> change(Tab.values()[index], null))
            .fitAvailableWidth(this::reselect);
    private final SPlayerButton[] overview = {
            new SPlayerButton(() -> SPlayerIcons.MUSIC, () -> library.snapshot().tracks().size() + " 首歌曲", TERTIARY),
            new SPlayerButton(() -> SPlayerIcons.HEART, () -> library.favorites().size() + " 项收藏", TERTIARY),
            new SPlayerButton(() -> SPlayerIcons.FOLDER, () -> library.snapshot().sources().size() + " 个来源", TERTIARY)
    };
    private final SPlayerButton add = SPlayerButton.icon(SPlayerIcons.PLUS, SECONDARY);
    private final SPlayerButton sort = SPlayerButton.icon(SPlayerIcons.SLIDERS, TERTIARY);
    private final SPlayerButton createRule = SPlayerButton.pill(SPlayerIcons.PLUS, "新建智能歌单", SECONDARY);
    private final SPlayerButton scan = SPlayerButton.icon(SPlayerIcons.REFRESH, TERTIARY);
    private final SPlayerButton back = SPlayerButton.icon(SPlayerIcons.CHEVRON_LEFT, GHOST);
    private final SPlayerButton prev = SPlayerButton.icon(SPlayerIcons.CHEVRON_LEFT, TERTIARY);
    private final SPlayerButton next = SPlayerButton.icon(SPlayerIcons.CHEVRON_RIGHT, TERTIARY);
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
    private final SPlayerButton select = SPlayerButton.icon(SPlayerIcons.CHECK_SQUARE, TERTIARY)
            .active(batch::isActive);
    private PlayList playlist;
    private LibraryIndex.Snapshot seen;
    private Set<String> starred;
    private long revision, due, playlistRevision;
    private final SPlayerButton export = SPlayerButton.icon(SPlayerIcons.LIST_MUSIC, TERTIARY);
    private boolean running, dirty, active;
    private long visibleRevision = -1;
    private boolean editing, loadingShown;
    private double offset;

    @Override public void onInit() {
        setNavigationKey("nav:library");
        getChildren().clear();
        slot.contentHost().getChildren().clear();
        slot.contentHost().addChild(body);
        body.setClickable(false);
        body.getChildren().clear();
        body.addChild(tracks, rows, sort, back, prev, next, play, select, createRule, export, editor, empty);
        body.addChild(overview);
        addChild(slot, tabs, search, scan, add, notice, menu);
        for (var button : overview) button.cornerLimit(px(8));
        createRule.cornerLimit(px(6));
        overview[0].onPrimaryClick(() -> change(Tab.SONGS, null));
        overview[1].onPrimaryClick(() -> change(Tab.STARS, null));
        overview[2].onPrimaryClick(() -> change(Tab.FOLDERS, null));
        tracks.setSpacing(0).setUniformVerticalItemHeight(30);
        add.setTooltip("添加音乐、文件夹或歌单");
        scan.iconSwap(() -> library.paused() ? SPlayerIcons.PLAY : SPlayerIcons.PAUSE, library::busy)
                .setTooltip(() -> library.busy() ? "管理扫描任务" : "刷新资料库");
        prev.disabled(() -> result == null || result.page() == 0).setTooltip("上一页");
        next.disabled(() -> result == null || (result.page() + 1) * PAGE >= result.total()).setTooltip("下一页");
        back.setTooltip("返回列表");
        sort.active(() -> filter != Filter.ALL || order != Order.NEW).setTooltip("筛选与排序");
        select.setTooltip(() -> batch.isActive() ? "批量操作" : "多选");
        play.setTooltip("播放本页");
        search.setTextChangedCallback(value -> {
            if (editing) return;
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
        editing = false;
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
        return !editing && !menu.isOpen();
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
        editing = true;
        dirty = false;
        long ticket = revision;
        slot.swapContent(() -> {
            if (ticket != revision) return;
            batch.exit();
            editor.edit(rule);
            visibleRevision = ticket;
        });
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
        if (!editing) request(0, 0);
        notice.show(failure == null ? "已移除歌单" : "移除失败，请重试");
    }

    private boolean songView() {
        return tab == Tab.HOME || tab == Tab.SONGS || tab == Tab.STARS || group != null;
    }

    private double scroll() { return songView() ? tracks.actualScrollOffset : rows.actualScrollOffset; }

    private void reselect() {
        if (editing || group != null) change(tab, null);
        else if (songView()) tracks.scrollToOffsetImmediately(0);
        else rows.scrollToOffsetImmediately(0);
    }

    private void change(Tab target, Group detail) {
        if (group == null && !editing) {
            if (visibleRevision == revision) offsets.put(tab, scroll());
            searches.put(tab, search.text());
        }
        editing = false;
        if (target == Tab.TOOLS || target == Tab.SMART || tab == Tab.TOOLS || tab == Tab.SMART) filter = Filter.ALL;
        tab = target;
        group = detail;
        page = 0;
        search.setText(detail == null ? searches.getOrDefault(tab, "") : "");
        request(detail == null ? offsets.getOrDefault(tab, 0.0) : 0, 0);
    }

    @Override public boolean dismissLocalAction() {
        if (editing) {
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
        loadingShown = false;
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
        if (revision != ticket || editing) return;
        if (!NCMScreen.getInstance().isContentPanelActive(this)) {
            dirty = true;
            return;
        }
        if (failure != null) {
            slot.showError("查询失败 · " + failure.getMessage(), () -> request(offset, 0));
            return;
        }
        slot.swapContent(() -> {
            if (revision == ticket) present(ticket, data);
        });
    }

    // Keep the outgoing view intact until its opacity reaches zero.
    private void present(long ticket, Result data) {
        visibleRevision = ticket;
        editor.setHidden(true);
        body.heading = group != null ? group.title() : tab == Tab.HOME ? "最近添加" : tab.label;
        body.section = tab;
        body.detail = group != null;
        body.songs = songView();
        batch.exit();
        result = data;
        if (result.total() == 0) configureEmpty();
        body.summary = summary();
        if (tab == Tab.TOOLS && group != null && result.total() > 0) {
            notice.show(group.category() == Filter.MISSING ? "右键失效歌曲可重新定位文件" : "右键歌曲可查看本地文件信息");
        }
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

    private void syncLibrary() {
        var snapshot = library.snapshot();
        var favorites = library.favorites();
        var attachments = LibraryAttachments.revision();
        var matches = library.duplicates();
        var rules = library.rules().custom();
        var listens = library.rules().plays();
        long lists = library.playlistRevision();
        boolean favoritesChanged = starred != favorites;
        boolean usesFavorites = tab == Tab.STARS || tab == Tab.SMART || songView() && tab != Tab.HOME && filter == Filter.STARRED;
        boolean refresh = !active || seen != snapshot || choices != attachments
                || favoritesChanged && usesFavorites
                || tab == Tab.LISTS && playlistRevision != lists
                || tab == Tab.TOOLS && duplicates != matches
                || tab == Tab.SMART && (custom != rules || plays != listens);
        if (active && starred != null && favoritesChanged && !library.busy()) {
            int delta = favorites.size() - starred.size();
            if (delta != 0) notice.show(delta > 0 ? "已收藏 " + delta + " 首歌曲" : "已取消收藏 " + Math.abs(delta) + " 首歌曲");
        }
        if (group != null && group.members() != null && duplicates != matches) change(Tab.TOOLS, null);
        if (seen != snapshot || choices != attachments || !active) LibraryCovers.sync(snapshot, attachments);
        playlistRevision = lists;
        duplicates = matches;
        custom = rules;
        plays = listens;
        choices = attachments;
        seen = snapshot;
        starred = favorites;
        if (refresh && !editing) request(visibleRevision == revision ? scroll() : offset, 0);
    }

    private void updateQuery(long now) {
        if (dirty && !running && now >= due) {
            if (library.ready()) query();
            else if (!library.openError().isEmpty()) {
                slot.showEmpty(SPlayerIcons.FOLDER, library.openError());
                dirty = false;
            }
        }
        if ((running || dirty) && !loadingShown && now - due >= 180_000_000L) {
            slot.showLoading("正在整理资料库");
            loadingShown = true;
        }
    }

    @Override public void onRender(double mouseX, double mouseY) {
        boolean showing = NCMScreen.getInstance().isContentPanelActive(this);
        if (showing) {
            syncLibrary();
            if (!editing) updateQuery(System.nanoTime());
        }
        active = showing;
        double edge = px(20), w = Math.max(1, getWidth() - edge * 2), h = px(36), gap = px(8);
        double right = getWidth() - edge, cy = px(30);
        add.setBounds(right - h, cy - h / 2, h, h);
        scan.setBounds(right - 2 * h - gap, cy - h / 2, h, h);
        double searchWidth = Math.max(px(40), Math.min(search.layoutWidth(frameNanos()), w * .32));
        search.setHidden(editing);
        search.setBounds(scan.getRelativeX() - gap - searchWidth, cy - SPlayerSearchField.height() / 2,
                searchWidth, SPlayerSearchField.height());
        pageEntrance.advance();
        pageEntrance.heading(pageTitle(), "资料库", getX() + edge, getY() + cy,
                Math.max(1, search.getRelativeX() - edge - gap), getAlpha(), 0, .72);
        tabs.selected(tab.ordinal()).setBounds(edge - px(2), px(58), w, SPlayerTabs.height());
        double top = tabs.getRelativeY() + SPlayerTabs.height() + px(12);
        slot.setBounds(edge, top, w, Math.max(1, getHeight() - top));
        body.setBounds(0, 0, w, slot.getHeight());
        notice.selection(batch);
        notice.setBounds(edge, getHeight() - px(48), w, px(36));
        super.onRender(mouseX, mouseY);
    }

    private void configureEmpty() {
        if (!search.text().isBlank() || songView() && tab != Tab.HOME && filter != Filter.ALL) {
            empty.configure(SPlayerIcons.SEARCH_X, "没有匹配的结果", "试试其他关键词或筛选条件", "清空条件", () -> {
                filter = Filter.ALL;
                search.setText("");
                page = 0;
                request(0, 0);
            });
        } else if (group != null) {
            empty.configure(SPlayerIcons.MUSIC, "没有符合条件的歌曲", group.title(), "返回列表", () -> change(tab, null));
        } else if (tab == Tab.LISTS) {
            empty.configure(SPlayerIcons.LIST_MUSIC, "还没有歌单", "点击右上角加号新建歌单或导入链接", "新建歌单",
                    () -> NCMScreen.getInstance().openPlaylistCreate());
        } else if (tab == Tab.STARS) {
            empty.configure(SPlayerIcons.HEART, "还没有收藏歌曲", "右键歌曲，选择「收藏到资料库」", "浏览歌曲",
                    () -> change(Tab.SONGS, null));
        } else {
            empty.configure(SPlayerIcons.FOLDER, tab == Tab.FOLDERS ? "尚未添加音乐文件夹" : "资料库中还没有歌曲",
                    "拖入音乐或文件夹，也可以点击右上角加号添加", "添加文件夹", () -> LibraryPicker.choose(false, true));
        }
    }

    private String summary() {
        String count = result.total() + (songView() ? " 首" : " 项");
        if (tab == Tab.HOME && result.total() > 30) count = "最新 30 首";
        if (songView() && tab != Tab.HOME && result.total() > PAGE) {
            count += " · 第 " + (result.page() + 1) + " / " + ((result.total() + PAGE - 1) / PAGE) + " 页";
        }
        if (result.missing() > 0) count += " · " + result.missing() + " 失效";
        if (songView() && tab != Tab.HOME && tab != Tab.SMART) {
            if (filter != Filter.ALL) count += " · " + filter.label;
            if (order != Order.NEW) count += " · " + order.label;
        }
        return count;
    }

    private final class Body extends Panel {
        private Tab section;
        private String heading, summary;
        private boolean detail, songs;

        @Override protected boolean shouldClickChildren(double mouseX, double mouseY) {
            return visibleRevision == revision && super.shouldClickChildren(mouseX, mouseY);
        }

        @Override public void onRender(double mouseX, double mouseY) {
            boolean edit = !editor.isHidden();
            boolean blank = !edit && result != null && result.total() == 0;
            boolean list = !edit && !blank && result != null;
            boolean home = section == Tab.HOME;
            boolean pages = list && songs && !home && result.total() > PAGE;
            double w = getWidth(), h = px(32), gap = px(6), y = 0;
            boolean cards = list && home && getHeight() > px(216);
            for (int i = 0; i < overview.length; i++) {
                overview[i].setHidden(!cards).setBounds(i * (w + gap) / 3, y, (w - gap * 2) / 3, px(46));
            }
            if (cards) y += px(60);
            empty.setHidden(!blank).setBounds(0, 0, w, getHeight());
            editor.setBounds(0, 0, w, getHeight());
            back.setHidden(!list || !detail).setBounds(0, y, h, h);
            double right = w;
            right = place(createRule, list && section == Tab.SMART && !detail, right, y, px(134), h);
            right = place(sort, list && songs && !home && section != Tab.SMART, right, y, h, h);
            right = place(play, list && songs, right, y, h, h);
            right = place(select, list && songs, right, y, h, h);
            right = place(export, list && songs && !home, right, y, h, h);
            right = place(next, pages, right, y, h, h);
            right = place(prev, pages, right, y, h, h);
            tracks.setHidden(!list || !songs);
            rows.setHidden(!list || songs);
            if (!list) return;
            double left = detail ? h + gap : px(4);
            double space = Math.max(1, right - left);
            double titleWidth = Math.min(space * .65, sectionHeading().getStringWidthD(heading) + 1);
            double cy = getY() + y + h / 2;
            pageEntrance.heading(sectionHeading(), heading, getX() + left, cy, titleWidth, getAlpha(), .24, .92);
            double rest = space - titleWidth - px(12);
            if (rest > px(28)) text(textSm(false), summary, getX() + left + titleWidth + px(12), cy,
                    rest, a(onSurfaceVariant(), .8, getAlpha()));
            double start = y + px(40);
            double height = Math.max(1, getHeight() - start - px(batch.isActive() || library.busy() ? 52 : 8));
            tracks.setBounds(0, start, w, height);
            rows.setBounds(0, start, w, height);
            reveal.beginFrame();
            reveal.setAnimationsSuppressed(tracks.isScrollActive());
        }

        private double place(SPlayerButton button, boolean visible, double right, double y, double width, double height) {
            button.setHidden(!visible);
            if (!visible) return right;
            button.setBounds(right - width, y, width, height);
            return right - width - px(6);
        }
    }
}
