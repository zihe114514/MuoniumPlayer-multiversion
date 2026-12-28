package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.ActionFeedback;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.PlaylistCoverHero;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.Location;
import lombok.Getter;

final class PlaylistWidget extends AbstractWidget<PlaylistWidget> {

    /** 标题两行之间的空隙（{@code leading-snug}）。 */
    private static final double NETEASE_TITLE_LINE_GAP = SPlayerStyle.px(2);
    private static final double DEFAULT_TITLE_LINE_GAP = SPlayerStyle.px(2);
    /** 封面铺满卡片宽：SPlayer 的封面贴着卡片边，没有内缩。 */
    private static final double COVER_INSET = 0.0;
    /** 信息区内边距（{@code px-2.5 py-2.5}）。 */
    private static final double INFO_PADDING = SPlayerStyle.px(10);
    private static final double COVER_TITLE_SPACING = INFO_PADDING;
    private static final double COVER_RADIUS = SPlayerStyle.RADIUS_XL;

    @Getter
    private final PlayList playList;
    /** 共享的网格几何（HomePanel 每帧 O(1) 刷新，列宽/封面边长只有一份）。 */
    private final GridMetrics grid;
    /** 共享的重排补间（与 {@link #grid} 同一模式：静态嵌套类拿不到外部实例，只能显式传）。 */
    private final GridReshape reshape;
    /** 网格所在的滚动容器：卡高变化时据此让布局签名失效（见 applyGridGeometry）。 */
    private final ScrollPanel container;
    private final CFontRenderer titleFont;
    private final double titleLineGap;
    private final PlaylistTitleWidget titleWidget;
    /** 上次套用的网格几何 revision：没变就完全跳过尺寸与折行重算。 */
    private long appliedGridRevision = -1L;
    /** 上次套用时的字体度量代次：换字体/热重建后标题 y 与折行要跟着重挂。 */
    private long appliedMetrics = -1L;
    /** 本卡片当前的列宽与封面边长（共享几何的本地快照）。 */
    private double cardWidth = 105.0;
    private double coverSize = 100.0;
    /**
     * 上一次排版时卡片左上角在网格里的位置（相对父级）。重排补间用它算「从哪儿滑过来」。
     * 用 {@code Double.NaN} 表示还没排过版 —— 那时不该有任何偏移。
     */
    private double lastLayoutX = Double.NaN;
    private double lastLayoutY = Double.NaN;
    /** 本帧要补的重排位移（旧位置 - 新位置）；补间推进时按 (1-eased) 缩小到 0。 */
    private double reshapeDx;
    private double reshapeDy;
    /** 这份位移取自哪一代几何：几何又变了就作废重算（见 {@link GridReshape#generation}）。 */
    private long reshapeGeneration = -1L;
    /** 标题当前主题色；每帧只比 int，变主题时才 setColor —— 避免每帧 new Color。 */
    private int titleColor = Integer.MIN_VALUE;

    /** 卡片封面。接力起飞那一帧要问它现在真正落在哪儿。 */
    private final RoundedImageWidget coverWidget;

    double emphasizeAnim = 0;
    private final ActionFeedback feedback = new ActionFeedback();

    private double paintedCoverSize() {
        double scale = .985 + .015 * entranceEased - .035 * feedback.press() + .012 * feedback.rebound();
        return coverSize * scale + Math.min(4, coverSize * .035) * emphasizeAnim;
    }

    boolean coverLoaded = false;
    private long retryAtNanos;

    /** 与曲目行同一套进场：淡入 + 从下方落进来 + 微微放大。 */
    private final PanelItemEntrance entrance = new PanelItemEntrance();
    private double entranceEased = 1.0;
    private PlayerEntrance opening;

    void followHeading(PlayerEntrance motion) {
        opening = motion;
    }
    /** 第一次被渲染（= 刚滚进网格视口）时向它领一个错峰号。 */
    private PanelItemEntrance.RevealQueue entranceQueue;
    /** 矩阵变换当前是否已挂上（进场与重排共用同一个槽位，见 {@link #syncTransformations()}）。 */
    private boolean transformationsAttached;

    /** 由 {@code HomePanel} 在建网格时挂上：号是卡片第一次被渲染那一帧领的，不是现在发好的。 */
    void setEntranceAnimation(PanelItemEntrance.RevealQueue queue) {
        this.entranceQueue = queue;
        this.entranceEased = 0.0;
        this.setAlpha(0f);
        // 变换不在建卡时就挂：第一帧真正渲染前由 syncTransformations 统一决定。
        // 这里只把状态摆好，避免「挂上了但几何还没算」那一帧用错中心点。
        this.transformationsAttached = false;
        this.setTransformations(null);
    }

    public PlaylistWidget(PlayList playList, Runnable customAction, GridMetrics grid,
                          GridReshape reshape, ScrollPanel container) {
        this.playList = playList;
        useClickBounds();
        this.grid = grid;
        this.reshape = reshape;
        this.container = container;
        this.titleFont = SPlayerStyle.textSm(false);
        this.titleLineGap = playList.getPlatform() == MusicPlatform.NETEASE
                ? NETEASE_TITLE_LINE_GAP : DEFAULT_TITLE_LINE_GAP;

        // 先用占位的一行文本把标题控件建出来：真正的两行折行在构建末尾的
        // applyGridGeometry 里按当帧封面宽度做一次，之后由缓存键守住，滚动时一帧都不重量。
        this.titleWidget = new PlaylistTitleWidget(playList.getName(),
                this.titleFont, this.titleLineGap, Math.max(1.0, this.grid.cardWidth - INFO_PADDING * 2.0));

        this.coverWidget = createCover();
        RoundedImageWidget cover = this.coverWidget;

        PlaylistTitleWidget lblName = this.titleWidget;
        this.addChild(lblName);
        lblName.setClickable(false);
        // 位置/宽度只在网格几何变化时改（applyGridGeometry）；这里每帧只同步主题色，
        // 且仅在颜色真的变了时才 setColor —— 否则每帧都会 new 一个 Color。
        lblName.setBeforeRenderCallback(() -> {
            float titleAlpha = (float) (entranceEased * entranceEased);
            if (lblName.getWidgetAlpha() != titleAlpha) lblName.setAlpha(titleAlpha);
            final int color = NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT);
            if (this.titleColor != color) {
                this.titleColor = color;
                lblName.setColor(color);
            }
        });

        this.setOnClickCallback((relativeX, relativeY, mouseButton) -> {

            if (mouseButton == 0) {
                feedback.click();
                if (customAction != null) customAction.run();
                else {
                    // 接力要赶在换页之前交起点：那一刻卡片还画在它自己的位置上，矩形才是准的。
                    // 落点也在这里点名 —— 面板已经构造出来了，只有它能把这张封面接走，
                    // 上一页（同样是卡片在回报）抢不走。
                    // 视口交给接力自己判：卡片被网格滚出视口一半时，这张封面的绝对矩形已经在
                    // 列表上方那条页眉带里了，照它起飞就是一条盖住页眉的巨型封面。
                    // 起点矩形一律读封面控件当帧的 bounds（悬停时它已经胀大过），不能拿常量。
                    PlaylistPanel panel = new PlaylistPanel(playList);
                    PlaylistCoverHero.begin(this, panel, playList, this.getCoverLocation(),
                            cover.getX(), cover.getY(), cover.getWidth(), cover.getRadius(),
                            getParent());
                    NCMScreen.getInstance().setCurrentPanel(panel);
                }
            }

            return true;
        });

        // 首帧渲染前就把卡片宽度/标题位置/折行落到共享几何上：网格第一次排版就是对的。
        // 构建期 container 已可用（构造器传入），此时让卡高失效也无害——容器还没排过版。
        this.applyGridGeometry(this.container);
    }


    boolean neutral() {
        return entrance.isFinished() && !feedback.moving() && emphasizeAnim == 0 && !coverWidget.isHovering()
                && appliedMetrics == titleFont.metricsRevision() && appliedGridRevision == grid.revision;
    }

    boolean keepsCoverHover(double x, double y) {
        // The enlarged cover can overhang the clickable card. Stay inside both original hit regions.
        return !isHidden() && !feedback.moving() && emphasizeAnim == 1.0 && coverWidget.isHovering() && testHovered(x, y, -2)
                && isHovered(x, y, coverWidget.getX(), coverWidget.getY(),
                        coverWidget.getWidth(), coverWidget.getHeight());
    }

    private RoundedImageWidget createCover() {
        // 封面先用 1×1 建出来；真实几何在构建末尾落一次，之后只在网格列宽变化时重挂。
        RoundedImageWidget cover = new RoundedImageWidget(this::getCoverLocation, 0, 0, 1.0, 1.0);

        this.addChild(cover);

        // 接力飞行期间这张封面让位：把纹理供给换成 null，而不是 setHidden —— 后者会让
        // renderWidget 直接 return，控件自己的回调再也跑不到，也就没人把它取消隐藏。
        cover.setLocImg(() -> PlaylistCoverHero.coversYield(this) ? null : this.getCoverLocation());

        cover
                .setClickable(false)
                .fadeOnArrival(alpha -> SPlayerStyle.approach((float) alpha, 1f))
                .setLinearFilter(true)
                .setBeforeRenderCallback(() -> {

                    if (PlaylistCoverHero.consumeHandoff(this)) {
                        cover.setAlpha(1.0f);
                    }
                    // 封面加载带重试：首次当帧立即发起（计数器初值就是临界值），
                    // 之后 URL 异步就绪或上次下载失败时，每隔约 1/3 秒再问一次。
                    // 节拍而不是每帧——loadCover 未就绪时虽是廉价判断，重试语义不该
                    // 依赖渲染帧率；首次不节拍——冷下载晚 1/3 秒是肉眼可感的空白。
                    if (!coverLoaded && (retryAtNanos == 0 || SPlayerStyle.frameNanos() >= retryAtNanos)) {
                        retryAtNanos = SPlayerStyle.frameNanos() + 333_000_000L;
                        coverLoaded = this.loadCover();
                    }

                    final double size = paintedCoverSize();
                    final double inset = (this.cardWidth - size) * .5;
                    // 尺寸真的变了才重设 bounds：静止的封面不该每帧重录一次圆角裁剪。
                    if (cover.getWidth() != size || cover.getRelativeX() != inset) {
                        cover.setBounds(inset, inset, size, size).setRadius(COVER_RADIUS);
                    }

                    // 回程的落点：从歌单页按返回时，飞回来的那张封面要落在同一首歌单的这张卡片上。
                    // 视口就是本卡片的父级（网格那块 ScrollPanel），卡片被滚出去一半时这里不认领，
                    // 接力会在第一帧自己收手 —— 落点得是屏幕上真实存在的那块矩形，不然飞回来的
                    // 封面会画到列表视口之外的页眉带上。
                    PlaylistCoverHero.setTarget(this, this.playList, cover.getX(), cover.getY(),
                            cover.getWidth(), cover.getRadius(), getParent());
                });
        return cover;
    }
    @Override
    public void onRender(double mouseX, double mouseY) {
        if (!entrance.isStarted()) {
            // 第一次被渲染 = 刚被网格让进视口。号在这里领，往下滚露出来的卡片才有进场。
            if (this.entranceQueue != null) {
                entrance.begin(this.entranceQueue, this.entranceQueue.nextDelayMillis());
            }
        }
        if (!entrance.isFinished() && !this.transformationsAttached) {
            this.entranceEased = entrance.tick();
            this.setAlpha((float) this.entranceEased);
        }

        // 列宽/封面边长只在共享几何 revision 变化时重挂；折行缓存的键含这个宽度与
        // 字形就绪状态，滚动、悬停期间这里只是一次 long 比较加两次 double 比较。
        // 容器传给 applyGridGeometry 供卡高变化时失效布局签名（正常路径是一帧一次 null 判断）。
        this.applyGridGeometry(this.container);
        this.titleWidget.updateTitleLines(this.titleWidth());

        // 进场与重排共用同一个矩阵通道：任一条还在动就挂上合成变换，两条都停了才摘掉。
        // 摘掉之后停住的卡片每帧只付一次 null 判断，不再有 pushMatrix。
        this.syncTransformations();
        if (opening != null) {
            float level = opening.complete() || container.isScrollActive() ? 1 : opening.phase(.25, .85);
            float alpha = (float) entranceEased * (.16f + .84f * level);
            if (getWidgetAlpha() != alpha) setAlpha(alpha);
        }

        // 悬停按本帧布局推进一次。底色、封面和播放键共享结果，放大的封面不扩大命中区域。
        boolean over = testHovered(mouseX, mouseY) && isHovered(mouseX, mouseY, container.getX(),
                container.getY(), container.getWidth(), container.getHeight());
        feedback.update(over);
        emphasizeAnim = feedback.hover();

        // 封面底板：图还没到时先给一块 ELEMENT_BACKGROUND 圆角占位，避免那个位置是个黑洞；
        // 图到了自然被封面完全盖住。直接画在子控件之前（=封面下面），不新增控件树，
        // 也不参与命中测试。
        if (this.emphasizeAnim > .004) {
            SPlayerStyle.fill(this.getX(), this.getY(), this.getWidth(), this.getHeight(), COVER_RADIUS,
                    SPlayerStyle.a(SPlayerStyle.primary(), .10 * this.emphasizeAnim, this.getAlpha()));
        }
        this.roundedRect(this.getX() + COVER_INSET, this.getY() + COVER_INSET,
                this.coverSize, this.coverSize, COVER_RADIUS,
                SPlayerStyle.a(SPlayerStyle.onSurface(), .08, this.getAlpha()));

        // 记下本帧的真实排版位置，供下一帧判「有没有被重排」。
        // 重排补间进行中<b>不更新</b>：补间的基准必须固定成「换代那一刻的位置」，
        // 若每帧都刷新，差值会恒等于零、动画失效，而且滚动混进来时会把卡片拖偏。
        if (this.reshape.frameEased() >= 1.0) {
            this.lastLayoutX = this.getX();
            this.lastLayoutY = this.getY();
        }
    }

    /**
     * 悬停遮罩画在封面之上：{@code brightness-80} 的压暗与右下角 {@code size-9 bg-white/50} 的播放键，
     * 播放键从下方 6px 滑上来。点卡片本身仍是打开歌单（播放键只是视觉提示，与 SPlayer 一致）。
     */
    @Override
    protected void afterRenderChildren(double mouseX, double mouseY) {
        final double hover = this.emphasizeAnim;
        if (hover <= .004 || PlaylistCoverHero.coversYield(this)) return;
        final float alpha = this.getAlpha();
        double size = paintedCoverSize();
        final double x = this.getX() + COVER_INSET;
        final double y = this.getY() + COVER_INSET;
        double inset = (cardWidth - size) * .5;
        SPlayerStyle.fill(x + inset, y + inset, size, size, COVER_RADIUS,
                SPlayerStyle.a(0x000000, .20 * hover, alpha));
        SPlayerStyle.stroke(x + inset, y + inset, size, size, COVER_RADIUS, SPlayerStyle.px(1.4),
                SPlayerStyle.a(0xFFFFFF, .29 * hover, alpha));
        final double button = SPlayerStyle.px(36) * (.84 + .16 * hover - .1 * feedback.press());
        final double margin = SPlayerStyle.px(8);
        final double centerX = x + this.coverSize - margin - button * .5;
        final double centerY = y + this.coverSize - margin - button * .5 + SPlayerStyle.px(6) * (1.0 - hover);
        SPlayerStyle.circle(centerX, centerY, button * .5, SPlayerStyle.a(SPlayerStyle.primary(), .94 * hover, alpha));
        SPlayerIcons.draw(SPlayerIcons.PLAY, centerX + SPlayerStyle.px(1), centerY, button * .5,
                SPlayerStyle.a(SPlayerStyle.onPrimary(), hover, alpha), true);
    }

    /**
     * 合成这一帧的矩阵变换：先补重排位移，再套进场（位移+缩放）。
     *
     * <p>为什么必须合成而不能各挂各的：{@code AbstractWidget} 只有一个
     * {@code transformations} 槽位，后挂的会覆盖先挂的。进场动画原来在这里独占它，
     * 重排如果直接抢走，卡片就会在缩放窗口时丢掉「落进来」那一段。</p>
     *
     * <p>重排位移读的是<b>父级共享时钟</b>（{@link GridReshape}），所以整屏卡片同一条进度，
     * 不会各走各的；偏移量由「上一次排版位置 - 当前位置」算出来，补间走完自然归零。</p>
     */
    private void syncTransformations() {
        // 只有在「几何换代」时才取差值：滚动同样会让 getX()/getY() 每帧变化，
        // 若按「位置变了就补」来判断，滚动会被误当成重排，卡片会一路拖着残影走。
        // 代次由 HomePanel 在列宽/封面边长真的变化时递增（见 GridReshape#restart）。
        if (this.reshapeGeneration != this.reshape.generation) {
            if (!Double.isNaN(this.lastLayoutX)) {
                // 这一帧的新位置已经由 ScrollPanel 排好，旧位置是上一帧记下的。
                // 差值必须在补间推进之前定格，否则推进一次差值就变小了。
                // 定格后整个补间期间不再重算：重算会让差值恒等于「上一帧 - 当前帧」≈ 0，
                // 动画直接失效。
                this.reshapeDx = this.lastLayoutX - this.getX();
                this.reshapeDy = this.lastLayoutY - this.getY();
            } else {
                // 这张卡还没排过版（刚构建）：没有「从哪儿来」，不该有偏移。
                this.reshapeDx = 0.0;
                this.reshapeDy = 0.0;
            }
            this.reshapeGeneration = this.reshape.generation;
        }
        final boolean reshaping = this.reshape.frameEased() < 1.0
                && (this.reshapeDx != 0.0 || this.reshapeDy != 0.0);
        final boolean entering = !entrance.isFinished();
        if (!reshaping && !entering) {
            if (this.transformationsAttached) {
                this.setTransformations(null);
                this.transformationsAttached = false;
            }
            return;
        }
        if (!this.transformationsAttached) {
            this.setTransformations(this::applyCompositeTransform);
            this.transformationsAttached = true;
        }
    }

    /**
     * 矩阵合成：重排位移（旧位置 → 新位置）+ 进场（下落 + 轻微放大）。
     *
     * <p>重排补的是「还在路上的那部分距离」：{@code (旧 - 新) * (1 - eased)}。
     * 缓动到 1 时它变成 0，卡片正好落在网格排好的位置上。</p>
     */
    private void applyCompositeTransform() {
        // 只读父级本帧推进好的值：每张卡都 tick 一次会把共享时钟推进几十遍。
        final double eased = this.reshape.frameEased();
        if (eased < 1.0) {
            final double dx = this.reshapeDx * (1.0 - eased);
            final double dy = this.reshapeDy * (1.0 - eased);
            if (dx != 0.0 || dy != 0.0) {
                api.getGLStateManager().translate(dx, dy, 0.0);
            }
        }
        if (!this.entrance.isFinished()) {
            this.entranceEased = this.entrance.tick();
            this.setAlpha((float) this.entranceEased);
        }
        if (this.entranceEased < 1.0) {
            PanelItemEntrance.applyTransform(this.entranceEased);
        }
    }

    private void finishEntranceAnimation() {
        this.entrance.finishImmediately();
        this.entranceEased = 1.0;
        this.setAlpha(1f);
        // 重排偏移也一并收掉：这一帧之后卡片不再需要任何矩阵。
        this.lastLayoutX = this.getX();
        this.lastLayoutY = this.getY();
        this.setTransformations(null);
        this.transformationsAttached = false;
    }

    @Override
    public void onViewportExit() {
        emphasizeAnim = 0;
        feedback.reset();
        if (!this.entrance.isFinished()) {
            this.finishEntranceAnimation();
        }
    }

    /** Finish the card before its parent page is dropped by an interrupted navigation. */
    @Override
    public void finishTransientAnimations() {
        emphasizeAnim = 0;
        feedback.reset();
        this.finishEntranceAnimation();
        this.entranceQueue = null;
        super.finishTransientAnimations();
    }

    /**
     * 套用共享网格几何。
     *
     * <p>两类变化的感知路径不同，<b>都不能早退</b>：</p>
     * <ul>
     *   <li><b>列宽/封面边长</b>（{@code grid.revision}）：只在列宽变化那几帧重挂，
     *       平时是一次 long 比较；</li>
     *   <li><b>字体度量</b>（{@code metricsRevision}）：换字体/渲染层热重建会改行进与
     *       字宽，但不改列宽、不 bump revision。标题 y、折行、卡高全部派生自度量，
     *       必须跟着它走 —— 否则换字体后标题停在旧行进的位置、折行用旧字宽，
     *       文字溢出压到封面与相邻卡片上（截图里「文字叠在封面下缘」正是它）。</li>
     * </ul>
     *
     * <p>度量变化的自愈是一帧的事：metricsRevision 变 → 折行重算 + 卡高变化 → 容器
     * 签名失效 → 下一帧容器重排。之后每帧只付「两次 revision 比较 + 一次高度比较」。</p>
     *
     * @param container 网格所在的 ScrollPanel，卡高变化时让它的布局签名失效
     */
    private void applyGridGeometry(final ScrollPanel container) {
        final boolean metricsChanged = this.appliedMetrics != this.titleFont.metricsRevision();
        final boolean gridChanged = this.appliedGridRevision != this.grid.revision;

        if (gridChanged) {
            this.appliedGridRevision = this.grid.revision;
            this.cardWidth = this.grid.cardWidth;
            this.coverSize = this.grid.coverSize;
            // 封面静态几何也落一次：首帧在网格视口里排版前就有正确宽度（悬停动画随后覆盖它）。
            this.coverWidget.setBounds(COVER_INSET, COVER_INSET, this.coverSize, this.coverSize)
                    .setRadius(COVER_RADIUS);
        }

        // titleY/newHeight 必须在 coverSize 快照刷新<b>之后</b>计算：字段初值 100 与
        // 真实列宽（100~123 视视口而定）差的那十几像素恰好是一个行进 —— 先算后刷的话，
        // 标题被 setPosition 到旧快照的位置、压进封面下缘，且此后不再重挂，错误永久冻结。
        final double titleY = COVER_INSET + this.coverSize + COVER_TITLE_SPACING;
        final double newHeight = titleY + this.titleWidget.getBlockHeight() + INFO_PADDING;
        final boolean heightChanged = Math.abs(this.getHeight() - newHeight) > .01;

        if (gridChanged || metricsChanged) {
            this.titleWidget.setPosition(INFO_PADDING, titleY);
            this.titleWidget.updateTitleLines(this.titleWidth());
        }

        this.setBounds(this.cardWidth, newHeight);
        if ((heightChanged || metricsChanged) && container != null) {
            container.invalidateLayout();
        }
        if (metricsChanged) {
            this.appliedMetrics = this.titleFont.metricsRevision();
        }
    }

    /** 标题可用宽度：卡片宽减去信息区左右内边距。 */
    private double titleWidth() {
        return Math.max(1.0, this.cardWidth - INFO_PADDING * 2.0);
    }

    /** HomePanel 在列宽变化的那几帧统一调用（时序在容器摆位之前，见 refreshGridLayout）。 */
    void applyGridGeometryNow() {
        this.applyGridGeometry(this.container);
    }

    /**
     * 封面加载：纹理已在内存、或下载已受理（入队）= true；URL 还没就绪 = false。
     *
     * <p>与曲目行（{@code MusicWidget#loadCover}）同一口径 —— 覆盖的是「URL 异步就绪晚」
     * 这一段：返回 false 的卡下轮重试。注意「已受理」只代表进了下载闸门，HTTP 失败后
     * 闸门虽会释放（Textures.PENDING_DOWNLOADS 移除），但本卡的 coverLoaded 已经为 true、
     * 不会再发 —— 这一层与曲目行完全一致，若将来要真正的失败重试，需要 Textures 暴露
     * 失败回调来清 coverLoaded。</p>
     */
    private boolean loadCover() {
        return requestCover(playList, getCoverLocation());
    }

    /** 首页、侧栏和收藏共用同一个歌单贴图键，避免重复解码和上传。 */
    static boolean requestCover(PlayList playList, Location coverLoc) {
        TextureManager textureManager = TextureManager.getInstance();
        if (textureManager.getTexture(coverLoc) != null)
            return true;

        String coverUrl = playList.getCoverUrl();
        if (coverUrl == null || coverUrl.trim().isEmpty()) return false;
        String secureUrl = coverUrl.replace("http://", "https://");
        String requestUrl = secureUrl.contains("?") || playList.getPlatform() == MusicPlatform.QQ
                || playList.getPlatform() == MusicPlatform.QISHUI || playList.isSearchMode()
                ? secureUrl
                : secureUrl + "?param=256y256";
        // 入队（下载闸门在 Textures.PENDING_DOWNLOADS 里去重）。已经在下/已下载的
        // 第二次调用会在闸门处被吞掉，按「已受理」返回 true。
        Textures.downloadTextureAndLoadAsync(requestUrl, coverLoc);
        return true;

    }

    private Location coverLocation;
    private MusicPlatform coverSource;

    private Location getCoverLocation() {
        MusicPlatform source = playList.getPlatform();
        if (source != coverSource) {
            coverLocation = playList.getCoverLocation();
            coverSource = source;
        }
        return coverLocation;
    }

}
