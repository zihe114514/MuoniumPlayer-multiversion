package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSearchHistoryStore;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;
import com.muoniumplayer.core.ncm.music.NeteaseSearchSuggestService;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.json.JsonUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 搜索框状态、联想浮层及搜索提交。重建时只承接输入控件与已收起的查询。 */
final class SidebarSearch {
    private final NavigateBar bar;
    private final SidebarHeader headerLayer;
    // 同一播放器重建时复用输入控件，文字、光标、选区、横向滚动与焦点一起保留。
    final TextFieldWidget searchField;
    /**
     * 网易云搜索同时支持单曲和歌单；QQ 内置音源层 目前只提供单曲。
     */
    private boolean playlistSearchMode;
    private boolean artistSearchMode;
    /**
     * 这个来源有没有「歌单」这一档搜索。
     *
     * <p>这件事原来被写了三遍而且互相对不上：决定可见性的名单含 BILIBILI，决定可点击的那份不含
     * （于是 B 站下这颗控件看着能点、点了没反应，而 B 站歌单搜索的分支其实早就写好了），
     * 输入框让宽那一份又只认网易云与酷狗（于是汽水和 B 站下它直接压在输入框文字上）。
     * 现在只有这一份，可见、可点、让宽三处全部从它推。</p>
     */
    static boolean supportsPlaylistSearch(final MusicPlatform platform) {
        return platform == MusicPlatform.NETEASE || platform == MusicPlatform.KUGOU
                || platform == MusicPlatform.QISHUI || platform == MusicPlatform.BILIBILI
                || platform == MusicPlatform.SPOTIFY || platform == MusicPlatform.APPLE;
    }

    static boolean supportsArtistSearch(final MusicPlatform platform) {
        return platform == MusicPlatform.NETEASE || platform == MusicPlatform.QQ || platform == MusicPlatform.KUGOU;
    }

    // ── 搜索联想 ────────────────────────────────────────────────────────────
    /** 一条联想行的行高。 */
    private static final double SUGGEST_ROW_HEIGHT = 19.0;
    /** 面板上下的内边距。 */
    private static final double SUGGEST_PADDING = 3.0;
    /**
     * 面板左右距侧栏边缘的距离。
     *
     * <p>必须小于歌单条目的 4：条目占 x=4 到 width-4，面板窄了就盖不住它，鼠标停在面板上时
     * 下面那一行的强调色高亮会从两侧露出来。</p>
     */
    private static final double SUGGEST_INSET = 3.0;

    private final Panel suggestionPanel = new Panel();
    /**
     * 面板打开时铺在搜索栏下方的"点空白处收起"层。
     *
     * <p>它的点击回调<b>返回 true 把这一下吃掉</b>。原先返回 false 想做成"顺手收起、点击照常落到
     * 下面的条目上"，但那正是点击穿透：明明是想关掉联想面板，结果连带切了歌单、开了音乐来源弹窗。
     * 项目里 {@code ControlsBar#consumeQualityMenuClick} 与 {@code PlayQueuePanel#consumeClick}
     * 处理同类遮挡时也都是整块吃掉，这里保持一致。</p>
     */
    private final Panel suggestionDismissLayer = new Panel();
    private final List<SidebarSuggestionRow> suggestionRows = new ArrayList<>();
    /** 当前展示的联想结果。只在渲染线程里换引用，异步结果统一经由服务的缓存读回来。 */
    private List<NeteaseSearchSuggestService.Suggestion> suggestions = Collections.emptyList();
    private final SuggestionSelection selection = new SuggestionSelection();
    /** 0 → 1 的展开进度，只用于淡入与轻微下滑。 */
    private float suggestReveal;
    private boolean suggestionsVisible;
    /** 搜索框底边（相对顶栏图层），联想面板挂在它下面。由搜索框自己的回调写入。 */
    private double searchBarBottom = 24.0;
    /** 搜索框左缘与宽度（相对顶栏图层），联想面板与它左对齐。 */
    private double searchBoxLeftValue;
    private double searchBoxWidthValue = 160.0;

    void placeSearchBox(Panel box) {
        searchBarBottom = box.getRelativeY() + box.getHeight();
        searchBoxLeftValue = box.getRelativeX();
        searchBoxWidthValue = box.getWidth();
    }

    int selectedMode() {
        return artistSearchMode ? 2 : playlistSearchMode ? 1 : 0;
    }

    void selectMode(int mode) {
        MusicPlatform platform = NeteaseMusicService.getCurrentPlatform();
        if (mode == 1 && !supportsPlaylistSearch(platform)
                || mode == 2 && !supportsArtistSearch(platform)) return;
        playlistSearchMode = mode == 1;
        artistSearchMode = mode == 2;
    }

    SidebarSearch(NavigateBar bar, SidebarSearch previous) {
        this.bar = bar;
        this.headerLayer = bar.getHeaderLayer();
        this.searchField = previous == null ? new TextFieldWidget(FontManager.pf16) : previous.searchField;
        this.playlistSearchMode = previous != null && previous.playlistSearchMode;
        this.artistSearchMode = previous != null && previous.artistSearchMode
                && supportsArtistSearch(NeteaseMusicService.getCurrentPlatform());
        if (previous != null) this.selection.restoreDismissal(previous.selection);
    }

    /**
     * 搜索联想的下拉面板。
     *
     * <p>行是<b>预先建好的固定几个</b>，文案走 supplier 从 {@link #suggestions} 里按下标取 ——
     * 每帧按结果重建子组件会在渲染途中改动子列表，而且会让悬停/动画状态每帧丢一次。</p>
     */
    void buildSuggestionPanel() {
        // 收起层先加入、面板后加入：倒序遍历时面板（连同它的行）先拿到点击，落在别处的点击才交给收起层。
        this.headerLayer.addChild(this.suggestionDismissLayer);
        this.suggestionDismissLayer.setHidden(true);
        this.suggestionDismissLayer.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            this.dismissSuggestions();
            // 吃掉这一下：这次点击的意图是"关掉联想面板"，不能同时触发它盖住的条目。
            return true;
        });

        this.headerLayer.addChild(this.suggestionPanel);
        this.suggestionPanel.setHidden(true);

        RoundedRectWidget surface = new RoundedRectWidget();
        this.suggestionPanel.addChild(surface);
        surface.setClickable(false);
        surface.setBeforeRenderCallback(() -> {
            surface.setMargin(0);
            surface.setRadius(SPlayerStyle.RADIUS_LG);
            surface.setColor(SPlayerStyle.mix(SPlayerStyle.bright(), SPlayerStyle.onSurface(), .10));
            surface.setAlpha(this.suggestReveal);
        });

        RoundedRectWidget inner = new RoundedRectWidget();
        surface.addChild(inner);
        inner.setClickable(false);
        inner.setBeforeRenderCallback(() -> {
            inner.setMargin(SPlayerStyle.px(1));
            inner.setRadius(SPlayerStyle.RADIUS_LG - SPlayerStyle.px(1));
            inner.setColor(SPlayerStyle.bright());
            // 完全不透明：面板底下就是歌单列表，留一点透明度会让下面的条目与它的悬停高亮透上来。
            inner.setAlpha(this.suggestReveal);
        });

        for (int index = 0; index < NeteaseSearchSuggestService.MAX_SUGGESTIONS; index++) {
            SidebarSuggestionRow row = new SidebarSuggestionRow(this, index);
            this.suggestionRows.add(row);
            this.suggestionPanel.addChild(row);
        }
    }

    /**
     * 每帧驱动搜索联想：取词 → 防抖后异步请求 → 从缓存读回结果 → 摆放面板与行。
     *
     * <p>整个方法只做布局与状态推进，<b>不阻塞</b>：请求由
     * {@link NeteaseSearchSuggestService#prefetch(String)} 异步发出，读取走
     * {@link NeteaseSearchSuggestService#peek(String)} 的纯缓存查询。</p>
     *
     * <p>联想只对<b>官方网易云</b>生效：上游只有网易云有这个端点，QQ / 酷狗 / GD 聚合源都没有对应接口，
     * 所以在那些来源下这个面板永远不出现，它们的搜索行为一字未改。</p>
     */
    void layoutSuggestions() {
        String text = this.searchField.getText() == null ? "" : this.searchField.getText().trim();
        long now = System.currentTimeMillis();
        boolean eligible = this.selection.update(NeteaseMusicService.getCurrentPlatform(), text,
                this.searchField.isFocused(), now);
        if (eligible && this.selection.ready(now)) {
            NeteaseSearchSuggestService.prefetch(text);
        }
        this.suggestions = eligible
                ? NeteaseSearchSuggestService.peek(text)
                : Collections.<NeteaseSearchSuggestService.Suggestion>emptyList();

        int count = Math.min(this.suggestions.size(), this.suggestionRows.size());
        this.selection.clamp(count);

        boolean visible = eligible && count > 0;
        this.suggestionsVisible = visible;
        if (!visible) {
            // 立刻隐藏而不是淡出：淡出期间面板仍然会抢走点击，那比少一个退场动画糟糕得多。
            this.suggestReveal = 0f;
            this.suggestionPanel.setHidden(true);
            this.suggestionDismissLayer.setHidden(true);
            for (SidebarSuggestionRow row : this.suggestionRows) row.setHidden(true);
            return;
        }

        this.suggestReveal = Interpolations.interpolate(this.suggestReveal, 1f, .4f);
        // 收起层铺满搜索栏以下的整条侧栏。它没有任何绘制（Panel 是隐形容器），只负责接一次点击。
        this.suggestionDismissLayer.setHidden(false);
        // 收起层铺满顶栏以下的整个播放器（侧栏、内容区、播放栏）：坐标相对顶栏图层。
        NCMScreen screen = NCMScreen.getInstance();
        SidebarHeader header = this.headerLayer;
        this.suggestionDismissLayer.setBounds(Math.max(1.0, screen.getPanelWidth()),
                Math.max(1.0, screen.getPanelHeight() - header.getHeight()));
        this.suggestionDismissLayer.setPosition(bar.getX() - header.getX(), header.getHeight());

        // 面板要比它盖住的歌单条目宽：条目自己占 x=4 到 width-4（见 PlaylistItem 的布局），
        // 而 hovering 是各组件按自己的矩形独立算的、兄弟之间不互相压制。面板要是只有 x=8 到 width-8，
        // 鼠标停在面板上时下面那一行照样算自己被悬停，强调色高亮就会从面板两侧各露出 4px。
        // 取 x=3 / width-6 刚好把条目整个盖住，还多出 1px 余量。
        double searchLeft = this.searchBoxLeftValue;
        double width = Math.max(SPlayerStyle.px(240), this.searchBoxWidthValue);
        double height = count * SUGGEST_ROW_HEIGHT + SUGGEST_PADDING * 2.0;
        this.suggestionPanel.setHidden(false);
        this.suggestionPanel.setBounds(width, height);
        // 轻微下滑入场：只动位置不动高度，因为 Panel 不裁剪子组件，压高度会让行画到面板外面。
        this.suggestionPanel.setPosition(searchLeft,
                this.searchBarBottom + SPlayerStyle.px(6) - 4.0 * (1f - this.suggestReveal));

        for (int index = 0; index < this.suggestionRows.size(); index++) {
            SidebarSuggestionRow row = this.suggestionRows.get(index);
            if (index >= count) {
                row.setHidden(true);
                continue;
            }
            row.setHidden(false);
            row.setBounds(Math.max(1.0, width - SUGGEST_PADDING * 2.0), SUGGEST_ROW_HEIGHT - 1.0);
            row.setPosition(SUGGEST_PADDING, SUGGEST_PADDING + index * SUGGEST_ROW_HEIGHT);
        }
    }

    /**
     * 联想面板范围内的点击由它自己处理，并且不再往下传。
     *
     * <p>为什么不能只靠组件树的短路（{@code iterateChildrenMouseClick} 一命中就 return）：
     * {@link NCMScreen#mouseClicked} 会把同一次点击「依次」交给 basePanel、currentPanel、
     * controlsBar，中间没有早退；而 {@code onMouseClickReceived} 返回的是 void，上层根本拿不到
     * 「这一下已经被吃掉了」这个信息。项目里音质弹窗（{@code ControlsBar#consumeQualityMenuClick}）
     * 与队列抽屉（{@code PlayQueuePanel#consumeClick}）就是为同一个问题加的前置消费口，这里照办。</p>
     *
     * <p>命中判定走「面板与行自己的矩形」，不看 {@code isHovering()}：悬停状态是渲染时算出来的，
     * 依赖它就等于依赖「这一帧确实渲染过、而且没有被别的组件抢走悬停」，而这个前置口是在渲染之外
     * 被调用的。</p>
     *
     * <h2>面板状态是每帧变的：以按下时的快照为准（穿透修复）</h2>
     * 触屏时代的点击是「按下只记账、松手才分发」，中间隔着任意长的时间。而联想面板恰恰
     * 是全界面里状态最易变的消费者：异步联想结果到达时行数增减、{@code suggestReveal}
     * 入场动画每帧上移、提交搜索后立刻整体隐藏。于是出现时间窗——按下的瞬间面板还在
     * （用户看到并瞄准的就是联想面板），松手那一刻面板已经没了：本方法的可见性判断直接
     * 放行，同一次点击穿透到底下的歌单条目/音乐来源卡片。所以 {@link NCMScreen} 在按下时
     * 用 {@link #suggestionLayerVisibleNow()} 拍一份快照、松手分发时原样传回来：面板几何
     * 用松手时刻的（行还点得中，信息不过期），<b>可见性裁决只用按下时的</b>——按下面板
     * 挡着的那一下点击，永远归联想层消费。
     *
     * @param pressVisible 按下瞬间的 {@link #suggestionLayerVisibleNow()} 快照；即时路径
     *                     （手势层关闭）传按下即松手的现值即可
     * @return 是否吃掉了这次点击
     */
    public boolean consumeSuggestionClick(double mouseX, double mouseY, int mouseButton,
                                          boolean pressVisible, int pressHoveredRow) {
        if (!pressVisible) return false;
        boolean visibleNow = this.suggestionsVisible && !this.suggestionPanel.isHidden();
        if (!visibleNow) {
            // 面板此刻已经不在了：这一下仍然整体吃掉。按下面板挡着，用户的意图是点面板
            // 或关面板——一次点按的位移在阈值（8 GUI 像素）内，不可能在这段时间里合法地
            // 瞄准一个「刚从面板底下露出来的」目标，落到新旧哪套几何上都不许漏给下层
            // （评审修正：旧实现拿隐藏层的过期矩形做判定，窗口 resize 后会漏）。
            // 面板没了没有行可选，也不需要再收起——下一帧 layoutSuggestions 自己会收干净。
            return true;
        }

        if (bar.isHovered(mouseX, mouseY, this.suggestionPanel.getX(), this.suggestionPanel.getY(),
                this.suggestionPanel.getWidth(), this.suggestionPanel.getHeight())) {
            if (mouseButton == 0) {
                // 行下标先按松手时刻的几何算（正常路径：按下面板在、松手面板也在，
                // 同一茬行直接命中）。面板内容在按下→松手之间被换过一茬（异步新结果
                // 到达）时按几何可能落不进任何一行——那时退回按下沿记录的悬停下标，
                // 用户瞄准的就是那一行。两路都没有才算「点了留白」，只吃掉不选中。
                int index = this.suggestionRowAt(mouseX, mouseY);
                if (index < 0 && pressHoveredRow >= 0) index = pressHoveredRow;
                if (index >= 0) this.selectSuggestion(index);
            }
            // 落在面板留白（上下各 3 px）上的点击也要吃掉：它盖住的仍然是歌单条目。
            return true;
        }

        // 收起层的范围是搜索栏以下的整条侧栏。这里的点击意图是「关掉面板」，
        // 不能连带触发被它盖住的歌单条目或音乐来源卡片。
        if (!this.suggestionDismissLayer.isHidden() && bar.isHovered(mouseX, mouseY,
                this.suggestionDismissLayer.getX(), this.suggestionDismissLayer.getY(),
                this.suggestionDismissLayer.getWidth(), this.suggestionDismissLayer.getHeight())) {
            this.dismissSuggestions();
            return true;
        }

        // 侧栏之外（右侧列表、底部控制条）没有任何视觉遮挡，那里的点击照常生效：
        // 输入框失焦后面板下一帧自己就会收起，不在这里额外记「这个词不再提示」。
        return false;
    }

    /**
     * 联想遮挡层此刻是否可见（面板本体或收起层任一在场）。
     *
     * <p>给 {@code NCMScreen} 在按下沿拍快照用：触屏时代的松手分发与按下之间隔着
     * 任意长的时间，而联想面板恰恰是每帧都可能消失/变形的层——可见性必须以按下
     * 瞬间为准，否则「按下面板在、松手面板没了」的那一下点击会穿透到底下的歌单条目。
     * 渲染线程专用，只读两个布尔。</p>
     */
    public boolean suggestionLayerVisibleNow() {
        return (this.suggestionsVisible && !this.suggestionPanel.isHidden())
                || !this.suggestionDismissLayer.isHidden();
    }

    /**
     * 按下沿悬停的联想行下标（无悬停返回 -1）。坐标是调用方已换算好的<b>布局轴</b>。
     *
     * <p>与可见性快照同拍：面板内容在按下→松手之间被异步结果换过一茬时，松手时刻的
     * 几何命中会落空——用户瞄准的是按下时看到的那一行，用它兜底，点击才不会「吃了没反应」。</p>
     *
     * <p>坐标纪律（2026-11-04 评审修正）：本方法<b>绝不自己从裸 Mouse 重推坐标</b>——
     * 五棵树的 compat {@code Mouse.getY()} 是底原点 framebuffer 轴（LWJGL2 语义），
     * 自己换算必然翻错方向；必须复用 {@code NCMScreen.mouseClicked} 已经换算好的
     * 布局坐标（{@code mX / WindowAdaptiveScale.correctionX()} 同一条链）。</p>
     */
    public int suggestionHoveredRowAt(double mouseX, double mouseY) {
        if (!this.suggestionsVisible || this.suggestionPanel.isHidden()) return -1;
        return this.suggestionRowAt(mouseX, mouseY);
    }

    /** 命中的联想行下标；没命中返回负一。 */
    private int suggestionRowAt(double mouseX, double mouseY) {
        for (int index = 0; index < this.suggestionRows.size(); index++) {
            SidebarSuggestionRow row = this.suggestionRows.get(index);
            if (row.isHidden()) continue;
            if (bar.isHovered(mouseX, mouseY, row.getX(), row.getY(),
                    row.getWidth(), row.getHeight())) {
                return index;
            }
        }
        return -1;
    }

    /** 选中第 {@code index} 条联想词：填进搜索框，然后走与回车完全同一条搜索路径。 */
    void selectSuggestion(int index) {
        List<NeteaseSearchSuggestService.Suggestion> current = this.suggestions;
        if (current == null || index < 0 || index >= current.size()) return;
        NeteaseSearchSuggestService.Suggestion suggestion = current.get(index);
        String keyword = suggestion == null || suggestion.text == null ? "" : suggestion.text.trim();
        if (keyword.isEmpty()) return;
        MusicPlatform platform = NeteaseMusicService.getCurrentPlatform();
        if ("歌手".equals(suggestion.kind) && supportsArtistSearch(platform)) {
            this.headerLayer.selectSearchMode(2);
        } else if ("歌单".equals(suggestion.kind) && supportsPlaylistSearch(platform)) {
            this.headerLayer.selectSearchMode(1);
        }
        this.searchField.setText(keyword);
        this.searchField.getTextField().setCursorPositionEnd();
        this.submitSearch(keyword);
    }

    /**
     * 在导航栏搜索框里搜一首歌的「同名」（歌曲右键菜单的「同名搜索」）。与选中联想词走完全同一条
     * 路径，只是强制回到「歌曲」类目：用户上次停在歌手或歌单搜索时，搜歌名得到的不该是歌单。
     *
     * @return 是否已发起搜索；空关键词或导航栏此刻不可用时返回 {@code false}
     */
    public boolean searchFor(String keyword) {
        if (keyword == null || keyword.trim().isEmpty() || this.headerLayer == null) return false;
        String query = keyword.trim();
        this.headerLayer.selectSearchMode(0);
        this.searchField.setText(query);
        this.searchField.getTextField().setCursorPositionEnd();
        this.submitSearch(query);
        return true;
    }

    /** 上/下键移动高亮。返回是否消费了这次按键（面板没开时不消费，方向键仍归输入框）。 */
    private boolean moveSuggestionHighlight(int delta) {
        if (!this.suggestionsVisible) return false;
        int count = Math.min(this.suggestions.size(), this.suggestionRows.size());
        return this.selection.move(delta, count);
    }

    /** 当前高亮的联想词；没有高亮或面板没开时返回空串。 */
    private String highlightedSuggestionText() {
        if (!this.suggestionsVisible || this.selection.index() < 0
                || this.selection.index() >= this.suggestions.size()) {
            return "";
        }
        String text = this.suggestions.get(this.selection.index()).text;
        return text == null ? "" : text.trim();
    }

    /** 收起联想面板，并记住"这个词已经不想看建议了"。 */
    private void dismissSuggestions() {
        this.selection.dismiss();
        this.suggestionsVisible = false;
        this.suggestReveal = 0f;
        this.suggestionPanel.setHidden(true);
        this.suggestionDismissLayer.setHidden(true);
        for (SidebarSuggestionRow row : this.suggestionRows) row.setHidden(true);
    }

    /**
     * 执行一次搜索。
     *
     * <p>从原先内联在回车处理里的那段代码原样提出来，好让联想行点击走<b>完全同一条</b>路径 ——
     * 官方源的搜索行为一字未改：网易云的歌单模式仍然走 {@code cloudSearch} 的 1000 类型，
     * 歌曲模式仍然建一个 {@code searchMode + searchResultList} 的临时列表。</p>
     */
    private void submitSearch(final String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) return;
        final String query = keyword.trim();
        final NCMScreen screen = NCMScreen.getInstance();
        final MusicPlatform searchPlatform = NeteaseMusicService.getCurrentPlatform();
        final boolean searchPlaylistMode = this.playlistSearchMode;
        final boolean searchArtistMode = this.artistSearchMode;
        this.dismissSuggestions();
        this.searchField.setFocused(false);
        if (UnifiedMusicSearchService.supports(searchPlatform)) {
            UnifiedMusicSearchService.Category initialCategory = searchArtistMode
                    ? UnifiedMusicSearchService.Category.ARTIST
                    : searchPlaylistMode ? UnifiedMusicSearchService.Category.PLAYLIST
                    : UnifiedMusicSearchService.Category.SONG;
            MultiThreadingUtil.runAsync(() -> MusicSearchHistoryStore.add(query));
            screen.setCurrentPanel(new MusicSearchResultsPanel(query, searchPlatform, initialCategory));
            return;
        }

        bar.playlistPanel.getChildren().forEach(child -> {
            if (child instanceof PlaylistItem) {
                ((PlaylistItem) child).setSelected(false);
            }
        });
        bar.invalidateSelectionCache();

        final boolean bilibiliSearch = searchPlatform == MusicPlatform.BILIBILI;
        final boolean bodianSearch = searchPlatform == MusicPlatform.BODIAN;
        final boolean spotifySearch = searchPlatform == MusicPlatform.SPOTIFY;
        final boolean appleSearch = searchPlatform == MusicPlatform.APPLE;
        final boolean searchArtists = searchArtistMode && supportsArtistSearch(searchPlatform);
        final boolean searchPlaylists = searchPlaylistMode
                && (searchPlatform == MusicPlatform.NETEASE || searchPlatform == MusicPlatform.KUGOU
                || searchPlatform == MusicPlatform.QISHUI || bilibiliSearch || bodianSearch || spotifySearch
                || appleSearch);
        if (searchArtists) {
            screen.setCurrentPanel(new ArtistSearchPanel(searchPlatform, query));
        } else if (searchPlaylists) {
            final long ticket = screen.beginContentRequest();
            MultiThreadingUtil.runAsync(() -> {
                List<PlayList> results = UnifiedMusicSearchService.searchPlaylistsForPlatform(searchPlatform, query);
                String title = UnifiedMusicSearchService.playlistSearchTitle(searchPlatform, query, results.size());
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!screen.isContentRequestCurrent(ticket)
                            || NeteaseMusicService.getCurrentPlatform() != searchPlatform) return;
                    NCMScreen.getInstance().setCurrentPanel(HomePanel.playlistSearch(results, title, query));
                });
            });
        } else {
            // 保留原有的歌曲搜索流程及其独立的临时播放列表。
            PlayList playList = JsonUtils.parse("{}", PlayList.class);
            playList.setSearchMode(true);
            // 只有搜索框产生的列表才走"起播后接最近播放"，发现页复用 searchMode 的那些列表不受影响。
            playList.setSearchResultList(true);
            playList.musics = new CopyOnWriteArrayList<>();
            PlaylistPanel panel = new PlaylistPanel(playList).setSearchQuery(query);
            screen.setCurrentPanel(panel);
            final long ticket = screen.beginContentRequest();
            MultiThreadingUtil.runAsync(() -> {
                List<Music> search = CloudMusic.search(query);
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!screen.isContentRequestCurrent(ticket)
                            || NeteaseMusicService.getCurrentPlatform() != searchPlatform) return;
                    playList.musics.clear();
                    playList.musics.addAll(search);
                    panel.onInit();
                });
            });
        }
    }

    float reveal() {
        return suggestReveal;
    }

    int highlightedIndex() {
        return selection.index();
    }

    NeteaseSearchSuggestService.Suggestion suggestionAt(int index) {
        List<NeteaseSearchSuggestService.Suggestion> current = suggestions;
        return current == null || index < 0 || index >= current.size() ? null : current.get(index);
    }

    /** 搜索框按键：Esc 先收联想再退焦点；上下键挑联想；Tab 补全；回车提交。原侧栏搜索框的语义原样保留。 */
    boolean onSearchFieldKey(char character, int keyCode) {
        if (!this.searchField.isFocused()) return false;
        if (keyCode == Keyboard.KEY_ESCAPE) {
            if (this.suggestionsVisible) {
                this.dismissSuggestions();
            } else {
                this.searchField.setFocused(false);
            }
            return true;
        }
        if (keyCode == Keyboard.KEY_DOWN || keyCode == Keyboard.KEY_UP) {
            if (this.moveSuggestionHighlight(keyCode == Keyboard.KEY_DOWN ? 1 : -1)) {
                return true;
            }
        }
        if (keyCode == Keyboard.KEY_TAB) {
            String completion = this.highlightedSuggestionText();
            if (!completion.isEmpty()) {
                this.searchField.setText(completion);
                this.searchField.getTextField().setCursorPositionEnd();
                this.selection.clear();
                return true;
            }
        }
        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
            String highlighted = this.highlightedSuggestionText();
            if (!highlighted.isEmpty()) {
                this.searchField.setText(highlighted);
            }
            final String keyword = this.searchField.getText() == null ? "" : this.searchField.getText().trim();
            this.submitSearch(keyword);
        }
        return true;
    }
}
