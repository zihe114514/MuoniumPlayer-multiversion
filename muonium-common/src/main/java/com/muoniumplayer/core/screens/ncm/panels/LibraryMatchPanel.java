package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.library.LibraryIndex.Track;
import com.muoniumplayer.core.ncm.music.library.LibraryLocations;
import com.muoniumplayer.core.ncm.music.library.LibraryMetadata;
import com.muoniumplayer.core.ncm.music.library.LibraryMetadata.Details;
import com.muoniumplayer.core.ncm.music.library.MusicLibrary;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.List;
import java.util.Locale;

import static com.muoniumplayer.core.screens.ncm.SPlayerButton.Variant.*;
import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** Explicit lookup and preview. Never resolves a playback URL or changes the recording's source. */
final class LibraryMatchPanel extends NCMPanel {
    private final Track track;
    private final SPlayerSearchField field = new SPlayerSearchField();
    private final SPlayerButton back = SPlayerButton.icon(SPlayerIcons.CHEVRON_LEFT, GHOST);
    private final SPlayerButton search = SPlayerButton.pill(SPlayerIcons.SEARCH, "查询", PRIMARY);
    private final SPlayerButton previous = SPlayerButton.icon(SPlayerIcons.CHEVRON_LEFT, SECONDARY);
    private final SPlayerButton next = SPlayerButton.icon(SPlayerIcons.CHEVRON_RIGHT, SECONDARY);
    private final Candidate[] rows = new Candidate[5];
    private List<Details> results = List.of();
    private MusicSourceIdentity source;
    private long revision;
    private int page;
    private boolean running;
    private String status = "";

    LibraryMatchPanel(Track track) {
        this.track = track;
        setNavigationKey("nav:library");
    }

    @Override public void onInit() {
        getChildren().clear();
        reset();
        field.setText(LibraryMetadata.keyword(track));
        field.setTextChangedCallback(value -> reset());
        back.onPrimaryClick(() -> NCMScreen.getInstance().navigateBack());
        search.disabled(() -> running).onPrimaryClick(this::lookup);
        previous.onPrimaryClick(() -> page = Math.max(0, page - 1));
        next.onPrimaryClick(() -> { if ((page + 1) * rows.length < results.size()) page++; });
        addChild(back, field, search, previous, next);
        for (int i = 0; i < rows.length; i++) addChild(rows[i] = new Candidate(i));
    }

    private void reset() {
        revision++;
        page = 0;
        running = false;
        results = List.of();
        source = null;
        status = "";
    }

    private void lookup() {
        String query = field.text().strip();
        reset();
        if (!LibraryMetadata.safeKeyword(query)) {
            status = "请填写歌名或歌手，不能包含文件路径";
            return;
        }
        var screen = NCMScreen.getInstance();
        long host = screen.getContentHostGeneration();
        long ticket = revision;
        var selected = MusicSourceIdentity.current();
        source = selected;
        running = true;
        status = "正在查询 " + selected.platform().getDisplayName() + "…";
        MultiThreadingUtil.runAsync(() -> {
            try {
                var options = LibraryMetadata.candidates(track, CloudMusic.search(selected, query));
                MultiThreadingUtil.runOnMainThread(() -> receive(ticket, host, options));
            } catch (RuntimeException failure) {
                MultiThreadingUtil.runOnMainThread(() -> receive(ticket, host, null));
            }
        });
    }

    private void receive(long ticket, long host, List<Details> options) {
        if (ticket != revision) return;
        running = false;
        var screen = NCMScreen.getInstance();
        if (host != screen.getContentHostGeneration() || !screen.isContentPanelActive(this) || !valid()) {
            reset();
            return;
        }
        if (options == null) status = "查询失败，请检查网络或切换音源";
        else {
            results = options;
            status = results.isEmpty() ? "没有可补全的结果，试试其他关键词或音源" : "选择匹配项 · 只补全缺失字段";
        }
    }

    private boolean valid() {
        return source != null && !source.invalidated() && source.equals(MusicSourceIdentity.current())
                && track.equals(LibraryLocations.track(track.key()));
    }

    private void preview(Details selected) {
        if (!valid()) {
            reset();
            status = "音源或歌曲已变化，请重新打开";
            return;
        }
        var screen = NCMScreen.getInstance();
        Track updated = selected.apply(track);
        screen.openConfirmation("保存到资料库？", updated.title() + " · " + describe(updated.artist(),
                updated.album(), updated.duration()) + "。不会写入音频文件。", "保存", () -> {
            if (!screen.isContentPanelActive(this) || !valid()) return;
            if (MusicLibrary.instance().metadata(track, selected)) screen.navigateBack();
            else status = "资料库正在忙，请稍后重试";
        });
    }

    private static String describe(String artist, String album, long duration) {
        String length = duration == 0 ? "时长未知" : String.format(Locale.ROOT, "%d:%02d", duration / 60000, duration / 1000 % 60);
        return (artist.isBlank() ? "未知歌手" : artist) + " · " + (album.isBlank() ? "未知专辑" : album) + " · " + length;
    }

    @Override public void onRender(double mouseX, double mouseY) {
        if (source != null && !valid()) {
            reset();
            status = "音源或歌曲已变化，请重新查询";
        }
        double gap = px(12), width = getWidth() - gap * 2, h = px(36);
        double x = getX() + gap, y = getY();
        back.setBounds(gap, gap, h, h);
        text(textXl(), "在线补全 · " + track.title(), x + h, y + px(30), width - h, a(onSurface(), 1, getAlpha()));
        text(textSm(false), describe(track.artist(), track.album(), track.duration()), x, y + px(64),
                width, a(onSurfaceVariant(), .9, getAlpha()));
        field.setBounds(gap, px(86), width - px(106), h);
        search.setBounds(getWidth() - gap - px(96), px(86), px(96), h);
        String hint = "点击查询后仅将输入框中的文字发送给 " + MusicSourceIdentity.current().platform().getDisplayName();
        text(textSm(false), status.isEmpty() ? hint : status, x, y + px(148), width - 2 * h,
                a(onSurfaceVariant(), 1, getAlpha()));
        previous.setHidden(page == 0).setBounds(getWidth() - gap - 2 * h, px(130), h, h);
        next.setHidden((page + 1) * rows.length >= results.size()).setBounds(getWidth() - gap - h, px(130), h, h);
        double height = Math.min(px(70), Math.max(1, getHeight() - px(180)) / rows.length);
        for (int i = 0; i < rows.length; i++)
            rows[i].setHidden(i + page * rows.length >= results.size()).setBounds(gap, px(170) + height * i, width, height);
        super.onRender(mouseX, mouseY);
    }

    private final class Candidate extends Panel {
        private final int row;

        Candidate(int row) {
            this.row = row;
            setShouldOverrideMouseCursor(true);
            onPrimaryClick(() -> {
                int index = row + page * rows.length;
                if (index < results.size()) preview(results.get(index));
            });
        }

        @Override public void onRender(double mouseX, double mouseY) {
            var details = results.get(row + page * rows.length);
            double h = getHeight(), width = getWidth() - px(24);
            if (isHovering()) fill(getX(), getY(), getWidth(), h, RADIUS_MD, a(primary(), .12, getAlpha()));
            text(textBase(true), details.title(), getX() + px(10), getY() + h * .3, width, a(onSurface(), 1, getAlpha()));
            text(textSm(false), describe(details.artist(), details.album(), details.duration()), getX() + px(10),
                    getY() + h * .73, width, a(onSurfaceVariant(), .85, getAlpha()));
        }
    }
}
