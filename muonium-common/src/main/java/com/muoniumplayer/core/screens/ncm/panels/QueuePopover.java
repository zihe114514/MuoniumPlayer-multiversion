package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.motion.ReversibleProgress;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.RRect;

/**
 * SPlayer 风格的「播放列表」气泡（{@code components/list/QueuePopover.vue}）。
 *
 * <p>底栏那颗 list-music 按钮点开之后，从按钮的方向向上长出的一块 {@code w-[352px]} 面板：表头左边是
 * 「播放列表」与「共 N 首」，右边是定位 / 清空 / 关闭三颗圆形 ghost 按钮，下面一条
 * {@code border-b border-on-surface/8}，再往下是列表。队列空的时候列表位换成居中的 ListMusic 图标与
 * 「播放列表为空」。</p>
 *
 * <p>{@link PlayQueuePanel} 处理拖动、触屏滚动、移除和一起听房间队列，弹层绘制底板、表头和按钮。</p>
 *
 * <h2>数据语义</h2>
 * <p>这里装的是「用户手动排队的待播段」（{@code CloudMusic.getQueuedNextSongs()}），进了一听
 * 房间之后是房间歌单——与 SPlayer 那种「整个播放队列」不是同一种东西。所以：</p>
 * <ul>
   <li>没有「当前播放项」，行不存在 {@code bg-primary/15} 的选中态；</li>
   <li>表头那颗定位按钮的语义是<b>滚回列表顶部</b>，不是定位到正在播放的那一首；</li>
   <li>点一行不会切歌（待播段里没有「现在播这一首」的动作），行上仍然是原来的拖动与移除。</li>
 * </ul>
 *
 * <h2>坐标</h2>
 * <p>与 {@link PlayQueuePanel} 同一种挂法：由 {@code NCMScreen} 按内容区（{@code currentPanelBg}）
 * 的绝对坐标设 bounds，{@code getX()/getY()} 因此是屏幕绝对坐标，而 {@link #setAnchorRight}
 * 收的是屏幕绝对 x。内部的 {@link #content} 与本弹层同原点同尺寸，
 * 所以交给它的视口坐标也都是本面板坐标系里的。</p>
 */
public class QueuePopover extends NCMPanel implements QueueSurface {

    /** 桌面宽度为长曲名和拖动把手留位，小窗按内容区收窄。 */
    private static final double POPOVER_WIDTH = SPlayerStyle.px(392);
    /** SPlayer：{@code h-[min(68vh,520px)]}。 */
    private static final double MAX_HEIGHT = SPlayerStyle.px(520);
    private static final double HEIGHT_FRACTION = .68;
    /** SPlayer：{@code side-offset=12}。弹层底边离内容区下沿的距离。 */
    private static final double SIDE_OFFSET = SPlayerStyle.px(12);
    /** SPlayer：{@code collision-padding=12}。 */
    private static final double COLLISION_PADDING = SPlayerStyle.px(12);

    /** 表头：{@code px-3 pt-3.5 pb-2.5}，下面一条 {@code border-b}。 */
    private static final double HEADER_PAD_X = SPlayerStyle.px(12);
    private static final double HEADER_PAD_TOP = SPlayerStyle.px(14);
    private static final double HEADER_PAD_BOTTOM = SPlayerStyle.px(10);
    /** 标题 text-sm 的行高（{@code leading-tight} = 1.25）。 */
    private static final double TITLE_LINE = SPlayerStyle.px(14) * 1.25;
    /** 副标题 text-xs 的行高，与标题之间 {@code mt-0.5}。 */
    private static final double SUBTITLE_LINE = SPlayerStyle.px(12) * 1.25;
    private static final double SUBTITLE_GAP = SPlayerStyle.px(2);
    /** 表头那一排按钮：small circle = {@code w-8 h-8}，图标 {@code size-4}，间距 {@code gap-0.5}。 */
    private static final double HEADER_BUTTON = SPlayerStyle.px(32);
    private static final double HEADER_ICON = SPlayerStyle.px(16);
    private static final double HEADER_BUTTON_GAP = SPlayerStyle.px(2);
    /** 列表：{@code py-1}，每行外面 {@code px-2}。 */
    private static final double LIST_PAD_Y = SPlayerStyle.px(4);
    private static final double LIST_PAD_X = SPlayerStyle.px(8);
    /** 空状态：图标 {@code size-8}，与文字之间 {@code mb-1.5}。 */
    private static final double EMPTY_ICON = SPlayerStyle.px(32);
    private static final double EMPTY_ICON_GAP = SPlayerStyle.px(6);
    /** 空状态那一块的最小高度：图标 + 间距 + 一行字，再上下各留一截。 */
    private static final double EMPTY_MIN = EMPTY_ICON + EMPTY_ICON_GAP + SPlayerStyle.px(12) + SPlayerStyle.px(24);
    /** 列表至少给一行的高度，免得只有一首时被压没。 */
    private static final double LIST_MIN = PlayQueuePanel.SLOT_HEIGHT;

    /** SPlayer：{@code animate-popover-in} 默认倍率下 210ms、{@code animate-popover-out} 130ms。 */
    private static final double OPEN_MS = 630.0;
    private static final double CLOSE_MS = 390.0;
    /** 一帧最多补这么多毫秒：只挡切后台回来这类断档，正常卡顿照常按实时走。 */
    private static final double MAX_FRAME_MS = 40.0;
    /** SPlayer：{@code translateY(12px)} —— 弹层从触发按钮的方向长出来。 */
    private static final double TRAVEL = SPlayerStyle.px(12);

    private static final String TITLE = "播放列表";
    private static final String EMPTY = "播放列表为空";
    private static final String CLEAR_TITLE = "清空播放列表";
    private static final String CLEAR_MESSAGE = "确认清空全部播放列表吗？此操作不可撤销！";

    private final PlayQueuePanel content = new PlayQueuePanel();
    /** 底板：SPlayer 的 {@code rounded-xl shadow-lg bg-surface-bright}。 */
    private final RoundedRectWidget surface = new RoundedRectWidget();
    /**
     * 压在底板之前的那圈阴影（{@code shadow-lg}）。做成子组件而不是在 onRender 里直画：
     * 子组件的 {@code getX()/getY()} 已经是<b>屏幕绝对坐标</b>，而 onRender 里排版用的 x/y 是
     * 相对本弹层的——直画会把阴影画到少加了一个面板原点的位置（左上角多出一块暗影）。
     */
    private final Shadow shadow = new Shadow();
    private final EmptyIcon emptyIcon = new EmptyIcon();
    private LabelWidget title;
    private LabelWidget count;
    private final HeaderMark mark = new HeaderMark();
    private final RemovalNotice removal = new RemovalNotice();
    private static final double UNDO_HEIGHT = SPlayerStyle.px(41);
    private LabelWidget emptyLabel;
    /** 表头两行字的实际高度：标题字高 + 间距 + 副标题字高。字体没就绪时退回 CSS 行高。 */
    private double titleHeight = TITLE_LINE;
    private double subtitleHeight = SUBTITLE_LINE;
    private SPlayerButton locate;
    private SPlayerButton flowSort;
    private SPlayerButton undo;
    private SPlayerButton clear;
    private SPlayerButton close;

    static double reveal(double t) {
        return t * t * (3 - 2 * t);
    }

    private boolean open;
    /** 0 为完全收起、1 为完全展开。线性推进，曲线在读的时候才套。 */
    private final ReversibleProgress animation = new ReversibleProgress(OPEN_MS, CLOSE_MS, MAX_FRAME_MS);
    private double anchorRight = Double.NaN;
    /** 表头实际高度：两行字 + 上下内边距。 */
    private double headerHeight;
    /** 列表位这一帧的高度（含上下 {@code py-1}）。 */
    private double listHeight;
    private final Tween heightMotion = new Tween(0, 195, TransitionCurveCache.MOTION);
    private final Tween undoMotion = new Tween(0, 155, TransitionCurveCache.MOTION);
    private boolean firstMeasure = true;
    private float undoReveal;
    private String status = "";

    @Override
    public void onInit() {
        this.getChildren().clear();
        this.setClickable(false);
        enableTooltipLayer(this::isOpen);

        // 字体在 onInit 里取：构造期 FontManager 可能还没就绪（与 PlayQueuePanel 同一个做法）。
        CFontRenderer titleFont = SPlayerStyle.textBase(true);
        CFontRenderer subtitleFont = SPlayerStyle.textXs(false);
        this.titleHeight = titleFont != null ? Math.max(TITLE_LINE, titleFont.getStringHeight(TITLE)) : TITLE_LINE;
        this.subtitleHeight = subtitleFont != null
                ? Math.max(SUBTITLE_LINE, subtitleFont.getStringHeight("共 0 首")) : SUBTITLE_LINE;
        this.title = new LabelWidget(() -> this.content.inRoom() ? "一起听歌单" : TITLE, titleFont);
        this.title.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
        this.count = new LabelWidget(() -> {
            String message = status;
            String count = "共 " + this.content.getItemCount() + " 首";
            return message.isEmpty() || this.content.canUndo() ? count : count + " · " + message;
        }, subtitleFont);
        this.emptyLabel = new LabelWidget(EMPTY, subtitleFont);

        // 阴影先加：子组件按加入顺序渲染，它要压在底板之下。
        this.addChild(this.shadow);
        this.shadow.setClickable(false);
        this.addChild(this.surface);
        // 弹层浮在我们自己画的内容区之上：背后是面板而不是这一帧采进来的画面，所以是 SHEET 那一档
        // （贴压暗过的背景，不折边）。
        this.surface.setGlassSheet(GlassLook.Surface.PLAYER);
        this.surface.setShouldOverrideMouseCursor(false);
        // 盖住了下面的歌曲列表：落在弹层空白处的点击必须由它吃掉，不能穿透触发播放。
        this.surface.setOnClickCallback((relativeX, relativeY, mouseButton) -> true);
        this.surface.setBeforeRenderCallback(() -> this.surface
                .setRadius(SPlayerStyle.RADIUS_XL)
                .setColor(SPlayerStyle.bright())
                .setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f)));

        this.addChild(mark, removal);
        mark.setClickable(false);
        removal.setClickable(false).setTooltip(() -> removal.message);
        this.title.setClickable(false);
        this.addChild(this.title);
        this.title.setBeforeRenderCallback(() -> this.title.setColor(SPlayerStyle.onSurface()));

        this.count.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
        this.count.setClickable(false);
        this.addChild(this.count);
        this.count.setBeforeRenderCallback(() -> this.count.setColor(SPlayerStyle.onSurfaceVariant()));

        this.flowSort = new SPlayerButton(null, this.content::sortLabel, SPlayerButton.Variant.TERTIARY)
                .font(SPlayerStyle.textXs(true)).primaryTint(true);
        this.flowSort.setTooltip(() -> "取消".equals(this.content.sortLabel()) ? "取消自动排列" : "按 AUTOMIX 衔接效果排列待播歌曲");
        this.flowSort.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            this.content.toggleSort();
            return true;
        });
        this.addChild(this.flowSort);
        this.undo = new SPlayerButton(null, () -> "撤销", SPlayerButton.Variant.TERTIARY)
                .font(SPlayerStyle.textXs(true)).primaryTint(true).disabled(() -> !content.canUndo());
        this.undo.setTooltip("恢复刚移除的歌曲");
        this.undo.setOnClickCallback((x, y, button) -> {
            if (button == 0) this.content.undoRemoval();
            return true;
        });
        this.addChild(this.undo);

        this.locate = SPlayerButton.icon(SPlayerIcons.LOCATE, SPlayerButton.Variant.GHOST)
                .iconMotion(0, -1.5, 0)
                .iconSize(HEADER_ICON)
                .disabled(() -> this.content.getItemCount() == 0);
        this.locate.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton != 0) return false;
            this.content.scrollToTop();
            return true;
        });
        this.locate.setTooltip("回到列表顶部");

        this.clear = SPlayerButton.icon(SPlayerIcons.TRASH, SPlayerButton.Variant.GHOST)
                .iconMotion(0, -1, -7)
                .iconSize(HEADER_ICON)
                .disabled(() -> !this.canClear());
        this.clear.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton != 0 || !this.canClear()) return false;
            this.requestClear();
            return true;
        });
        this.clear.setTooltip("清空播放列表");

        this.close = SPlayerButton.icon(SPlayerIcons.CLOSE, SPlayerButton.Variant.GHOST)
                .iconMotion(0, 0, 14)
                .iconSize(HEADER_ICON);
        this.close.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton != 0) return false;
            this.setOpen(false);
            return true;
        });
        this.close.setTooltip("关闭");
        this.addChild(this.locate, this.clear, this.close);

        // 空状态：居中的 ListMusic 图标 +「播放列表为空」。显隐由本弹层每帧按「可见且为空」决定。
        this.emptyIcon.setClickable(false);
        this.addChild(this.emptyIcon);
        this.emptyLabel.setClickable(false);
        this.addChild(this.emptyLabel);
        this.emptyLabel.setBeforeRenderCallback(() -> this.emptyLabel.setColor(SPlayerStyle.onSurfaceVariant()));

        // 只挂载列表，背景、标题和操作按钮均归本弹层。
        this.content.onInit();
        this.addChild(this.content);
    }

    /** 清空按钮此帧可不可用：队列为空，或房间里没有控制权时不可用（与抽屉同一判据）。 */
    private boolean canClear() {
        return this.content.getItemCount() > 0 && this.content.canClearForEmbed();
    }

    /**
     * 点「清空」：先开确认框，确认之后才走原来的清空路径（本地与房间两条都在
     * {@link PlayQueuePanel#clearConfirmed()} 里）。拖动是每帧轮询鼠标的，不走点击链路，
     * 所以开确认框之前先把没提交的拖动退掉，不让它悬在半路。
     */
    private void requestClear() {
        this.content.cancelDragForEmbed();
        NCMScreen.getInstance().openConfirmation(CLEAR_TITLE, CLEAR_MESSAGE, "确认", this.content::clearConfirmed);
    }

    public boolean isOpen() {
        return this.open;
    }

    /** 收起动画播完之前仍然要渲染，否则关闭会变成瞬间消失。 */
    public boolean isVisible() {
        return this.open || this.animation.value() > .004;
    }

    public void toggle() {
        this.setOpen(!this.open);
    }

    public void setOpen(boolean open) {
        if (this.open == open) return;
        if (open && !isVisible()) {
            firstMeasure = true;
            undoMotion.jump(0);
        }
        this.open = open;
        // 列表的开关状态与弹层同步：重开时保留滚动位置。
        this.content.setOpen(open);
    }

    /** 按钮右缘的屏幕绝对坐标，布局时减去弹层原点。 */
    public void setAnchorRight(double right) {
        this.anchorRight = right;
    }

    /** 此刻列表里的条数（房间模式下是房间歌单的条数）。 */
    public int getItemCount() {
        return this.content.getItemCount();
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        this.animation.update(this.open, SPlayerStyle.frameNanos(), SheetClock.speed());
        boolean visible = this.isVisible();
        // 子组件的显隐只在父级定一次：beforeRender 回调要等子组件自己的 renderWidget 跑起来
        // 才执行，那一帧它已经被画出来了。content 的可见性交给它自己（它要播收起动画）。
        // 这里只动子组件：本弹层自己从不 setHidden —— renderWidget 一进门就因 isHidden 返回，
        // 自己藏了自己之后就没有帧能再显示回来。弹层渲不渲染由宿主按 isVisible() 决定。
        this.content.setHidden(!visible);
        for (AbstractWidget<?> child : this.getChildren()) {
            if (child == this.content) continue;
            child.setHidden(!visible);
        }
        if (!visible) return;

        // SPlayer 的 popover-in：opacity 0→1 与 translateY(6px)→0 同一条平滑曲线。
        double eased = reveal(this.animation.value());
        float alpha = (float) eased;
        // 整块弹层一起淡入淡出：底板、表头、按钮、空状态与列表是同一张纸，不能只有底板在淡、
        // 字浮在半透明板上。宿主（NCMScreen）给的透明度走父子相乘，这里只叠这一层动画的 reveal。
        for (AbstractWidget<?> child : this.getChildren()) {
            child.setAlpha(alpha);
        }

        float heading = PlaybackBarMotion.smooth(animation.value(), .04, .80);
        float caption = PlaybackBarMotion.smooth(animation.value(), .16, .96);
        title.setAlpha(alpha * heading);
        count.setAlpha(alpha * caption);
        emptyIcon.setAlpha(alpha * heading);
        emptyLabel.setAlpha(alpha * caption);
        double width = Math.min(POPOVER_WIDTH, Math.max(80.0, this.getWidth() - COLLISION_PADDING * 2.0));
        // 右缘贴触发按钮；没收到锚点就退回贴内容区右缘。
        // 锚点是绝对坐标，这里的 x 是相对本面板的：减掉自己的原点才是面板坐标系里的位置。
        double anchor = Double.isNaN(this.anchorRight) ? Double.NaN : this.anchorRight - this.getX();
        double right = Double.isNaN(this.anchorRight)
                ? this.getWidth() - COLLISION_PADDING
                : Math.min(this.getWidth() - COLLISION_PADDING,
                Math.max(COLLISION_PADDING + width, anchor));
        double x = right - width;

        boolean showUndo = this.content.canUndo();
        undoReveal = (float) undoMotion.update(showUndo ? 1 : 0, SPlayerStyle.frameNanos());
        double noticeHeight = UNDO_HEIGHT * undoReveal;
        this.headerHeight = noticeHeight + HEADER_PAD_TOP + this.titleHeight + SUBTITLE_GAP + this.subtitleHeight
                + HEADER_PAD_BOTTOM;

        // 高度：内容有多少就多高，封顶 min(宿主高的 68%, 520px)，并给表头与上下留白让位。
        double maxHeight = Math.min(MAX_HEIGHT, this.getHeight() * HEIGHT_FRACTION);
        double room = Math.max(80.0, this.getHeight() - SIDE_OFFSET - COLLISION_PADDING);
        maxHeight = Math.max(this.headerHeight + EMPTY_MIN, Math.min(maxHeight, room));
        double maxListHeight = Math.max(LIST_MIN, maxHeight - this.headerHeight - LIST_PAD_Y * 2.0);
        // 先量：行有多少、列表就该多高（空队列时由 EMPTY_MIN 兜底，空状态图标要地方站）。
        // measureEmbedded 会先把行与队列对齐，所以「空不空」必须在它之后判——否则队列刚从空
        // 变非空的那一帧，空状态图标会与第一行叠在一起。
        this.content.measureEmbedded(maxListHeight);
        status = this.content.status();
        boolean empty = this.content.getItemCount() == 0;
        this.emptyIcon.setHidden(!visible || !empty);
        this.emptyLabel.setHidden(!visible || !empty);
        double targetHeight = empty ? EMPTY_MIN : content.getEmbeddedListHeight() + LIST_PAD_Y * 2;
        if (firstMeasure) heightMotion.jump(targetHeight);
        firstMeasure = false;
        listHeight = Math.min(maxHeight - headerHeight,
                heightMotion.update(targetHeight, SPlayerStyle.frameNanos()));
        content.presentHeight(listHeight - LIST_PAD_Y * 2);
        double height = this.headerHeight + this.listHeight;

        // 底边贴在内容区下沿上方 SIDE_OFFSET 处；收起时往触发按钮的方向（下）沉 TRAVEL 并淡出。
        double bottom = this.getHeight() - SIDE_OFFSET + (1.0 - eased) * TRAVEL;
        double y = bottom - height;

        // 阴影与底板同一个矩形（下移 3px、模糊 8px），这一帧就摆好，不比底板晚一帧。
        this.shadow.setBounds(width, height).setPosition(x, y);

        // 再摆：content 与本弹层同原点同尺寸，所以这里全是本面板坐标系里的相对坐标。
        // 列表顶 = 弹层顶 + 表头 + 上内边距，而弹层顶 = 底边 − 高度，与上面是同一个式子。
        this.content.layoutEmbedded(x + LIST_PAD_X, y + this.headerHeight + LIST_PAD_Y,
                width - LIST_PAD_X * 2.0);

        this.surface.setBounds(width, height).setPosition(x, y).setAlpha(alpha);
        double iconSize = SPlayerStyle.px(34);
        boolean compact = width < SPlayerStyle.px(315);
        double indent = compact ? 0 : iconSize + SPlayerStyle.px(10);
        mark.setHidden(compact);
        mark.setAlpha(alpha * heading);
        mark.setBounds(x + HEADER_PAD_X, y + HEADER_PAD_TOP + (titleHeight + SUBTITLE_GAP + subtitleHeight - iconSize) / 2,
                iconSize, iconSize);
        this.title.setPosition(x + HEADER_PAD_X + indent, y + HEADER_PAD_TOP + SPlayerStyle.px(4) * (1 - heading));
        this.count.setPosition(x + HEADER_PAD_X + indent, y + HEADER_PAD_TOP + this.titleHeight + SUBTITLE_GAP
                + SPlayerStyle.px(5) * (1 - caption));
        this.count.setMaxWidth(Math.max(1, width - HEADER_PAD_X * 2 - indent));

        // 工具按钮与两行标题整体居中，不随撤销条改变对齐方式。
        double buttonY = y + HEADER_PAD_TOP + (this.titleHeight - HEADER_BUTTON) * .5;
        buttonY += (subtitleHeight + SUBTITLE_GAP) / 2;
        double buttonX = x + width - HEADER_PAD_X - HEADER_BUTTON;
        this.close.setBounds(HEADER_BUTTON, HEADER_BUTTON).setPosition(buttonX, buttonY);
        buttonX -= HEADER_BUTTON + HEADER_BUTTON_GAP;
        this.clear.setBounds(HEADER_BUTTON, HEADER_BUTTON).setPosition(buttonX, buttonY);
        buttonX -= HEADER_BUTTON + HEADER_BUTTON_GAP;
        this.locate.setBounds(HEADER_BUTTON, HEADER_BUTTON).setPosition(buttonX, buttonY);
        close.setAlpha(alpha * PlaybackBarMotion.smooth(animation.value(), 0, .68));
        clear.setAlpha(alpha * PlaybackBarMotion.smooth(animation.value(), .07, .79));
        locate.setAlpha(alpha * PlaybackBarMotion.smooth(animation.value(), .14, .90));
        float strip = PlaybackBarMotion.smooth(undoReveal, .72, 1);
        removal.setHidden(strip <= 0);
        removal.setAlpha(alpha * strip);
        this.undo.setHidden(strip <= 0);
        this.undo.setAlpha(alpha * strip);
        this.undo.setClickable(showUndo && strip > .6f);
        if (showUndo && this.content.canUndo()) removal.message = status;
        boolean showSort = this.content.canSort();
        this.flowSort.setHidden(!showSort);
        if (showSort) {
            double sortWidth = SPlayerStyle.px(52);
            buttonX -= sortWidth + HEADER_BUTTON_GAP;
            this.flowSort.setBounds(sortWidth, HEADER_BUTTON).setPosition(buttonX, buttonY);
        }
        if (!undo.isHidden()) {
            double undoWidth = SPlayerStyle.px(54);
            double stripTop = y + headerHeight - SPlayerStyle.px(38) + SPlayerStyle.px(8) * (1 - undoReveal);
            double stripHeight = SPlayerStyle.px(32);
            removal.setBounds(x + HEADER_PAD_X, stripTop, width - HEADER_PAD_X * 2, stripHeight);
            this.undo.setBounds(undoWidth, SPlayerStyle.px(26))
                    .setPosition(x + width - HEADER_PAD_X - undoWidth - SPlayerStyle.px(4),
                            stripTop + SPlayerStyle.px(3));
        }
        this.title.setMaxWidth(Math.max(0, buttonX - x - HEADER_PAD_X - indent - HEADER_BUTTON_GAP));
        if (!status.isEmpty()) {
            this.count.setMaxWidth(Math.max(1, buttonX - x - HEADER_PAD_X - indent - HEADER_BUTTON_GAP));
        }

        // 空状态：图标在上、文字在下，整体在列表位里垂直居中。
        double centerX = x + width * .5;
        double emptyTop = y + this.headerHeight + (this.listHeight - EMPTY_MIN) * .5 + LIST_PAD_Y;
        this.emptyIcon.setBounds(EMPTY_ICON, EMPTY_ICON)
                .setPosition(centerX - EMPTY_ICON * .5, emptyTop);
        double emptyTextY = emptyTop + EMPTY_ICON + EMPTY_ICON_GAP;
        // 字体没就绪时 getFont() 可能是 null（LabelWidget 自己对这种情况是不画字），居中退回按左上角摆。
        CFontRenderer emptyFont = this.emptyLabel.getFont();
        double emptyTextWidth = emptyFont != null ? emptyFont.getStringWidthD(EMPTY) : 0.0;
        this.emptyLabel.setPosition(centerX - emptyTextWidth * .5, emptyTextY);

        // 内容随弹层一起淡入：行与表头同一条透明度。
        this.content.setBounds(this.getWidth(), this.getHeight()).setPosition(0.0, 0.0);
    }

    @Override
    protected void afterRenderChildren(double mouseX, double mouseY) {
        // 表头下面那条 border-b border-on-surface/8：压在内容之上，横贯整个弹层宽度。
        if (!this.isVisible()) return;
        if (!undo.isHidden() && undoReveal > 0) {
            double inset = SPlayerStyle.px(7);
            double lineWidth = (undo.getWidth() - inset * 2) * content.undoRemaining();
            double y = undo.getY() + undo.getHeight() - SPlayerStyle.px(1);
            SPlayerStyle.line(undo.getX() + inset, y, undo.getX() + inset + lineWidth, y,
                    SPlayerStyle.px(1.4), SPlayerStyle.a(SPlayerStyle.primary(), .85, undo.getAlpha()));
        }
        SPlayerStyle.line(this.surface.getX(), this.surface.getY() + this.headerHeight,
                this.surface.getX() + this.surface.getWidth(), this.surface.getY() + this.headerHeight,
                SPlayerStyle.px(1), SPlayerStyle.a(SPlayerStyle.onSurface(), .08, this.surface.getAlpha()));
    }

    /**
     * 弹层范围内的点击由它自己处理，并且不再往下传。
     * @return 是否吃掉了这次点击
     */
    public boolean consumeClick(double mouseX, double mouseY, int mouseButton) {
        if (!this.open || !this.isVisible()) return false;
        if (!this.isHovered(mouseX, mouseY, this.surface.getX(), this.surface.getY(),
                this.surface.getWidth(), this.surface.getHeight())) {
            return false;
        }
        this.onMouseClickReceived(mouseX, mouseY, mouseButton);
        return true;
    }

    /** 滚轮停在弹层里时，下面的歌单不能跟着一起滚。 */
    public boolean capturesWheel(double mouseX, double mouseY) {
        if (!this.open || !this.isVisible()) return false;
        return this.isHovered(mouseX, mouseY, this.surface.getX(), this.surface.getY(),
                this.surface.getWidth(), this.surface.getHeight());
    }

    private static final class HeaderMark extends AbstractWidget<HeaderMark> {
        @Override public void onRender(double mx, double my) {
            double r = getWidth() / 2;
            int color = SPlayerStyle.primary();
            SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), r * .62,
                    SPlayerStyle.a(color, .14, getAlpha()));
            SPlayerIcons.draw(SPlayerIcons.LIST_MUSIC, getX() + r, getY() + r, r * 1.12,
                    SPlayerStyle.a(color, 1, getAlpha()));
        }
    }

    private static final class RemovalNotice extends AbstractWidget<RemovalNotice> {
        String message = "";

        @Override public void onRender(double mx, double my) {
            int color = SPlayerStyle.primary();
            double pad = SPlayerStyle.px(10);
            double cy = getY() + getHeight() / 2;
            SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), pad, SPlayerStyle.a(color, .085, getAlpha()));
            var font = SPlayerStyle.textXs(false);
            double limit = getWidth() - SPlayerStyle.px(78);
            if (font != null && limit > 0) {
                SPlayerStyle.text(font, message, getX() + pad, cy, limit, SPlayerStyle.a(SPlayerStyle.onSurface(), 1, getAlpha()));
            }
        }
    }

    /** 空状态那枚 {@code IconLucideListMusic}，{@code size-8 opacity-40}。 */
    private final class EmptyIcon extends AbstractWidget<EmptyIcon> {
        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerIcons.draw(SPlayerIcons.LIST_MUSIC, this.getX() + this.getWidth() * .5,
                    this.getY() + this.getHeight() * .5, this.getWidth(),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .40, this.getAlpha()));
        }
    }

    /** {@code shadow-lg}：底板矩形下移 3px、σ=8 的高斯暗影，画在底板之前。 */
    private final class Shadow extends AbstractWidget<Shadow> {
        @Override
        public void onRender(double mouseX, double mouseY) {
            Canvas canvas = SkijaGfx.canvas();
            if (canvas == null || this.getAlpha() <= .004f) return;
            // SkijaGfx 的 Paint 是全局复用的单例（见 fillPaint），调用方不要 close。
            canvas.drawRRect(RRect.makeXYWH((float) this.getX(), (float) (this.getY() + SPlayerStyle.px(3)),
                            (float) this.getWidth(), (float) this.getHeight(), (float) SPlayerStyle.RADIUS_XL),
                    SkijaGfx.fillBlurred(SPlayerStyle.a(0x000000, .22, this.getAlpha()),
                            (float) SPlayerStyle.px(8)));
        }
    }
}
