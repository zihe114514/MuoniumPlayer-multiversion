package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.PersonalFmManager;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.FrameDelta;
import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedButtonWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.NcmSheet;
import com.muoniumplayer.core.screens.ncm.NcmExpressivePalette;
import com.muoniumplayer.core.screens.ncm.SegmentControl;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 歌曲固定在页首，模式、场景和历史依次排在下方。异步重建控件时保留本页的动效进度。 */
public final class PersonalFmPanel extends NCMPanel {

    private static final double MARGIN = 12.0;
    private static final double BUTTON_GAP = 6.0;
    private static final double HEADER_TOP = 12.0;
    private static final double CHIP_H = 19.0;
    private static final double CHIP_RADIUS = 7.0;
    private static final double MODE_H = 23.0;
    private static final double MODE_INSET = 2.0;
    private static final double SCENE_ROW = CHIP_H + 5;
    private static final double SCENE_TRACK_H = CHIP_H;
    private static final double GROUP_LABEL_W = 44.0;
    private static final double SCENE_INSET = 2.0;
    private static final double HERO_PAD = 14.0;
    private static final double COVER_RADIUS = 7.0;

    private static final PersonalFmManager.Mode[] MODES = {
            PersonalFmManager.Mode.DEFAULT, PersonalFmManager.Mode.FAMILIAR,
            PersonalFmManager.Mode.EXPLORE, PersonalFmManager.Mode.SCENE_RCMD,
            PersonalFmManager.Mode.PUZZLE_MODE_RCMD, PersonalFmManager.Mode.AIDJ
    };
    private static final String[] MODE_LABELS = new String[MODES.length];

    /** 场景子模式的分组展示：分组标题 + 组内中文名，成员顺序与 PersonalFmManager 的分组一致。 */
    private static final String[][] SCENE_GROUP_LABELS = new String[PersonalFmManager.SCENE_GROUP_MODES.length][];

    static {
        for (int index = 0; index < MODES.length; index++) MODE_LABELS[index] = MODES[index].getDisplayName();
        for (int group = 0; group < SCENE_GROUP_LABELS.length; group++) {
            String[] modes = PersonalFmManager.SCENE_GROUP_MODES[group];
            String[] labels = new String[modes.length];
            for (int index = 0; index < modes.length; index++) labels[index] = PersonalFmManager.sceneLabel(modes[index]);
            SCENE_GROUP_LABELS[group] = labels;
        }
    }

    // ── 跨重建留下的动画状态 ─────────────────────────────────────────────────
    /** 标签区展开到多少：0 = 整块收起，1 = 四组全在。切到/切离「场景推荐」时朝目标缓动过去。 */
    private double sceneReveal;
    private final FrameDelta frame = new FrameDelta();
    private final WidgetFeedback.Pulse playFeedback = new WidgetFeedback.Pulse();
    private final WidgetFeedback.Pulse skipFeedback = new WidgetFeedback.Pulse();
    private final WidgetFeedback.Pulse sleeveFeedback = new WidgetFeedback.Pulse();
    private FmLayout layout;
    private double songT = 1;
    private double badgeWidth;
    private int segmentAccent = -1;
    private int segmentFill;

    /** 已经演过进场的「刚才推荐过」那一行的指纹，用来只让新来的那一首落进来。 */
    private final java.util.Set<String> historySeen = new java.util.LinkedHashSet<>();

    /** 上一张 hero 封面，以及它淡出、新封面淡入走到哪了。 */
    private Location heroPreviousCover;
    private Location heroCurrentCover;
    private double heroSwapT = 1.0;
    /** 这一趟接力是从什么时候起算的，用来给「等新封面纹理」那道闸兜底。 */
    private long heroSwapStartNanos;

    /** 卡上这一首是不是上一栏目的：是的话要把内容交给骨架。 */
    private boolean heroStale;
    /** 交接走到哪了：0 = 内容全实，1 = 整张卡交给骨架。 */
    private double handoffT;
    /** 这一轮过期是从什么时候起的，用来给骨架那 180 毫秒的宽限计时。 */
    private long heroStaleSinceNanos;
    /** 卡上这一首是谁、它是哪个栏目要来的，用来认出「曲子还没换但栏目已经换了」。 */
    private String heroSongKey;
    private String heroSongStamp;

    private final PanelItemEntrance.RevealQueue revealQueue = new PanelItemEntrance.RevealQueue();
    private double lastFrameMs;

    /**
     * 四行场景标签的子树，建一次就复用（见 {@link #addSceneRows} 那段为什么不能重建）。
     * 面板实例本身活得过整棵重排，所以这三份挂在实例上就够了。
     */
    private LabelWidget[] sceneHeaders;
    private Panel[] sceneRows;
    private ScrollPanel[] sceneViewports;

    /**
     * 这一棵树是按哪个平台装配的，装配那一刻冻结，整棵树按它建、按它渲染。
     *
     * <p>行与控件的回调可能在这棵树还挂在屏上的时候遇到平台切换 —— 侧栏源按钮只 markDirty
     * 重建侧栏，内容页不重建，于是回调会拿着 A 平台的组号去索引 B 平台的标签数组。上一版
     * 就是在渲染回调里现场问平台：汽水树（五组）碰上已经切走的平台，slot=4 越界崩。树类型
     * 是「建树事实」，渲染一律读它，不再现场问全局平台。</p>
     */
    private boolean treeQishui;
    private boolean treeQQ;
    /** 上一棵树的平台类型（跨重排记），用来认出「平台切了、树还是旧的那棵」并把展开进度归零。 */
    private boolean lastTreeQishui;
    private boolean lastTreeQQ;
    private boolean lastTreeKnown;

    /** 上一次各组的选中是哪一枚；变了才去把那一枚留在视口里。 */
    private final int[] sceneShown = new int[PersonalFmManager.SCENE_GROUP_MODES.length];
    /**
     * 各组滑块上一次停在哪一格（浮点：滑块动画进行中也是有效位置）。
     *
     * <p>重排会重建整棵控件树，滑块如果只认「当前选中」就会从 0 重新滑一遍；记住上一格位置，
     * 重建后滑块直接落在原地，只有真正的选中变化才滑动。与汽水侧 {@code qishuiSlides} 同义。</p>
     *
     * <p>初值必须是 {@link Double#NaN} 而不是 0：0 的含义是「上一帧停在第 0 格」，那样每次装配
     * 都会从第一格滑过来。NaN 表示「还没有过上一帧」，控件会直接钉在目标上（见下面的初始化块）。</p>
     */
    private final double[] sceneSlides = new double[PersonalFmManager.SCENE_GROUP_MODES.length];

    /**
     * 模式行滑块的记忆：上一次停在哪一格。
     *
     * <p>初值 {@link Double#NaN} 表示「还没有过上一帧」—— 控件据此直接钉在目标格上，而不是
     * 从第 0 格滑过来。点一次模式就是一次整棵重排，控件实例活不过那一趟，所以记忆必须放在面板实例上。</p>
     */
    private double modeSlide = Double.NaN;

    {
        for (int group = 0; group < sceneShown.length; group++) {
            sceneShown[group] = -1;
            // 与汽水侧 qishuiSlides 同一套初始化：NaN = 还没有过上一帧，控件据此直接钉在
            // 目标格上；写成 0 会被当成「上一帧停在第 0 格」，每次装配都从第一格滑过来。
            sceneSlides[group] = Double.NaN;
        }
    }

    /** 上一次这一页真的画出来是什么时候，用来分「切走了又切回来」和「数据到了原地重排」。 */
    private long lastVisibleNanos;
    /** 这一次装配算不算重新进入这一页：算的话进场要重演一遍。 */
    private boolean reentering;

    @Override
    public void onInit() {
        this.reentering = isReenter();
        this.treeQishui = qishuiFm();
        this.treeQQ = qqFm();
        this.healRequestNanos = 0L;
        // 平台换了、面板没换：旧树（另一平台的组数与标签）不能按新平台继续渲染，展开进度也从
        // 零起 —— 否则切到汽水时还端着网易云「收起」的进度，五组行会停在透明态。
        if (!lastTreeKnown || lastTreeQishui != this.treeQishui || lastTreeQQ != this.treeQQ) {
            lastTreeQishui = this.treeQishui;
            lastTreeQQ = this.treeQQ;
            lastTreeKnown = true;
            sceneReveal = 0.0;
            this.reentering = true;
        }
        if (this.reentering) {
            frame.reset();
            handoffT = 0;
            heroStale = false;
            // 标签区收回零、hero 的封面槽交回去：重新进入这一页应该像第一次打开那样把东西
            // 交出来一次，而不是「上一页留下的进度」直接摆在那。
            sceneReveal = 0.0;
            heroPreviousCover = null;
            heroCurrentCover = null;
            playFeedback.reset();
            skipFeedback.reset();
            sleeveFeedback.reset();
            beginHeroRelay();
        }
        renderLayout();
        PersonalFmManager.ensureInitialLoad();
    }

    /**
     * 这一次 {@code onInit} 是重新进入这一页，还是数据到了原地重排。
     *
     * <p>两种情况用的是同一个面板实例（{@code NCMScreen#reloadCurrentPanel} 会拿原实例再跑一遍
     * {@code onInit}），所以只能问「上一次真的画出来是什么时候」：这一页不在屏幕上的时候它的
     * 回调根本不跑，隔了半秒以上才装配一次，中间它一定没在屏幕上。</p>
     */
    private boolean isReenter() {
        final long now = System.nanoTime();
        final double gap = this.lastVisibleNanos == 0L ? Double.POSITIVE_INFINITY
                : (now - this.lastVisibleNanos) / 1_000_000.0;
        this.lastVisibleNanos = now;
        return gap > 500.0;
    }

    private void renderLayout() {
        getChildren().clear();

        // 父组件先采样本帧的尺寸、时间和动效，子组件只负责布局与绘制。
        this.setBeforeRenderCallback(() -> {
            this.lastVisibleNanos = System.nanoTime();
            this.lastFrameMs = Math.min(MAX_FRAME_MS, frame.sample(SPlayerStyle.frameNanos(), 0));
            layout = FmLayout.measure(getWidth(), getHeight());
            // SegmentControl 的选中态使用白字，浅色主题也需要足够的对比度。
            int accent = SPlayerStyle.primary() & 0xffffff;
            if (segmentAccent != accent) {
                segmentAccent = accent;
                segmentFill = NcmExpressivePalette.readableColor(accent, 0xffffff);
            }
            this.revealQueue.beginFrame();
            this.advanceScene();
            this.advanceHandoff();
            this.advanceHeroCover();
        });

        addHeader();
        addModeRow();

        List<Music> batch = PersonalFmManager.getCurrentBatchSnapshot();
        Music current = batch.isEmpty() ? null : batch.get(0);
        boolean stale = isHeroStale(current);
        if (stale && !heroStale) heroStaleSinceNanos = System.nanoTime();
        if (current == null) handoffT = 1;
        heroStale = stale;
        addHero(current, stale);
        addRecommendations();
    }

    // 一次请求可以再次返回同一首歌。请求结束后恢复交互，失败原因仍由页眉显示。
    private boolean isHeroStale(Music current) {
        // 指纹要含「哪个源的哪个栏目」:汽水的栏目标是 qishuiModeKey,网易云的是 Mode+子模式。
        // 少了平台这一段,从汽水切回网易云时指纹可能恰好相同,hero 就不会交骨架重新落位。
        String selection = (this.treeQQ ? "qq|" : this.treeQishui
                ? "qishui|" + PersonalFmManager.qishuiSelectionLabel() + "|"
                + PersonalFmManager.getSelectedQishuiMode().sceneModeId
                : "netease|" + PersonalFmManager.getSelectedMode() + "|" + PersonalFmManager.getSelectedSubMode());
        if (current != null) {
            String key = current.getStableKey();
            if (!key.equals(heroSongKey)) {
                songT = 0;
                heroSongKey = key;
                heroSongStamp = selection;
            }
        }
        if (!PersonalFmManager.isLoading()) heroSongStamp = selection;
        return current == null || !selection.equals(heroSongStamp);
    }

    private static double headerCenter(LabelWidget title) {
        return title.getRelativeY() + title.getHeight() * .5;
    }

    private void addHeader() {
        LabelWidget title = new LabelWidget(treeQishui ? "发现流 FM" : treeQQ ? "QQ 私人 FM" : "私人 FM",
                SPlayerStyle.pageTitle());
        addChild(title);
        title.setClickable(false);
        title.setBeforeRenderCallback(() -> title.setAlpha(pageEntrance.label(false))
                .setPosition(MARGIN, HEADER_TOP)
                .setColor(SPlayerStyle.onSurface()));

        SPlayerButton back = SPlayerButton.icon(SPlayerIcons.CHEVRON_LEFT, SPlayerButton.Variant.TERTIARY);
        addChild(back);
        back.setTooltip("返回");
        back.setBeforeRenderCallback(() -> back.setBounds(getWidth() - MARGIN - 22, headerCenter(title) - 11, 22, 22));
        back.onPrimaryClick(() -> NCMScreen.getInstance().navigateBack());

        SPlayerButton refresh = SPlayerButton.pill(SPlayerIcons.REFRESH, "刷新", SPlayerButton.Variant.SECONDARY)
                .loading(PersonalFmManager::isLoading).iconSize(10);
        addChild(refresh);
        refresh.setBeforeRenderCallback(() -> refresh.setBounds(back.getRelativeX() - 56,
                headerCenter(title) - 11, 50, 22));
        refresh.onPrimaryClick(PersonalFmManager::openOrRefresh);

        LabelWidget status = new LabelWidget(PersonalFmManager::getStatus, SPlayerStyle.textSm(false));
        addChild(status);
        status.setClickable(false);
        status.setBeforeRenderCallback(() -> {
            double x = MARGIN + title.getWidth() + 12;
            status.setPosition(x, NcmSheet.inkTop(status, headerCenter(title)))
                    .setColor(SPlayerStyle.onSurfaceVariant())
                    .setMaxWidth(Math.max(0, refresh.getRelativeX() - x - 8));
        });
    }

    private void addModeRow() {
        // 汽水没有这套六模式的体系——它有自己真实的听歌模式(见 addSceneRows 的汽水分支),
        // 网易云的枚举在这棵树上一个都不该出现。判据是装配时冻结的树类型,不是现场的平台。
        if (this.treeQishui || this.treeQQ) return;

        final SegmentControl.Spec spec = new SegmentControl.Spec();
        LabelWidget modeTitle = new LabelWidget("推荐模式", SPlayerStyle.textXs(true));
        addChild(modeTitle);
        modeTitle.setClickable(false);
        modeTitle.setBeforeRenderCallback(() -> modeTitle.setPosition(MARGIN,
                NcmSheet.inkTop(modeTitle, modeTop() + MODE_H * .5))
                .setColor(SPlayerStyle.onSurfaceVariant()).setAlpha(modeInset() > 0 ? 1f : 0f));
        spec.height = MODE_H;
        spec.radius = CHIP_RADIUS;
        spec.inset = MODE_INSET;
        spec.durationMs = SCENE_MILLIS;
        spec.font = SPlayerStyle.textXs(true);
        // 点一次模式就是一次整棵重排，控件对象活不过那一趟，所以滑块位置交给面板实例上的那一份记忆。
        spec.memory = new SegmentControl.SlideMemory() {
            @Override
            public double last() { return modeSlide; }

            @Override
            public void remember(double slide) { modeSlide = slide; }
        };

        final String[] glyphs = new String[MODES.length];
        for (int index = 0; index < glyphs.length; index++) glyphs[index] = "";

        SegmentControl.attach(this, () -> {
            spec.x = MARGIN + modeInset();
            spec.y = modeTop();
            spec.width = Math.min(366, heroWidth() - modeInset());
            spec.font = spec.width < 222 ? FontManager.pf12bold : SPlayerStyle.textXs(true);
            return spec;
        }, () -> modeSlotOf(PersonalFmManager.getSelectedMode()),
                () -> segmentFill, () -> segmentFill,
                glyphs, MODE_LABELS,
                index -> {
                    // 加载中不许换档：请求线程还拿着上一批的游标，这时候换模式会串成「用 A 模式的
                    // 游标去要 B 模式的推荐」。返回 false 那一趟点击不作数，滑块不动也不回弹。
                    if (PersonalFmManager.isLoading()) return false;
                    PersonalFmManager.Mode mode = MODES[index];
                    if (mode != PersonalFmManager.getSelectedMode()) {
                        PersonalFmManager.selectMode(mode, mode.getDefaultSubMode());
                    }
                    return true;
                });
    }

    private double modeInset() {
        return heroWidth() >= 284 ? GROUP_LABEL_W : 0;
    }

    private static int modeSlotOf(PersonalFmManager.Mode mode) {
        for (int index = 0; index < MODES.length; index++) if (MODES[index] == mode) return index;
        return 0;
    }
    // ── 标签区：每组一行，行内横向滚 ─────────────────────────────────────────

    /**
     * 四组场景标签各占一行，行内横向滚动，并且<b>建一次就复用</b>。
     *
     * <p>原来是随窗口宽度换行：宽窗口下 18 枚的风格流派刚好塞进一行，窄窗口就堆成两三行，
     * 四组叠起来一面墙，把曲子挤到屏幕底下。改成每组一行之后这一区的高度是算得出来的
     * （{@link #SCENE_ROW} × 组数），hero 卡的位置也就稳定了；一行放不下的部分交给
     * {@link ScrollPanel} 横向滚，它自带裁切。</p>
     *
     * <p>为什么不能像别的部分那样每次装配重建：点一枚标签走的是 {@code selectMode} → 请求 →
     * {@code notifyUi} → 整棵重排，而这一区的<b>横向滚动位置</b>与<b>滑块实例</b>都活在那棵子里。
     * 重建之后滚动位置回到行首 —— 用户得先把 18 枚里的「说唱」滚出来才点得到，点完那一行
     * 弹回「摇滚」，看着就是画面跳了一下；滑块则是旧那一格瞬间消失、新那一格瞬间出现，
     * 因为淡出的是那个已经被丢掉的实例。所以这四行连视口带控件一起留着，只重挂不改建。</p>
     */
    private void addSceneRows(Panel groupsPanel) {
        if (this.treeQQ) return;
        if (this.treeQishui) {
            // 汽水分组平铺:常用(推荐/熟悉/新鲜)+ 心情 + 生活场景 + 风格流派 + 语言地区。
            // 只复用 SegmentControl 这个 UI 控件,行/滑块/滚动全是汽水自己的状态,
            // 不与网易云的分组机件共享任何数组(组数不同,共享就是越界)。
            if (this.qishuiRows == null) {
                this.qishuiHeaders = new LabelWidget[qishuiGroupCount()];
                this.qishuiRows = new Panel[qishuiGroupCount()];
                this.qishuiViewports = new ScrollPanel[qishuiGroupCount()];
                this.qishuiFrozenModes = newEmptyModeLists();
                this.qishuiLabels = new String[qishuiGroupCount()][];
                this.qishuiTrackWidthCache = new double[qishuiGroupCount()];
                this.qishuiBuiltRows = 0;
                for (int group = 0; group < qishuiGroupCount(); group++) {
                    // 清单在这里冻结一次:之后这一行的段数、宽度、点击回填全按这一份走,
                    // 上游清单在两次装配之间刷新也不会让行内索引对不上。
                    java.util.List<QishuiMusicService.FeedMode> picked = qishuiGroupModes(group);
                    this.qishuiFrozenModes[group] = picked;
                    String[] labels = new String[picked.size()];
                    for (int index = 0; index < labels.length; index++) labels[index] = picked.get(index).text;
                    this.qishuiLabels[group] = labels;
                    // 轨道宽度同一时刻算好存进缓存：spec 回调每帧读，不再现测。
                    double at = 0.0;
                    for (String label : labels) at += labelWidth(label);
                    this.qishuiTrackWidthCache[group] = at + SCENE_INSET * 2.0;
                    // 少于两枚的组整行不建:SegmentControl 的格数下限是 2,给 0 或 1 枚会在建格时
                    // 越界(它按 cells 建标签却按 texts 取内容)。上游清单暂缺某类时,宁可这一行
                    // 不存在,也不能让它把整页带崩。行号按实际建出来的数往上顶。
                    if (labels.length < 2) continue;
                    this.qishuiRowSlot[group] = this.qishuiBuiltRows++;
                    buildQishuiRow(group);
                }
            }
            for (int group = 0; group < qishuiGroupCount(); group++) {
                if (this.qishuiRows[group] == null) continue;
                groupsPanel.addChild(this.qishuiHeaders[group]);
                groupsPanel.addChild(this.qishuiRows[group]);
            }
            return;
        }
        int groups = SCENE_GROUP_LABELS.length;
        if (this.sceneHeaders == null) {
            this.sceneHeaders = new LabelWidget[SCENE_GROUP_LABELS.length];
            this.sceneRows = new Panel[SCENE_GROUP_LABELS.length];
            this.sceneViewports = new ScrollPanel[SCENE_GROUP_LABELS.length];
            for (int group = 0; group < groups; group++) buildSceneRow(group);
        }
        for (int group = 0; group < groups; group++) {
            groupsPanel.addChild(this.sceneHeaders[group]);
            groupsPanel.addChild(this.sceneRows[group]);
        }
    }

    // 行内容能放下时把滚轮留给纵向列表。折叠过程不让透明行抢走下方的输入。
    private static final class SceneViewport extends ScrollPanel {
        @Override
        public boolean onDWheel(double x, double y, int delta) {
            if (getChildren().isEmpty() || getChildren().get(0).getWidth() <= getWidth()) return false;
            return super.onDWheel(x, y, delta);
        }
    }

    private static final class SceneRow extends Panel {
        @Override
        protected boolean shouldClickChildren(double x, double y) {
            return getWidgetAlpha() > .9f && super.shouldClickChildren(x, y);
        }
    }

    private void buildQishuiRow(final int slot) {
        // 整行(标题+轨道)自建起就按这一组的标签源摆位,渲染回调里不再现场判平台:
        // 「这棵树是哪边」在装配时就已经定了(见 treeQishui),回调只读它。
        final int row = this.qishuiRowSlot[slot];
        LabelWidget header = new LabelWidget(QISHUI_GROUP_TITLES[slot], FontManager.pf12bold);
        header.setClickable(false);
        header.setBeforeRenderCallback(() -> header
                .setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT))
                .setBounds(GROUP_LABEL_W, CHIP_H)
                .setPosition(0, NcmSheet.inkTop(header, sceneRowTop(row) + SCENE_TRACK_H * .5))
                .setAlpha((float) groupReveal(row))
                .setMaxWidth(GROUP_LABEL_W)
                .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH));

        Panel rowPanel = new SceneRow();
        ScrollPanel viewport = new SceneViewport();
        rowPanel.addChild(viewport);
        viewport.setSpacing(0).setScrollStrength(42).setAlignment(ScrollPanel.Alignment.HORIZONTAL);
        viewport.setBeforeRenderCallback(() -> viewport.setBounds(0, 0, rowPanel.getWidth(), rowPanel.getHeight()));
        final SegmentControl control = addQishuiSegment(viewport, slot);

        rowPanel.setBeforeRenderCallback(() -> {
            double eased = TransitionCurveCache.MOTION.at(groupReveal(row));
            control.setEnabled(sceneReveal > .5);
            viewport.setClickable(eased > .9);
            rowPanel.setBounds(Math.max(1.0, getWidth() - MARGIN - GROUP_LABEL_W - MARGIN), SCENE_TRACK_H)
                    .setPosition(GROUP_LABEL_W + 8.0 * (1.0 - eased), sceneRowTop(row))
                    .setAlpha((float) eased);
            int chosen = qishuiSelectionOf(slot);
            if (chosen != qishuiShown[slot] || viewport.getWidth() != rowPanel.getWidth()) {
                viewport.setBounds(rowPanel.getWidth(), rowPanel.getHeight());
                qishuiShown[slot] = chosen;
                keepQishuiChipInView(viewport, slot, chosen);
            }
        });

        this.qishuiHeaders[slot] = header;
        this.qishuiRows[slot] = rowPanel;
        this.qishuiViewports[slot] = viewport;
    }

    /** 把汽水刚选中的那枚留在视口里(语义与网易云版一致,数组用自己的)。 */
    private void keepQishuiChipInView(ScrollPanel viewport, int slot, int index) {
        if (index < 0 || viewport == null) return;
        String[] labels = this.qishuiLabels == null ? new String[0] : this.qishuiLabels[slot];
        if (labels == null || index >= labels.length) return;
        double left = SCENE_INSET;
        for (int at = 0; at < index; at++) left += labelWidth(labels[at]);
        double width = labelWidth(labels[index]);
        double offset = Math.max(0.0, Math.min(viewport.targetScrollOffset,
                Math.max(0.0, qishuiTrackWidth(slot) - viewport.getWidth())));
        if (left - SCENE_INSET < offset) offset = Math.max(0.0, left - width);
        else if (left + width > offset + viewport.getWidth()) offset = left + width - viewport.getWidth();
        viewport.targetScrollOffset = offset;
        viewport.actualScrollOffset = offset;
    }

    /** 汽水轨道要多宽:按这一组装配时冻结的标签算(与 sceneTrackWidth 分开,不共享平台分支)。 */
    private double qishuiTrackWidth(int slot) {
        // 装配期冻结的标签 → 建行时算一次宽度存进缓存，spec 回调每帧直接读。
        double[] widths = this.qishuiTrackWidthCache;
        String[] labels = this.qishuiLabels == null ? null : this.qishuiLabels[slot];
        if (labels == null) return SCENE_INSET * 2.0;
        if (widths != null && slot < widths.length && widths[slot] > 0.0) {
            return widths[slot];
        }
        double at = 0.0;
        for (String label : labels) at += labelWidth(label);
        return at + SCENE_INSET * 2.0;
    }

    /** 汽水这一组里当前选中的那一枚;不在本组报 -1(语义与 sceneSelectionOf 一致)。 */
    private int qishuiSelectionOf(int slot) {
        java.util.List<QishuiMusicService.FeedMode> modes = this.qishuiFrozenModes == null
                ? null : this.qishuiFrozenModes[slot];
        if (modes == null) return -1;
        String chosen = PersonalFmManager.getSelectedQishuiMode().key;
        for (int index = 0; index < modes.size(); index++) {
            if (modes.get(index).key.equals(chosen)) return index;
        }
        return -1;
    }

    /** 汽水分段条:复用 SegmentControl 控件本身,滑块记忆走 qishuiSlides。 */
    private SegmentControl addQishuiSegment(final ScrollPanel viewport, final int slot) {
        // 标签与模式清单在装配这一刻冻结,回调只读这一份:上游清单之后刷新也不改变这一行的
        // 段数(重建时才会换),渲染期的所有索引都跑不出这个数组。
        final java.util.List<QishuiMusicService.FeedMode> modes = this.qishuiFrozenModes[slot];
        final String[] labels = this.qishuiLabels[slot];

        final SegmentControl.Spec spec = new SegmentControl.Spec();
        spec.height = SCENE_TRACK_H;
        spec.radius = CHIP_RADIUS;
        spec.inset = SCENE_INSET;
        spec.durationMs = SCENE_MILLIS;
        spec.font = FontManager.pf12bold;
        spec.cellWidth = index -> labelWidth(labels[index]);
        spec.positionsItself = false;
        spec.memory = new SegmentControl.SlideMemory() {
            @Override public double last() { return qishuiSlides[slot]; }

            @Override public void remember(double slide) { qishuiSlides[slot] = slide; }
        };

        final String[] glyphs = new String[labels.length];
        for (int index = 0; index < glyphs.length; index++) glyphs[index] = "";

        return SegmentControl.attach(viewport, () -> {
            spec.width = qishuiTrackWidth(slot);
            return spec;
        }, () -> qishuiSelectionOf(slot),
                () -> segmentFill, () -> segmentFill,
                glyphs, labels,
                index -> {
                    if (PersonalFmManager.isLoading()) return false;
                    PersonalFmManager.selectQishuiMode(modes.get(index));
                    return true;
                });
    }

    /** 汽水各行在视口里横滚的状态(视口实例活在这一棵树里,行号变了也还是它)。 */
    private static java.util.List<QishuiMusicService.FeedMode>[] newEmptyModeLists() {
        @SuppressWarnings("unchecked")
        java.util.List<QishuiMusicService.FeedMode>[] lists =
                (java.util.List<QishuiMusicService.FeedMode>[]) new java.util.List<?>[qishuiGroupCount()];
        return lists;
    }

    private void buildSceneRow(final int slot) {
        LabelWidget header = new LabelWidget(PersonalFmManager.SCENE_GROUP_TITLES[slot], FontManager.pf12bold);
        header.setClickable(false);
        header.setBeforeRenderCallback(() -> header
                .setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT))
                .setBounds(GROUP_LABEL_W, CHIP_H)
                // 组名和这一行的轨道是同一条中线上的两样东西：按墨迹对过去，
                // 而不是照着一个写死的 y 各摆各的。
                .setPosition(0, NcmSheet.inkTop(header, sceneRowTop(slot) + SCENE_TRACK_H * .5))
                .setAlpha((float) groupReveal(slot))
                .setMaxWidth(GROUP_LABEL_W)
                .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH));

        Panel row = new SceneRow();
        ScrollPanel viewport = new SceneViewport();
        row.addChild(viewport);
        viewport.setSpacing(0).setScrollStrength(42).setAlignment(ScrollPanel.Alignment.HORIZONTAL);
        viewport.setBeforeRenderCallback(() -> viewport.setBounds(0, 0, row.getWidth(), row.getHeight()));
        final SegmentControl control = addSceneSegment(viewport, slot);

        // 收起只压 alpha，<b>不能</b> setHidden：这一格是行自己管自己的显隐，而 renderWidget
        // 在隐藏态连 beforeRenderCallback 都不跑，就没有任何东西能把它再翻回来 —— 收起一次
        // 就永久看不见标签区了。透明的那几行还照旧渲染，代价是四行，可以接受。
        row.setBeforeRenderCallback(() -> {
            double eased = TransitionCurveCache.MOTION.at(groupReveal(slot));
            // 但透明的行不能再被点到：整块的显隐交给控件自己那份 presence，它同时管着
            // 轨道淡出与命中区开关，不会出现「看不见但按得到」。
            control.setEnabled(sceneReveal > .5);
            viewport.setClickable(eased > .9);
            row.setBounds(Math.max(1.0, getWidth() - MARGIN - GROUP_LABEL_W - MARGIN), SCENE_TRACK_H)
                    // 除了淡入还带一点从左边推进来：四组依次到场，展开才不像一整块亮灯。
                    .setPosition(GROUP_LABEL_W + 8.0 * (1.0 - eased), sceneRowTop(slot))
                    .setAlpha((float) eased);
            int chosen = sceneSelectionOf(slot);
            if (chosen != sceneShown[slot] || viewport.getWidth() != row.getWidth()) {
                viewport.setBounds(row.getWidth(), row.getHeight());
                sceneShown[slot] = chosen;
                keepChipInView(slot, viewport, chosen);
            }
        });

        this.sceneHeaders[slot] = header;
        this.sceneRows[slot] = row;
        this.sceneViewports[slot] = viewport;
    }

    /**
     * 把刚选中的那一枚留在视口里，但只在它真的看不见时才动。
     *
     * <p>滚到行尾去点「游戏」，点完不该弹回行首；而已经看得见的标签也不该被强行居中 ——
     * 那会让每一枚点下去都带一次整行位移，正是这里要避免的那种闪。</p>
     */
    private void keepChipInView(int slot, ScrollPanel viewport, int index) {
        if (index < 0 || viewport == null) return;
        String[] labels = SCENE_GROUP_LABELS[slot];
        if (index >= labels.length) return;
        double left = SCENE_INSET;
        for (int at = 0; at < index; at++) left += labelWidth(labels[at]);
        double width = labelWidth(labels[index]);
        double offset = Math.max(0.0, Math.min(viewport.targetScrollOffset,
                Math.max(0.0, sceneTrackWidth(slot) - viewport.getWidth())));
        if (left - SCENE_INSET < offset) offset = Math.max(0.0, left - width);
        else if (left + width > offset + viewport.getWidth()) offset = left + width - viewport.getWidth();
        viewport.targetScrollOffset = offset;
        viewport.actualScrollOffset = offset;
    }

    /**
     * 一组场景标签 = 一条轨道 + 一颗滑块，格与格按文字长短排。
     *
     * <p>原来这一行是一堆各自换色的 chip，选中态只是「一块粉底」，和上面那条模式行看着是两种
     * 东西。共用同一条控件之后，四组里只有当前那一组有滑块（宿主报 {@code -1}，其余三组只剩
     * 轨道），点一枚标签滑块就从上一枚滑过去 —— 和换模式是同一个动作、同一拍子。</p>
     */
    private SegmentControl addSceneSegment(final ScrollPanel viewport, final int group) {
        final String[] labels = SCENE_GROUP_LABELS[group];
        final String[] subModes = PersonalFmManager.SCENE_GROUP_MODES[group];

        final SegmentControl.Spec spec = new SegmentControl.Spec();
        spec.height = SCENE_TRACK_H;
        spec.radius = CHIP_RADIUS;
        spec.inset = SCENE_INSET;
        spec.durationMs = SCENE_MILLIS;
        spec.font = FontManager.pf12bold;
        spec.cellWidth = index -> labelWidth(labels[index]);
        // 轨道是这一格视口里唯一的子组件，位置由 ScrollPanel 按滚动偏移摆：自己再报一次位置
        // 就会把横向滚过去的那点偏移写回零。
        spec.positionsItself = false;
        spec.memory = new SegmentControl.SlideMemory() {
            @Override public double last() { return sceneSlides[group]; }

            @Override public void remember(double slide) { sceneSlides[group] = slide; }
        };

        final String[] glyphs = new String[labels.length];
        for (int index = 0; index < glyphs.length; index++) glyphs[index] = "";

        return SegmentControl.attach(viewport, () -> {
            spec.width = sceneTrackWidth(group);
            return spec;
        }, () -> sceneSelectionOf(group),
                () -> segmentFill, () -> segmentFill,
                glyphs, labels,
                index -> {
                    if (PersonalFmManager.isLoading()) return false;
                    PersonalFmManager.selectMode(PersonalFmManager.Mode.SCENE_RCMD, subModes[index]);
                    return true;
                });
    }

    /** 轨道要多宽：每一格自己的宽度加起来，外加两侧内缩。放不下的部分由视口横向滚。 */
    private static double sceneTrackWidth(int group) {
        double at = 0.0;
        for (String label : SCENE_GROUP_LABELS[group]) at += labelWidth(label);
        return at + SCENE_INSET * 2.0;
    }

    /**
     * 这一组里当前选中的那一枚，不在这一组就报 {@code -1}。
     *
     * <p>四组是互斥的：一次只有一枚子模式生效，所以另外三组没有「选中」可言。报 -1 让滑块淡出、
     * 位置原地冻住，比把它们各自的第一枚点亮更诚实。</p>
     */
    /** 当前这页是不是汽水发现流——模式区整个换成汽水自己的听歌模式。 */
    private static boolean qishuiFm() {
        return MusicServices.getCurrentPlatform() == MusicPlatform.QISHUI;
    }

    private static boolean qqFm() {
        return MusicServices.getCurrentPlatform() == MusicPlatform.QQ;
    }

    /**
     * 汽水听歌模式的分组平铺:每组一行横向滚(与网易云场景区同形态),组名在行首。
     * 分类按模式真实语义手工归(上游只给一个平铺的「场景音乐」大块,没有子类):
     * 推荐单独一行(默认档位),其余按心情/生活场景/风格流派/语言地区四类平铺。
     * 上游将来下发的新模式没进这四类时,自动追加到最后一行——宁可挤一点,也不能丢。
     */
    private static final String[] QISHUI_GROUP_TITLES = {"常用", "心情", "生活场景", "风格流派", "语言地区"};
    /** 常用行 = 服务层静态注册的偏好模式(推荐/熟悉/新鲜,用户指定的最上一行)。 */
    private static final QishuiMusicService.FeedMode[] QISHUI_FREQUENT_MODES =
            QishuiMusicService.STATIC_FEED_MODES;
    private static final String[][] QISHUI_GROUP_KEYS = {
            {"scene_mode_chill", "scene_mode_happy", "scene_mode_emo", "scene_mode_heal",
                    "scene_mode_calm", "scene_mode_love_song", "scene_mode_breakup",
                    "scene_mode_lucky", "scene_mode_focus"},
            {"scene_mode_commute", "scene_mode_car_mode", "scene_mode_travel", "scene_mode_get_up",
                    "scene_mode_bedtime", "scene_mode_sport", "scene_mode_game", "scene_mode_bath",
                    "scene_mode_clean_up", "scene_mode_library", "scene_mode_drunk", "scene_mode_ktv",
                    "scene_mode_fish", "scene_mode_lying_flat", "scene_mode_douyin_roam",
                    "scene_mode_night_time", "scene_mode_rain", "scene_mode_beach"},
            {"scene_mode_dj", "scene_mode_electronic", "scene_mode_rap", "scene_mode_rock",
                    "scene_mode_rnb", "scene_mode_folk", "scene_mode_chinese_style",
                    "scene_mode_classic", "scene_mode_non_vocal", "scene_mode_country",
                    "scene_mode_child", "scene_mode_sweet_girl", "scene_mode_slow_motion",
                    "scene_mode_nostalgic"},
            {"scene_mode_cantonese", "scene_mode_english", "scene_mode_kpop", "scene_mode_jpop"},
    };

    /** 某一组解析成真实模式(按 key 查清单);清单里没有的 key 静默跳过。 */
    private static java.util.List<QishuiMusicService.FeedMode> qishuiGroupModes(int group) {
        java.util.List<QishuiMusicService.FeedMode> picked = new ArrayList<>();
        if (group == 0) {
            // 常用行:推荐/熟悉/新鲜,固定在最上面(用户要求;熟悉/新鲜对应汽水
            // preference_mode 的 familiar/explore,实测真实改变推荐池)。
            picked.addAll(java.util.Arrays.asList(QISHUI_FREQUENT_MODES));
            return picked;
        }
        int keysIndex = group - 1;
        if (keysIndex < 0 || keysIndex >= QISHUI_GROUP_KEYS.length) return picked;
        java.util.List<QishuiMusicService.FeedMode> all = QishuiMusicService.getFeedModes();
        if (keysIndex == QISHUI_GROUP_KEYS.length - 1) {
            // 最后一组把没归类的上游新模式一并接住(见分组注释)。
            java.util.Set<String> classified = new java.util.HashSet<>();
            for (String[] keys : QISHUI_GROUP_KEYS) {
                for (String key : keys) classified.add(key);
            }
            for (QishuiMusicService.FeedMode mode : all) {
                if (classified.contains(mode.key)) continue;
                if (mode.isDefaultMode()) continue;
                picked.add(mode);
            }
        }
        for (String key : QISHUI_GROUP_KEYS[keysIndex]) {
            for (QishuiMusicService.FeedMode mode : all) {
                if (mode.key.equals(key)) {
                    picked.add(mode);
                    break;
                }
            }
        }
        return picked;
    }

    /** 汽水模式分组行数(标题行读它)。 */
    private static int qishuiGroupCount() {
        return QISHUI_GROUP_TITLES.length;
    }

    // ── 汽水分组行的专属状态(与网易云 sceneShown/sceneSlides/sceneHeaders 完全独立:
    //    两边只共用 SegmentControl 这个 UI 控件本身,数据、滑块记忆、滚动状态各记各的,
    //    组数不同也不会互相越界——上一版崩就是这个根) ──
    /** 每组滑块走到哪(汽水自己的记忆)。NaN = 还没走过(0 会被读成「上一帧在第一格」)。 */
    private final double[] qishuiSlides = new double[qishuiGroupCount()];
    /** 每组上一帧的选中索引(-1 = 无),用于只在变化时调整横向滚动。 */
    private final int[] qishuiShown = new int[qishuiGroupCount()];
    /**
     * 已建出来的各行:标题/行/视口。实例字段 —— 面板实例活得过整棵重排,而 static 会把
     * 上一个实例的控件串给下一个(上一版就是这么坏的)。
     */
    private LabelWidget[] qishuiHeaders;
    private Panel[] qishuiRows;
    private ScrollPanel[] qishuiViewports;
    /** 每个已建组实际占第几行;不足两枚的组整行不建,后面的组按行号顶上来(见 addSceneRows)。 */
    private final int[] qishuiRowSlot = new int[qishuiGroupCount()];
    /** 实际建出来的行数:空行不占高度,sceneHeight 按它算。 */
    private int qishuiBuiltRows;
    /** 每一组装配时冻结下来的模式清单与标签:渲染回调只读这一份(见 addQishuiSegment)。 */
    private java.util.List<QishuiMusicService.FeedMode>[] qishuiFrozenModes;
    private String[][] qishuiLabels;
    /**
     * 每组轨道宽度（含两侧内缩）的装配期缓存。原来 spec 回调每帧对全部标签做
     * {@code getStringWidth}——4~5 组 × 最多 18 枚 ≈ 每帧 70+ 次测量，而标签清单
     * 在建行那一刻就冻结了。0 = 未缓存，命中不了才现算并回填。
     */
    private double[] qishuiTrackWidthCache;
    /** 平台错位自愈上一次排重建的时刻;0 = 还没排过(见 healPlatformDrift)。 */
    private long healRequestNanos;

    {
        java.util.Arrays.fill(qishuiShown, -1);
        java.util.Arrays.fill(qishuiSlides, Double.NaN);
    }

    private static int sceneSelectionOf(int group) {
        if (PersonalFmManager.getSelectedMode() != PersonalFmManager.Mode.SCENE_RCMD) return -1;
        String chosen = PersonalFmManager.getSelectedSubMode();
        String[] modes = PersonalFmManager.SCENE_GROUP_MODES[group];
        for (int index = 0; index < modes.length; index++) if (modes[index].equals(chosen)) return index;
        return -1;
    }

    private double modeTop() {
        return heroTop() + layout.height() + 12;
    }

    private double sceneTop() {
        return modeTop() + (treeQishui || treeQQ ? 0 : MODE_H + 7);
    }

    private double sceneRowTop(int group) {
        return group * SCENE_ROW;
    }

    private double historyTop() {
        return sceneHeight() + (treeQQ ? 0 : 5);
    }

    private double sceneHeight() {
        if (treeQQ) return 0;
        int groups = treeQishui ? qishuiBuiltRows : SCENE_GROUP_LABELS.length;
        return SCENE_ROW * groups * TransitionCurveCache.MOTION.at(sceneReveal);
    }

    // 只有在本行已有足够的空间时才显现，避免标签和历史互相穿过。
    private double groupReveal(int group) {
        return NcmSheet.clamp01(sceneHeight() / SCENE_ROW - group);
    }

    private void advanceScene() {
        // 平台在页面开着的时候被换掉了:这棵树还是旧平台的,继续按旧平台渲染是对的,
        // 但不能就这么留在屏上——排一次原地重建,让新平台按自己的树重新装配。
        healPlatformDrift();
        // 汽水的听歌模式行常驻(没有网易云那种「场景推荐才展开」的两态)。判据是树类型:
        // 这棵是汽水树时,就算平台已经被切走,它也该按汽水的方式把行收好/展开完再走。
        boolean wanted = this.treeQishui
                || (!this.treeQQ && PersonalFmManager.getSelectedMode() == PersonalFmManager.Mode.SCENE_RCMD);
        double target = wanted ? 1.0 : 0.0;
        double step = this.lastFrameMs / Math.max(1.0, SCENE_MILLIS / SheetClock.speed());
        if (sceneReveal < target) {
            sceneReveal = Math.min(target, sceneReveal + step);
        } else if (sceneReveal > target) {
            sceneReveal = Math.max(target, sceneReveal - step);
        }
    }

    /**
     * 面板还挂在屏上、平台却被换了(侧栏源按钮只重建侧栏,内容页不动):这一棵树是按旧平台
     * 装配的,继续摆着就是「网易云页面上长着汽水的行」或者反过来。排一次原地重排把这棵树
     * 换成新平台的。
     *
     * <p>节流用时间而不是平台标记:重排请求在任务队列里还没跑完的那几帧不该重复排,但要是
     * 那一次请求丢了,一秒后还得能再排一次 —— 否则这一页就永远停在「新平台旧树」上。</p>
     */
    private void healPlatformDrift() {
        if (this.treeQishui == qishuiFm() && this.treeQQ == qqFm()) return;
        final long now = System.nanoTime();
        if (this.healRequestNanos != 0L && (now - this.healRequestNanos) / 1_000_000.0 < 1000.0) return;
        this.healRequestNanos = now;
        MultiThreadingUtil.runOnMainThread(() -> {
            // 拖到下一帧执行:此刻还在渲染回调里遍历这棵树的子组件,当场 clear 会踩到遍历。
            // reloadCurrentPanel 只会对当前面板生效,这一页正好是它。
            NCMScreen.getInstance().reloadCurrentPanel();
        });
    }

    private static final double SCENE_MILLIS = 780.0;

    private double heroTop() {
        return 44;
    }

    private double heroWidth() {
        return Math.max(1.0, getWidth() - MARGIN * 2.0);
    }

    private void addHero(Music current, boolean stale) {
        // 卡底一层就够：面板底色就是 GENERIC_BACKGROUND，同色同 alpha 的「卡」等于没画，
        // 所以往文字色提亮一点，才读得出这是一张卡。
        // SPlayer 的 SCard 圆角（rounded-xl）。卡底只许一层：再叠一圈同尺寸的圆角描边会把裁剪录歪
        // （见 PersonalFmLayoutStaticTest），所以这里不画 SCard 的那圈边。
        RoundedRectWidget card = new RoundedRectWidget();
        addChild(card);
        card.setGlassPlate(GlassLook.Surface.PLAYER);
        card.setClickable(false);
        card.setBeforeRenderCallback(() -> card
                .setBounds(heroWidth(), layout.height())
                .setPosition(MARGIN, heroTop())
                .setRadius(SPlayerStyle.RADIUS_XL)
                .setColor(SPlayerStyle.mix(NcmSheet.mix(NCMScreen.getColor(NCMScreen.ColorType.GENERIC_BACKGROUND),
                        NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT), .055), SPlayerStyle.primary(), .065))
                .setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f)));

        // 初次打开或没有推荐时，保留唱片和刻度，文字区给出具体的状态。
        if (current == null) addEmptyConsole();
        PanelLoadingWidget waiting = new PanelLoadingWidget(() ->
                PersonalFmManager.isLoading() ? "正在获取推荐…" : "点击右上角刷新重试");
        addChild(waiting);
        waiting.setClickable(false);
        waiting.setBeforeRenderCallback(() -> waiting.setSpinning(PersonalFmManager.isLoading())
                .setAlpha((float) handoffT)
                .setBounds(current == null ? heroWidth() - layout.offset() : heroWidth(), layout.height())
                .setPosition(MARGIN + (current == null ? layout.offset() : 0), heroTop()));

        // 这道闸只拦「残影」：卡上这首已经不是当前栏目要来的那一首（stale）且骨架已经交接
        // 到底时，重建出来的封面与文字会永远淡不出去（heroKeep() 在装配那刻只采样一次，
        // 之后控件不会跟着 handoffT 反向淡出），于是不建它们。
        // 新歌已到位（!stale）时必须照建：起播链路 noteFmTrackStarted 会带着一个还停在 1 的
        // handoffT 重建面板，跳过的话卡片就一直空白，要等下一次重建（已预备下一首）才补上
        // ——2026-10-13 的「播放开始了大卡还空着」就是它。内容这时随 heroKeep() 从骨架
        // 底下淡进来，正好是交接的反向一趟。
        if (current == null || (stale && handoffT >= .995)) return;

        addConsole(current);
        addHeroCover(current);
        addHeroActions(current);
        addHeroText(current);
    }

    /** 卡上那一首现在该有多实：交接走到底就是零，整张卡交给骨架。 */
    private double heroKeep() {
        return 1.0 - handoffT;
    }

    /**
     * 朝「交出去 / 收回来」走一步：两个方向同一条时长，反过来不会比交出去更快。
     *
     * <p>骨架要等过期<b>持续了一小段</b>才亮：请求一百毫秒就回来时，不兜这一道就是
     * 「闪一下骨架又闪回去」，比留着上一首更难看。真在等的时候 180 毫秒的宽限看不出来。</p>
     */
    private void advanceHandoff() {
        boolean showSkeleton = heroStale && (System.nanoTime() - heroStaleSinceNanos) / 1_000_000.0 > 180.0;
        double step = this.lastFrameMs / Math.max(1.0, HERO_SWAP_MILLIS / SheetClock.speed());
        handoffT = showSkeleton ? Math.min(1.0, handoffT + step) : Math.max(0.0, handoffT - step);
    }

    /**
     * 换一首时新封面从旧封面上接力：旧的边淡出边缩小，新的边淡入边从 .94 落到原位。
     *
     * <p>整树重排之后旧封面那张图已经没有任何控件持有它了，所以「上一张是谁」只能记在面板实例上。
     * 两张叠着画，中间那一瞬两张都在，读起来是换了一张图而不是画面闪了一下黑；前缘走
     * {@link TransitionCurveCache#SPRING_LAND} 所以新封面会稍微弹过头一点再落回槽位。</p>
     */
    private void addHeroCover(Music current) {
        Location next = current.getCoverLocation();
        if (!next.equals(heroCurrentCover)) {
            heroPreviousCover = heroCurrentCover != null
                    && TextureManager.getInstance().getTexture(heroCurrentCover) != null ? heroCurrentCover : null;
            HomeSections.requestCover(current, true);
            heroCurrentCover = next;
            // 换曲和进场走同一趟：底下是空卡时也从 .94 弹进来、文字逐行接力，
            // 而不是整块直接亮灯。
            playFeedback.reset();
            skipFeedback.reset();
            sleeveFeedback.reset();
            beginHeroRelay();
        }

        double boxLeft = MARGIN + HERO_PAD;

        if (heroSwapT < 1.0 && heroPreviousCover != null) {
            RoundedImageWidget stale = new RoundedImageWidget(heroPreviousCover, 0, 0, 0, 0);
            addChild(stale);
            stale.setClickable(false);
            stale.setLinearFilter(true);
            stale.setBeforeRenderCallback(() -> {
                double size = layout.cover() * (1.0 - .065 * heroSwapT);
                double top = coverTop();
                stale.setBounds(size, size)
                        .setPosition(boxLeft - 5 * heroSwapT,
                                top - (size - layout.cover()) * .5)
                        .setRadius(COVER_RADIUS).setAlpha((float) ((1.0 - heroSwapT) * heroKeep()));
            });
        }

        RoundedImageWidget cover = new RoundedImageWidget(next, 0, 0, 0, 0);
        addChild(cover);
        cover.setLinearFilter(true);
        cover.setShouldOverrideMouseCursor(true);
        cover.setBeforeRenderCallback(() -> {
            sleeveFeedback.update(cover.isHovering());
            double land = TransitionCurveCache.SPRING_LAND.at(heroSwapT);
            double size = layout.cover() * (.94 + .06 * land + .022 * sleeveFeedback.hover()
                    - .04 * sleeveFeedback.press());
            double inset = (layout.cover() - size) * .5;
            cover.setBounds(size, size).setPosition(boxLeft + inset, coverTop() + inset)
                    .setRadius(COVER_RADIUS).setAlpha((float) (heroSwapT * heroKeep()))
                    .setClickable(!heroStale && heroKeep() > .5);
        });
        cover.onPrimaryClick(() -> {
            sleeveFeedback.click();
            playCurrent(current);
        });
    }

    private double coverTop() {
        return heroTop() + (layout.height() - layout.cover()) * .5;
    }

    private void beginHeroRelay() {
        songT = heroSwapT = 0.0;
        heroSwapStartNanos = System.nanoTime();
    }

    private void advanceHeroCover() {
        songT = Math.min(1, songT + lastFrameMs / (HERO_SWAP_MILLIS / SheetClock.speed()));
        if (heroSwapT >= 1.0) return;
        // 真在两张图之间接力时，新封面那张图还没进纹理表就别急着换：先让上一张顶着，接得上才
        // 开始淡入。少了这一道闸，接力会在一百毫秒里淡入一张还没下载完的封面，屏幕上就是一块白。
        // 只在头 1.2 秒里等：图一直下不来时，不能让整张卡连文字一起永远空着。
        if (heroPreviousCover != null && TextureManager.getInstance().getTexture(heroCurrentCover) == null
                && (System.nanoTime() - heroSwapStartNanos) / 1_000_000.0 < 1200.0) return;
        heroSwapT = Math.min(1.0, heroSwapT + this.lastFrameMs
                / Math.max(1.0, HERO_SWAP_MILLIS / SheetClock.speed()));
    }

    /**
     * 封面接力与三行文字的基准毫秒。和 {@link #SCENE_MILLIS} 同一条理由：这一趟要演的是
     * 「旧图让位 → 新图落位 → 曲名 → 艺人 → 专辑」五步，默认档下只剩一百多毫秒就数不出步数了。
     */
    private static final double HERO_SWAP_MILLIS = 900.0;

    // 文字与唱片立即响应，只有封面交接等待新纹理。
    private double lineReveal(int line) {
        double t = (songT - line * 0.12) / 0.62;
        return NcmSheet.clamp01(t);
    }

    private static boolean selected(Music current) {
        return CloudMusic.isPersonalFmActive() && current.equals(CloudMusic.currentlyPlaying);
    }

    private static boolean audible(Music current) {
        return selected(current) && CloudMusic.isAudibleNow();
    }

    private void addEmptyConsole() {
        Panel art = new Panel() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                FmConsole.artwork(getX(), getY(), layout, getAlpha(), 1, 0, true);
            }
        };
        addChild(art);
        art.setClickable(false);
        art.setBeforeRenderCallback(() -> art.setBounds(MARGIN + HERO_PAD, heroTop(), layout.offset(), layout.height()));
    }

    private void addConsole(Music current) {
        Panel instrument = new Panel() {
            private final FmConsole console = new FmConsole();

            @Override
            public void onRender(double mouseX, double mouseY) {
                boolean active = selected(current);
                long position = active ? Math.max(0, CloudMusic.positionMsNow()) : 0;
                long duration = active ? CloudMusic.durationMsNow() : 0;
                if (duration <= 0) duration = Math.max(0, current.getDuration());
                double reveal = TransitionCurveCache.MOTION.at(songT);
                boolean missing = TextureManager.getInstance().getTexture(current.getCoverLocation()) == null;
                console.paint(getX(), getY(), getWidth(), layout, getAlpha(), reveal,
                        audible(current), active, position, duration, missing || heroSwapT < 1);
            }
        };
        addChild(instrument);
        instrument.setClickable(false);
        instrument.setBeforeRenderCallback(() -> instrument
                .setBounds(MARGIN + HERO_PAD, heroTop(), heroWidth() - HERO_PAD * 2, layout.height())
                .setAlpha((float) (TransitionCurveCache.MOTION.at(songT) * heroKeep())));
    }

    private double textLeft() {
        return MARGIN + HERO_PAD + layout.offset();
    }

    private double titleCenter() {
        return heroTop() + layout.titleY();
    }

    private void addHeroText(Music current) {
        LabelWidget name = new LabelWidget(current.getName(), SPlayerStyle.text3xl());
        addChild(name);
        name.setClickable(false);
        name.setBeforeRenderCallback(() -> {
            double eased = TransitionCurveCache.MOTION.at(lineReveal(0));
            double textX = textLeft();
            name.setFont(layout.height() >= 148 ? SPlayerStyle.text3xl() : SPlayerStyle.textXl());
            name.setColor(SPlayerStyle.onSurface())
                    .setPosition(textX, NcmSheet.inkTop(name, titleCenter() + 5 * (1 - eased)))
                    .setAlpha((float) (eased * heroKeep()))
                    .setMaxWidth(Math.max(0, heroTextWidth(textX) - badgeWidth))
                    .setWidthLimitType(LabelWidget.WidthLimitType.SCROLL);
        });
        addHeroBadges(current, name);

        String album = current.getAlbum() == null ? "" : nvl(current.getAlbum().getName());
        LabelWidget byline = new LabelWidget(current.getArtistsName(), SPlayerStyle.textBase(false));
        addChild(byline);
        byline.setClickable(false);
        byline.setBeforeRenderCallback(() -> {
            double eased = TransitionCurveCache.MOTION.at(lineReveal(1));
            double textX = textLeft();
            double center = titleCenter() + (layout.height() >= 148 ? 20 : 14);
            byline.setColor(SPlayerStyle.onSurfaceVariant())
                    .setPosition(textX, NcmSheet.inkTop(byline, center + 5 * (1 - eased)))
                    .setAlpha((float) (eased * heroKeep()))
                    .setMaxWidth(heroTextWidth(textX))
                    .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
        });
        if (!album.isEmpty()) {
            LabelWidget albumLine = new LabelWidget("专辑 · " + album, SPlayerStyle.textXs(false));
            addChild(albumLine);
            albumLine.setClickable(false);
            albumLine.setBeforeRenderCallback(() -> {
                double eased = TransitionCurveCache.MOTION.at(lineReveal(2));
                double textX = textLeft();
                double center = titleCenter() + (layout.height() >= 148 ? 35 : 26);
                albumLine.setColor(SPlayerStyle.onSurfaceVariant())
                        .setPosition(textX, NcmSheet.inkTop(albumLine, center + 5 * (1 - eased)))
                        .setAlpha((float) (eased * .82 * heroKeep()))
                        .setMaxWidth(heroTextWidth(textX))
                        .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            });
        }
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    /** 曲名右边缘之后接着排徽标 —— 曲名的回调跑在这一格之前，所以量到的是它本帧的真实位置。 */
    private void addHeroBadges(Music current, LabelWidget name) {
        List<String> tags = new ArrayList<>(3);
        if (current.isDigitalAlbumTrack()) tags.add("专辑");
        else if (current.hasVipRestriction()) tags.add("VIP");
        if (current.isCloudSong()) tags.add("云盘");
        String unblock = MusicWidget.unblockBadgeText(current);
        if (!unblock.isEmpty()) tags.add(unblock);
        badgeWidth = 0;
        if (tags.isEmpty()) return;

        double x = 0.0;
        for (String tag : tags) {
            double width = Math.max(21.0, FontManager.pf12bold.getStringWidthD(tag) + 6.0);
            RoundedRectWidget plate = new RoundedRectWidget();
            addChild(plate);
            plate.setClickable(false);
            final double left = x;
            final double plateWidth = width;
            final boolean accent = tag.equals("VIP");
            plate.setBeforeRenderCallback(() -> {
                double eased = TransitionCurveCache.MOTION.at(lineReveal(0));
                plate.setBounds(plateWidth, 10)
                        .setPosition(name.getRelativeX() + name.getWidth() + 3 + left,
                                name.getRelativeY() + name.getHeight() * .5 - plate.getHeight() * .5)
                        .setRadius(2.5)
                        .setAlpha((float) (.95 * eased * heroKeep()))
                        .setColor(NCMScreen.getColor(accent
                                ? NCMScreen.ColorType.ACCENT : NCMScreen.ColorType.ELEMENT_HOVER));
            });
            LabelWidget text = new LabelWidget(tag, FontManager.pf12bold);
            plate.addChild(text);
            text.setClickable(false);
            text.setBeforeRenderCallback(() -> {
                text.setColor(accent ? SPlayerStyle.onPrimary() : SPlayerStyle.onSurface());
                text.center();
            });
            x += width + 3.0;
        }
        badgeWidth = x;
    }

    private double heroTextWidth(double textX) {
        return Math.max(1, getWidth() - textX - MARGIN - HERO_PAD);
    }

    private void addHeroActions(Music current) {
        boolean canDislike = current.isNetease() || current.isKuGou() || current.isQishui();
        double extra = canDislike ? 24 : 0;
        double width = extra + LikeButton.BOX + BUTTON_GAP * 2 + 56 + 56;
        Panel actions = new Panel() {
            @Override
            protected boolean shouldClickChildren(double x, double y) {
                return !heroStale && getWidgetAlpha() > .5f;
            }
        };
        addChild(actions);
        actions.setBeforeRenderCallback(() -> actions
                .setBounds(width, 26)
                .setAlpha((float) (TransitionCurveCache.MOTION.at(lineReveal(1)) * heroKeep()))
                .setPosition(MARGIN + heroWidth() - HERO_PAD - width, heroTop() + layout.controlsY() - 13));
        new LikeButton(actions, current, () -> extra);

        // 负反馈与普通换歌分开，只有当前 FM 歌曲可提交负反馈。
        if (canDislike) {
            SPlayerButton dislike = SPlayerButton.icon(SPlayerIcons.HEART_OFF, SPlayerButton.Variant.GHOST)
                    .disabled(() -> !selected(current) || PersonalFmManager.isLoading());
            actions.addChild(dislike);
            dislike.setTooltip("不喜欢，减少此类推荐并切歌");
            dislike.setBeforeRenderCallback(() -> dislike.setBounds(0, 2, 22, 22)
                    .setAlpha(selected(current) ? 1f : 0f));
            dislike.onPrimaryClick(PersonalFmManager::skipCurrentAndRequestNext);
        }

        RoundedButtonWidget play = new RoundedButtonWidget(
                () -> audible(current) ? "暂停" : "播放", SPlayerStyle.textSm(true));
        actions.addChild(play);
        play.setGlassPlate(GlassLook.Surface.PLAYER);
        play.setBeforeRenderCallback(() -> {
            feedback(play, playFeedback, width - 56);
            play.setColor(SPlayerStyle.mix(SPlayerStyle.card(), SPlayerStyle.onSurface(),
                    .08 + .08 * playFeedback.hover()))
                    .setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
            play.setTextColor(SPlayerStyle.onSurface());
        });
        play.onPrimaryClick(() -> {
            playFeedback.click();
            playCurrent(current);
        });

        RoundedButtonWidget skip = new RoundedButtonWidget("换一首", SPlayerStyle.textSm(true));
        actions.addChild(skip);
        skip.setGlassRim(GlassLook.Surface.PLAYER);
        skip.setTooltip("获取并播放新推荐");
        skip.setBeforeRenderCallback(() -> {
            feedback(skip, skipFeedback, extra + LikeButton.BOX + BUTTON_GAP);
            boolean busy = PersonalFmManager.isLoading();
            skip.setClickable(!busy).setAlpha(busy ? .5f : 1f)
                    .setColor(SPlayerStyle.mix(SPlayerStyle.primary(),
                            NCMScreen.getColor(NCMScreen.ColorType.ACCENT_HOVER), skipFeedback.hover()));
            skip.setTextColor(SPlayerStyle.onPrimary());
        });
        skip.onPrimaryClick(() -> !PersonalFmManager.isLoading(), () -> {
            skipFeedback.click();
            PersonalFmManager.openOrRefresh();
        });
    }

    private static void feedback(RoundedButtonWidget button, WidgetFeedback.Pulse pulse, double x) {
        pulse.update(button.isHovering());
        double inset = 2 * pulse.press();
        button.setBounds(56 - 2 * inset, 24 - inset)
                .setPosition(x + inset, 1 + inset * .5).setRadius(12);
    }

    private static void playCurrent(Music current) {
        // 已在当前 FM 会话时只切换暂停，避免重建播放线程并丢失进度。
        if (selected(current)) {
            CloudMusic.togglePlayPause();
            return;
        }
        List<Music> batch = PersonalFmManager.getCurrentBatchSnapshot();
        int index = batch.indexOf(current);
        if (index >= 0) CloudMusic.playFm(new CopyOnWriteArrayList<>(batch), index);
    }

    /** Keep the station above the scroll viewport, even with all scene groups expanded. */
    private void addRecommendations() {
        List<Music> history = PersonalFmManager.getHistorySnapshot();
        ScrollPanel list = new ScrollPanel();
        addChild(list);
        list.setSpacing(0).setScrollStrength(42).setAlignment(ScrollPanel.Alignment.VERTICAL);
        list.setGlassFusion(GlassLook.Surface.PLAYER);
        Panel groupsPanel = new Panel();
        list.addChild(groupsPanel);
        addSceneRows(groupsPanel);
        list.setBeforeRenderCallback(() -> {
            this.revealQueue.setAnimationsSuppressed(list.isScrollActive());
            list.setBounds(MARGIN, sceneTop(), heroWidth(), Math.max(1, getHeight() - sceneTop() - 8));
            // ScrollPanel 对齐子项之前就要有高度，否则首帧曲目会压住分组。
            groupsPanel.setBounds(heroWidth(), history.isEmpty() ? sceneHeight() : historyTop() + 18.0);
        });
        if (history.isEmpty()) return;

        LabelWidget header = new LabelWidget("最近推荐  ·  " + history.size(), SPlayerStyle.textBase(true));
        groupsPanel.addChild(header);
        header.setClickable(false);
        header.setBeforeRenderCallback(() -> header.setColor(SPlayerStyle.onSurface())
                .setPosition(0, historyTop()));

        PlayList fm = fmPlaylist(history);
        // 只让<b>新来的那一首</b>落进来。每来一首推荐都会走一次 reloadCurrentPanel，
        // 按「整列指纹变没变」来挂进场的话，底下那十几行会在每次数据到达时一起重演一遍
        // 「逐条落进来」—— 用户刚点了一枚标签，整列跟着抖一次，看着就是页面在抽风。
        List<String> keys = new ArrayList<>(history.size());
        for (Music song : history) keys.add(song.getStableKey());
        if (this.reentering) historySeen.clear();
        else historySeen.retainAll(keys);
        List<String> fresh = new ArrayList<>(2);
        for (String key : keys) if (!historySeen.contains(key)) fresh.add(key);
        historySeen.addAll(fresh);
        if (!fresh.isEmpty()) this.revealQueue.restart();

        List<AbstractWidget<?>> rows = new ArrayList<>(history.size());
        for (int index = 0; index < history.size(); index++) {
            MusicWidget row = new MusicWidget(history.get(index), fm, index, MusicWidget.RowLayout.COMPACT);
            row.setBounds(1, 30);
            row.setShouldOverrideMouseCursor(true);
            if (fresh.contains(keys.get(index))) {
                row.setEntranceAnimation(this.revealQueue);
            }
            rows.add(row);
        }
        list.addChild(rows);
    }

    /**
     * 给这批曲子搭一张只在内存里的 {@link PlayList}。
     *
     * <p>{@link MusicWidget} 的点击分派要问它挂在谁身上（{@code isPersonalFm()} 决定走
     * {@code playFm} 而不是普通 {@code play}），所以哪怕这一页只有一首，也得有这么一张单子。
     * id 用固定的负数：它只进封面缓存的键，不进任何歌单表。</p>
     */
    private static PlayList fmPlaylist(List<Music> songs) {
        PlayList fmPlaylist = new PlayList(-900001L, "私人 FM", "", songs.size(), 0L, null, "个人推荐", 0L);
        fmPlaylist.setSearchMode(true);
        fmPlaylist.setPersonalFm(true);
        fmPlaylist.setMusics(new CopyOnWriteArrayList<>(songs));
        fmPlaylist.setMusicsQueried(true);
        fmPlaylist.setMusicsLoaded(true);
        return fmPlaylist;
    }

    private static double labelWidth(String label) {
        return Math.max(31.0, FontManager.pf12bold.getStringWidth(label) + 12.0);
    }

    /** 真毫秒时钟，单帧最多补 {@value #MAX_FRAME_MS} ms：切后台回来不让滑块与展开区一步跨过整段曲线。 */
    private static final double MAX_FRAME_MS = 64.0;

}
