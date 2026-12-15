package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSearchHistoryStore;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;
import com.muoniumplayer.core.ncm.music.NeteaseSearchSuggestService;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.panels.MusicSearchResultsPanel;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * SPlayer 风格的搜索弹窗：输入框、搜索历史、热搜榜、搜索建议，以及底部的按键提示。
 *
 * <p>外壳、输入框、历史标签与底栏按 SPlayer Next 的 {@code NavSearch.vue} 还原；热搜双列按
 * SPlayer 搜索弹窗的截图还原。历史与热搜是两块各自独立的栏目：各有标题、各自排版，
 * 历史不再和热搜挤在同一张两列表格里。</p>
 */
public final class MusicSearchOverlay extends ScaledDialogPanel {
    /** 双列热搜要给标题和热度数字留出各自的空间。 */
    private static final double DIALOG_WIDTH = SPlayerStyle.px(680);
    /** SPlayer 的 {@code rounded-xl}。 */
    private static final double DIALOG_RADIUS = SPlayerStyle.px(12);
    /** SPlayer 的 {@code top="12vh"}。 */
    private static final double DIALOG_TOP_RATIO = .12;
    /** SPlayer 正文的 {@code max-h-[65vh]}。 */
    private static final double BODY_MAX_RATIO = .65;
    /** 弹窗四周至少留出的空隙。 */
    private static final double DIALOG_MARGIN = SPlayerStyle.px(16);
    /** SPlayer 的 {@code px-4}。 */
    private static final double INSET = SPlayerStyle.px(20);
    /** SPlayer 的 {@code gap-4}：栏目之间、栏目内标题与内容的间距。 */
    private static final double GAP = SPlayerStyle.px(16);
    /** SPlayer 的 {@code gap-1.5}：历史标签之间。 */
    private static final double TAG_GAP = SPlayerStyle.px(6);
    /** SPlayer 输入框 {@code size="large"} 的 {@code h-10}。 */
    private static final double FIELD_HEIGHT = SPlayerStyle.px(46);
    /** SPlayer 标签 {@code size="medium"} 的 {@code h-6}。 */
    private static final double TAG_HEIGHT = SPlayerStyle.px(24);
    /** SPlayer 标签的 {@code max-w-50}，文案区上限。 */
    private static final double TAG_TEXT_MAX = SPlayerStyle.px(200);
    /** 栏目标题行高。 */
    private static final double HEADER_HEIGHT = SPlayerStyle.px(20);
    /**
     * 栏目之间的间距（SPlayer 的 {@code gap-4}）。滚动区只支持统一 spacing，
     * 所以间距由每个子项自带的上外边距表达，测高与排版才用的是同一组数。
     */
    private static final double SECTION_TOP = SPlayerStyle.px(16);
    /** 栏目标题到栏内内容的间距（SPlayer 的 {@code gap-2}）。 */
    private static final double CONTENT_TOP = SPlayerStyle.px(12);
    /** 热搜行高：SPlayer 的 {@code min-h-11}。 */
    private static final double HOT_ROW_HEIGHT = SPlayerStyle.px(44);
    /** 热搜两列之间的间距：SPlayer 的 {@code gap-x-2}。 */
    private static final double HOT_COLUMN_GAP = SPlayerStyle.px(8);
    /** 热搜格左右内边距。 */
    private static final double HOT_CELL_PAD = SPlayerStyle.px(8);
    /** 热搜名次列宽：SPlayer 的 {@code w-5}，名次在列内居中。 */
    private static final double HOT_RANK_WIDTH = SPlayerStyle.px(20);
    /** 名次列与关键词之间的间距：SPlayer 的 {@code gap-2.5}。 */
    private static final double HOT_RANK_GAP = SPlayerStyle.px(10);
    /** SPlayer 清空按钮 {@code size="tiny" circle} 的 {@code w-6}。 */
    private static final double CLEAR_BUTTON_SIZE = SPlayerStyle.px(24);
    /**
     * 正文右侧给滚动指示条留的槽。弹窗的内边距只有 16px，指示条若直接画在滚动区右缘，
     * 会落在这条带子里，和右列的热度值、右上角的清空按钮抢位置。让滚动区比内容区窄一个槽，
     * 指示条画在槽的正中：内容右缘与输入框右缘之间隔着整个槽，指示条两边各留一半。
     */
    private static final double SCROLL_GUTTER = SPlayerStyle.px(8);
    /** 正文底部留白：SPlayer 的 {@code pb-4}。 */
    private static final double BODY_BOTTOM = SPlayerStyle.px(16);
    /** 搜索建议行高：{@code py-1.5} 的一行 {@code text-sm}。 */
    private static final double TERM_ROW_HEIGHT = SPlayerStyle.px(40);
    private static final int HOT_LIMIT = 20;
    private static final String PLACEHOLDER = "搜索歌曲、歌手或专辑";
    /** 弹窗从 {@code scale(0.96)} 展开：SPlayer 的 {@code dialog-in-top}。 */
    private static final double DIALOG_START_SCALE = .96;
    /** 正文高度过渡：SPlayer 的 {@code transition-[height] duration-300 ease-out}。 */
    private static final double BODY_HEIGHT_MS = 180;

    private final MusicPlatform platform;
    private float fieldFocus;
    private final TextFieldWidget searchField = new TextFieldWidget(FontManager.pf16);
    private final ScrollPanel entries = new ScrollPanel();
    private final Panel clearHistory = new ClearHistoryButton();
    private List<String> history = Collections.emptyList();
    private List<UnifiedMusicSearchService.HotWord> hotWords = Collections.emptyList();
    private boolean hotLoading = true;
    private long historyStarted, hotStarted, suggestionsStarted;
    private float dialogAlpha;
    private List<NeteaseSearchSuggestService.Suggestion> visibleSuggestions = Collections.emptyList();
    /** 可被方向键选中的条目，顺序与界面从上到下一致；默认视图里搜索历史排最前。 */
    private final List<Entry> keyboardEntries = new ArrayList<>();
    /** 标签文案宽度缓存。键是关键词；字号或窗口比例变化时随 {@link #rebuildEntries} 整体清空。 */
    private final Map<String, Double> tagWidthCache = new HashMap<>();
    private String query = "";
    private UnifiedMusicSearchService.Category directCategory = UnifiedMusicSearchService.Category.SONG;

    void editSearch(MusicSearchResultsPanel results) {
        directCategory = results.category();
        searchField.setText(results.keyword());
        onTextChanged(results.keyword());
        searchField.getTextField().selectAll();
    }
    private String prefetchedQuery = "";
    private long queryChangedAt;
    private boolean closing;
    private int activeIndex = -1;
    private NCMPanel pendingPanel;
    /**
     * 弹窗的进场进度。曲线按方向切换：进场是 SPlayer 的 {@code dialog-in-top}
     * （240ms，平滑加速后收住），退场是 {@code dialog-out-top}（150ms，ease-in）。
     */
    private SPlayerSettingsMotion.Tween dialog = new SPlayerSettingsMotion.Tween(
            0, 240, TransitionCurveCache.COVER);
    /** 遮罩与弹窗分开计时：SPlayer 的 {@code overlay-in} 是 200ms ease-out 的纯淡入。 */
    private SPlayerSettingsMotion.Tween scrim = new SPlayerSettingsMotion.Tween(
            0, SPlayerSettingsMotion.DIALOG_IN_MS, SPlayerSettingsMotion.EASE_OUT);
    /** 首帧直接使用自然高度，只在内容变化时补间，避免打开时从一条细缝展开。 */
    private SPlayerSettingsMotion.Tween bodyHeight;
    private double externalAlpha = 1.0;
    private double dialogX, dialogY, dialogWidth, dialogHeight;
    /** 同一帧的绘制和点击共用此缩放。 */
    private double dialogScale = DIALOG_START_SCALE;

    public MusicSearchOverlay() {
        MusicPlatform selected = NeteaseMusicService.getCurrentPlatform();
        this.platform = selected == null ? MusicPlatform.NETEASE : selected;
    }

    @Override
    public MusicSearchOverlay setAlpha(float alpha) {
        // 整体透明度自己保管：正文只由滚动区传一次，子项不能再叠一次。
        this.externalAlpha = Math.max(0.0, Math.min(1.0, alpha));
        super.setAlpha(1.0f);
        return this;
    }

    @Override
    public void onInit() {
        this.getChildren().clear();
        this.addChild(this.searchField);
        this.searchField.setPlaceholder("");
        this.searchField.drawUnderline(false);
        this.searchField.setTextChangedCallback(this::onTextChanged);
        this.searchField.setOnKeyTypedCallback((character, keyCode) -> {
            if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
                this.activateSelected();
                return true;
            }
            if (keyCode == Keyboard.KEY_DOWN || keyCode == Keyboard.KEY_UP) {
                this.moveSelection(keyCode == Keyboard.KEY_DOWN ? 1 : -1);
                return true;
            }
            // ESC 由 NCMScreen 抢先处理；其余按键交给聚焦的输入框。
            return this.searchField.isFocused();
        });
        this.searchField.getTextField().setCanLoseFocus(false);
        this.searchField.setFocused(true);

        this.entries.setAlignment(ScrollPanel.Alignment.VERTICAL);
        this.entries.setSpacing(0);
        this.entries.setIndicatorInsideViewport();
        // 滚动区右侧让出一个槽，指示条居中落在槽里（负值 = 画到视口右外侧的留白）。
        this.entries.setIndicatorInsideInset(-SCROLL_GUTTER * .5);
        this.addChild(this.entries);

        this.clearHistory.setShouldOverrideMouseCursor(true);
        this.clearHistory.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            MultiThreadingUtil.runAsync(MusicSearchHistoryStore::clear);
            this.history = Collections.emptyList();
            this.rebuildEntries();
            return true;
        });
        this.rebuildEntries();
        MultiThreadingUtil.runAsync(() -> {
            List<String> saved = MusicSearchHistoryStore.getEntries();
            MultiThreadingUtil.runOnMainThread(() -> {
                if (this.closing || saved.isEmpty()) return;
                this.history = saved;
                this.historyStarted = SPlayerSettingsMotion.now();
                if (this.query.isEmpty()) this.refreshEntries();
            });
        });
        MultiThreadingUtil.runAsync(() -> {
            List<UnifiedMusicSearchService.HotWord> hot =
                    UnifiedMusicSearchService.hotWords(this.platform, HOT_LIMIT);
            MultiThreadingUtil.runOnMainThread(() -> {
                if (this.closing) return;
                this.hotWords = hot;
                this.hotLoading = false;
                this.hotStarted = SPlayerSettingsMotion.now();
                if (this.query.isEmpty()) this.refreshEntries();
            });
        });
    }

    private void onTextChanged(String value) {
        String next = value == null ? "" : value.trim();
        if (this.closing || next.equals(this.query)) return;
        this.query = next;
        this.entries.scrollToOffsetImmediately(0);
        this.queryChangedAt = SPlayerSettingsMotion.now();
        this.prefetchedQuery = "";
        this.visibleSuggestions = next.isEmpty() ? Collections.emptyList() : NeteaseSearchSuggestService.peek(next);
        this.suggestionsStarted = this.queryChangedAt;
        if (next.isEmpty()) this.historyStarted = this.hotStarted = this.queryChangedAt;
        this.rebuildEntries();
    }

    private void advanceSuggestions(long now) {
        if (this.closing || this.query.isEmpty()) return;
        if (!this.query.equals(this.prefetchedQuery)
                && now - this.queryChangedAt >= 300_000_000L) {
            this.prefetchedQuery = this.query;
            NeteaseSearchSuggestService.prefetch(this.query);
        }
        List<NeteaseSearchSuggestService.Suggestion> found = NeteaseSearchSuggestService.peek(this.query);
        if (found != this.visibleSuggestions) {
            this.visibleSuggestions = found;
            this.suggestionsStarted = now;
            this.refreshEntries();
        }
    }

    /** 异步补充的行不能抢走用户已经选中的历史词或直接搜索行。 */
    private void refreshEntries() {
        Entry selected = this.activeIndex < 0 ? null : this.keyboardEntries.get(this.activeIndex);
        this.rebuildEntries();
        if (selected == null) return;
        for (int i = 0; i < this.keyboardEntries.size(); i++) {
            Entry entry = this.keyboardEntries.get(i);
            if (entry.kind == selected.kind && entry.term.equals(selected.term)
                    && entry.widget.getClass() == selected.widget.getClass()) {
                this.activeIndex = i;
                return;
            }
        }
    }

    /** 列表内容变了就整棵重建，并把方向键的选中项复位（SPlayer：{@code watch(keyboardItems)}）。 */
    private void rebuildEntries() {
        this.entries.getChildren().clear();
        this.keyboardEntries.clear();
        this.activeIndex = -1;
        this.tagWidthCache.clear();
        if (!this.query.isEmpty()) {
            this.entries.addChild(new SectionHeader(SPlayerIcons.SEARCH, "搜索建议", ""));
            String word = this.query;
            TermRow quick = new TermRow("搜索「" + word + "」", directCategory.label, 0, CONTENT_TOP,
                    word, directCategory);
            this.entries.addChild(this.register(quick, quick.term, quick.kind));
            int index = 0;
            for (NeteaseSearchSuggestService.Suggestion suggestion : this.visibleSuggestions) {
                if (suggestion == null || suggestion.text == null || suggestion.text.trim().isEmpty()) continue;
                String text = suggestion.text.trim();
                UnifiedMusicSearchService.Category kind = category(suggestion.kind);
                TermRow row = new TermRow(text, suggestion.detail, ++index, 0.0, text, kind);
                this.entries.addChild(this.register(row, row.term, row.kind));
            }
            return;
        }
        if (!this.history.isEmpty()) {
            SectionHeader header = new SectionHeader(SPlayerIcons.HISTORY, "搜索历史", "");
            header.addChild(this.clearHistory);
            this.clearHistory.setBeforeRenderCallback(() -> this.clearHistory.setBounds(
                    header.getWidth() - CLEAR_BUTTON_SIZE, (HEADER_HEIGHT - CLEAR_BUTTON_SIZE) * .5,
                    CLEAR_BUTTON_SIZE, CLEAR_BUTTON_SIZE));
            this.entries.addChild(header);
            HistoryTagFlow flow = new HistoryTagFlow(CONTENT_TOP);
            for (HistoryTag tag : flow.tags) this.register(tag, tag.term, UnifiedMusicSearchService.Category.SONG);
            this.entries.addChild(flow);
        }
        // 没有历史时热搜就是第一个栏目，不再要栏目间距。
        double hotHeaderTop = this.history.isEmpty() ? 0.0 : SECTION_TOP;
        this.entries.addChild(new SectionHeader(SPlayerIcons.FLAME, "热搜榜", this.platform.getDisplayName(),
                hotHeaderTop));
        if (this.hotWords.isEmpty()) {
            this.entries.addChild(this.hotLoading ? new HotPlaceholder() : new EmptyRow("热搜暂不可用", CONTENT_TOP));
            return;
        }
        int count = Math.min(HOT_LIMIT, this.hotWords.size());
        for (int index = 0; index < count; index += 2) {
            UnifiedMusicSearchService.HotWord first = this.hotWords.get(index);
            UnifiedMusicSearchService.HotWord second = index + 1 < count ? this.hotWords.get(index + 1) : null;
            HotPairRow row = new HotPairRow(first, index + 1, second, index + 2,
                    index == 0 ? CONTENT_TOP : 0.0);
            this.entries.addChild(row);
            // 阅读顺序是「左 1、右 2」，方向键照这个顺序走。
            if (first != null) this.register(row.left, first.word, UnifiedMusicSearchService.Category.SONG);
            if (second != null) this.register(row.right, second.word, UnifiedMusicSearchService.Category.SONG);
        }
    }

    private <W extends AbstractWidget<?>> W register(W widget, String term,
                                                     UnifiedMusicSearchService.Category kind) {
        this.keyboardEntries.add(new Entry(widget, term, kind));
        return widget;
    }

    private void moveSelection(int step) {
        int count = this.keyboardEntries.size();
        if (count == 0) return;
        this.activeIndex = this.activeIndex < 0 && step < 0 ? count - 1 : (this.activeIndex + step + count) % count;
        this.ensureEntryVisible(this.keyboardEntries.get(this.activeIndex));
    }

    /** 回车：有选中项就执行它，否则搜索输入框里的关键词（SPlayer 的 {@code onKeydown}）。 */
    private void activateSelected() {
        if (this.activeIndex >= 0 && this.activeIndex < this.keyboardEntries.size()) {
            Entry entry = this.keyboardEntries.get(this.activeIndex);
            this.submit(entry.term, entry.kind);
        } else {
            this.submit(this.query, directCategory);
        }
    }

    /** 让选中项留在滚动视口里，等价于 SPlayer 的 {@code scrollIntoView({block: "nearest"})}。 */
    private void ensureEntryVisible(Entry entry) {
        AbstractWidget<?> widget = entry.widget;
        // 子项的 X/Y 是绝对坐标，换回滚动区的内容坐标再比较。
        double top = widget.getY() - this.entries.getY() + this.entries.actualScrollOffset - SPlayerStyle.px(4);
        double bottom = top + widget.getHeight() + SPlayerStyle.px(8);
        double viewport = this.entries.getHeight();
        double target = this.entries.targetScrollOffset;
        if (top < target) target = Math.max(0.0, top);
        else if (bottom - viewport > target) target = bottom - viewport;
        this.entries.targetScrollOffset = Math.max(0.0, target);
    }

    private boolean isSelected(AbstractWidget<?> widget) {
        return this.activeIndex >= 0 && this.activeIndex < this.keyboardEntries.size()
                && this.keyboardEntries.get(this.activeIndex).widget == widget;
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

    private void submit(String text, UnifiedMusicSearchService.Category kind) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty() || this.closing) return;
        MultiThreadingUtil.runAsync(() -> MusicSearchHistoryStore.add(value));
        this.pendingPanel = new MusicSearchResultsPanel(value, this.platform, kind);
        this.requestClose();
    }

    public void requestClose() {
        if (this.closing) return;
        this.searchField.setFocused(false);
        // 退场换一条曲线和时长：从当前进度出发，入场中途被关掉也不会跳变。
        this.dialog = new SPlayerSettingsMotion.Tween(this.dialog.value(),
                SPlayerSettingsMotion.DIALOG_OUT_MS, SPlayerSettingsMotion.EASE_IN);
        this.scrim = new SPlayerSettingsMotion.Tween(this.scrim.value(),
                SPlayerSettingsMotion.DIALOG_OUT_MS, SPlayerSettingsMotion.EASE_IN);
        this.closing = true;
    }

    @Override
    protected boolean isDismissing() {
        return this.closing;
    }

    public boolean shouldClose() {
        // 已请求关闭、且两条退场补间都走完，宿主才可以回收这一层。
        return this.closing && this.dialog.value() <= 0.0 && this.scrim.value() <= 0.0;
    }

    public NCMPanel consumePendingPanel() {
        NCMPanel next = this.pendingPanel;
        this.pendingPanel = null;
        return next;
    }

    @Override
    public void renderWidget(double mouseX, double mouseY, int dWheel) {
        if (isHidden()) return;
        if (!this.closing && !this.searchField.isFocused()) {
            this.searchField.setFocused(true);
        }
        long now = SPlayerSettingsMotion.now();
        this.advanceSuggestions(now);
        double shown = this.closing ? 0.0 : 1.0;
        double dialog = this.dialog.update(shown, now);
        double scrim = this.scrim.update(shown, now);
        this.dialogAlpha = (float) (this.externalAlpha * dialog);
        float scrimAlpha = (float) (this.externalAlpha * scrim);
        // 连同完全透明的最后一帧一起更新。
        this.dialogScale = DIALOG_START_SCALE + (1.0 - DIALOG_START_SCALE) * dialog;
        double width = this.getWidth();
        double height = this.getHeight();

        // 外壳与正文共用测宽，正文最多占视口高度的 65%。
        double header = SPlayerStyle.px(16) + FIELD_HEIGHT + SPlayerStyle.px(12);
        this.dialogWidth = Math.min(DIALOG_WIDTH, Math.max(1.0, width - DIALOG_MARGIN * 2));
        double maxBody = Math.max(1.0, height * BODY_MAX_RATIO);
        double bodyTarget = Math.min(maxBody, this.measureContentHeight());
        // 退场时正文高度保持不动，只让弹窗缩回去，内容不会在关闭的一瞬重新排版。
        if (this.bodyHeight == null) {
            this.bodyHeight = new SPlayerSettingsMotion.Tween(bodyTarget, BODY_HEIGHT_MS, SPlayerSettingsMotion.EASE_OUT);
        }
        double body = this.bodyHeight.update(this.closing ? this.bodyHeight.value() : bodyTarget, now);
        this.dialogHeight = Math.min(Math.max(1.0, height - DIALOG_MARGIN * 2),
                header + body + BODY_BOTTOM);
        this.dialogX = (width - this.dialogWidth) * .5;
        double preferredTop = Math.max(DIALOG_MARGIN, height * DIALOG_TOP_RATIO);
        // 预留正文展开的空间。输入、联想和热搜切换时光标纵坐标保持不变。
        this.dialogY = Math.min(preferredTop,
                Math.max(DIALOG_MARGIN, height - DIALOG_MARGIN - header - maxBody - BODY_BOTTOM));
        drawFrame(mouseX, mouseY, dWheel, dialogX, dialogY, dialogWidth, dialogHeight,
                dialogScale, dialogAlpha, scrimAlpha);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        double x = this.getX();
        double y = this.getY();
        NcmExpressivePalette palette = NcmExpressivePalette.live();
        double left = x + this.dialogX;
        double top = y + this.dialogY;
        if (dialogAlpha <= .003f) return;
        SPlayerStyle.fill(left, top, this.dialogWidth, this.dialogHeight, DIALOG_RADIUS,
                SPlayerStyle.a(palette.container(), 1.0, dialogAlpha));
        SPlayerStyle.stroke(left, top, this.dialogWidth, this.dialogHeight, DIALOG_RADIUS,
                SPlayerStyle.px(1), SPlayerStyle.a(palette.outline(), .30, dialogAlpha));

        // 输入框：px-4 pt-4 pb-3 包着 h-10 的输入框。
        double fieldX = this.dialogX + INSET;
        double fieldY = this.dialogY + SPlayerStyle.px(16);
        double fieldWidth = Math.max(1.0, this.dialogWidth - INSET * 2);
        SPlayerStyle.fill(x + fieldX, y + fieldY, fieldWidth, FIELD_HEIGHT, SPlayerStyle.RADIUS_LG,
                SPlayerStyle.a(palette.input(), 1.0, dialogAlpha));
        fieldFocus = SPlayerStyle.approach(fieldFocus, !closing && searchField.isFocused() ? 1f : 0f);
        if (fieldFocus > 0) {
            double ring = SPlayerStyle.px(2);
            SPlayerStyle.stroke(x + fieldX - ring, y + fieldY - ring, fieldWidth + ring * 2,
                    FIELD_HEIGHT + ring * 2, SPlayerStyle.RADIUS_LG + ring, ring,
                    SPlayerStyle.a(SPlayerStyle.primary(), .12 * fieldFocus, dialogAlpha));
        }
        SPlayerStyle.stroke(x + fieldX, y + fieldY, fieldWidth, FIELD_HEIGHT, SPlayerStyle.RADIUS_LG,
                SPlayerStyle.px(1), SPlayerStyle.a(SPlayerStyle.primary(), .2 + .28 * fieldFocus, dialogAlpha));
        double textX = fieldX + SPlayerStyle.px(40);
        SPlayerIcons.draw(SPlayerIcons.SEARCH, x + fieldX + SPlayerStyle.px(20),
                y + fieldY + FIELD_HEIGHT * .5, SPlayerStyle.px(16),
                SPlayerStyle.a(SPlayerStyle.primary(), .90, dialogAlpha));
        this.searchField.setBounds(textX, fieldY, Math.max(1.0, fieldX + fieldWidth - textX), FIELD_HEIGHT);
        this.searchField.setColor(palette.text());
        this.searchField.setAlpha(dialogAlpha);
        // 占位文案自己画：输入框内置占位的字号与颜色走的是另一套，和 SPlayer 对不上。
        if (this.searchField.getText().isEmpty()) {
            SPlayerStyle.text(SPlayerStyle.textBase(false), PLACEHOLDER, x + textX,
                    y + fieldY + FIELD_HEIGHT * .5, Math.max(1.0, fieldX + fieldWidth - textX - INSET),
                    SPlayerStyle.a(palette.muted(), .72, dialogAlpha));
        }

        // 正文：px-4 pb-4 的滚动区，右侧再让出一个滚动条槽，指示条不压内容。
        double bodyTop = fieldY + FIELD_HEIGHT + SPlayerStyle.px(12);
        double contentWidth = this.bodyWidth();
        this.entries.setBounds(this.dialogX + INSET, bodyTop, contentWidth,
                Math.max(1.0, this.dialogHeight - (bodyTop - this.dialogY) - BODY_BOTTOM));
        this.entries.setAlpha(dialogAlpha);
    }


    /** 正文自然高度，供外壳按内容收缩（SPlayer 的 {@code height: auto}）。 */
    private double measureContentHeight() {
        // 各子项的高度已含自己的上外边距，这里只做相加，与滚动区的排版是同一组数。
        // 不含底部留白 pb-4：那一截由外壳加，正文滚动区再让出来，各算一次。
        if (!this.query.isEmpty()) {
            return HEADER_HEIGHT + CONTENT_TOP + this.keyboardEntries.size() * TERM_ROW_HEIGHT;
        }
        double total = 0.0;
        if (!this.history.isEmpty()) {
            total += HEADER_HEIGHT + CONTENT_TOP + this.measureHistoryFlowHeight() + SECTION_TOP;
        }
        total += HEADER_HEIGHT + CONTENT_TOP;
        int hotRows = (int) Math.ceil(Math.min(HOT_LIMIT, this.hotWords.size()) / 2.0);
        total += (this.hotWords.isEmpty() ? (this.hotLoading ? HotPlaceholder.ROWS : 1) : hotRows) * HOT_ROW_HEIGHT;
        return total;
    }

    private double measureHistoryFlowHeight() {
        int rows = this.layoutTags(this.history, null, this.bodyWidth());
        return rows * TAG_HEIGHT + (rows - 1) * TAG_GAP;
    }

    private double bodyWidth() {
        // 与 onRender 里滚动区的宽度是同一个量：扣掉两侧内边距，再扣掉右侧的滚动条槽。
        // 测高靠它数历史标签的行数，和实际排版必须用同一把尺子。
        return Math.max(1.0, Math.min(DIALOG_WIDTH, this.getWidth() - DIALOG_MARGIN * 2)
                - INSET * 2 - SCROLL_GUTTER);
    }

    /** 一枚历史标签的宽度：文案（超宽截断）+ 左内边距 + 关闭按钮位。 */
    private double tagWidth(String term) {
        Double cached = this.tagWidthCache.get(term);
        if (cached != null) return cached;
        CFontRenderer font = SPlayerStyle.textSm(false);
        double width = font.getStringWidthD(SPlayerStyle.truncate(font, term, TAG_TEXT_MAX))
                + SPlayerStyle.px(20) + SPlayerStyle.px(18);
        this.tagWidthCache.put(term, width);
        return width;
    }

    /**
     * 历史标签的流式排版（SPlayer 的 {@code flex flex-wrap gap-1.5}）：放不下就换行。
     * {@code into} 为 null 时只数行数，给测高用；两处共用同一条换行规则，高度才对得上。
     */
    private int layoutTags(List<String> terms, List<HistoryTag> into, double limit) {
        return this.layoutTags(terms, into, limit, 0.0);
    }

    /** 同上；{@code offsetY} 是整片标签在容器里的起始 y（容器自带的上外边距）。 */
    private int layoutTags(List<String> terms, List<HistoryTag> into, double limit, double offsetY) {
        double cursorX = 0.0;
        double cursorY = offsetY;
        int rows = 1;
        for (int index = 0; index < terms.size(); index++) {
            double tagWidth = Math.min(this.tagWidth(terms.get(index)), limit);
            if (cursorX > 0.0 && cursorX + TAG_GAP + tagWidth > limit) {
                cursorX = 0.0;
                cursorY += TAG_HEIGHT + TAG_GAP;
                rows++;
            }
            if (into != null) {
                into.get(index).setBounds(cursorX, cursorY, tagWidth, TAG_HEIGHT);
            }
            cursorX += (cursorX > 0.0 ? TAG_GAP : 0.0) + tagWidth;
        }
        return rows;
    }

    /** 方向键可选中的一条：它对应的控件、提交的关键词与搜索类别。 */
    private static final class Entry {
        final AbstractWidget<?> widget;
        final String term;
        final UnifiedMusicSearchService.Category kind;

        Entry(AbstractWidget<?> widget, String term, UnifiedMusicSearchService.Category kind) {
            this.widget = widget;
            this.term = term;
            this.kind = kind;
        }
    }

    /** 栏目标题：主色图标 + 主色文字（{@code text-sm font-medium text-primary}），可带平台后缀。 */
    private static final class SectionHeader extends Panel {
        private final String icon;
        private final String text;
        private final String trailing;
        /** 标题行上方的外边距；栏目之间是 16px，第一个栏目是 0。 */
        private final double top;

        SectionHeader(String icon, String text, String trailing) {
            this(icon, text, trailing, 0.0);
        }

        SectionHeader(String icon, String text, String trailing, double top) {
            this.icon = icon;
            this.text = text;
            this.trailing = trailing == null ? "" : trailing;
            this.top = top;
            this.setClickable(false);
            this.setBounds(1, top + HEADER_HEIGHT);
            this.setBeforeRenderCallback(() -> this.setBounds(this.getParentWidth(), top + HEADER_HEIGHT));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = this.getAlpha();
            double centerY = this.getY() + this.top + HEADER_HEIGHT * .5;
            double cursor = this.getX() + SPlayerStyle.px(8);
            SPlayerIcons.draw(this.icon, cursor + SPlayerStyle.px(8), centerY, SPlayerStyle.px(16),
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
            cursor += SPlayerStyle.px(22);
            CFontRenderer font = SPlayerStyle.textSm(true);
            SPlayerStyle.text(font, this.text, cursor, centerY, 0,
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
            cursor += font.getStringWidthD(this.text) + SPlayerStyle.px(6);
            if (!this.trailing.isEmpty()) {
                SPlayerStyle.text(SPlayerStyle.textSm(false), "· " + this.trailing, cursor, centerY,
                        Math.max(1.0, this.getX() + this.getWidth() - SPlayerStyle.px(56) - cursor),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .7, alpha));
            }
        }
    }

    /** 搜索历史栏目标题下面那一片标签：自身不画东西，只负责给标签摆位。 */
    private final class HistoryTagFlow extends Panel {
        final List<HistoryTag> tags = new ArrayList<>();
        private final double top;

        HistoryTagFlow(double top) {
            this.top = top;
            this.setClickable(false);
            for (String term : MusicSearchOverlay.this.history) this.tags.add(new HistoryTag(term, this.tags.size()));
            for (HistoryTag tag : this.tags) this.addChild(tag);
            // 高度要等首帧排完版才准：先按测高占位，之后每帧跟实测值走。
            this.setBounds(1, top + MusicSearchOverlay.this.measureHistoryFlowHeight());
            this.setBeforeRenderCallback(() -> {
                int rows = MusicSearchOverlay.this.layoutTags(MusicSearchOverlay.this.history,
                        this.tags, this.getParentWidth(), this.top);
                this.setBounds(0, this.getRelativeY(), this.getParentWidth(), top
                        + rows * TAG_HEIGHT + (rows - 1) * TAG_GAP);
            });
        }
    }

    /** 同一批共用时钟，只错开前几行，滚动后才露出的条目不用重新排队。 */
    private abstract class SearchEntry extends Panel {
        private final SPlayerSettingsMotion.Tween hoverMotion =
                new SPlayerSettingsMotion.Tween(0, 145, SPlayerSettingsMotion.EASE_OUT);
        private final long started;
        private final int order;
        private double reveal;
        double lift;

        SearchEntry(long started, int order) {
            this.started = started;
            this.order = order;
        }

        @Override
        protected boolean testHovered(double x, double y) {
            return isClickable() && super.testHovered(x, y - lift);
        }

        @Override
        protected boolean shouldClickChildren(double x, double y) {
            return testHovered(x, y);
        }

        double highlight() {
            long now = SPlayerSettingsMotion.now();
            boolean selected = isSelected(this);
            if (reveal < 1) {
                reveal = started == 0 || selected ? 1
                        : SPlayerSettingsMotion.enter(started, now, order, 190, TransitionCurveCache.MOTION);
                setAlpha((float) reveal);
                setClickable(reveal > .12);
                lift = SPlayerStyle.px(5) * (1 - reveal);
            }
            return hoverMotion.update(selected ? 1 : isHovering() ? .6 : 0, now);
        }
    }

    /** 单枚历史标签：圆角胶囊、软底；点标签搜索，点右侧 × 移除。 */
    private final class HistoryTag extends SearchEntry {
        private final String term;

        HistoryTag(String term, int order) {
            super(historyStarted, order);
            this.term = term == null ? "" : term;
            this.setShouldOverrideMouseCursor(true);
            this.setBounds(1, TAG_HEIGHT);
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                if (x >= this.getWidth() - SPlayerStyle.px(24)) {
                    MusicSearchOverlay.this.removeHistory(this.term);
                } else {
                    MusicSearchOverlay.this.submit(this.term, UnifiedMusicSearchService.Category.SONG);
                }
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double hover = highlight();
            float alpha = this.getAlpha();
            // STag default soft：bg-on-surface/12；悬停与键盘选中：/20。
            double fill = .12 + .08 * hover;
            SPlayerStyle.fill(this.getX(), this.getY() + lift, this.getWidth(), this.getHeight(),
                    this.getHeight() * .5, SPlayerStyle.a(SPlayerStyle.onSurface(), fill, alpha));
            SPlayerStyle.text(SPlayerStyle.textSm(false), this.term, this.getX() + SPlayerStyle.px(10),
                    this.getY() + lift + this.getHeight() * .5, Math.max(1.0, this.getWidth() - SPlayerStyle.px(34)),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
            SPlayerIcons.draw(SPlayerIcons.CLOSE, this.getX() + this.getWidth() - SPlayerStyle.px(13),
                    this.getY() + lift + this.getHeight() * .5, SPlayerStyle.px(11),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .85, alpha));
        }
    }

    /** 热搜行里的一格：左右两格各有热区，悬停、点击、键盘选中都只落在其中一格。 */
    private final class HotCell extends SearchEntry {
        private final UnifiedMusicSearchService.HotWord word;
        private final int rank;

        private final String rankText, heatText;

        HotCell(UnifiedMusicSearchService.HotWord word, int rank) {
            super(hotStarted, (rank - 1) / 2);
            this.rankText = String.valueOf(rank);
            this.heatText = word != null && word.score > 0 ? formatHeat(word.score) : "";
            this.word = word;
            this.rank = rank;
            this.setShouldOverrideMouseCursor(true);
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0 || this.word == null || this.word.word.isEmpty()) return false;
                MusicSearchOverlay.this.submit(this.word.word, UnifiedMusicSearchService.Category.SONG);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            if (this.word == null || this.word.word.isEmpty()) return;
            double hover = highlight();
            float alpha = this.getAlpha();
            if (hover > .01f) {
                SPlayerStyle.fill(this.getX(), this.getY() + lift, this.getWidth(), this.getHeight(),
                        SPlayerStyle.RADIUS_MD,
                        SPlayerStyle.a(SPlayerStyle.primary(), .15 * hover, alpha));
            }
            double centerY = this.getY() + lift + this.getHeight() * .5;
            // SPlayer：名次占 w-5（20px）的固定列并在列内居中，semibold；标题左缘自然对齐。
            CFontRenderer rankFont = SPlayerStyle.textSm(true);
            String label = this.rankText;
            double rankCenter = this.getX() + HOT_CELL_PAD + HOT_RANK_WIDTH * .5;
            SPlayerStyle.text(rankFont, label, rankCenter - rankFont.getStringWidthD(label) * .5, centerY, 0,
                    SPlayerStyle.a(this.rank <= 3 ? SPlayerStyle.primary() : SPlayerStyle.onSurfaceVariant(),
                            this.rank <= 3 ? 1 : .72, alpha));
            // 热度值：text-xs、等宽数字，右对齐贴列右缘；上游没给 score 就不占位。
            String heat = this.getWidth() >= SPlayerStyle.px(168) ? this.heatText : "";
            CFontRenderer heatFont = SPlayerStyle.textXs(false);
            double heatWidth = heat.isEmpty() ? 0.0 : heatFont.getStringWidthD(heat);
            if (!heat.isEmpty()) {
                SPlayerStyle.text(heatFont, heat, this.getX() + this.getWidth() - HOT_CELL_PAD - heatWidth,
                        centerY, heatWidth, SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, alpha));
            }
            double titleX = this.getX() + HOT_CELL_PAD + HOT_RANK_WIDTH + HOT_RANK_GAP;
            double titleWidth = this.getX() + this.getWidth() - HOT_CELL_PAD - heatWidth
                    - (heatWidth > 0.0 ? HOT_RANK_GAP : 0.0) - titleX;
            SPlayerStyle.text(SPlayerStyle.textSm(false), this.word.word, titleX, centerY,
                    Math.max(1.0, titleWidth), SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
        }

        /** 万以上保留一位小数（93542 → 9.4万），与搜索结果页的播放次数同一口径。 */
        private String formatHeat(long score) {
            if (score >= 10_000L) return String.format(Locale.ROOT, "%.1f万", score / 10_000.0);
            return String.valueOf(score);
        }
    }

    /** 热搜的一行：左格 1、3、5…，右格 2、4、6…。行本身不响应输入，全交给两个子格。 */
    private final class HotPairRow extends Panel {
        final HotCell left;
        final HotCell right;
        private final double top;

        HotPairRow(UnifiedMusicSearchService.HotWord first, int firstRank,
                   UnifiedMusicSearchService.HotWord second, int secondRank, double top) {
            this.top = top;
            this.setClickable(false);
            this.setBounds(1, top + HOT_ROW_HEIGHT);
            this.left = new HotCell(first, firstRank);
            this.right = new HotCell(second, secondRank);
            this.addChild(this.left, this.right);
            this.setBeforeRenderCallback(() -> {
                this.setBounds(this.getParentWidth(), top + HOT_ROW_HEIGHT);
                double half = this.getWidth() * .5;
                double halfGap = HOT_COLUMN_GAP * .5;
                // 内容落在扣掉上外边距之后的 45px 里。
                // 两列中间留出沟槽：左列的热度值、右列的名次各退开半个沟槽。
                this.left.setBounds(0, top, half - halfGap, HOT_ROW_HEIGHT);
                this.right.setBounds(half + halfGap, top, half - halfGap, HOT_ROW_HEIGHT);
                // 最后一行可能只有左格：右格不画也不接收输入。
                this.right.setHidden(this.right.word == null);
            });
        }
    }

    /** 搜索建议里的一行：左侧是序号，右侧是补充说明。 */
    private final class TermRow extends SearchEntry {
        private final String title;
        private final String detail;
        private final int index;
        private final double top;
        /** 点这一行时真正拿去搜的关键词；「搜索「x」」那一行的 title 带了装饰，不能直接用。 */
        private final String term;
        private final UnifiedMusicSearchService.Category kind;

        TermRow(String title, String detail, int index, double top, String term,
                UnifiedMusicSearchService.Category kind) {
            super(index == 0 ? 0 : suggestionsStarted, Math.max(0, index - 1));
            this.title = title == null ? "" : title;
            this.detail = detail == null ? "" : detail;
            this.index = index;
            this.top = top;
            this.term = term == null ? "" : term;
            this.kind = kind;
            this.setShouldOverrideMouseCursor(true);
            this.setBounds(1, top + TERM_ROW_HEIGHT);
            this.setBeforeRenderCallback(() -> this.setBounds(this.getParentWidth(), top + TERM_ROW_HEIGHT));
            // 点击这一行就是按它的关键词搜索（原先只吞掉点击、没有动作）。
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                MusicSearchOverlay.this.submit(this.term, this.kind);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double hover = highlight();
            float alpha = this.getAlpha();
            if (hover > .01f) {
                SPlayerStyle.fill(this.getX(), this.getY() + lift + this.top, this.getWidth(), TERM_ROW_HEIGHT,
                        SPlayerStyle.RADIUS_MD, SPlayerStyle.a(SPlayerStyle.primary(), .15 * hover, alpha));
            }
            double centerY = this.getY() + lift + this.top + TERM_ROW_HEIGHT * .5;
            double left = this.getX() + SPlayerStyle.px(8);
            if (this.index > 0) {
                String label = String.valueOf(this.index);
                CFontRenderer rankFont = SPlayerStyle.textSm(false);
                double rankRight = left + SPlayerStyle.px(12);
                SPlayerStyle.text(rankFont, label, rankRight - rankFont.getStringWidthD(label), centerY, 0,
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .45, alpha));
                left = rankRight + SPlayerStyle.px(14);
            }
            CFontRenderer font = SPlayerStyle.textSm(false);
            CFontRenderer trailingFont = SPlayerStyle.textXs(false);
            String trailing = this.detail;
            double trailingWidth = trailing.isEmpty() ? 0.0
                    : Math.min(Math.min(this.getWidth() * .35, SPlayerStyle.px(160)), trailingFont.getStringWidthD(trailing));
            if (!trailing.isEmpty()) {
                SPlayerStyle.text(trailingFont, trailing, this.getX() + this.getWidth()
                                - SPlayerStyle.px(8) - trailingWidth, centerY, trailingWidth,
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .6, alpha));
            }
            SPlayerStyle.text(font, this.title, left, centerY,
                    Math.max(1.0, this.getX() + this.getWidth() - trailingWidth - SPlayerStyle.px(16) - left),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), .92, alpha));
        }
    }

    private static final class HotPlaceholder extends Panel {
        static final int ROWS = 3;

        HotPlaceholder() {
            setClickable(false);
            setBounds(1, CONTENT_TOP + ROWS * HOT_ROW_HEIGHT);
            setBeforeRenderCallback(() -> setBounds(getParentWidth(), getHeight()));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double column = (getWidth() - HOT_COLUMN_GAP) * .5;
            double phase = SPlayerSettingsMotion.now() % 1_600_000_000L * (2 * Math.PI / 1_600_000_000L);
            for (int i = 0; i < ROWS * 2; i++) {
                double x = getX() + (i % 2) * (column + HOT_COLUMN_GAP) + HOT_CELL_PAD;
                double y = getY() + CONTENT_TOP + (i / 2 + .5) * HOT_ROW_HEIGHT;
                int ink = SPlayerStyle.a(SPlayerStyle.onSurface(), .095 + .035 * Math.sin(phase - i * .55), getAlpha());
                double r = SPlayerStyle.px(5);
                SPlayerStyle.fill(x, y - r, 2 * r, 2 * r, r, ink);
                SPlayerStyle.fill(x + HOT_RANK_WIDTH + HOT_RANK_GAP, y - r, column * (.36 + .08 * (i % 3)),
                        2 * r, r, ink);
            }
        }
    }

    private static final class EmptyRow extends Panel {
        private final String text;
        private final double top;

        EmptyRow(String text, double top) {
            this.text = text;
            this.top = top;
            this.setClickable(false);
            this.setBounds(1, top + HOT_ROW_HEIGHT);
            this.setBeforeRenderCallback(() -> this.setBounds(this.getParentWidth(), top + HOT_ROW_HEIGHT));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerStyle.text(SPlayerStyle.textSm(false), this.text, this.getX() + SPlayerStyle.px(8),
                    this.getY() + this.top + this.getHeight() * .5, Math.max(1.0, this.getWidth() - SPlayerStyle.px(16)),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .6, this.getAlpha()));
        }
    }

    /** 清空搜索历史：24px 的圆形图标按钮（SPlayer 的 {@code variant="ghost" size="tiny" circle}）。 */
    private static final class ClearHistoryButton extends Panel {
        @Override
        protected boolean shouldClickChildren(double x, double y) {
            return testHovered(x, y);
        }

        private final SPlayerSettingsMotion.Tween hoverMotion =
                new SPlayerSettingsMotion.Tween(0, 145, SPlayerSettingsMotion.EASE_OUT);

        ClearHistoryButton() {
            this.setBounds(CLEAR_BUTTON_SIZE, CLEAR_BUTTON_SIZE);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double hover = hoverMotion.update(isHovering() ? 1 : 0, SPlayerSettingsMotion.now());
            float alpha = this.getAlpha();
            if (hover > .01f) {
                SPlayerStyle.fill(this.getX(), this.getY(), this.getWidth(), this.getHeight(),
                        this.getHeight() * .5,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .12 * hover, alpha));
            }
            SPlayerIcons.draw(SPlayerIcons.TRASH, this.getX() + this.getWidth() * .5,
                    this.getY() + this.getHeight() * .5, SPlayerStyle.px(12),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), hover > .5f ? 1.0 : .75, alpha));
        }
    }
}
