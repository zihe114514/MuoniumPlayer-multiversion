package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.library.LibraryIndex.Track;
import com.muoniumplayer.core.ncm.music.library.LibraryLocations;
import com.muoniumplayer.core.ncm.music.library.LibraryMetadata;
import com.muoniumplayer.core.ncm.music.library.LibraryMetadata.Details;
import com.muoniumplayer.core.ncm.music.library.MusicLibrary;
import com.muoniumplayer.core.rendering.SPlayerIcons;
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
    private final SPlayerButton previous = SPlayerButton.icon(SPlayerIcons.CHEVRON_LEFT, TERTIARY);
    private final SPlayerButton next = SPlayerButton.icon(SPlayerIcons.CHEVRON_RIGHT, TERTIARY);
    private final SPlayerContentSlot slot = new SPlayerContentSlot();
    private final PanelItemEntrance.RevealQueue reveal = new PanelItemEntrance.RevealQueue();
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
        search.cornerLimit(px(6)).loading(() -> running).onPrimaryClick(this::lookup);
        previous.disabled(() -> page == 0).setTooltip("上一页").onPrimaryClick(() -> showPage(page - 1));
        next.disabled(() -> (page + 1) * rows.length >= results.size())
                .setTooltip("下一页").onPrimaryClick(() -> showPage(page + 1));
        addChild(back, field, search, previous, next, slot);
        slot.contentHost().getChildren().clear();
        for (int i = 0; i < rows.length; i++) slot.contentHost().addChild(rows[i] = new Candidate());
    }

    private void showPage(int target) {
        if (target < 0 || target * rows.length >= results.size()) return;
        page = target;
        long ticket = revision;
        slot.swapContent(() -> {
            if (ticket != revision || target != page) return;
            reveal.restart();
            for (int i = 0; i < rows.length; i++) {
                int index = i + target * rows.length;
                rows[i].bind(index < results.size() ? results.get(index) : null);
            }
        });
    }

    private void reset() {
        revision++;
        page = 0;
        running = false;
        results = List.of();
        source = null;
        status = "";
        slot.showEmpty(SPlayerIcons.SEARCH, "输入歌名或歌手，查询可补全的信息");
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
        slot.showLoading("正在查询 " + selected.platform().getDisplayName() + "…");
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
        if (options == null) {
            slot.showError("查询失败，请检查网络或切换音源", this::lookup);
        } else if (options.isEmpty()) {
            slot.showEmpty(SPlayerIcons.SEARCH_X, "没有可补全的结果，试试其他关键词或音源");
        } else {
            results = options;
            status = "选择匹配项 · 只补全缺失字段";
            showPage(0);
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
        double gap = px(20), width = getWidth() - gap * 2, h = px(36);
        double x = getX() + gap, y = getY();
        back.setBounds(gap, px(12), h, h);
        pageEntrance.advance();
        pageEntrance.heading(pageTitle(), "在线补全 · " + track.title(), x + h, y + px(30), width - h, getAlpha(), 0, .68);
        pageEntrance.line(textSm(false), describe(track.artist(), track.album(), track.duration()), x, y + px(64),
                width, onSurfaceVariant(), .9f * getAlpha(), .21, .95);
        field.setBounds(gap, px(86), width - px(106), h);
        search.setBounds(getWidth() - gap - px(96), px(86), px(96), h);
        String hint = "点击查询后仅将输入框中的文字发送给 " + MusicSourceIdentity.current().platform().getDisplayName();
        text(textSm(false), status.isEmpty() ? hint : status, x, y + px(148), width - 2 * h,
                a(onSurfaceVariant(), 1, getAlpha()));
        boolean pages = results.size() > rows.length;
        previous.setHidden(!pages).setBounds(getWidth() - gap - 2 * h - px(6), px(130), h, h);
        next.setHidden(!pages).setBounds(getWidth() - gap - h, px(130), h, h);
        slot.setBounds(gap, px(170), width, Math.max(1, getHeight() - px(180)));
        double height = Math.min(px(70), slot.getHeight() / rows.length);
        reveal.beginFrame();
        for (int i = 0; i < rows.length; i++) rows[i].setBounds(0, height * i, width, height);
        super.onRender(mouseX, mouseY);
    }

    private final class Candidate extends LibraryActionRow {
        private Details details;
        private String description;
        private long ticket;

        Candidate() {
            setHidden(true);
            setShouldOverrideMouseCursor(true);
            onPrimaryClick(() -> {
                if (ticket == revision && details != null) preview(details);
            });
        }

        void bind(Details value) {
            finishTransientAnimations();
            ticket = revision;
            details = value;
            setHidden(value == null);
            if (value != null) {
                description = describe(value.artist(), value.album(), value.duration());
                revealWith(reveal);
            }
        }

        @Override public void onRender(double mouseX, double mouseY) {
            double h = getHeight(), width = getWidth() - px(52);
            paintFeedback(mouseX, mouseY, true);
            boolean compact = h < px(40);
            text(textBase(true), details.title(), getX() + px(10), getY() + h * (compact ? .5 : .3),
                    width, a(onSurface(), 1, getAlpha()));
            if (!compact) text(textSm(false), description, getX() + px(10), getY() + h * .73,
                    width, a(onSurfaceVariant(), .85, getAlpha()));
        }
    }
}
