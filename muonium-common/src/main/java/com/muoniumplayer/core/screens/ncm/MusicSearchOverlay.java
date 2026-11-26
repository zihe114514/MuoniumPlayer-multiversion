package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSearchHistoryStore;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;
import com.muoniumplayer.core.ncm.music.NeteaseSearchSuggestService;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.panels.MusicSearchResultsPanel;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** SPlayer-style search modal with persisted history, provider hot words and suggestions. */
public final class MusicSearchOverlay extends NCMPanel {
    private static final double DIALOG_MAX_WIDTH = SPlayerStyle.px(560);
    private static final double DIALOG_MAX_HEIGHT = SPlayerStyle.px(620);
    private final MusicPlatform platform;
    private final TextFieldWidget searchField = new TextFieldWidget(FontManager.pf16);
    private final ScrollPanel entries = new ScrollPanel();
    private final Panel searchHint = new Panel() {
        @Override
        public void onRender(double mouseX, double mouseY) {
            if (!searchField.isFocused() || !searchField.getText().isEmpty()) return;
            SPlayerStyle.text(SPlayerStyle.textSm(false), "搜索歌曲、歌手或专辑", this.getX(),
                    this.getY() + this.getHeight() * .5, this.getWidth(),
                    SPlayerStyle.a(NcmExpressivePalette.live().muted(), .55, this.getAlpha()));
        }
    };
    private final Panel clearHistory = new Panel() {
        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerStyle.text(SPlayerStyle.textXs(false), "清空", this.getX(),
                    this.getY() + this.getHeight() * .5, this.getWidth(),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .68, this.getAlpha()));
        }
    };
    private List<String> history = Collections.emptyList();
    private List<String> hotWords = Collections.emptyList();
    private List<NeteaseSearchSuggestService.Suggestion> visibleSuggestions = Collections.emptyList();
    private String query = "";
    private String prefetchedQuery = "";
    private long queryChangedAt;
    private boolean closing;
    private boolean historyExpanded;
    private NCMPanel pendingPanel;
    private double presentation;
    private double externalAlpha = 1.0;
    private double dialogX, dialogY, dialogWidth, dialogHeight;
    private double fieldX, fieldY, fieldWidth, fieldHeight;
    private final SheetClock clock = new SheetClock();

    public MusicSearchOverlay() {
        MusicPlatform selected = NeteaseMusicService.getCurrentPlatform();
        this.platform = UnifiedMusicSearchService.supports(selected) ? selected : MusicPlatform.NETEASE;
    }

    @Override
    public MusicSearchOverlay setAlpha(float alpha) {
        this.externalAlpha = Math.max(0.0, Math.min(1.0, alpha));
        super.setAlpha(1.0f);
        return this;
    }

    @Override
    public void onInit() {
        this.getChildren().clear();
        this.addChild(this.searchField);
        this.addChild(this.searchHint);
        this.searchHint.setClickable(false);
        this.searchField.setPlaceholder("");
        this.searchField.drawUnderline(false);
        this.searchField.setColor(SPlayerStyle.onSurface());
        this.searchField.setDisabledTextColor(SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .45));
        this.searchHint.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            this.searchField.setFocused(true);
            return true;
        });
        this.searchField.setTextChangedCallback(this::onTextChanged);
        this.searchField.setOnKeyTypedCallback((character, keyCode) -> {
            if (keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_ESCAPE) {
                this.requestClose();
                return true;
            }
            if (keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_RETURN
                    || keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_NUMPADENTER) {
                this.submit(this.searchField.getText(), UnifiedMusicSearchService.Category.SONG);
                return true;
            }
            return this.searchField.isFocused();
        });
        this.searchField.setFocused(true);
        this.entries.setAlignment(ScrollPanel.Alignment.VERTICAL);
        this.entries.setSpacing(SPlayerStyle.px(2));
        this.addChild(this.entries);
        this.clearHistory.setShouldOverrideMouseCursor(true);
        this.clearHistory.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            MultiThreadingUtil.runAsync(MusicSearchHistoryStore::clear);
            this.history = Collections.emptyList();
            this.historyExpanded = false;
            this.rebuildEntries();
            return true;
        });
        this.addChild(this.clearHistory);
        this.rebuildEntries();
        MultiThreadingUtil.runAsync(() -> {
            List<String> saved = MusicSearchHistoryStore.getEntries();
            List<String> hot = UnifiedMusicSearchService.hotSearch(this.platform, 20);
            MultiThreadingUtil.runOnMainThread(() -> {
                if (this.closing) return;
                this.history = saved;
                this.hotWords = hot;
                this.rebuildEntries();
            });
        });
    }

    private void onTextChanged(String value) {
        this.query = value == null ? "" : value.trim();
        this.queryChangedAt = System.currentTimeMillis();
        this.prefetchedQuery = "";
        this.historyExpanded = false;
        this.visibleSuggestions = Collections.emptyList();
        this.rebuildEntries();
    }

    private void advanceSuggestions() {
        if (this.query.isEmpty()) return;
        if (!this.query.equals(this.prefetchedQuery)
                && System.currentTimeMillis() - this.queryChangedAt >= 300L) {
            this.prefetchedQuery = this.query;
            NeteaseSearchSuggestService.prefetch(this.query);
        }
        List<NeteaseSearchSuggestService.Suggestion> found = NeteaseSearchSuggestService.peek(this.query);
        if (found != this.visibleSuggestions) {
            this.visibleSuggestions = found;
            this.rebuildEntries();
        }
    }

    private void rebuildEntries() {
        this.entries.getChildren().clear();
        if (!this.query.isEmpty()) {
            this.entries.addChild(new SectionRow("搜索建议"));
            this.entries.addChild(new TermRow("搜索「" + this.query + "」", "", 0, false,
                    () -> this.submit(this.query, UnifiedMusicSearchService.Category.SONG), null));
            int index = 0;
            for (NeteaseSearchSuggestService.Suggestion suggestion : this.visibleSuggestions) {
                if (suggestion == null || suggestion.text == null || suggestion.text.trim().isEmpty()) continue;
                final String text = suggestion.text.trim();
                final UnifiedMusicSearchService.Category category = category(suggestion.kind);
                this.entries.addChild(new TermRow(text, suggestion.detail, index++, false,
                        () -> this.submit(text, category), null, suggestion.kind));
            }
            return;
        }

        this.entries.addChild(new SectionRow("搜索历史"));
        if (this.history.isEmpty()) {
            this.entries.addChild(new SectionRow("暂无搜索历史"));
        } else {
            int visibleCount = this.historyExpanded ? this.history.size() : Math.min(6, this.history.size());
            for (int index = 0; index < visibleCount; index += 2) {
                String first = this.history.get(index);
                String second = index + 1 < visibleCount ? this.history.get(index + 1) : "";
                this.entries.addChild(new PairRow(first, second, 0, 0, true));
            }
            if (visibleCount < this.history.size()) {
                this.entries.addChild(new TermRow("查看更多历史", "", 0, false, () -> {
                    this.historyExpanded = true;
                    this.rebuildEntries();
                }, null));
            }
        }
        this.entries.addChild(new SectionRow("热搜榜 · " + this.platform.getDisplayName()));
        if (this.hotWords.isEmpty()) {
            this.entries.addChild(new SectionRow("热搜暂不可用"));
        } else {
            int count = Math.min(20, this.hotWords.size());
            for (int index = 0; index < count; index += 2) {
                String first = this.hotWords.get(index);
                String second = index + 1 < count ? this.hotWords.get(index + 1) : "";
                this.entries.addChild(new PairRow(first, second, index + 1,
                        index + 1 < count ? index + 2 : 0, false));
            }
        }
    }

    private void removeHistory(String term) {
        MultiThreadingUtil.runAsync(() -> MusicSearchHistoryStore.remove(term));
        List<String> next = new ArrayList<>(this.history);
        next.remove(term);
        this.history = next;
        this.rebuildEntries();
    }

    private static UnifiedMusicSearchService.Category category(String kind) {
        if ("歌手".equals(kind)) return UnifiedMusicSearchService.Category.ARTIST;
        if ("专辑".equals(kind)) return UnifiedMusicSearchService.Category.ALBUM;
        if ("歌单".equals(kind)) return UnifiedMusicSearchService.Category.PLAYLIST;
        return UnifiedMusicSearchService.Category.SONG;
    }

    private void submit(String text, UnifiedMusicSearchService.Category category) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty() || this.closing) return;
        MultiThreadingUtil.runAsync(() -> MusicSearchHistoryStore.add(value));
        this.pendingPanel = new MusicSearchResultsPanel(value, this.platform, category);
        this.requestClose();
    }

    public void requestClose() {
        if (this.closing) return;
        this.searchField.setFocused(false);
        this.closing = true;
        this.clock.requestDismiss();
    }

    @Override
    protected boolean isDismissing() {
        return this.closing;
    }

    public boolean shouldClose() {
        return this.clock.isGone();
    }

    public NCMPanel consumePendingPanel() {
        NCMPanel next = this.pendingPanel;
        this.pendingPanel = null;
        return next;
    }

    @Override
    public boolean onKeyTypedReceived(char typedChar, int keyCode) {
        if (keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_ESCAPE) {
            this.requestClose();
            return true;
        }
        return super.onKeyTypedReceived(typedChar, keyCode);
    }

    @Override
    public void onMouseClickReceived(double mouseX, double mouseY, int mouseButton) {
        if (mouseX < this.dialogX + this.getX() || mouseX > this.dialogX + this.getX() + this.dialogWidth
                || mouseY < this.dialogY + this.getY() || mouseY > this.dialogY + this.getY() + this.dialogHeight) {
            this.requestClose();
            return;
        }
        super.onMouseClickReceived(mouseX, mouseY, mouseButton);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        this.advanceSuggestions();
        this.presentation = TransitionCurveCache.MOTION.at(this.clock.tick());
        double width = this.getWidth();
        double height = this.getHeight();
        double x = this.getX();
        double y = this.getY();
        double alpha = this.externalAlpha * this.presentation;
        SPlayerStyle.fill(x, y, width, height, 0, SPlayerStyle.a(0x000000, .40, (float) alpha));
        this.dialogWidth = Math.min(DIALOG_MAX_WIDTH, Math.max(1.0, width - SPlayerStyle.px(28)));
        this.dialogHeight = Math.min(DIALOG_MAX_HEIGHT, Math.max(1.0, height - SPlayerStyle.px(28)));
        this.dialogX = (width - this.dialogWidth) * .5;
        this.dialogY = (height - this.dialogHeight) * .5 + (1.0 - this.presentation) * SPlayerStyle.px(12);
        double left = x + this.dialogX;
        double top = y + this.dialogY;
        NcmExpressivePalette palette = NcmExpressivePalette.live();
        SPlayerStyle.fill(left, top, this.dialogWidth, this.dialogHeight, SPlayerStyle.px(10),
                SPlayerStyle.a(palette.container(), 1.0, (float) alpha));
        SPlayerStyle.stroke(left, top, this.dialogWidth, this.dialogHeight, SPlayerStyle.px(10),
                SPlayerStyle.px(1), SPlayerStyle.a(palette.outline(), .55, (float) alpha));

        double inset = SPlayerStyle.px(24);
        this.fieldHeight = SPlayerStyle.px(40);
        this.fieldX = this.dialogX + inset;
        this.fieldY = this.dialogY + SPlayerStyle.px(16);
        this.fieldWidth = Math.max(1.0, this.dialogWidth - inset * 2);
        SPlayerStyle.fill(x + this.fieldX, y + this.fieldY, this.fieldWidth, this.fieldHeight,
                this.fieldHeight * .24, SPlayerStyle.a(palette.input(), 1.0, (float) alpha));
        SPlayerStyle.stroke(x + this.fieldX, y + this.fieldY, this.fieldWidth, this.fieldHeight,
                this.fieldHeight * .24, SPlayerStyle.px(1), SPlayerStyle.a(palette.outline(), .65, (float) alpha));
        SPlayerIcons.draw(SPlayerIcons.SEARCH, x + this.fieldX + SPlayerStyle.px(20),
                y + this.fieldY + this.fieldHeight * .5, SPlayerStyle.px(16),
                SPlayerStyle.a(palette.muted(), .72, (float) alpha));
        this.searchField.setBounds(this.fieldX + SPlayerStyle.px(38), this.fieldY,
                Math.max(1, this.fieldWidth - SPlayerStyle.px(44)), this.fieldHeight);
        this.searchField.setColor(palette.text());
        this.searchField.setAlpha((float) alpha);
        this.searchHint.setBounds(this.fieldX + SPlayerStyle.px(38), this.fieldY,
                Math.max(1, this.fieldWidth - SPlayerStyle.px(44)), this.fieldHeight);
        this.searchHint.setAlpha((float) alpha);
        this.entries.setBounds(this.dialogX + inset, this.fieldY + this.fieldHeight + SPlayerStyle.px(14),
                this.fieldWidth, Math.max(1, this.dialogHeight - (this.fieldY - this.dialogY)
                        - this.fieldHeight - SPlayerStyle.px(34)));
        this.entries.setAlpha((float) alpha);
        this.clearHistory.setHidden(!this.query.isEmpty() || this.history.isEmpty());
        this.clearHistory.setBounds(this.dialogX + this.dialogWidth - inset - SPlayerStyle.px(54),
                this.fieldY + this.fieldHeight + SPlayerStyle.px(14), SPlayerStyle.px(54), SPlayerStyle.px(24));
        this.clearHistory.setAlpha((float) alpha);
    }

    private static class SectionRow extends Panel {
        private final String text;

        SectionRow(String text) {
            this.text = text;
            this.setClickable(false);
            this.setBounds(0, 0, 1, SPlayerStyle.px(30));
            this.setBeforeRenderCallback(() -> this.setBounds(this.getParentWidth(), SPlayerStyle.px(30)));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            CFontRenderer font = SPlayerStyle.textXs(true);
            SPlayerStyle.text(font, this.text, this.getX() + SPlayerStyle.px(6),
                    this.getY() + this.getHeight() * .5, this.getWidth() - SPlayerStyle.px(12),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .72, this.getAlpha()));
        }
    }

    private final class PairRow extends Panel {
        private final String first;
        private final String second;
        private final int firstRank;
        private final int secondRank;
        private final boolean removable;
        private float hover;

        PairRow(String first, String second, int firstRank, int secondRank, boolean removable) {
            this.first = first == null ? "" : first;
            this.second = second == null ? "" : second;
            this.firstRank = firstRank;
            this.secondRank = secondRank;
            this.removable = removable;
            this.setShouldOverrideMouseCursor(true);
            this.setBounds(0, 0, 1, SPlayerStyle.px(34));
            this.setBeforeRenderCallback(() -> this.setBounds(this.getParentWidth(), SPlayerStyle.px(34)));
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                double half = this.getWidth() * .5;
                boolean right = x >= half;
                String term = right ? this.second : this.first;
                if (term.isEmpty()) return true;
                double localX = right ? x - half : x;
                if (this.removable && localX >= half - SPlayerStyle.px(30)) {
                    MusicSearchOverlay.this.removeHistory(term);
                } else {
                    MusicSearchOverlay.this.submit(term, UnifiedMusicSearchService.Category.SONG);
                }
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            this.hover = SPlayerStyle.approach(this.hover, this.isHovering() ? 1f : 0f);
            double half = this.getWidth() * .5;
            if (!this.removable && this.hover > .01f) {
                SPlayerStyle.fill(this.getX(), this.getY(), this.getWidth(), this.getHeight(), SPlayerStyle.RADIUS_MD,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .045 * this.hover, this.getAlpha()));
            }
            if (this.removable) {
                double gap = SPlayerStyle.px(4);
                SPlayerStyle.fill(this.getX() + gap, this.getY() + SPlayerStyle.px(2), half - gap * 1.5,
                        this.getHeight() - SPlayerStyle.px(4), this.getHeight() * .5,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .055 + .025 * this.hover, this.getAlpha()));
                SPlayerStyle.fill(this.getX() + half + gap * .5, this.getY() + SPlayerStyle.px(2), half - gap * 1.5,
                        this.getHeight() - SPlayerStyle.px(4), this.getHeight() * .5,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .055 + .025 * this.hover, this.getAlpha()));
            }
            drawCell(this.first, this.firstRank, this.getX(), half);
            drawCell(this.second, this.secondRank, this.getX() + half, half);
        }

        private void drawCell(String term, int rank, double x, double width) {
            if (term.isEmpty()) return;
            double left = SPlayerStyle.px(8);
            if (rank > 0) {
                SPlayerStyle.text(FontManager.pf12, String.valueOf(rank), x + left,
                        this.getY() + this.getHeight() * .5, SPlayerStyle.px(20),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .48, this.getAlpha()));
                left += SPlayerStyle.px(24);
            }
            double right = width - left - (this.removable ? SPlayerStyle.px(26) : SPlayerStyle.px(8));
            SPlayerStyle.text(SPlayerStyle.textSm(false), term, x + left,
                    this.getY() + this.getHeight() * .5, Math.max(1, right),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), .96, this.getAlpha()));
            if (this.removable) {
                SPlayerStyle.text(SPlayerStyle.textXs(false), "×", x + width - SPlayerStyle.px(24),
                        this.getY() + this.getHeight() * .5, SPlayerStyle.px(16),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .55, this.getAlpha()));
            }
        }
    }

    private static final class TermRow extends Panel {
        private final String title;
        private final String detail;
        private final int index;
        private final boolean removable;
        private final Runnable action;
        private final Runnable remove;
        private final String kind;
        private float hover;

        TermRow(String title, String detail, int index, boolean removable, Runnable action, Runnable remove) {
            this(title, detail, index, removable, action, remove, "");
        }

        TermRow(String title, String detail, int index, boolean removable, Runnable action, Runnable remove, String kind) {
            this.title = title;
            this.detail = detail == null ? "" : detail;
            this.index = index;
            this.removable = removable;
            this.action = action;
            this.remove = remove;
            this.kind = kind == null ? "" : kind;
            this.setShouldOverrideMouseCursor(true);
            this.setBounds(0, 0, 1, SPlayerStyle.px(34));
            this.setBeforeRenderCallback(() -> this.setBounds(this.getParentWidth(), SPlayerStyle.px(34)));
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                if (this.removable && x >= this.getWidth() - SPlayerStyle.px(30)) {
                    if (this.remove != null) this.remove.run();
                } else if (this.action != null) {
                    this.action.run();
                }
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            this.hover = SPlayerStyle.approach(this.hover, this.isHovering() ? 1f : 0f);
            if (this.hover > .01f) {
                SPlayerStyle.fill(this.getX(), this.getY(), this.getWidth(), this.getHeight(), SPlayerStyle.RADIUS_MD,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .05 * this.hover, this.getAlpha()));
            }
            double left = SPlayerStyle.px(7);
            if (this.index > 0) {
                SPlayerStyle.text(FontManager.pf12, String.valueOf(this.index), this.getX() + left,
                        this.getY() + this.getHeight() * .5, SPlayerStyle.px(22),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .48, this.getAlpha()));
                left += SPlayerStyle.px(25);
            }
            double right = this.getWidth() - left - (this.removable ? SPlayerStyle.px(28) : SPlayerStyle.px(8));
            if (!this.kind.isEmpty() && !this.removable) right -= SPlayerStyle.px(44);
            SPlayerStyle.text(SPlayerStyle.textSm(false), this.title, this.getX() + left,
                    this.getY() + this.getHeight() * .5, Math.max(1, right),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), .96, this.getAlpha()));
            String trailing = this.removable ? "×" : !this.kind.isEmpty() ? this.kind : this.detail;
            if (!trailing.isEmpty()) {
                CFontRenderer font = SPlayerStyle.textXs(false);
                double trailingWidth = this.removable ? SPlayerStyle.px(20)
                        : Math.min(SPlayerStyle.px(120), font.getStringWidthD(trailing));
                SPlayerStyle.text(font, trailing, this.getX() + this.getWidth() - trailingWidth - SPlayerStyle.px(8),
                        this.getY() + this.getHeight() * .5, trailingWidth,
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), this.removable ? .55 : .62, this.getAlpha()));
            }
        }
    }
}
