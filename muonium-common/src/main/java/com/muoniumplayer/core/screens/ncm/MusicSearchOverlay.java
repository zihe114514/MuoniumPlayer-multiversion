package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSearchHistoryStore;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.SearchSuggestService;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.screens.ncm.panels.IconGesture;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.panels.MusicSearchResultsPanel;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.cursor.CursorUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * SPlayer 风格的搜索弹窗：输入框、搜索历史、热搜榜、搜索建议，以及输入框内的按键提示。
 *
 * <p>弹窗沿用播放器的标题字阶和设置面板的阴影。输入框固定，历史和热搜按正文宽度排版。</p>
 */
public final class MusicSearchOverlay extends ScaledDialogPanel {
    /** 双列热搜要给标题和热度数字留出各自的空间。 */
    private static final double DIALOG_WIDTH = SPlayerStyle.px(680);
    /** 与音效控制台的主面板一致。 */
    private static final double DIALOG_RADIUS = SPlayerStyle.px(18);
    private final IconGesture lens = new IconGesture();
    private final IconGesture closeIcon = new IconGesture();
    private final IconGesture erase = new IconGesture();
    private final ActionFeedback dismiss = new ActionFeedback();
    private double fieldTop, closeX, closeY;
    private boolean showHeading;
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
    private static final String PLACEHOLDER = "搜索歌曲、歌手、专辑或歌单";
    /** 弹窗从 {@code scale(0.96)} 展开：SPlayer 的 {@code dialog-in-top}。 */
    private static final double DIALOG_START_SCALE = .96;
    /** 正文高度过渡：SPlayer 的 {@code transition-[height] duration-300 ease-out}。 */
    private static final double BODY_HEIGHT_MS = 180;

    private final MusicPlatform platform;
    private float fieldFocus;
    private final WidgetFeedback.Pulse clearFeedback = new WidgetFeedback.Pulse();
    private final WidgetFeedback.Pulse emptyFeedback = new WidgetFeedback.Pulse();
    private float clearReveal;
    private double clearX, clearY, clearSize;
    private double lastPointerX, lastPointerY;
    private boolean pointerKnown;
    private static final double SINGLE_COLUMN_BELOW = SPlayerStyle.px(394);
    private final TextFieldWidget searchField = new TextFieldWidget(FontManager.pf16);
    private final ScrollPanel entries = new ScrollPanel();
    private final ClearHistoryButton clearHistory = new ClearHistoryButton();
    private List<String> history = Collections.emptyList();
    private SearchHistoryMotion historyMotion;
    private HistoryTagFlow historyFlow;
    private SearchEntry confirmed;
    private final ActionFeedback fieldTap = new ActionFeedback();
    private List<UnifiedMusicSearchService.HotWord> hotWords = Collections.emptyList();
    private boolean hotLoading = true;
    private long historyStarted, hotStarted, suggestionsStarted;
    private float dialogAlpha;
    private List<SearchSuggestService.Suggestion> visibleSuggestions = Collections.emptyList();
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
    private double measuredEntryWidth = -1;
    private boolean alignSelection;
    private NCMPanel pendingPanel;
    /**
     * 弹窗的进场进度。曲线按方向切换：进场是 SPlayer 的 {@code dialog-in-top}
     * （240ms，平滑加速后收住），退场是 {@code dialog-out-top}（150ms，ease-in）。
     */
    private Tween dialog = new Tween(
            0, 240, TransitionCurveCache.COVER);
    /** 遮罩与弹窗分开计时：SPlayer 的 {@code overlay-in} 是 200ms ease-out 的纯淡入。 */
    private Tween scrim = new Tween(
            0, SettingsMotion.DIALOG_IN_MS, SettingsMotion.EASE_OUT);
    /** 首帧直接使用自然高度，只在内容变化时补间，避免打开时从一条细缝展开。 */
    private Tween bodyHeight;
    private double externalAlpha = 1.0;
    private double dialogX, dialogY, dialogWidth, dialogHeight;
    /** 同一帧的绘制和点击共用此缩放。 */
    private double dialogScale = DIALOG_START_SCALE;

    public MusicSearchOverlay() {
        MusicPlatform selected = MusicServices.getCurrentPlatform();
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
            if (keyCode == Keyboard.KEY_TAB) {
                this.moveSelection(KeyboardUtils.isShiftKeyDown() ? -1 : 1);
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
        lens.fire();

        this.entries.setAlignment(ScrollPanel.Alignment.VERTICAL);
        this.entries.setSpacing(0);
        this.entries.setIndicatorInsideViewport();
        // 滚动区右侧让出一个槽，指示条居中落在槽里（负值 = 画到视口右外侧的留白）。
        this.entries.setIndicatorInsideInset(-SCROLL_GUTTER * .5);
        this.addChild(this.entries);

        this.clearHistory.useClickBounds();
        this.clearHistory.setShouldOverrideMouseCursor(true);
        this.clearHistory.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            clearHistory.lid.fireBriefly();
            MultiThreadingUtil.runAsync(MusicSearchHistoryStore::clear);
            this.changeHistory(Collections.emptyList());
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
        historyMotion = null;
        this.query = next;
        this.entries.scrollToOffsetImmediately(0);
        this.queryChangedAt = SPlayerSettingsMotion.now();
        this.prefetchedQuery = "";
        this.visibleSuggestions = next.isEmpty() ? Collections.emptyList() : SearchSuggestService.peek(next);
        this.suggestionsStarted = this.queryChangedAt;
        if (next.isEmpty()) this.historyStarted = this.hotStarted = this.queryChangedAt;
        this.rebuildEntries();
    }

    private void advanceSuggestions(long now) {
        if (this.closing || this.query.isEmpty()) return;
        if (!this.query.equals(this.prefetchedQuery)
                && now - this.queryChangedAt >= 300_000_000L) {
            this.prefetchedQuery = this.query;
            SearchSuggestService.prefetch(this.query);
        }
        List<SearchSuggestService.Suggestion> found = SearchSuggestService.peek(this.query);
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
        measuredEntryWidth = -1;
        historyFlow = null;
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
            for (SearchSuggestService.Suggestion suggestion : this.visibleSuggestions) {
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
            historyFlow = new HistoryTagFlow(CONTENT_TOP);
            for (HistoryTag tag : historyFlow.tags) this.register(tag, tag.term, UnifiedMusicSearchService.Category.SONG);
            this.entries.addChild(historyFlow);
        } else if (historyMotion != null) {
            historyFlow = new HistoryTagFlow(0);
            entries.addChild(historyFlow);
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
        alignSelection = true;
    }

    /** 回车：有选中项就执行它，否则搜索输入框里的关键词（SPlayer 的 {@code onKeydown}）。 */
    private void activateSelected() {
        if (this.activeIndex >= 0 && this.activeIndex < this.keyboardEntries.size()) {
            Entry entry = this.keyboardEntries.get(this.activeIndex);
            if (entry.widget instanceof SearchEntry row) {
                confirmed = row;
                row.action.click();
            }
            this.submit(entry.term, entry.kind);
        } else if (query.isEmpty()) {
            emptyFeedback.click();
        } else {
            if (!keyboardEntries.isEmpty() && keyboardEntries.get(0).widget instanceof SearchEntry row) {
                confirmed = row;
                row.action.click();
            }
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
        changeHistory(next);
    }

    private void changeHistory(List<String> next) {
        confirmed = null;
        if (historyFlow != null && !historyFlow.tags.isEmpty()) {
            boolean empty = next.isEmpty();
            double above = empty ? HEADER_HEIGHT : 0;
            double oldHeight = historyFlow.getHeight() + above + (empty ? SECTION_TOP : 0);
            historyMotion = new SearchHistoryMotion(SPlayerSettingsMotion.now(), bodyWidth(), oldHeight);
            for (HistoryTag tag : historyFlow.tags) {
                historyMotion.remember(tag.term, tag.getRelativeX(), tag.getRelativeY() + above,
                        tag.getWidth(), !next.contains(tag.term));
            }
        }
        history = next;
        rebuildEntries();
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
        this.dialog = new Tween(this.dialog.value(),
                SettingsMotion.DIALOG_OUT_MS, SettingsMotion.EASE_IN);
        this.scrim = new Tween(this.scrim.value(),
                SettingsMotion.DIALOG_OUT_MS, SettingsMotion.EASE_IN);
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
        if (!pointerKnown || Math.abs(mouseX - lastPointerX) > 1 || Math.abs(mouseY - lastPointerY) > 1) {
            if (!closing && pointerKnown) activeIndex = -1;
            lastPointerX = mouseX;
            lastPointerY = mouseY;
            pointerKnown = true;
        }
        if (historyMotion != null && !historyMotion.advance(now, bodyWidth())) {
            historyMotion = null;
            if (history.isEmpty()) refreshEntries();
            else measuredEntryWidth = -1;
        }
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
        this.dialogWidth = Math.min(DIALOG_WIDTH, Math.max(1.0, width - DIALOG_MARGIN * 2));
        showHeading = height >= SPlayerStyle.px(400) && dialogWidth >= SPlayerStyle.px(270);
        fieldTop = SPlayerStyle.px(showHeading ? 58 : 16);
        double header = fieldTop + FIELD_HEIGHT + SPlayerStyle.px(18);
        double maxBody = Math.max(1, Math.min(height * BODY_MAX_RATIO,
                height - 2 * DIALOG_MARGIN - header - BODY_BOTTOM));
        double bodyTarget = Math.min(maxBody, this.measureContentHeight());
        // 退场时正文高度保持不动，只让弹窗缩回去，内容不会在关闭的一瞬重新排版。
        if (this.bodyHeight == null) {
            this.bodyHeight = new Tween(bodyTarget, BODY_HEIGHT_MS, SettingsMotion.EASE_OUT);
        }
        double body = this.bodyHeight.update(this.closing ? this.bodyHeight.value() : bodyTarget, now);
        this.dialogHeight = Math.min(Math.max(1.0, height - DIALOG_MARGIN * 2),
                header + body + BODY_BOTTOM);
        this.dialogX = (width - this.dialogWidth) * .5;
        double preferredTop = Math.max(DIALOG_MARGIN, height * DIALOG_TOP_RATIO);
        // 预留正文展开的空间。输入、联想和热搜切换时光标纵坐标保持不变。
        this.dialogY = Math.min(preferredTop,
                Math.max(DIALOG_MARGIN, (height - header - maxBody - BODY_BOTTOM) * .5));
        dialogY -= Math.min(dialogY * .5, SPlayerStyle.px(12)) * (1 - dialog);
        drawFrame(mouseX, mouseY, dWheel, dialogX, dialogY, dialogWidth, dialogHeight,
                dialogScale, dialogAlpha, scrimAlpha);
    }

    @Override protected int backdropColor(float opacity) {
        int surface = SPlayerStyle.surface();
        double light = Math.max(0, Math.min(1, (NcmExpressivePalette.contrast(surface, 0xFF000000) - 2) / 6));
        int shade = SPlayerStyle.mix(0xFF080911, SPlayerStyle.primary(), .055);
        return SPlayerStyle.a(shade, .59 - .13 * light, opacity);
    }

    private boolean overClose(double x, double y) {
        return showHeading && Math.abs(x - closeX) <= SPlayerStyle.px(17)
                && Math.abs(y - closeY) <= SPlayerStyle.px(17);
    }

    private void paintHeading(double left, double top, double mx, double my, NcmExpressivePalette palette) {
        double x = left + INSET, cy = top + SPlayerStyle.px(29);
        closeX = left + dialogWidth - INSET - SPlayerStyle.px(12);
        closeY = cy;
        boolean over = !closing && overClose(mx, my);
        dismiss.update(over);
        if (over) CursorUtils.setOverride(CursorUtils.HAND);
        double slide = SPlayerStyle.px(6) * (1 - dialog.value());
        SPlayerStyle.text(SPlayerStyle.pageTitle(), "音乐搜索", x, cy + slide,
                dialogWidth - 2 * INSET - SPlayerStyle.px(80), SPlayerStyle.a(palette.text(), 1, dialogAlpha));
        double end = closeX - SPlayerStyle.px(26);
        if (dialogWidth >= SPlayerStyle.px(350)) {
            SPlayerStyle.text(SPlayerStyle.textXs(false), "Esc", end - SPlayerStyle.px(24), cy,
                    SPlayerStyle.px(26), SPlayerStyle.a(palette.muted(), .86, dialogAlpha));
            end -= SPlayerStyle.px(43);
        }
        // 波形随打开和输入脉冲舒展，静止时不循环。
        double age = queryChangedAt == 0 ? -1 : (SPlayerSettingsMotion.now() - queryChangedAt) / 360_000_000.0;
        for (int i = 0; i < 13; i++) {
            double pulse = age - i * .035;
            double wave = pulse > 0 && pulse < .52 ? Math.sin(pulse * Math.PI / .52) : 0;
            double h = SPlayerStyle.px(3 + (4 + 9 * Math.sin(i * Math.PI / 12)) * Math.abs(Math.sin(i * 2.17))
                    * dialog.value() + wave * 7);
            SPlayerStyle.fill(end - SPlayerStyle.px((12 - i) * 3.8), cy - h * .5,
                    SPlayerStyle.px(2), h, SPlayerStyle.px(1),
                    SPlayerStyle.a(palette.primary(), .49 + .46 * wave, dialogAlpha));
        }
        SPlayerStyle.circle(closeX, cy, SPlayerStyle.px(14) * dismiss.scale(),
                SPlayerStyle.a(palette.text(), .055 + .07 * dismiss.hover(), dialogAlpha));
        closeIcon.draw(SPlayerIcons.CLOSE, closeX, cy, SPlayerStyle.px(15) * dismiss.scale(),
                SPlayerStyle.a(palette.text(), .72 + .28 * dismiss.hover(), dialogAlpha));
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        double x = this.getX();
        double y = this.getY();
        NcmExpressivePalette palette = NcmExpressivePalette.live();
        double left = x + this.dialogX;
        double top = y + this.dialogY;
        if (dialogAlpha <= .003f) return;
        SPlayerSettingsBackdrop.shadow(left, top, dialogWidth, dialogHeight, DIALOG_RADIUS,
                SPlayerStyle.UNIT, dialog.value(), dialogAlpha);
        SPlayerStyle.fill(left, top, this.dialogWidth, this.dialogHeight, DIALOG_RADIUS,
                SPlayerStyle.a(SPlayerStyle.mix(palette.surface(), 0xFFFFFF, .045), 1.0, dialogAlpha));
        SPlayerStyle.stroke(left, top, this.dialogWidth, this.dialogHeight, DIALOG_RADIUS,
                SPlayerStyle.px(1), SPlayerStyle.a(palette.outline(), .30, dialogAlpha));

        // 输入框、按钮和提示共同使用弹窗变换前的坐标。
        double fieldX = this.dialogX + INSET;
        if (showHeading) paintHeading(left, top, mouseX, mouseY, palette);
        double fieldY = this.dialogY + fieldTop;
        double fieldWidth = Math.max(1.0, this.dialogWidth - INSET * 2);
        SPlayerStyle.fill(x + fieldX, y + fieldY, fieldWidth, FIELD_HEIGHT, SPlayerStyle.RADIUS_LG,
                SPlayerStyle.a(SPlayerStyle.mix(palette.input(), palette.primary(), .035 * fieldFocus), 1.0, dialogAlpha));
        fieldFocus = SPlayerStyle.approach(fieldFocus, !closing && searchField.isFocused() ? 1f : 0f);
        emptyFeedback.update(false);
        fieldTap.update(false);
        double age = (SPlayerSettingsMotion.now() - queryChangedAt) / 300_000_000.0;
        double typing = !query.isEmpty() && !closing && age >= 0 && age < 1 ? 1 - age : 0;
        if (fieldFocus > 0) {
            double ring = SPlayerStyle.px(2);
            SPlayerStyle.stroke(x + fieldX - ring, y + fieldY - ring, fieldWidth + ring * 2,
                    FIELD_HEIGHT + ring * 2, SPlayerStyle.RADIUS_LG + ring, ring,
                    SPlayerStyle.a(SPlayerStyle.primary(), (.12 + .26 * emptyFeedback.press() + .11 * fieldTap.press()) * fieldFocus, dialogAlpha));
        }
        SPlayerStyle.stroke(x + fieldX, y + fieldY, fieldWidth, FIELD_HEIGHT, SPlayerStyle.RADIUS_LG,
                SPlayerStyle.px(1), SPlayerStyle.a(SPlayerStyle.primary(), .2 + .28 * fieldFocus, dialogAlpha));
        if (typing > 0) {
            double inset = SPlayerStyle.px(14);
            double span = Math.max(0, fieldWidth - 2 * inset) * TransitionCurveCache.EXPO.at(age);
            double base = y + fieldY + FIELD_HEIGHT;
            SPlayerStyle.line(x + fieldX + inset, base, x + fieldX + inset + span, base,
                    SPlayerStyle.px(1.6), SPlayerStyle.a(SPlayerStyle.primary(), .68 * typing, dialogAlpha));
        }
        double textX = fieldX + SPlayerStyle.px(40);
        lens.draw(SPlayerIcons.SEARCH, x + fieldX + SPlayerStyle.px(20),
                y + fieldY + FIELD_HEIGHT * .5, SPlayerStyle.px(15 + 2 * fieldFocus + 3 * emptyFeedback.press() + 1.8 * typing + fieldTap.rebound()),
                SPlayerStyle.a(SPlayerStyle.primary(), .90, dialogAlpha));
        double trailing = drawFieldAction(mouseX, mouseY, x + fieldX + fieldWidth,
                y + fieldY + FIELD_HEIGHT * .5, fieldWidth);
        double textWidth = Math.max(1, fieldX + fieldWidth - textX - trailing);
        this.searchField.setBounds(textX, fieldY, textWidth, FIELD_HEIGHT);
        this.searchField.setColor(palette.text());
        this.searchField.setAlpha(dialogAlpha);
        // 占位文案自己画：输入框内置占位的字号与颜色走的是另一套，和 SPlayer 对不上。
        if (this.searchField.getText().isEmpty()) {
            SPlayerStyle.text(SPlayerStyle.textBase(false), PLACEHOLDER, x + textX,
                    y + fieldY + FIELD_HEIGHT * .5, textWidth,
                    SPlayerStyle.a(palette.muted(), .72, dialogAlpha));
        }

        // 正文：px-4 pb-4 的滚动区，右侧再让出一个滚动条槽，指示条不压内容。
        double bodyTop = fieldY + FIELD_HEIGHT + SPlayerStyle.px(18);
        double contentWidth = this.bodyWidth();
        double viewport = Math.max(1.0, this.dialogHeight - (bodyTop - this.dialogY) - BODY_BOTTOM);
        if (entries.getHeight() != viewport) alignSelection = true;
        this.entries.setBounds(this.dialogX + INSET, bodyTop, contentWidth, viewport);
        this.entries.setAlpha(dialogAlpha);
        // 视口外的行不会执行绘制回调。先排完所有子格，反向跳到末项时才能拿到真实高度。
        if (measuredEntryWidth != contentWidth) {
            measuredEntryWidth = contentWidth;
            for (AbstractWidget<?> child : entries.getChildren()) {
                if (child instanceof HotPairRow row) row.layoutCells(contentWidth);
                if (child instanceof HistoryTagFlow flow) flow.layoutChips(contentWidth);
            }
            alignSelection = true;
        }
        if (historyFlow != null && historyMotion != null) historyFlow.animateChips();
    }

    @Override
    protected void afterRenderChildren(double mouseX, double mouseY) {
        super.afterRenderChildren(mouseX, mouseY);
        if (!alignSelection) return;
        alignSelection = false;
        if (!closing && activeIndex >= 0) ensureEntryVisible(keyboardEntries.get(activeIndex));
    }


    private double drawFieldAction(double mx, double my, double right, double cy, double width) {
        boolean filled = !searchField.getText().isEmpty();
        clearReveal = SPlayerStyle.approach(clearReveal, filled ? 1 : 0);
        clearSize = Math.min(FIELD_HEIGHT, width * .26);
        clearX = right - clearSize;
        clearY = cy - clearSize * .5;
        boolean over = filled && overClear(mx, my);
        clearFeedback.update(over);
        if (over) CursorUtils.setOverride(CursorUtils.HAND);
        if (clearReveal > 0) {
            double cx = clearX + clearSize * .5;
            float hover = clearFeedback.hover();
            int ink = SPlayerStyle.mix(SPlayerStyle.onSurfaceVariant(), SPlayerStyle.primary(), hover);
            double scale = .72 + .28 * clearReveal - .12 * clearFeedback.press();
            SPlayerStyle.circle(cx, cy, clearSize * .29 * scale,
                    SPlayerStyle.a(ink, .09 + .09 * hover, dialogAlpha * clearReveal));
            erase.draw(SPlayerIcons.CLOSE, cx, cy, clearSize * .32 * scale,
                    SPlayerStyle.a(ink, .85 + .15 * hover, dialogAlpha * clearReveal));
        }
        if (!filled && width >= SPlayerStyle.px(460)) {
            CFontRenderer font = SPlayerStyle.textXs(false);
            double end = right - SPlayerStyle.px(12);
            float alpha = dialogAlpha * (1 - clearReveal);
            end = shortcut(font, end, cy, "Enter", "搜索", alpha);
            end = shortcut(font, end - SPlayerStyle.px(12), cy, "↑ ↓ / Tab", "选择", alpha);
            return right - end + SPlayerStyle.px(12);
        }
        return clearSize;
    }

    private static double shortcut(CFontRenderer font, double end, double cy, String key, String verb, float alpha) {
        double w = font.getStringWidthD(key) + SPlayerStyle.px(12);
        double label = end - font.getStringWidthD(verb);
        double left = label - SPlayerStyle.px(6) - w;
        int ink = SPlayerStyle.onSurface();
        SPlayerStyle.fill(left, cy - SPlayerStyle.px(10), w, SPlayerStyle.px(20), SPlayerStyle.px(5),
                SPlayerStyle.a(ink, .075, alpha));
        SPlayerStyle.textCentered(font, key, left, cy, w, SPlayerStyle.a(ink, .85, alpha));
        SPlayerStyle.text(font, verb, label, cy, 0, SPlayerStyle.a(ink, .68, alpha));
        return left;
    }

    private boolean overClear(double x, double y) {
        return x >= clearX && x <= clearX + clearSize && y >= clearY && y <= clearY + clearSize;
    }

    @Override
    protected void clickDialog(double x, double y, int button) {
        if (button == 0 && overClose(x, y)) {
            dismiss.click();
            closeIcon.fireBriefly();
            requestClose();
            return;
        }
        if (button == 0 && !searchField.getText().isEmpty() && overClear(x, y)) {
            clearFeedback.click();
            erase.fireBriefly();
            lens.fire();
            searchField.setText("");
            searchField.setFocused(true);
            return;
        }
        if (button == 0 && y >= clearY && y <= clearY + clearSize
                && x >= getX() + dialogX + INSET && x < clearX + clearSize) {
            fieldTap.click();
            lens.fire();
        }
        if (button == 0 && entries.isHovered(x, y, entries.getX(), entries.getY(),
                entries.getWidth(), entries.getHeight())) {
            // 离场和重排期间以已画出的标签、热搜格为准，避免跳到上一帧的词条。
            for (int i = keyboardEntries.size() - 1; i >= 0; i--) {
                AbstractWidget<?> item = keyboardEntries.get(i).widget;
                if (item instanceof SearchEntry row && !row.isHidden() && row.testHovered(x, y)
                        && row.onMouseClicked(x - row.getX(), y - row.getY(), button)) return;
            }
        }
        super.clickDialog(x, y, button);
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
        int hotCount = Math.min(HOT_LIMIT, hotWords.size());
        int hotRows = bodyWidth() < SINGLE_COLUMN_BELOW ? hotCount : (hotCount + 1) / 2;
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
            if (cursorX > 0) cursorX += TAG_GAP;
            if (into != null) {
                HistoryTag tag = into.get(index);
                tag.targetX = cursorX;
                tag.targetY = cursorY;
                tag.reflowAlpha = 1;
                tag.setBounds(cursorX, cursorY, tagWidth, TAG_HEIGHT);
            }
            cursorX += tagWidth;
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
            CFontRenderer font = SPlayerStyle.sectionHeading();
            SPlayerStyle.text(font, this.text, cursor, centerY, 0,
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
            cursor += font.getStringWidthD(this.text) + SPlayerStyle.px(6);
            if (!this.trailing.isEmpty()) {
                SPlayerStyle.text(SPlayerStyle.textXs(false), this.trailing, cursor, centerY,
                        Math.max(1.0, this.getX() + this.getWidth() - SPlayerStyle.px(56) - cursor),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .9, alpha));
            }
        }
    }

    /** 搜索历史栏目标题下面那一片标签：自身不画东西，只负责给标签摆位。 */
    private final class HistoryTagFlow extends Panel {
        final List<HistoryTag> tags = new ArrayList<>();
        private final double top;
        private double targetHeight;

        HistoryTagFlow(double top) {
            this.top = top;
            this.setClickable(false);
            for (String term : MusicSearchOverlay.this.history) this.tags.add(new HistoryTag(term, this.tags.size()));
            for (HistoryTag tag : this.tags) this.addChild(tag);
            // 先按测高占位，宽度改变或补位时在滚动区排版之前更新。
            this.setBounds(1, tags.isEmpty() ? 0 : top + MusicSearchOverlay.this.measureHistoryFlowHeight());
        }

        void layoutChips(double width) {
            int rows = layoutTags(history, tags, width, top);
            targetHeight = tags.isEmpty() ? 0 : top + rows * TAG_HEIGHT + (rows - 1) * TAG_GAP;
            setBounds(width, targetHeight);
        }

        void animateChips() {
            setBounds(getWidth(), historyMotion.height(targetHeight));
            for (HistoryTag tag : tags) {
                tag.setPosition(historyMotion.x(tag.term, tag.targetX, tag.targetY), tag.targetY);
                tag.reflowAlpha = historyMotion.opacity(tag.term, tag.targetY);
            }
        }

        @Override public void onRender(double mouseX, double mouseY) {
            if (historyMotion != null) historyMotion.drawLeaving(getX(), getY(), TAG_HEIGHT, getAlpha());
        }
    }

    /** 同一批共用时钟，只错开前几行，滚动后才露出的条目不用重新排队。 */
    private abstract class SearchEntry extends Panel {
        private final Tween hoverMotion = new Tween(0, SettingsMotion.HOVER_MS, SettingsMotion.EASE_OUT);
        private final long started;
        private final int order;
        private double reveal;
        double lift;
        float reflowAlpha = 1;
        private boolean painted;
        private final ActionFeedback action = new ActionFeedback();

        @Override
        public boolean onMouseClicked(double x, double y, int button) {
            if (button != 0 || !painted || !isClickable()) return false;
            confirmed = this;
            action.click();
            return super.onMouseClicked(x, y, button);
        }

        double press() { return action.press(); }

        SearchEntry(long started, int order) {
            this.started = started;
            this.order = order;
        }

        @Override
        protected boolean testHovered(double x, double y) {
            return painted && isClickable() && super.testHovered(x, y - lift);
        }

        @Override
        protected boolean shouldClickChildren(double x, double y) {
            return testHovered(x, y);
        }

        void selectedMark(double y, double height, double hover) {
            if (!isSelected(this) || hover <= 0) return;
            double h = height * .48 * hover;
            SPlayerStyle.fill(getX(), y + (height - h) * .5, SPlayerStyle.px(3), h,
                    SPlayerStyle.px(1.5), SPlayerStyle.a(SPlayerStyle.primary(), hover, getAlpha()));
        }

        double highlight() {
            long now = SPlayerSettingsMotion.now();
            boolean selected = isSelected(this) || confirmed == this;
            painted = true;
            action.update(false, false, now);
            if (reveal < 1) {
                reveal = started == 0 || selected ? 1
                        : SettingsMotion.enter(started, now, order, 190, TransitionCurveCache.MOTION);
                lift = SPlayerStyle.px(5) * (1 - reveal);
            }
            setAlpha((float) reveal * reflowAlpha);
            setClickable(reveal * reflowAlpha > .12 && !closing);
            return hoverMotion.update(selected ? 1 : activeIndex < 0 && isHovering() ? .65 : 0, now);
        }
    }

    /** 单枚历史标签：圆角胶囊、软底；点标签搜索，点右侧 × 移除。 */
    private final class HistoryTag extends SearchEntry {
        private final String term;

        private float removeHover;
        private double targetX, targetY;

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
            boolean remove = testHovered(mouseX, mouseY) && mouseX >= getX() + getWidth() - SPlayerStyle.px(24);
            removeHover = SPlayerStyle.approach(removeHover, remove ? 1 : 0);
            double fill = .065 + .13 * hover + .10 * press();
            int ink = SPlayerStyle.mix(SPlayerStyle.onSurface(), SPlayerStyle.primary(), hover);
            double inset = SPlayerStyle.px(1.4) * press();
            SPlayerStyle.fill(getX() + inset, getY() + lift + inset, getWidth() - 2 * inset, getHeight() - 2 * inset,
                    getHeight() * .5, SPlayerStyle.a(ink, fill, alpha));
            SPlayerStyle.text(SPlayerStyle.textSm(false), this.term, this.getX() + SPlayerStyle.px(10),
                    this.getY() + lift + this.getHeight() * .5, Math.max(1.0, this.getWidth() - SPlayerStyle.px(34)),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
            double cx = getX() + getWidth() - SPlayerStyle.px(13);
            double cy = getY() + lift + getHeight() * .5;
            if (removeHover > 0) {
                SPlayerStyle.circle(cx, cy, SPlayerStyle.px(9) * removeHover,
                        SPlayerStyle.a(SPlayerStyle.primary(), .17 * removeHover, alpha));
            }
            SPlayerIcons.draw(SPlayerIcons.CLOSE, cx, cy, SPlayerStyle.px(11 + 2 * removeHover),
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerStyle.onSurfaceVariant(), SPlayerStyle.primary(), removeHover),
                            .75 + .25 * removeHover, alpha));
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
            if (hover > .01f || press() > 0) {
                SPlayerStyle.fill(this.getX(), this.getY() + lift, this.getWidth(), this.getHeight(),
                        SPlayerStyle.RADIUS_MD,
                        SPlayerStyle.a(SPlayerStyle.primary(), .15 * hover + .10 * press(), alpha));
            }
            selectedMark(getY() + lift, getHeight(), hover);
            double centerY = this.getY() + lift + this.getHeight() * .5;
            // SPlayer：名次占 w-5（20px）的固定列并在列内居中，semibold；标题左缘自然对齐。
            CFontRenderer rankFont = SPlayerStyle.textSm(true);
            String label = this.rankText;
            double rankCenter = this.getX() + HOT_CELL_PAD + HOT_RANK_WIDTH * .5;
            if (rank <= 3) {
                double side = SPlayerStyle.px(20 + hover * 1.6 - press() * 2);
                SPlayerStyle.fill(rankCenter - side * .5, centerY - side * .5, side, side, SPlayerStyle.px(6),
                        SPlayerStyle.a(SPlayerStyle.primary(), .16 - rank * .021 + .05 * hover, alpha));
            }
            SPlayerStyle.text(rankFont, label, rankCenter - rankFont.getStringWidthD(label) * .5, centerY, 0,
                    SPlayerStyle.a(this.rank <= 3 ? SPlayerStyle.primary() : SPlayerStyle.onSurfaceVariant(),
                            this.rank <= 3 ? 1 : .72, alpha));
            // 热度值：text-xs、等宽数字，右对齐贴列右缘；上游没给 score 就不占位。
            String heat = this.getWidth() >= SPlayerStyle.px(168) ? this.heatText : "";
            CFontRenderer heatFont = SPlayerStyle.textXs(false);
            double heatWidth = heat.isEmpty() ? 0.0 : heatFont.getStringWidthD(heat);
            if (!heat.isEmpty()) {
                SPlayerStyle.text(heatFont, heat, this.getX() + this.getWidth() - HOT_CELL_PAD - heatWidth,
                        centerY, heatWidth, SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .72, alpha));
            }
            double titleX = this.getX() + HOT_CELL_PAD + HOT_RANK_WIDTH + HOT_RANK_GAP
                    + SPlayerStyle.px(3 * hover - 1.5 * press());
            double titleWidth = this.getX() + this.getWidth() - HOT_CELL_PAD - heatWidth
                    - (heatWidth > 0.0 ? HOT_RANK_GAP : 0.0) - titleX;
            SPlayerStyle.text(SPlayerStyle.textSm(false), this.word.word, titleX, centerY,
                    Math.max(1.0, titleWidth), SPlayerStyle.a(
                            SPlayerStyle.mix(SPlayerStyle.onSurface(), SPlayerStyle.primary(), .8 * hover), 1.0, alpha));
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
        }

        void layoutCells(double width) {
            boolean stacked = width < SINGLE_COLUMN_BELOW;
            right.setHidden(right.word == null);
            setBounds(width, top + HOT_ROW_HEIGHT * (stacked && right.word != null ? 2 : 1));
            double cell = stacked ? width : (width - HOT_COLUMN_GAP) * .5;
            left.setBounds(0, top, cell, HOT_ROW_HEIGHT);
            right.setBounds(stacked ? 0 : cell + HOT_COLUMN_GAP,
                    stacked ? top + HOT_ROW_HEIGHT : top, cell, HOT_ROW_HEIGHT);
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
        protected boolean testHovered(double x, double y) {
            return y >= getY() + lift + top && super.testHovered(x, y);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double hover = highlight();
            float alpha = this.getAlpha();
            if (hover > .01f || press() > 0) {
                SPlayerStyle.fill(this.getX(), this.getY() + lift + this.top, this.getWidth(), TERM_ROW_HEIGHT,
                        SPlayerStyle.RADIUS_MD, SPlayerStyle.a(SPlayerStyle.primary(), .15 * hover + .10 * press(), alpha));
            }
            selectedMark(getY() + lift + top, TERM_ROW_HEIGHT, hover);
            double centerY = this.getY() + lift + this.top + TERM_ROW_HEIGHT * .5;
            double left = this.getX() + SPlayerStyle.px(8 + 3 * hover);
            if (this.index == 0) {
                SPlayerIcons.draw(SPlayerIcons.CHEVRON_RIGHT, left + SPlayerStyle.px(6), centerY, SPlayerStyle.px(15),
                        SPlayerStyle.a(SPlayerStyle.primary(), .9, alpha));
                left += SPlayerStyle.px(26);
            }
            if (this.index > 0) {
                String label = String.valueOf(this.index);
                CFontRenderer rankFont = SPlayerStyle.textSm(false);
                double rankRight = left + SPlayerStyle.px(12);
                SPlayerStyle.text(rankFont, label, rankRight - rankFont.getStringWidthD(label), centerY, 0,
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .72, alpha));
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
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .78, alpha));
            }
            SPlayerStyle.text(font, this.title, left, centerY,
                    Math.max(1.0, this.getX() + this.getWidth() - trailingWidth - SPlayerStyle.px(16) - left),
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerStyle.onSurface(), SPlayerStyle.primary(), hover), .96, alpha));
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
            int columns = getWidth() < SINGLE_COLUMN_BELOW ? 1 : 2;
            double column = (getWidth() - (columns - 1) * HOT_COLUMN_GAP) / columns;
            double phase = SPlayerSettingsMotion.now() % 1_600_000_000L * (2 * Math.PI / 1_600_000_000L);
            for (int i = 0; i < ROWS * columns; i++) {
                double x = getX() + (i % columns) * (column + HOT_COLUMN_GAP) + HOT_CELL_PAD;
                double y = getY() + CONTENT_TOP + (i / columns + .5) * HOT_ROW_HEIGHT;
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
        private final IconGesture lid = new IconGesture();
        @Override
        protected boolean shouldClickChildren(double x, double y) {
            return testHovered(x, y);
        }

        private final Tween hoverMotion = new Tween(0, SettingsMotion.HOVER_MS, SettingsMotion.EASE_OUT);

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
            lid.draw(SPlayerIcons.TRASH, this.getX() + this.getWidth() * .5,
                    this.getY() + this.getHeight() * .5, SPlayerStyle.px(12 + 2 * hover),
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerStyle.onSurfaceVariant(), SPlayerStyle.primary(), hover),
                            .75 + .25 * hover, alpha));
        }
    }
}
