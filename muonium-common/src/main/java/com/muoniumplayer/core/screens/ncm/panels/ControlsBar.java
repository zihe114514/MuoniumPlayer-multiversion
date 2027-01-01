package com.muoniumplayer.core.screens.ncm.panels;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import com.muoniumplayer.core.screens.ncm.ActionFeedback;

import com.muoniumplayer.core.rendering.ui.motion.ReversibleProgress;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.AudioPlayer;
import com.muoniumplayer.automix.ui.AutomixCueMarker;
import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.PlaybackPresentation;
import com.muoniumplayer.core.ncm.music.PlaybackSpeed;
import com.muoniumplayer.core.ncm.music.PlaybackSpeedMath;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.ListenTogetherService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.settings.NCMPlayerConfig;
import com.muoniumplayer.automix.ui.AutomixCuePainter;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.FoliaLucideIcons;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.core.ncm.music.Quality;
import com.muoniumplayer.core.rendering.ui.widgets.*;
import com.muoniumplayer.core.screens.ncm.CoverHeroTransition;
import com.muoniumplayer.core.screens.ncm.MusicLyricsPanel;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.PlayerIslandTransition;
import com.muoniumplayer.core.screens.ncm.PlayerBarCache;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.core.screens.ncm.TrackSelectionMotion;
import com.muoniumplayer.core.screens.ncm.VolumeControl;
import com.muoniumplayer.core.viper.ViperRuntime;
import com.muoniumplayer.core.widget.impl.MusicLyricsWidget;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.compat.d3d12.CompositionPlayback;
import com.muoniumplayer.party.MpPartyClient;
import com.muoniumplayer.party.relay.RelayAccess;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.RRect;

import java.util.List;


/** 播放器底栏。装配传输、曲目和工具控件，统一布局并协调浮层输入。 */
public class ControlsBar extends NCMPanel {

    private PlaybackPresentation presentation = new PlaybackPresentation(null, null, 0L);
    private PlaybackBarFrame playback = PlaybackBarFrame.EMPTY;
    private final TrackSelectionMotion selectionMotion = new TrackSelectionMotion();
    private final PlaybackBarMotion motion = new PlaybackBarMotion();
    private Location artwork, lastArtwork, outgoingArtwork;
    private double pointerX;
    private final ControlsFace face = new ControlsFace();
    private final QueueFlight queueFlight = new QueueFlight();
    private SPlayerButton queueTarget;

    public void flyToQueue(double x, double y) {
        if (queueTarget == null || queueTarget.isHidden() || queueTarget.getWidth() <= 0) return;
        queueFlight.launch(x, y, SPlayerStyle.frameNanos(), SheetClock.speed());
    }

    public void clearQueueFlights() { queueFlight.clear(); }
    /** 主界面稳定后分帧预热全屏歌词页，避免点击瞬间同步量整首歌词。 */
    private int lyricPrewarmStableFrames;
    private String lyricPrewarmTrackKey;

    private boolean qualityMenuOpen;
    private RoundedRectWidget qualityMenuBackground;
    private RoundedRectWidget[] qualityOptions;
    private SPlayerButton qualityPage;
    private boolean extendedQuality;
    private final ReversibleProgress qualityFlip = new ReversibleProgress(570, 570, 40);
    private float qualityPageReveal = 1f;
    private double qualityRowHeight;
    private final ActionFeedback qualityChoice = new ActionFeedback();
    private int touchedQuality = -1;
    private boolean rejectedQuality;
    private float qualityHeaderReveal;
    /** 喜欢键旁那颗「…」点开的歌曲菜单（SPlayer 播放栏左侧的 {@code SDropdownMenu}）。 */
    private DropdownMenu trackMenu;
    private SPlayerButton trackMore;

    private static final double QUALITY_OPTION_HEIGHT = SPlayerStyle.px(40);
    private static final double QUALITY_MENU_PADDING = SPlayerStyle.px(6);
    private static final double QUALITY_ROW_INSET = SPlayerStyle.px(12);
    private static final double QUALITY_CHECK_SIZE = SPlayerStyle.px(16);
    private static final double QUALITY_CHECK_RIGHT = SPlayerStyle.px(17);
    private static final double QUALITY_MENU_MIN_WIDTH = SPlayerStyle.px(246);
    /** 基准毫秒，运行时还要除以「界面切换动画速度」倍率（默认 3.0，也就是实际 200/120ms）。 */
    private static final double QUALITY_OPEN_MS = 600.0;
    private static final double QUALITY_CLOSE_MS = 360.0;
    /** 常用页保留 SPlayer 五档，更多页保留无损与 Hi-Res 作为两页间的参照。 */
    static final Quality[] MENU_QUALITIES = {
            Quality.STANDARD, Quality.HIGHER, Quality.EXHIGH, Quality.LOSSLESS, Quality.HIRES
    };
    static final Quality[] MORE_QUALITIES = {
            Quality.LOSSLESS, Quality.HIRES, Quality.JYEFFECT, Quality.SKY, Quality.JYMASTER
    };

    private Quality qualityAt(int row) {
        return (qualityFlip.value() >= .5 ? MORE_QUALITIES : MENU_QUALITIES)[row];
    }

    private void prepareQualityMenu() {
        refreshKuGouQualityOptions();
        extendedQuality = CloudMusic.quality == Quality.JYEFFECT || CloudMusic.quality == Quality.SKY
                || CloudMusic.quality == Quality.JYMASTER;
        qualityFlip.jump(extendedQuality);
        qualityPageReveal = 1f;
        qualityChoice.reset();
        touchedQuality = -1;
    }

    /**
     * 菜单里每一档的文字（SPlayer {@code settings.songLevel.*}）：中文名后面带等级短码。
     * 与 {@link Quality#displayNameOf} 是两套词 —— 那个是播放条上音质标签用的短名。
     */
    static String menuQualityLabel(Quality quality) {
        if (quality == null) return "";
        switch (quality) {
            case STANDARD: return "标准 (LQ)";
            case HIGHER: return "较高 (SQ)";
            case EXHIGH: return "极高 (HQ)";
            case LOSSLESS: return "无损 (Lossless)";
            case HIRES: return "高解析度无损 (Hi-Res)";
            default: return Quality.displayNameOf(quality);
        }
    }
    /** 菜单顶部的标题区（SPlayer {@code QualityControl} 的 {@code #header}）。 */
    private static final double QUALITY_HEADER_PAD_X = SPlayerStyle.px(14);
    private static final double QUALITY_HEADER_PAD_TOP = SPlayerStyle.px(11);
    private static final double QUALITY_HEADER_PAD_BOTTOM = SPlayerStyle.px(10);
    /** {@code text-sm}（行高 20px）加 {@code mb-0.5}。 */
    private static final double QUALITY_HEADER_TITLE = SPlayerStyle.px(20) + SPlayerStyle.px(2);
    /** {@code text-xs}（行高 16px）。 */
    private static final double QUALITY_HEADER_HINT = SPlayerStyle.px(16);
    /** 标题下那条 {@code border-b}。 */
    private static final double QUALITY_HEADER_LINE = SPlayerStyle.px(1);
    private static final double QUALITY_HEADER_HEIGHT = QUALITY_HEADER_PAD_TOP + QUALITY_HEADER_TITLE
            + QUALITY_HEADER_HINT + QUALITY_HEADER_PAD_BOTTOM + QUALITY_HEADER_LINE;
    /** 一帧最多折算这么多毫秒：只挡切后台回来这类断档，正常卡顿照常按实时走。 */
    private static final double QUALITY_MAX_FRAME_MS = 40.0;
    /** 由常驻播放栏推进。标签隐藏时菜单仍能完成退场。 */
    private final ReversibleProgress qualityMenuAnimation = new ReversibleProgress(
            QUALITY_OPEN_MS, QUALITY_CLOSE_MS, QUALITY_MAX_FRAME_MS);

    /**
     * 一行选项需要的宽度：{@code px-2.5} 左右内边距 + 文字 + 对勾位。对勾位无论选没选中都留
     * （SPlayer 给选项写的是 {@code pr-7}），切档时列宽才不跳。
     */
    private static double qualityRowWidth(String label) {
        return QUALITY_ROW_INSET + SPlayerStyle.textSm(false).getStringWidthD(label)
                + QUALITY_CHECK_RIGHT + SPlayerStyle.px(8) + QUALITY_ROW_INSET;
    }

    /** 顶边进度条与音量浮层：它们伸进内容区下沿，点击要在分发给内容区之前截住。 */
    private ProgressStrip progressStrip;
    private VolumePopover volumePopover;
    private boolean inputBlocked;
    private long focusStamp;

    /** 在列表开始处理触摸之前，让已从音量滑杆起手的纵向拖动保留归属。 */
    public void prepareInput(boolean blocked, long focus) {
        inputBlocked = blocked || focus != focusStamp;
        focusStamp = focus;
        if (inputBlocked) {
            if (progressStrip != null) progressStrip.cancelPress();
            if (volumePopover != null) volumePopover.cancelPress();
        } else if (volumePopover != null && volumePopover.engaged()) {
            TouchGestures.get().claim(volumePopover.control());
        }
    }

    private boolean menuOpen() {
        return qualityMenuOpen || (trackMenu != null && trackMenu.isOpen());
    }

    public boolean dismissMenu() {
        if (!menuOpen()) return false;
        if (trackMenu != null && trackMenu.isOpen()) trackMenu.close();
        else qualityMenuOpen = false;
        return true;
    }

    /** automix 接缝记号在这条进度条上的平滑，见 {@link AutomixCueMarker.Glide}。 */
    private final AutomixCueMarker.Glide automixCueGlide = new AutomixCueMarker.Glide();
    /** 上一次画记号时归属的那一首；换歌时让记号吸附而不是从上一首飘过来。 */
    private long automixCueSongId = Long.MIN_VALUE;

    /** 弹出层在动画彻底结束前必须继续渲染，否则收起会变成瞬间消失。 */
    private boolean isQualityMenuVisible() {
        return qualityMenuOpen || qualityMenuAnimation.value() > .004;
    }

    /** 音质菜单当前是否打开（NCMScreen.layout() 重建控件时用来迁移状态）。 */
    public boolean isQualityMenuOpen() {
        return qualityMenuOpen;
    }

    /**
     * 重建后恢复「菜单是开着的」这一状态。
     *
     * <p>layout() 每次都会 {@code new ControlsBar()}，用户正开着音质菜单时点一下刷新，
     * 菜单就会无端合上。这里只补状态翻转（含酷狗档位刷新），不做动画回放——重建那一帧
     * 直接呈现打开态。</p>
     */
    public void reopenQualityMenu() {
        if (this.qualityMenuOpen) return;
        prepareQualityMenu();
        this.qualityMenuOpen = true;
        this.qualityMenuAnimation.jump(true);
    }

    /**
     * 把 automix 的接缝画在这条进度条上：一根竖线是「从这里开始切」，一段半透明带子是
     * 「这一段两首叠在一起」。
     *
     * <p>数据只有这一个来源 {@link CloudMusic#automixCueNow()}，它返回 {@code null} 的几种情况
     * （没预备、预备作废、镜像态、设置里关掉）这里一律<b>不补一个猜测位置</b>：没在交叠的场合
     * 画一条线，等于向玩家预报一次不会发生的混音。</p>
     *
     * <p>带一层平滑，因为计划在真正交接之前会被换掉（整曲包络到货后的回头重算、拖过切点时
     * 顶住交接的那次重算）；换歌那一瞬不做补间，直接吸附。</p>
     */
    private void drawAutomixCue(double barX, double barY, double barWidth, double barHeight, double playbackFraction) {
        AutomixCueMarker cue = CloudMusic.automixCueNow();
        Music track = CloudMusic.currentlyPlaying;
        long songId = track == null ? Long.MIN_VALUE : track.getId();
        if (songId != automixCueSongId) {
            automixCueSongId = songId;
            automixCueGlide.reset();
        }
        if (cue == null) {
            automixCueGlide.reset();
            return;
        }
        AutomixCuePainter.paint(barX, barY, barWidth, barHeight,
                automixCueGlide.update(cue), cue.fading, getAlpha());
    }

    /**
     * 当前这首酷狗曲<b>实际能取</b>的宿主音质；{@code null} 表示还不知道，或这一首不是酷狗。
     *
     * <p>为什么不能同步算：档位可用性要打一次 {@code get_res_privilege/lite}，而音质菜单是
     * 每帧渲染的——在主线程等网络，表现就是「每次点开菜单游戏卡一下」。所以只在<b>打开菜单</b>
     * 那一刻异步补一次，补到之前一律按「全都可用」画。宁可多点一次才发现没有这一档，
     * 也不能为了置灰把界面卡住。</p>
     *
     * <p>{@link #kuGouQualityOptionsKey} 记下这份结论属于哪一首：换歌之后必须作废，
     * 否则会把上一首的可用性糊在新歌上——臻品系列本来就只有少数曲目有。</p>
     */
    private volatile List<Quality> kuGouQualityOptions;
    private volatile String kuGouQualityOptionsKey;

    /** 打开音质菜单时补一次「这一首有哪些档」；不是酷狗就把上一次的结论清掉。 */
    private void refreshKuGouQualityOptions() {
        final Music playing = CloudMusic.currentlyPlaying;
        if (playing == null || !playing.isKuGou()) {
            kuGouQualityOptions = null;
            kuGouQualityOptionsKey = "";
            return;
        }
        final String key = playing.getStableKey();
        if (key == null || key.isEmpty()) return;
        if (kuGouQualityOptions != null && key.equals(kuGouQualityOptionsKey)) return;
        // 换歌了就把上一次的结论立刻作废，而不是等新探测回来才覆盖：留着的话，新歌的菜单会在
        // 探测那段路上先被上一首的可用性置灰一次——那是个假结论。
        kuGouQualityOptions = null;
        kuGouQualityOptionsKey = key;
        MultiThreadingUtil.runAsync(() -> {
            try {
                List<Quality> options = KuGouMusicService.availableHostQualities(playing);
                // 回来时可能已经换歌了：按对象身份认，别把上一首的结论写给这一首。
                if (options.isEmpty() || CloudMusic.currentlyPlaying != playing) return;
                kuGouQualityOptions = options;
                kuGouQualityOptionsKey = key;
            } catch (Throwable throwable) {
                System.err.println("[ControlsBar] 酷狗音质可用性查询失败: " + throwable.getMessage());
            }
        });
    }

    /**
     * 这一档现在能不能选。
     *
     * <p>三个条件缺一不可：已经探到、<b>这份结果就是当前这首歌的</b>、结果里不含这一档。
     * 还没探到（{@code null}）一律放行，探到别的歌时也不许拿过来用——置灰是<b>结论</b>，
     * 不能拿「还不知道」或者「另一首歌的知道」当结论。</p>
     */
    private boolean isQualityUnavailable(Quality option) {
        List<Quality> options = kuGouQualityOptions;
        if (options == null) return false;
        Music playing = CloudMusic.currentlyPlaying;
        String key = playing == null ? null : playing.getStableKey();
        if (key == null || !key.equals(kuGouQualityOptionsKey)) return false;
        return !options.contains(option);
    }

    /** 平滑线性进度，让展开的起步与收尾都不生硬。 */
    private static double smoothProgress(double value) {
        double clamped = Math.max(0.0, Math.min(1.0, value));
        return clamped * clamped * (3.0 - 2.0 * clamped);
    }

    /** 这里显示偏好档位。切换后不重载当前歌曲，不能把偏好标为正在播放的音质。 */
    private void drawQualityHeader() {
        RoundedRectWidget panel = qualityMenuBackground;
        float alpha = panel.getAlpha() * qualityHeaderReveal;
        double left = panel.getX() + QUALITY_HEADER_PAD_X;
        double right = panel.getX() + panel.getWidth() - QUALITY_HEADER_PAD_X;
        double cy = panel.getY() + (QUALITY_HEADER_HEIGHT - QUALITY_HEADER_LINE) * .5;
        double progress = qualityMenuAnimation.value();
        boolean wide = panel.getWidth() >= SPlayerStyle.px(226);
        if (wide) QualityMenuStyle.mark(left, cy, progress, alpha);
        double x = left + (wide ? SPlayerStyle.px(42) : 0);
        double budget = Math.max(1, right - x - SPlayerStyle.px(68));
        SPlayerStyle.text(SPlayerStyle.textBase(true), "音质切换", x, cy - SPlayerStyle.px(9),
                budget, SPlayerStyle.a(SPlayerStyle.onSurface(), 1, alpha));
        float hint = PlaybackBarMotion.smooth(progress, .30, 1);
        SPlayerStyle.text(SPlayerStyle.textXs(false), "下次播放生效", x, cy + SPlayerStyle.px(11 + 3 * (1 - hint)),
                budget, SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .82 * hint, alpha));
        double lineY = panel.getY() + QUALITY_HEADER_HEIGHT - QUALITY_HEADER_LINE;
        SPlayerStyle.line(left, lineY, right, lineY, QUALITY_HEADER_LINE, SPlayerStyle.a(SPlayerStyle.onSurface(), .10, alpha));
    }

    public boolean consumeQualityMenuClick(double mouseX, double mouseY, int mouseButton) {
        if (qualityMenuOpen && qualityMenuBackground != null) {
            if (qualityMenuBackground.isHovered(mouseX, mouseY, qualityMenuBackground.getX(),
                    qualityMenuBackground.getY(), qualityMenuBackground.getWidth(), qualityMenuBackground.getHeight())) {
                this.onMouseClickReceived(mouseX, mouseY, mouseButton);
            } else {
                qualityMenuOpen = false;
            }
            return true;
        }
        // 音量浮层与进度条命中带都压在内容区下沿上；它们的输入走每帧轮询，这里只负责不让这一下
        // 同时落到底下的歌曲行（否则拖音量会顺手点播一首歌）。
        if (this.volumePopover != null && this.volumePopover.covers(mouseX, mouseY)) return true;
        if (this.progressStrip != null && this.progressStrip.covers(mouseX, mouseY)) return true;
        return false;
    }

    @Override
    public void renderWidget(double mouseX, double mouseY, int dWheel) {
        // 与宿主用同一帧的可见范围判断归属，避免展开跨过阈值时和底下的歌单各滚一次。
        pointerX = mouseX;
        if (dWheel != 0) onDWheelReceived(mouseX, mouseY, dWheel);
        super.renderWidget(mouseX, mouseY, 0);
        // 列表裁剪与底栏图层缓存均已结束，仍在播放器共同的逻辑坐标内。
        if (queueFlight.active()) {
            if (queueTarget == null || queueTarget.isHidden() || inputBlocked || PlayQueueRoomBridge.roomActive()) {
                queueFlight.clear();
            } else if (queueFlight.draw(SPlayerStyle.frameNanos(), queueTarget.getX() + queueTarget.getWidth() * .5,
                    queueTarget.getY() + queueTarget.getHeight() * .5, getAlpha())) {
                face.countChange.click();
            }
        }
    }

    @Override
    protected double tooltipAnchorTop(AbstractWidget<?> child) {
        return child instanceof SpeedChip ? getY() : super.tooltipAnchorTop(child);
    }

    @Override
    public void onDWheelReceived(double mouseX, double mouseY, int dWheel) {
        if (inputBlocked || menuOpen() || NCMScreen.getInstance().isModalOverlayActive()) return;
        // 浮层不参与子控件点击分发。这里仍是屏幕坐标，整块浮层只消费一次。
        if (volumePopover != null && volumePopover.engaged()) return;
        if (volumePopover != null && volumePopover.acceptsWheel(mouseX, mouseY)) {
            volumePopover.control().stepWheel(dWheel);
        }
    }

    public boolean capturesWheel(double x, double y) {
        return isQualityMenuOpen() || (trackMenu != null && trackMenu.isOpen())
                || (volumePopover != null && (volumePopover.engaged() || volumePopover.acceptsWheel(x, y)));
    }

    /** 中间传输簇各按钮的边长（SPlayer：两侧 38、播放键 44）。 */
    private static final double TRANSPORT_SIZE = SPlayerStyle.px(38);
    private static final double PLAY_SIZE = SPlayerStyle.px(44);
    private static final double TRANSPORT_GAP = SPlayerStyle.px(10);
    /** 右侧工具条按钮（SButton size="large"）。 */
    private static final double TOOL_SIZE = SPlayerStyle.px(40);
    private static final double TOOL_GAP = SPlayerStyle.px(4);

    /** 中间传输簇的右缘（相对播放栏）：右侧工具条与左侧曲目信息都按它让位。 */
    private double transportRight;
    private double transportLeft;
    /** 右侧工具条最左边一颗的左缘。 */
    private double toolbarLeft;
    /** 静音前的音量，点一下音量键恢复。 */
    private static float volumeBeforeMute = .6f;

    /** 本帧所有子控件共用展示状态和时钟，播放命令仍由 CloudMusic 校验。 */
    private void samplePlayback() {
        presentation = CloudMusic.playbackPresentation();
        playback = PlaybackBarFrame.sample(presentation);
        Music displayed = presentation.displayTrack;
        artwork = displayed == null ? null : CloudMusic.preferredCoverLocation(displayed, displayed.getSmallCoverLocation());
        if (motion.sample(presentation.displayKey(), !presentation.preparing, playback.audible(),
                SPlayerStyle.frameNanos(), SheetClock.speed())) {
            outgoingArtwork = lastArtwork;
            lastArtwork = null;
        }
        if (motion.outgoing() == 0 || CoverHeroTransition.isRunning()) outgoingArtwork = null;
        selectionMotion.update(presentation.displayKey(), presentation.requestNanos,
                presentation.preparing, SPlayerStyle.frameNanos(), SheetClock.speed());
    }

    private boolean hasPlayableTrack() {
        return !presentation.preparing && presentation.audibleTrack != null;
    }

    /**
     * 播放栏的喜欢键此刻该不该出现：有歌在播，<b>且</b>这首歌所在平台真的能写红心。
     * 不支持的平台（或未登录）整颗不画，歌名也因此不必给它让位——不留一个点了没反应的键。
     */
    private boolean barCanLike() {
        return presentation.displayTrack != null && LikeButton.canFavourite(presentation.displayTrack);
    }

    /**
     * 播放栏的下拉菜单浮在<b>内容区</b>上方，而 {@code NCMScreen.dispatchClick} 对
     * {@code basePanel / currentPanel / controlsBar} 是三段独立派发、没有消费跟踪——
     * 菜单开着时同一次点击会先落到菜单下面的歌曲行、再落到菜单条目上，动作双发。
     *
     * <p>所以派发到面板树之前要先问这一句：菜单开着时把整颗点击交给它——点条目=动作，
     * 点外面=只关闭。菜单自己的 {@link DropdownMenu#onMouseClicked} 开着时对任意点击都返回
     * 已消费，与搜索联想、顶栏菜单的前置消费是同一个模式。菜单没开时返回 {@code false}，派发照旧。</p>
     */
    public boolean consumeOpenMenuClick(double mouseX, double mouseY, int mouseButton) {
        DropdownMenu menu = this.trackMenu;
        if (menu == null || !menu.isOpen()) return false;
        return menu.onMouseClicked(mouseX - menu.getX(), mouseY - menu.getY(), mouseButton);
    }

    /**
     * 一起听入口能不能用。两种一起听共用这一颗：网易云官方一起听（依赖网易云登录态）与服务器房间
     * （依赖服务端 mod），面板里再分流。都用不上时按钮置灰、不响应。
     */
    private static boolean listenTogetherUsable() {
        if (ListenTogetherService.isEngaged()) return true;
        if (hasGameUi() && (MpPartyClient.inRoom()
                || com.muoniumplayer.party.direct.MpDirect.isActive()
                || com.muoniumplayer.party.direct.MpDirect.isPendingJoin()
                || com.muoniumplayer.party.direct.MpDirect.isHosting())) return true;
        MusicPlatform currentPlatform = MusicServices.getCurrentPlatform();
        boolean netease = currentPlatform == MusicPlatform.NETEASE;
        // 酷狗也有官方房间实现，入口条件与网易云同形。注意这里<b>只看音源、不看登录态</b>：
        // 没登录时这颗按钮照样要能点，人才看得到面板里那句「去登录」。
        boolean kugou = currentPlatform == MusicPlatform.KUGOU;
        // 服务器装了一起听服务端时，即使当前音源没有官方房间也要让入口可点：房间面板本身要能进去看状态。
        // IRC 模组注册了中继地址时同样放行：好友房间入口由模组随包提供，不依赖服务端或音源。
        if (!hasGameUi()) return netease || kugou;
        return netease || kugou || MpPartyClient.serverPresent() || RelayAccess.available();
    }

    /** 打开全屏歌词页：封面与「歌词」按钮共用，起点取小封面的几何，转场才从封面飞出去。 */
    private void openLyricsFrom(RoundedImageWidget cover) {
        if (presentation.preparing) return;
        if (CloudMusic.currentlyPlaying == null) return;
        // 起点必须在造面板之前交出去：面板构造函数会兜底启动转场时钟，那之后再报
        // 起点就晚了一帧，封面会从上一次的位置起飞。
        double scale = coverScale();
        double inset = cover.getWidth() * (1 - scale) * .5;
        CoverHeroTransition.open(cover.getX() + inset, cover.getY() + inset + selectionMotion.offset() * .3,
                cover.getWidth() * scale, cover.getRadius() * scale);
        NCMScreen.getInstance().musicLyricsPanel = MusicLyricsPanel.takePrewarmed(CloudMusic.currentlyPlaying);
    }

    private double coverScale() {
        return motion.coverScale();
    }

    private static String playModeIcon(CloudMusic.PlayMode mode) {
        if (CloudMusic.isPersonalFmActive()) return SPlayerIcons.INFINITY;
        // 心动模式进行中：这颗键显示心动图标，点它退出（SPlayer：heartMode ? exitHeartMode() : …）。
        if (CloudMusic.isHeartModeActive()) return SPlayerIcons.HEART_MODE;
        if (mode == null) return SPlayerIcons.PLAY_ORDER;
        switch (mode) {
            case Random: return SPlayerIcons.SHUFFLE;
            case LoopSingle: return SPlayerIcons.REPEAT_ONE;
            case LoopInList: return SPlayerIcons.REPEAT;
            case Sequential:
            default: return SPlayerIcons.PLAY_ORDER;
        }
    }

    @Override
    public void onInit() {
        RectWidget background = buildBackground();
        RoundedImageWidget playingCover = buildCover();
        bindCover(background, playingCover);
        this.addChild(face);
        Transport transport = buildTransport();
        ProgressStrip progress = new ProgressStrip();
        this.progressStrip = progress;
        TrackActions track = buildTrackActions(playingCover);
        Toolbar toolbar = buildToolbar(playingCover);
        face.like = track.like;
        face.quality = toolbar.quality;
        VolumePopover volumePopover = new VolumePopover(toolbar.volume, this::getWidth,
                () -> inputBlocked || menuOpen() || NCMScreen.getInstance().isModalOverlayActive()
                        || progressStrip.pressed);
        this.volumePopover = volumePopover;
        face.volume = toolbar.volume;
        face.enableTooltipLayer(() -> !inputBlocked && !menuOpen() && !isQualityMenuVisible()
                && !progress.pressed && !volumePopover.engaged());
        bindBarLayout(transport, track, toolbar);

        // 进度条与浮层最后加入，保留绘制顺序和点击优先级。
        this.addChild(progress);
        this.addChild(volumePopover);
        this.buildQualityMenu(toolbar.quality);
    }

    /** 离屏只准备图标和常驻标签，不渲染进度、封面、浮层或歌词。 */
    public void prepareArtwork() {
        for (AbstractWidget<?> control : face.getChildren()) {
            if (control instanceof SPlayerButton button) button.prepareIcon();
        }
        String zero = PlaybackBarFrame.formatSeconds(0);
        SPlayerStyle.textXs(false).prepareText(zero + " / " + zero);
        SPlayerStyle.textXs(true).prepareText(face.quality.text());
        SPlayerStyle.textBase(true).prepareText(EMPTY_TITLE);
        SPlayerStyle.textSm(false).prepareText(EMPTY_SUBTITLE);
    }

    private static final String EMPTY_TITLE = "未在播放";
    private static final String EMPTY_SUBTITLE = "选一首歌开始吧";

    private RectWidget buildBackground() {
        // 底：surfacePanel + 顶边一条 border-primary/10（SPlayer footer 的 border-t），频谱仍画在底上。
        RectWidget bg = new RectWidget() {
            @Override public void onRender(double mouseX, double mouseY) {
                super.onRender(mouseX, mouseY);
                float wave = motion.playWave();
                if (wave > 0 && wave < 1) {
                    double r = PLAY_SIZE * .5 + SPlayerStyle.px(9) * (playback.audible() ? wave : 1 - wave);
                    SPlayerStyle.stroke(getX() + getWidth() * .5 - r, getY() + getHeight() * .5 - r,
                            r * 2, r * 2, r, SPlayerStyle.px(1.6),
                            SPlayerStyle.a(SPlayerStyle.primary(), .38 * Math.sin(wave * Math.PI), getAlpha()));
                }
                // After the bar background, before any labels/buttons; inherits player clip and motion.
                com.muoniumplayer.core.rendering.MusicSpectrumRenderer.renderPlayer(
                        getX(), getY(), getWidth(), getHeight(), getAlpha());
                SPlayerStyle.line(getX(), getY() + SPlayerStyle.px(.5), getX() + getWidth(), getY() + SPlayerStyle.px(.5),
                        SPlayerStyle.px(1), SPlayerStyle.a(SPlayerStyle.primary(), .10, getAlpha()));
            }
        };

        this.addChild(bg);
        return bg;
    }

    private RoundedImageWidget buildCover() {
        RoundedImageWidget playingCover = new RoundedImageWidget(() -> artwork, 0, 0, 0, 0) {
            private final RoundedImageWidget departing = new RoundedImageWidget(
                    () -> outgoingArtwork, 0, 0, 0, 0).setLinearFilter(true);
            private float hover;

            @Override public void onRender(double mouseX, double mouseY) {
                int accent = NCMScreen.getColor(NCMScreen.ColorType.ACCENT);
                // 新封面未到也显示目标曲目的独立占位，不能拿旧封面冒充新歌。
                roundedRect(getX(), getY(), getWidth(), getHeight(), getRadius(),
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .08, getAlpha()));
                if (presentation.preparing) {
                    for (int dot = 0; dot < 3; dot++) roundedRect(
                            getX() + getWidth() * .5 - 5 + dot * 4, getY() + getHeight() * .5 - 1,
                            2, 2, 1, reAlpha(accent, (float) (getAlpha() * (.4 + .6 * selectionMotion.pulse(dot)))));
                }
                boolean available = artwork != null && TextureManager.getInstance().getTexture(artwork) != null;
                float reveal = motion.artwork(available);
                if (outgoingArtwork != null) {
                    float exit = motion.outgoing();
                    double side = getWidth() * (.88 + .12 * exit) / coverScale();
                    double inset = (getWidth() - side) * .5;
                    departing.setBounds(getX() + inset, getY() + inset - SPlayerStyle.px(5) * (1 - exit),
                            side, side).setRadius(getRadius()).setAlpha(getAlpha() * exit);
                    departing.onRender(mouseX, mouseY);
                }
                if (available) {
                    if (reveal >= .5f) lastArtwork = artwork;
                    if (reveal == 1) super.onRender(mouseX, mouseY);
                    else if (reveal > 0) {
                        float base = getWidgetAlpha();
                        setAlpha(base * reveal);
                        try {
                            super.onRender(mouseX, mouseY);
                        } finally {
                            setAlpha(base);
                        }
                    }
                } else if (!presentation.preparing && presentation.displayTrack != null) {
                    SPlayerIcons.draw(SPlayerIcons.MUSIC, getX() + getWidth() * .5, getY() + getHeight() * .5,
                            getWidth() * .42, SPlayerStyle.a(accent, .55 * (1 - motion.outgoing()), getAlpha()));
                }
                // Exactly one cooperative preparation slice per idle frame. Hover can start
                // it sooner, but never adds a second slice or competes with the player entrance.
                if (!presentation.preparing && presentation.displayTrack != null
                        && NCMScreen.getInstance().musicLyricsPanel == null
                        && !PlayerIslandTransition.isRunning() && !CoverHeroTransition.isRunning()) {
                    String trackKey = presentation.displayKey();
                    if (!trackKey.equals(lyricPrewarmTrackKey)) {
                        lyricPrewarmTrackKey = trackKey;
                        lyricPrewarmStableFrames = 0;
                    }
                    lyricPrewarmStableFrames = Math.min(6, lyricPrewarmStableFrames + 1);
                    if (lyricPrewarmStableFrames >= 6 || this.testHovered(mouseX, mouseY)) {
                        MusicLyricsPanel.prewarm(presentation.displayTrack);
                    }
                } else {
                    lyricPrewarmTrackKey = null;
                    lyricPrewarmStableFrames = 0;
                }
                // SPlayer：悬停时封面压暗 40% 并浮出一枚向上的箭头 —— 点它展开全屏播放页。
                this.hover = SPlayerStyle.approach(this.hover,
                        this.testHovered(mouseX, mouseY) && presentation.displayTrack != null ? 1f : 0f);
                if (this.hover > 0f) {
                    roundedRect(getX(), getY(), getWidth(), getHeight(), getRadius(),
                            SPlayerStyle.a(0x000000, .40 * this.hover, getAlpha()));
                    SPlayerIcons.draw(SPlayerIcons.CHEVRON_UP, getX() + getWidth() * .5,
                            getY() + getHeight() * .5 + SPlayerStyle.px(5) * (1 - hover),
                            SPlayerStyle.px(19 + 5 * hover), SPlayerStyle.a(0xFFFFFF, this.hover, getAlpha()));
                }
                double light = selectionMotion.burst() * .6 + selectionMotion.settledGlow() * .65;
                if (light > .01) roundedOutline(getX(), getY(), getWidth(), getHeight(), getRadius(), .8,
                        new java.awt.Color(reAlpha(accent, (float) (getAlpha() * light)), true));
            }
        };

        this.addChild(playingCover);
        return playingCover;
    }

    private void bindCover(RectWidget bg, RoundedImageWidget playingCover) {
        // 隐藏小封面这件事必须挂在 bg 的每帧回调上：被 setHidden 的组件自己的 beforeRenderCallback
        // 不再执行，写在 playingCover 上就再也取消不掉隐藏。bg 永远可见，而且它是第一个子组件、
        // 每帧都排在 playingCover 之前，是这条链上唯一安全的挂点。
        bg.setBeforeRenderCallback(() -> {
            bg.setMargin(0);
            bg.setColor(NCMScreen.getColor(NCMScreen.ColorType.NAVIGATION_BACKGROUND));
            // 底栏这块底同样压在面板根底之上，属于内层：不接玻璃的话，整页从上到下就它最黑，
            // 玩家会读成「玻璃只做了上半截」。setFillAlpha 只动这张底，bg 后面的封面与控件不跟。
            bg.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER,
                    .95f - NCMTheme.getLiquidGlassAmount() * .22f));
            // 即使封面让位，也要更新真实布局。缩放窗口后收起时不能飞回旧坐标。
            double size = Math.min(SPlayerStyle.px(56), this.getHeight() - SPlayerStyle.px(12));
            playingCover.setBounds(SPlayerStyle.px(12), (this.getHeight() - size) * .5, size, size)
                    .setRadius(SPlayerStyle.RADIUS_LG);
            boolean flying = CoverHeroTransition.hidesSmallCover();
            if (flying) {
                double scale = coverScale();
                double inset = size * (1.0 - scale) * .5;
                CoverHeroTransition.setOrigin(playingCover.getX() + inset,
                        playingCover.getY() + inset + selectionMotion.offset() * .3,
                        size * scale, playingCover.getRadius() * scale);
            }
            playingCover.setHidden(flying);
        });

        playingCover.setTransformations(() -> {
            double centerX = playingCover.getX() + playingCover.getWidth() * .5;
            double centerY = playingCover.getY() + playingCover.getHeight() * .5;
            double scale = coverScale();
            api.getGLStateManager().translate(centerX, centerY + selectionMotion.offset() * .3, 0);
            api.getGLStateManager().scale(scale, scale, 1);
            api.getGLStateManager().translate(-centerX, -centerY, 0);
        });
        playingCover
                .setLinearFilter(true)
                .setShouldOverrideMouseCursor(true)
                .setBeforeRenderCallback(() -> {
                    playingCover
                            .setClickable(presentation.displayTrack != null && !presentation.preparing)
                            .setShouldOverrideMouseCursor(!presentation.preparing)
                            .setAlpha(selectionMotion.contentAlpha());
                })
                .setOnClickCallback((relativeX, relativeY, mouseButton) -> {
                    openLyricsFrom(playingCover);
                    return true;
                });
    }

    /** Progress, clock, volume popover, cover and spectrum stay in the live parent. */
    private final class ControlsFace extends Panel {
        private SPlayerButton like;
        private SPlayerButton volume;
        private QualityChip quality;
        private Quality lastQuality;
        private int lastQueued;
        private final ActionFeedback countChange = new ActionFeedback();
        private boolean likeHidden;
        private PlaybackPresentation last;

        @Override
        protected double tooltipAnchorTop(AbstractWidget<?> child) {
            return child == volume ? volumePopover.getY() : ControlsBar.this.getY();
        }

        @Override
        public void renderWidget(double mouseX, double mouseY, int wheel) {
            setMargin(0);
            PlayerBarCache part = PlayerBarCache.CONTROLS;
            if (!part.beginPart(this, mouseX, mouseY, wheel) || !settled(part)) {
                part.reset();
            } else if (part.draw(this, getRenderChildren(), () -> super.renderWidget(mouseX, mouseY, 0))) {
                return;
            }
            super.renderWidget(mouseX, mouseY, wheel);
        }

        @Override
        protected boolean shouldRenderChildren(AbstractWidget<?> child, double x, double y) {
            return PlayerBarCache.CONTROLS.needsPaint(child);
        }

        private boolean settled(PlayerBarCache part) {
            int queued = PlayQueueRoomBridge.displayQueuedCount();
            boolean same = last != null && last.displayTrack == presentation.displayTrack
                    && java.util.Objects.equals(last.title, presentation.title)
                    && java.util.Objects.equals(last.artists, presentation.artists)
                    && last.album.equals(presentation.album)
                    && last.preparing == presentation.preparing
                    && last.waitingForResume == presentation.waitingForResume
                    && lastQuality == CloudMusic.quality && lastQueued == queued && likeHidden == like.isHidden();
            last = presentation;
            lastQuality = CloudMusic.quality;
            lastQueued = queued;
            likeHidden = like.isHidden();
            if (motion.active() || countChange.moving() || !same || presentation.preparing || selectionMotion.reveal() < 1 || isQualityMenuVisible()
                    || menuOpen()) return false;
            if (!quality.isHidden()) part.watch(quality, quality.feedback.hover() > 0 || quality.feedback.press() > 0 || quality.changed.moving());
            for (AbstractWidget<?> child : getChildren()) {
                if (!child.isHidden() && child instanceof SPlayerButton button && !button.stableIcon(part)) return false;
            }
            return true;
        }
    }

    private record Transport(SPlayerButton[] buttons, SPlayerButton playPause) {}

    private Transport buildTransport() {
        // ── 中间：播放顺序 / 上一首 / 播放 / 下一首 / 一起听 ───────────────────────
        SPlayerButton playMode = SPlayerButton.icon(() -> playModeIcon(CloudMusic.playMode), SPlayerButton.Variant.GHOST)
                .primaryTint(true)
                .disabled(CloudMusic::isPersonalFmActive)
                .iconSize(SPlayerStyle.px(20));
        SPlayerButton prev = SPlayerButton.icon(SPlayerIcons.SKIP_BACK, SPlayerButton.Variant.GHOST)
                .iconMotion(-1.8, 0, 0)
                .primaryTint(true)
                .disabled(() -> !hasPlayableTrack() || CloudMusic.isPersonalFmActive())
                .iconSize(SPlayerStyle.px(20));
        SPlayerButton playPause = SPlayerButton.icon(SPlayerIcons.PLAY, SPlayerButton.Variant.SECONDARY)
                // 镜像态下出声的是外部播放器，player 恒为 null：图标一律问「现在有没有在响」，
                // 它同时覆盖内部暂停与外部暂停两种情况。SIconSwap：播放/暂停两枚图标交叉交换。
                .iconSwap(SPlayerIcons.PAUSE, () -> playback.audible())
                // SPlayer 的 loading：切歌准备中原曲继续播放，播放键换成旋转的 SLoading 圆弧。
                .loading(() -> presentation.preparing && !presentation.waitingForResume)
                .disabled(() -> presentation.displayTrack == null && !presentation.preparing)
                .iconSize(SPlayerStyle.px(22));
        SPlayerButton next = SPlayerButton.icon(SPlayerIcons.SKIP_FORWARD, SPlayerButton.Variant.GHOST)
                .iconMotion(1.8, 0, 0)
                .primaryTint(true)
                .disabled(() -> !hasPlayableTrack())
                .iconSize(SPlayerStyle.px(20));
        SPlayerButton listenTogether = SPlayerButton.icon(SPlayerIcons.LISTEN_TOGETHER, SPlayerButton.Variant.GHOST)
                .primaryTint(true)
                .active(() -> ListenTogetherService.isActive() || MpPartyClient.inRoom())
                .disabled(() -> !listenTogetherUsable())
                .iconSize(SPlayerStyle.px(20));
        prev.setTooltip(() -> CloudMusic.isPersonalFmActive() ? "私人 FM 无法返回上一首"
                : hasPlayableTrack() ? "上一首" : "还没有可切换的歌曲");
        next.setTooltip(() -> hasPlayableTrack() ? "下一首" : "还没有可切换的歌曲");
        playPause.setTooltip(() -> presentation.preparing && !presentation.waitingForResume
                ? "正在准备播放…" : presentation.displayTrack == null ? "先选择一首歌"
                : playback.audible() ? "暂停  ·  空格" : "播放  ·  空格");
        face.addChild(playMode, prev, playPause, next, listenTogether);

        // 与快捷键共用房间控制权检查，普通播放键只响应主键。
        playPause.onPrimaryClick(CloudMusic::togglePlayPause);
        prev.onPrimaryClick(() -> {
            // 直播没有上一首：按了只提示，不吞掉点击的反馈。
            if (com.muoniumplayer.core.ncm.music.LiveStreamSession.isActive()) {
                DownloadDynamicIsland.showModelOperationResult("广播电台",
                        "广播电台没有上一首/下一首，切台请在广播页点选", true);
                return;
            }
            if (CloudMusic.hasPlaybackClock() && CloudMusic.currentlyPlaying != null)
                CloudMusic.prev();
        });
        next.onPrimaryClick(() -> {
            // 直播没有下一首：同上一首，给一句说明而不是静默吞掉。
            if (com.muoniumplayer.core.ncm.music.LiveStreamSession.isActive()) {
                DownloadDynamicIsland.showModelOperationResult("广播电台",
                        "广播电台没有上一首/下一首，切台请在广播页点选", true);
                return;
            }
            if (CloudMusic.hasPlaybackClock() && CloudMusic.currentlyPlaying != null)
                CloudMusic.next();
        });
        bindModeAndRoom(playMode, listenTogether);
        SPlayerButton[] transport = {playMode, prev, playPause, next, listenTogether};
        return new Transport(transport, playPause);
    }

    private void bindModeAndRoom(SPlayerButton playMode, SPlayerButton listenTogether) {
        playMode.setOnClickCallback((x, y, mouseButton) -> {
            if (mouseButton == 0) {
                if (CloudMusic.isHeartModeActive()) {
                    CloudMusic.exitHeartMode();
                    DownloadDynamicIsland.showModelOperationResult("心动模式", "已退出，恢复原来的播放顺序", true);
                } else if (!CloudMusic.isPersonalFmActive()) CloudMusic.cyclePlayMode();
            } else if (mouseButton == 1) {
                // 右键切换无缝交接，就在它所应用的模式旁边。
                boolean enabled = !AutomixSettings.isEnabled();
                AutomixSettings.setEnabled(enabled);
                DownloadDynamicIsland.showAutomixToggle(enabled, enabled
                        ? String.format(java.util.Locale.ROOT, "重叠 %.1fs · 下一首将提前解码",
                                AutomixSettings.getOverlapSeconds())
                        : "切歌恢复为原有的直接切换");
            }
            return true;
        });
        // 说明跟着当前模式走：这颗按钮既是状态显示（当前是什么顺序）也是切换入口，
        // 只写「切换播放顺序」的话用户看不出现在是哪一档；右键的无缝交接不写永远没人发现。
        playMode.setTooltip(() -> CloudMusic.isPersonalFmActive()
                ? "私人FM（播放顺序不可用）"
                : CloudMusic.isHeartModeActive() ? "心动模式（点击退出）"
                : "播放顺序：" + CloudMusic.playMode.getDisplayName() + "（右键无缝交接）");
        listenTogether.onPrimaryClick(() -> {
            NCMScreen screen = NCMScreen.getInstance();
            if (!hasGameUi()) screen.openListenTogether();
            else if (MpPartyClient.inRoom()) screen.openMpParty();
            else if (com.muoniumplayer.party.relay.MpRelay.engaged()) screen.openMpRelay();
            else if (com.muoniumplayer.party.direct.MpDirect.isActive()
                    || com.muoniumplayer.party.direct.MpDirect.isPendingJoin()
                    || com.muoniumplayer.party.direct.MpDirect.isHosting()) screen.openMpDirect();
            else screen.openListenTogether();
        });
        // 房间开着时与点亮状态同步加个「进行中」，静态时只报功能名。
        listenTogether.setTooltip(() -> ListenTogetherService.isActive() || MpPartyClient.inRoom()
                ? "一起听（进行中）"
                : !hasGameUi() || RelayAccess.available() ? "一起听" : "一起听（安装 Muonium IRC 模组后可使用好友房间）");
    }

    private record TrackActions(SPlayerButton like) {}

    private TrackActions buildTrackActions(RoundedImageWidget playingCover) {
        // ── 曲目信息（歌名 + 喜欢 / 歌手） ───────────────────────────────────────
        TrackText trackText = new TrackText(playingCover);
        face.addChild(trackText);

        SPlayerButton like = SPlayerButton.icon(SPlayerIcons.HEART, SPlayerButton.Variant.GHOST)
                .primaryTint(true)
                .solidIcon(() -> presentation.displayTrack != null && LikeButton.isLiked(presentation.displayTrack))
                .iconSize(SPlayerStyle.px(18));
        like.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            Music music = presentation.displayTrack;
            if (music == null || presentation.preparing) return true;
            LikeButton.toggleLiked(music, null, NCMScreen.getInstance()::openConfirmation);
            return true;
        });
        like.setTooltip(() -> presentation.displayTrack != null && LikeButton.isLiked(presentation.displayTrack)
                ? "取消喜欢" : "喜欢");
        face.addChild(like);

        // 播放栏最右侧的「⋮」：与歌曲行右键是同一份菜单（SPlayer 的 useTrackMenu），只是不在列表里，
        // 所以没有「播放 / 从歌单移除 / 换源」。位置与 SPlayer 的 Toolbar 一致——工具条最右一颗竖三点，
        // 在待播按钮的右边。菜单从这颗键的上方长出来，探出播放栏顶边。
        SPlayerButton trackMore = SPlayerButton.icon(SPlayerIcons.ELLIPSIS_VERTICAL, SPlayerButton.Variant.GHOST)
                .primaryTint(true)
                .iconSize(SPlayerStyle.px(18));
        this.trackMore = trackMore;
        trackMore.setOnClickCallback((x, y, button) -> {
            if (button != 0) return true;
            Music music = presentation.displayTrack;
            if (music == null || presentation.preparing) return true;
            List<DropdownMenu.Item> items = TrackMenu.items(music, TrackMenu.Where.PLAYER_BAR, null, 0);
            if (items.isEmpty()) return true;
            this.trackMenu.showAbove(() -> items, null, trackMore);
            return true;
        });
        trackMore.setTooltip(() -> menuOpen() ? "" : "更多操作");
        face.addChild(trackMore);
        this.trackMenu = new DropdownMenu();
        this.addChild(this.trackMenu);
        return new TrackActions(like);
    }

    private record Toolbar(TimeChip time, SpeedChip speed, QualityChip quality, SPlayerButton effects,
                           SPlayerButton volume, SPlayerButton queue, SPlayerButton[] buttons) {}

    private Toolbar buildToolbar(RoundedImageWidget playingCover) {
        // ── 右侧工具条：时间 / 音质 / 音效 / 音量 / 歌词 / 待播 ───────────────────
        TimeChip timeChip = new TimeChip();
        this.addChild(timeChip);

        SpeedChip speedChip = new SpeedChip();
        this.addChild(speedChip);

        QualityChip qualitySelector = new QualityChip();
        qualitySelector.setTooltip(() -> isQualityMenuVisible() ? "" : "选择音质  ·  下次播放生效");
        face.addChild(qualitySelector);
        qualitySelector.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton == 0) {
                // 打开的那一次顺手去问一次「这一首有哪些档」。这个请求只能挂在用户动作上
                // 异步发：菜单是每帧渲染的，放在渲染回调里就是每帧一次网络往返。
                qualitySelector.feedback.click();
                if (!qualityMenuOpen) prepareQualityMenu();
                // 只翻转状态：是否渲染交给动画进度判断，收起时弹出层要留到动画播完。
                qualityMenuOpen = !qualityMenuOpen;
            }
            return true;
        });

        SPlayerButton viperToggle = SPlayerButton.icon(SPlayerIcons.SLIDERS, SPlayerButton.Variant.GHOST)
                .active(() -> ViperRuntime.isEnabled()
                        || hasGameUi() && com.muoniumplayer.core.ncm.music.acoustics.AcousticsSettings.isEnabled())
                .primaryTint(false)
                .iconSize(SPlayerStyle.px(20));
        viperToggle.onPrimaryClick(() -> NCMScreen.getInstance().openViperEffects());
        // ViPER 或场景声学任一开启时点亮；环境选曲不是输出音效，不参与这个指示。
        viperToggle.setTooltip(() -> !hasGameUi() ? "音效工作台（ViPER · 图形 EQ）" : ViperRuntime.isEnabled()
                || com.muoniumplayer.core.ncm.music.acoustics.AcousticsSettings.isEnabled()
                ? "音效工作台（ViPER · 图形 EQ · 场景声学 · 音效开启中）"
                : "音效工作台（ViPER · 图形 EQ · 场景声学）");
        face.addChild(viperToggle);
        SPlayerButton volume = buildVolume();
        SPlayerButton lyrics = SPlayerButton.icon(SPlayerIcons.CAPTIONS, SPlayerButton.Variant.GHOST)
                .disabled(() -> !hasPlayableTrack())
                .iconSize(SPlayerStyle.px(20));
        lyrics.setTooltip("歌词");
        lyrics.onPrimaryClick(() -> openLyricsFrom(playingCover));
        face.addChild(lyrics);
        SPlayerButton queueToggle = buildQueueToggle();
        SPlayerButton[] tools = {trackMore, queueToggle, lyrics, volume, viperToggle};
        return new Toolbar(timeChip, speedChip, qualitySelector, viperToggle, volume, queueToggle, tools);
    }

    private SPlayerButton buildVolume() {
        // 音量键：点击 = 静音/恢复，滚轮 = ±5%（SPlayer 把 @wheel 挂在按钮本体上）。
        // 三档图标按滑块<b>位置</b>分（<1% 静音、<50% 一格、否则两格），与参考的 volumePercent 同口径。
        SPlayerButton volume = new SPlayerButton(() -> {
            float position = (float) VolumeControl.gainToPosition(CloudMusic.displayVolume());
            return position <= .001f ? SPlayerIcons.VOLUME_X : position < .5f ? SPlayerIcons.VOLUME_1 : SPlayerIcons.VOLUME_2;
        }, null, SPlayerButton.Variant.GHOST);
        volume.iconSize(SPlayerStyle.px(20));
        volume.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            // SPlayer：点音量键是静音/恢复，滑条在悬停弹出的那块浮层里。
            float level = CloudMusic.getVolume();
            if (level > .001f) {
                volumeBeforeMute = level;
                CloudMusic.setVolume(0f, true);
            } else {
                CloudMusic.setVolume(Math.max(.05f, volumeBeforeMute), true);
            }
            return true;
        });
        volume.setTooltip(() -> (com.muoniumplayer.core.ncm.music.VanillaMusicDucker.isEnabled()
                ? "播放时暂停游戏音乐 · 已开启" : "播放时暂停游戏音乐 · 已关闭") + " · 右键滑杆切换");
        face.addChild(volume);
        return volume;
    }

    private SPlayerButton buildQueueToggle() {
        // 播放列表：用 list-music（SPlayer 播放栏同位按钮）。弹层开着时按 tertiary 的底色点亮。
        SPlayerButton queueToggle = SPlayerButton.icon(SPlayerIcons.LIST_MUSIC, SPlayerButton.Variant.GHOST)
                .active(() -> {
                    QueueSurface panel = NCMScreen.getInstance().queueSurface();
                    return panel != null && panel.isOpen();
                })
                .primaryTint(false)
                .iconSize(SPlayerStyle.px(20));
        queueToggle.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton != 0) return false;
            QueueSurface queuePanel = NCMScreen.getInstance().queueSurface();
            if (queuePanel != null) queuePanel.toggle();
            return true;
        });
        // 数量与弹层里的列表读同一份（PlayQueueRoomBridge），说明里带上省得点开数。
        queueToggle.setTooltip(() -> {
            QueueSurface visible = NCMScreen.getInstance().queueSurface();
            if (visible != null && visible.isVisible()) return "";
            int queued = PlayQueueRoomBridge.displayQueuedCount();
            return queued > 0 ? "播放列表 · 待播 " + queued + " 首" : "播放列表";
        });
        queueTarget = queueToggle;
        face.addChild(queueToggle);

        // 待播数量贴在图标右上角：作为图标的子组件，继承它的透明度与显隐。
        // 房间模式下数的是一起听歌单，与弹层一致。
        queueToggle.addChild(new QueueBadge(face));
        return queueToggle;
    }

    private static final class QueueBadge extends AbstractWidget<QueueBadge> {
        private final ActionFeedback change;
        private int count = -1;
        private long emptiedAt;
        private String label = "";

        QueueBadge(ControlsFace face) {
            change = face.countChange;
            setClickable(false);
        }

        @Override
        public void onRender(double x, double y) {
            int current = PlayQueueRoomBridge.displayQueuedCount();
            if (current != count) {
                if (count >= 0) change.click();
                count = current;
                if (current == 0) emptiedAt = SPlayerStyle.frameNanos();
                if (current > 0) label = current > 99 ? "99+" : String.valueOf(current);
            }
            change.update(false);
            if (label.isEmpty()) return;
            float alpha = getAlpha();
            float visible = count == 0 ? 1 - PlaybackBarMotion.smooth(
                    (SPlayerStyle.frameNanos() - emptiedAt) / 1e6, 0, 145) : 1;
            if (visible <= 0) {
                label = "";
                return;
            }
            alpha *= visible;
            CFontRenderer font = FontManager.pf10bold;
            double scale = count == 0 ? .62 + .38 * visible : 1 + .17 * change.press() + .035 * change.rebound();
            double h = SPlayerStyle.px(14) * scale;
            double textWidth = font.getStringWidthD(label) * scale;
            double w = Math.max(h, textWidth + SPlayerStyle.px(6));
            double right = getParentWidth() + SPlayerStyle.px(1);
            double cy = getY() + SPlayerStyle.px(5) - SPlayerStyle.px(2) * change.press();
            double left = getX() + right - w;
            SPlayerStyle.fill(left, cy - h * .5, w, h, h * .5,
                    SPlayerStyle.a(SPlayerStyle.primary(), 1, alpha));
            SPlayerStyle.textScaled(font, label, left + (w - textWidth) * .5, cy, w,
                    SPlayerStyle.a(SPlayerStyle.onPrimary(), 1, alpha), scale);
        }
    }

    private void bindBarLayout(Transport cluster, TrackActions track, Toolbar toolbar) {
        SPlayerButton[] transport = cluster.buttons;
        SPlayerButton playPause = cluster.playPause;
        SPlayerButton like = track.like;
        // 播放栏自己的每帧回调：按 SPlayer 的 grid [1fr auto 1fr] 排三段。
        // 左段贴左、右段贴右、中段居中；面板窄到右段压进中段时，右段从「时间」开始逐个让位。
        this.setBeforeRenderCallback(() -> {
            this.advanceQualityMenu();
            samplePlayback();
            double width = this.getWidth();
            double height = this.getHeight();
            double centerY = height * .5;

            double clusterWidth = TRANSPORT_SIZE * 4 + PLAY_SIZE + TRANSPORT_GAP * 4 + SPlayerStyle.px(4) * 2;
            double clusterLeft = width * .5 - clusterWidth * .5;
            double cursor = clusterLeft;
            for (SPlayerButton button : transport) {
                double size = button == playPause ? PLAY_SIZE : TRANSPORT_SIZE;
                if (button == playPause) cursor += SPlayerStyle.px(4);
                button.setBounds(cursor, centerY - size * .5, size, size);
                cursor += size + (button == playPause ? SPlayerStyle.px(4) : 0) + TRANSPORT_GAP;
            }
            this.transportLeft = clusterLeft;
            this.transportRight = clusterLeft + clusterWidth;

            layoutToolbar(toolbar, width, centerY);

            // 喜欢按钮紧跟在歌名后面（TrackInfo 的 title-trailing）。
            like.setHidden(!barCanLike());
            // 「⋮」已经固定在右段最右（上面的 tools 循环），这里只跟显隐与淡入：
            // 没有歌在播时整颗不画——菜单里的动作都要落在当前这首歌上，不留一个点了没反应的入口。
            trackMore.setHidden(presentation.displayTrack == null);
            trackMore.setAlpha(selectionMotion.contentAlpha());
            // 菜单是最后加入的子控件：画在所有键之上，也最先拿到点击。
            this.trackMenu.toFront(this);
        });
    }

    private void layoutToolbar(Toolbar toolbar, double width, double centerY) {
        SPlayerButton[] tools = toolbar.buttons;
        SPlayerButton viperToggle = toolbar.effects;
        SPlayerButton volume = toolbar.volume;
        SPlayerButton queueToggle = toolbar.queue;
        TimeChip timeChip = toolbar.time;
        SpeedChip speedChip = toolbar.speed;
        QualityChip qualitySelector = toolbar.quality;
        // 右段从右往左：「⋮」、待播、歌词、音量、音效、音质、时间。
        // 「⋮」是工具条最右一颗（SPlayer 的 Toolbar 也是它收尾）。
        double right = width - SPlayerStyle.px(12);
        for (SPlayerButton tool : tools) {
            right -= TOOL_SIZE;
            tool.setBounds(right, centerY - TOOL_SIZE * .5, TOOL_SIZE, TOOL_SIZE);
            right -= TOOL_GAP;
        }
        double chipHeight = SPlayerStyle.px(24);
        double qualityWidth = qualitySelector.preferredWidth();
        right -= SPlayerStyle.px(4) + qualityWidth;
        qualitySelector.setBounds(right, centerY - chipHeight * .5, qualityWidth, chipHeight);
        double timeWidth = timeChip.preferredWidth();
        double timeLeft = right - SPlayerStyle.px(8) - timeWidth;
        boolean timeFits = timeLeft > this.transportRight + SPlayerStyle.px(16);
        timeChip.setHidden(!timeFits);
        timeChip.setBounds(timeLeft, centerY - chipHeight * .5, timeWidth, chipHeight);
        // 速度非 1 时，在时间下方出现可点的小标签（参考 SPlayer 的 PlayerTimeInfo）。
        // 只看速度本身，不看音调：只调了音调时 SPlayer 不显示这枚标签，这里照做——否则会出现一枚写着「1x」的标签。
        boolean speedActive = timeFits && !PlaybackSpeedMath.isNaturalSpeed(PlaybackSpeed.speed());
        speedChip.setHidden(!speedActive);
        if (speedActive) {
            CFontRenderer speedFont = SPlayerStyle.textXs(false);
            String speedText = PlaybackSpeedMath.formatTag(PlaybackSpeed.speed());
            double chipW = speedFont.getStringWidthD(speedText) + SPlayerStyle.px(8);
            speedChip.setBounds(timeChip.getX() + (timeChip.getWidth() - chipW) * .5,
                    timeChip.getY() + timeChip.getHeight() + SPlayerStyle.px(4), chipW, SPlayerStyle.px(16));
        }
        this.toolbarLeft = timeFits ? timeLeft : right;
        boolean qualityFits = right > this.transportRight + SPlayerStyle.px(8);
        qualitySelector.setHidden(!qualityFits && !qualityMenuOpen);
        viperToggle.setHidden(viperToggle.getRelativeX() < this.transportRight + SPlayerStyle.px(4));
        if (!qualityFits) this.toolbarLeft = viperToggle.isHidden() ? volume.getRelativeX() : viperToggle.getRelativeX();

        // 把待播按钮的右边缘交给弹层，弹层据此右对齐 —— 点开之后视线不用再横穿半屏去找它。
        QueueSurface queuePanel = NCMScreen.getInstance().queueSurface();
        if (queuePanel != null) {
            queuePanel.setAnchorRight(queueToggle.getX() + queueToggle.getWidth());
        }
    }

    /**
     * 曲目信息两行：{@code font-bold text-base} 的歌名、{@code text-sm text-on-surface-variant}
     * 的歌手（· 专辑）。宽度一直让到中间传输簇左侧，过长截断。准备新歌时副标题改成主色的提示。
     */
    private final class TrackText extends AbstractWidget<TrackText> {
        private final RoundedImageWidget cover;
        private final double likeSize = SPlayerStyle.px(28);
        private double titleRight;
        private double titleCenterY;

        private TrackText(RoundedImageWidget cover) {
            this.cover = cover;
            this.setClickable(false);
        }

        double titleRight() {
            return this.titleRight;
        }

        double titleCenterY() {
            return this.titleCenterY;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            ControlsBar bar = ControlsBar.this;
            double left = this.cover.getRelativeX() + this.cover.getWidth() + SPlayerStyle.px(12);
            double limit = Math.max(0.0, bar.transportLeft - SPlayerStyle.px(24) - left);
            this.setBounds(left, 0, limit, bar.getHeight());
            float alpha = this.getAlpha() * selectionMotion.contentAlpha();
            double centerY = bar.getHeight() * .5;
            CFontRenderer titleFont = SPlayerStyle.textBase(true);
            CFontRenderer subFont = SPlayerStyle.textSm(false);
            boolean empty = presentation.displayTrack == null;
            String title = empty ? EMPTY_TITLE : presentation.title;
            String sub;
            if (empty) sub = EMPTY_SUBTITLE;
            else if (presentation.waitingForResume) sub = "已暂停 · 点击播放继续切歌";
            else if (presentation.preparing) sub = "准备播放 · " + presentation.artists + " · 原曲继续播放";
            else if (playback.clock() != null && playback.clock().player != null
                    && playback.clock().player.waitingForNetwork()) sub = "缓冲中 · " + presentation.artists;
            else sub = presentation.album.isEmpty() ? presentation.artists
                    : presentation.artists + " - " + presentation.album;
            // 歌名右侧给喜欢键让位（支持时）。「⋮」已挪到右段工具条，不再占歌名旁边的宽度。
            double likeReserve = barCanLike() ? SPlayerStyle.px(32) : 0;
            double titleWidth = Math.min(titleFont.getStringWidthD(title), Math.max(0.0, limit - likeReserve));
            motion.title.update(title);
            motion.detail.update(sub);
            double offset = SPlayerStyle.px(8) * motion.title.lift();
            this.titleCenterY = centerY - SPlayerStyle.px(10) + offset;
            this.titleRight = left + titleWidth;
            // 歌名先测量，本帧的喜欢键随同一条基线移动。
            face.like.setBounds(titleRight() + SPlayerStyle.px(2), titleCenterY() - likeSize * .5, likeSize, likeSize);
            face.like.setAlpha(selectionMotion.contentAlpha() * motion.title.incoming());
            double base = getY() + centerY;
            drawLine(motion.title, titleFont, title, base - SPlayerStyle.px(10), limit - likeReserve,
                    SPlayerStyle.onSurface(), alpha);
            drawLine(motion.detail, subFont, sub, base + SPlayerStyle.px(11), limit,
                    presentation.preparing ? SPlayerStyle.primary() : SPlayerStyle.onSurfaceVariant(), alpha);
        }

        private void drawLine(PlaybackBarMotion.Line line, CFontRenderer font, String value, double y,
                              double budget, int ink, float alpha) {
            if (budget <= 0) return;
            float old = line.outgoing();
            if (old > 0 && line.previous != null) {
                SPlayerStyle.text(font, line.previous, getX(), y - SPlayerStyle.px(7) * (1 - old), budget,
                        SPlayerStyle.a(ink, old, getAlpha()));
            }
            SPlayerStyle.text(font, value, getX(), y + SPlayerStyle.px(8) * line.lift(), budget,
                    SPlayerStyle.a(ink, line.incoming(), alpha));
        }
    }

    /**
     * 「02:55 / 03:43」时间标签（SPlayer {@code PlayerTimeInfo}）：{@code text-xs text-on-surface-variant
     * tabular-nums}，悬停一块 {@code bg-on-surface/8} 的圆角底。直播显示已收听时长 + 主色 LIVE。
     */
    private final class TimeChip extends AbstractWidget<TimeChip> {
        private float hover;
        private int lastSecond = -1;
        private int lastDuration = -1;
        private String label = "";
        private boolean live;

        private TimeChip() {
            this.setClickable(false);
        }

        private void updateLabel() {
            live = playback.live();
            int duration = presentation.preparing ? -2 : live ? -1 : Math.max(0, (int) (playback.durationMs() / 1000));
            boolean dragging = progressStrip != null && progressStrip.pressed && playback.continues(progressStrip.pressFrame);
            double pointer = dragging ? playback.fractionAt(pointerX - ControlsBar.this.getX(), ControlsBar.this.getWidth()) : 0;
            int second = dragging ? (int) (pointer * playback.durationMs() / 1000)
                    : live || duration > 0 ? (int) (playback.positionMs() / 1000) : 0;
            if (duration != lastDuration || second != lastSecond) {
                lastDuration = duration;
                lastSecond = second;
                label = presentation.preparing ? "准备中" : live ? PlaybackBarFrame.formatSeconds(second) + " · LIVE"
                        : PlaybackBarFrame.formatSeconds(second) + " / " + PlaybackBarFrame.formatSeconds(Math.max(0, duration));
            }
        }

        double preferredWidth() {
            updateLabel();
            return SPlayerStyle.textXs(false).getStringWidthD(label) + SPlayerStyle.px(12);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            this.hover = SPlayerStyle.approach(this.hover,
                    this.isHovered(mouseX, mouseY, getX(), getY(), getWidth(), getHeight()) ? 1f : 0f);
            float alpha = this.getAlpha();
            if (this.hover > 0f) {
                SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), SPlayerStyle.RADIUS_MD,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .08 * this.hover, alpha));
            }
            SPlayerStyle.text(SPlayerStyle.textXs(false), label, getX() + SPlayerStyle.px(6),
                    getY() + getHeight() * .5, 0,
                    SPlayerStyle.a(live || progressStrip.pressed ? SPlayerStyle.primary() : SPlayerStyle.onSurfaceVariant(), 1.0, alpha));
        }
    }

    /** 参考 SPlayer 的 {@code STag tiny primary soft}：速度非 1 时在时间下方的可点小标签。 */
    private final class SpeedChip extends AbstractWidget<SpeedChip> {
        private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();

        private SpeedChip() {
            useClickBounds();
            this.setShouldOverrideMouseCursor(true);
            this.setTooltip("调整播放速度");
            this.onPrimaryClick(() -> {
                feedback.click();
                NCMScreen.getInstance().openPlaybackSpeed();
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            feedback.update(testHovered(mouseX, mouseY));
            float alpha = this.getAlpha();
            CFontRenderer font = SPlayerStyle.textXs(false);
            String text = PlaybackSpeedMath.formatTag(PlaybackSpeed.speed());
            double inset = SPlayerStyle.px(1.2) * feedback.press();
            SPlayerStyle.fill(getX() + inset, getY() + inset, getWidth() - 2 * inset,
                    SPlayerStyle.px(16) - 2 * inset, SPlayerStyle.px(6),
                    SPlayerStyle.a(SPlayerStyle.primary(), .15 + .10 * feedback.hover() + .12 * feedback.press(), alpha));
            SPlayerStyle.textCentered(font, text, getX(), getY() + SPlayerStyle.px(8), getWidth(),
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
        }
    }

    /**
     * 音质标签（SPlayer {@code QualityControl}）：{@code px-2 py-1 rounded-md border text-xs}，
     * 边框 {@code border-on-surface-variant/30}，悬停 /60。点开向上的单列音质菜单。
     */
    private final class QualityChip extends AbstractWidget<QualityChip> {
        private final ActionFeedback changed = new ActionFeedback();
        private String lastLabel;
        private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();

        private QualityChip() {
            useClickBounds();
            this.setShouldOverrideMouseCursor(true);
        }

        private String text() {
            return formatQuality(CloudMusic.quality);
        }

        double preferredWidth() {
            return Math.max(SPlayerStyle.px(52), SPlayerStyle.textXs(true).getStringWidthD(this.text()) + SPlayerStyle.px(29));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            feedback.update(testHovered(mouseX, mouseY) || qualityMenuOpen);
            float alpha = this.getAlpha();
            int variant = SPlayerStyle.mix(SPlayerStyle.onSurfaceVariant(), SPlayerStyle.primary(), feedback.hover());
            double inset = SPlayerStyle.px(1.2) * feedback.press();
            SPlayerStyle.stroke(getX() + inset, getY() + inset, getWidth() - 2 * inset,
                    getHeight() - 2 * inset, SPlayerStyle.RADIUS_MD, SPlayerStyle.px(1 + .4 * feedback.hover()),
                    SPlayerStyle.a(variant, .30 + .42 * feedback.hover(), alpha));
            CFontRenderer font = SPlayerStyle.textXs(true);
            String label = text();
            if (lastLabel != null && !lastLabel.equals(label)) changed.click();
            lastLabel = label;
            changed.update(false);
            double cy = getY() + getHeight() * .5;
            double arrowX = getX() + getWidth() - SPlayerStyle.px(10);
            double dy = SPlayerStyle.px(1.6) * (1 - 2 * smoothProgress(qualityMenuAnimation.value()));
            double dx = SPlayerStyle.px(3.2);
            int ink = SPlayerStyle.a(variant, 1, alpha);
            SPlayerStyle.textCentered(font, label, getX(), cy - SPlayerStyle.px(1.5) * changed.press(),
                    getWidth() - SPlayerStyle.px(12), ink);
            SPlayerStyle.line(arrowX - dx, cy + dy, arrowX, cy - dy, SPlayerStyle.px(1.4), ink);
            SPlayerStyle.line(arrowX, cy - dy, arrowX + dx, cy + dy, SPlayerStyle.px(1.4), ink);
        }
    }

    /**
     * 顶边进度条（SPlayer 播放栏的 {@code SSlider}：贴在播放栏上沿、垂直居中于那条边，
     * {@code track-height 3}、悬停才出 12px 的拇指，带时间气泡）。
     *
     * <p>点按即跳转；按住拖动时拇指跟手、松手才跳（SPlayer 的 {@code @drag-end}），拖动过程不
     * 反复 seek 打断音频。命中闸门与旧进度条一致：模态浮层压着、纵向滚动手势、准备新歌时都不响应。</p>
     */
    private final class ProgressStrip extends AbstractWidget<ProgressStrip> {
        private boolean pressed;
        private PlaybackBarFrame pressFrame;
        private float dragLevel;
        private long committedAt;
        private double committedFraction;
        private double dragStart;
        private boolean confirming;
        /**
         * 上一帧左键是否处于按下态：初值置 {@code true}，仅在松开后的新按下沿（{@code leftDown && !prevLeftDown}）
         * 才允许起拖，避免点遮罩关闭模态浮层或从外部按住滑入进度条时把残留左键误吃成 seek。
         */
        private boolean prevLeftDown = true;
        private double dragFraction;
        private Music previewTrack;
        private double previewFraction;
        private int previewSecond = -1;
        private String previewLabel;
        private float hover;

        /** 进度条命中带压在内容区下沿上：那里的点击是给进度条的（跳转走每帧轮询）。 */
        boolean covers(double mouseX, double mouseY) {
            return !presentation.preparing && this.isHovered(mouseX, mouseY, getX(), getY(), getWidth(), getHeight());
        }

        private boolean dragBlocked(double x, double y) {
            return inputBlocked || NCMScreen.getInstance().isModalOverlayActive()
                    || TouchGestures.get().isVerticalDrag() || menuOpen()
                    || (!pressed && volumePopover != null && (volumePopover.engaged() || volumePopover.covers(x, y)));
        }

        private ProgressStrip() {
            this.setShouldOverrideMouseCursor(true);
        }

        private void cancelPress() {
            pressed = false;
            pressFrame = null;
            prevLeftDown = true;
            hover = dragLevel = 0f;
            confirming = false;
            previewTrack = null;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            ControlsBar bar = ControlsBar.this;
            // 命中带：边线以上只伸 4（压着内容区的那半截越窄越好），以下 7。
            this.setBounds(0, -SPlayerStyle.px(4), bar.getWidth(), SPlayerStyle.px(11));
            float alpha = this.getAlpha();
            double x = this.getX();
            double width = this.getWidth();
            double lineY = bar.getY();
            double track = SPlayerStyle.px(3);
            int onSurface = SPlayerStyle.onSurface();
            int primary = SPlayerStyle.primary();

            boolean hovered = this.testHovered(mouseX, mouseY);
            boolean leftDown = Mouse.isButtonDown(0);
            boolean pressEdge = leftDown && !this.prevLeftDown;
            this.prevLeftDown = leftDown;

            if (presentation.preparing) {
                cancelPress();
                SPlayerStyle.fill(x, lineY - track * .5, width, track, track * .5, SPlayerStyle.a(onSurface, .12, alpha));
                // 不把旧歌的 01:14 显示成新歌进度，也不让点击这根等待轨去 seek 旧歌。
                double travel = .5 - .5 * Math.cos(selectionMotion.travel() * Math.PI * 2);
                double span = width * .24;
                int waitingColor = SPlayerStyle.a(primary, .8, alpha);
                if (!CompositionPlayback.loading(x, lineY, width, track, track * .5, span,
                        waitingColor, selectionMotion.travel(), 1.35)) {
                    SPlayerStyle.fill(x + (width - span) * travel, lineY - track * .5, span, track, track * .5,
                            waitingColor);
                }
                return;
            }

            float total = (float) playback.durationMs();
            boolean seekable = playback.seekable();
            double pointer = playback.fractionAt(mouseX - x, width);
            boolean releasedPreview = false;
            boolean blocked = dragBlocked(mouseX, mouseY);
            if (blocked || !seekable || (this.pressed && !playback.continues(pressFrame))) {
                // 模态浮层（歌词选词、建单、导入等）压在界面上时这一帧的鼠标状态不属于播放条：
                // 点遮罩的那一下会同时落在这里，把底下的进度条当成拖到起点 seek 到 0。
                cancelPress();
                this.prevLeftDown = leftDown;
            } else if (leftDown) {
                if (!this.pressed && pressEdge && hovered && seekable) {
                    this.pressed = true;
                    pressFrame = playback;
                    confirming = false;
                    dragStart = Math.max(0, Math.min(1, playback.positionMs() / (double) total));
                }
                if (this.pressed) this.dragFraction = pointer;
            } else if (this.pressed) {
                this.pressed = false;
                this.dragFraction = pointer;
                // 统一走 CloudMusic.seekToMillis()：里面既有一起听房间的拦截，
                // 也负责 seek 后按真实音频时钟对齐歌词与进度。
                releasedPreview = CloudMusic.seekToMillis((float) (this.dragFraction * total), pressFrame.expectedSession());
                if (releasedPreview) {
                    confirming = true;
                    committedAt = SPlayerStyle.frameNanos();
                    committedFraction = dragFraction;
                    previewFraction = dragFraction;
                }
                pressFrame = null;
            }

            if (previewTrack != presentation.displayTrack) {
                this.hover = 0f;
                confirming = false;
            }
            previewTrack = presentation.displayTrack;
            boolean preview = !blocked && seekable && (hovered || this.pressed);
            if (preview) this.previewFraction = pointer;
            this.hover = SPlayerStyle.approach(this.hover, preview ? 1f : 0f);
            dragLevel = SPlayerStyle.approach(dragLevel, pressed ? 1 : 0);
            track += SPlayerStyle.px(2 * hover + 1.6 * dragLevel);
            // 显示不过音频时钟闸：恢复态（上次会话的快照）没有可操作的时钟，但冻结的进度照样要画出来；
            // 只有「能不能拖」才问时钟。
            double position = total > 0f ? playback.positionMs() / total : 0.0;
            // A successful release has committed a newer position than this frame's clock.
            if (releasedPreview) position = this.dragFraction;
            double fraction = this.pressed ? this.dragFraction : Math.max(0.0, Math.min(1.0, position));
            SPlayerStyle.fill(x, lineY - track * .5, width, track, 0, SPlayerStyle.a(onSurface, .12, alpha));
            if (total > 0 && playback.clock() != null && playback.clock().player != null) {
                double buffered = Math.min(1.0, playback.clock().player.bufferedPrefixMillis() / (double) total);
                if (buffered > fraction) {
                    SPlayerStyle.fill(x, lineY - track * .5, width * buffered, track, 0,
                            SPlayerStyle.a(onSurface, .18, alpha));
                }
            }
            boolean animated = seekable && !this.pressed && !releasedPreview
                    && CompositionPlayback.controls(playback.clock(), x, lineY, width, SPlayerStyle.px(3),
                    SPlayerStyle.px(2), SPlayerStyle.px(6), SPlayerStyle.a(primary, 1.0, alpha), this.hover, preview);
            if (!animated && fraction > 0) {
                SPlayerStyle.fill(x, lineY - track * .5, width * fraction, track, 0, SPlayerStyle.a(primary, 1.0, alpha));
            }
            // automix 的接缝画在这条进度条上（记号本身不可点）。
            drawAutomixCue(x, lineY - track * .5, width, track,
                    seekable ? position : -1.0);

            drawPreview(x, lineY, width, track, fraction, pointer, total, preview, seekable, animated, primary, onSurface, alpha);
        }

        private void drawPreview(double x, double lineY, double width, double track, double fraction,
                                 double pointer, float total, boolean preview, boolean seekable, boolean animated,
                                 int primary, int onSurface, float alpha) {
            if (confirming) {
                float release = PlaybackBarMotion.smooth((SPlayerStyle.frameNanos() - committedAt) / 1e6, 0, 320);
                double radius = SPlayerStyle.px(6 + 10 * release);
                SPlayerStyle.stroke(x + width * committedFraction - radius, lineY - radius,
                        radius * 2, radius * 2, radius, SPlayerStyle.px(1.7 - release),
                        SPlayerStyle.a(primary, .65 * (1 - release), alpha));
                if (release == 1) confirming = false;
            }
            if (this.hover > 0f && seekable) {
                if (pressed) {
                    // 保留起拖位置作为参照，拖动不改写时钟。
                    double start = x + width * dragStart;
                    SPlayerStyle.circle(start, lineY, SPlayerStyle.px(4), SPlayerStyle.a(primary, dragLevel, alpha));
                    SPlayerStyle.circle(start, lineY, SPlayerStyle.px(2), SPlayerStyle.a(SPlayerStyle.bright(), dragLevel, alpha));
                } else if (preview && Math.abs(pointer - fraction) * width > SPlayerStyle.px(10)) {
                    double markerX = x + width * pointer;
                    int interval = pointer > fraction ? primary : SPlayerStyle.onPrimary();
                    SPlayerStyle.fill(x + width * Math.min(fraction, pointer), lineY - track * .5,
                            width * Math.abs(pointer - fraction), track, 0, SPlayerStyle.a(interval, .26 * hover, alpha));
                    SPlayerStyle.circle(markerX, lineY, SPlayerStyle.px(3.5), SPlayerStyle.a(primary, .72 * hover, alpha));
                }
                double thumb = SPlayerStyle.px(12) * (.6 + .4 * this.hover);
                double thumbX = x + width * fraction;
                if (!animated) {
                    if (dragLevel > 0) {
                        SPlayerStyle.circle(thumbX, lineY, thumb * (.62 + .52 * dragLevel),
                                SPlayerStyle.a(primary, .20 * dragLevel * hover, alpha));
                    }
                    SPlayerStyle.circle(thumbX, lineY, thumb * (.5 + .09 * dragLevel),
                            SPlayerStyle.a(primary, this.hover, alpha));
                    if (dragLevel > 0) SPlayerStyle.circle(thumbX, lineY, thumb * .24 * dragLevel,
                            SPlayerStyle.a(SPlayerStyle.onPrimary(), dragLevel * hover, alpha));
                }
                drawBubble(lineY, x, width, total, primary, onSurface, alpha);
            }
        }

        private void drawBubble(double lineY, double x, double width, float total, int primary, int onSurface, float alpha) {
            double bubbleFraction = this.previewFraction;
            float previewMs = (float) (bubbleFraction * total);
            int second = (int) (previewMs / 1000);
            if (second != this.previewSecond) {
                this.previewSecond = second;
                this.previewLabel = PlaybackBarFrame.formatSeconds(second);
            }
            String label = this.previewLabel;
            CFontRenderer font = SPlayerStyle.textXs(true);
            double bubbleWidth = font.getStringWidthD(label) + SPlayerStyle.px(16);
            double bubbleHeight = SPlayerStyle.px(22 + 3 * dragLevel);
            double bubbleX = Math.max(x, Math.min(x + width - bubbleWidth, x + width * bubbleFraction - bubbleWidth * .5));
            double bubbleY = lineY - SPlayerStyle.px(7 + 3 * this.hover + 4 * dragLevel) - bubbleHeight;
            SPlayerStyle.fill(bubbleX, bubbleY + SPlayerStyle.px(2), bubbleWidth, bubbleHeight,
                    SPlayerStyle.RADIUS_LG, SPlayerStyle.a(0, .13 * hover, alpha));
            SPlayerStyle.fill(bubbleX, bubbleY, bubbleWidth, bubbleHeight, SPlayerStyle.RADIUS_LG,
                    SPlayerStyle.a(SPlayerStyle.bright(), this.hover, alpha));
            if (dragLevel > 0) {
                SPlayerStyle.stroke(bubbleX, bubbleY, bubbleWidth, bubbleHeight, SPlayerStyle.RADIUS_LG,
                        SPlayerStyle.px(1), SPlayerStyle.a(primary, .65 * dragLevel * hover, alpha));
            }
            SPlayerStyle.text(font, label, bubbleX + SPlayerStyle.px(8), bubbleY + bubbleHeight * .5, 0,
                    SPlayerStyle.a(onSurface, this.hover, alpha));
        }
    }

    /**
     * 推进音质菜单的展开/收起。挂在播放栏自己的每帧回调上：标签在窄面板下会被隐藏，
     * 被隐藏的控件不再执行回调，动画挂在它身上就会停在半路。
     */
    private void advanceQualityMenu() {
        qualityMenuAnimation.update(qualityMenuOpen, SPlayerStyle.frameNanos(), SheetClock.speed());
        // 隐藏状态只在这里统一维护：被隐藏的组件不再执行自己的回调，没法自己复活。
        boolean menuVisible = isQualityMenuVisible();
        if (qualityMenuBackground != null) qualityMenuBackground.setHidden(!menuVisible);
        if (qualityPage != null) qualityPage.setHidden(!menuVisible);
        if (menuVisible) {
            qualityPageReveal = QualityMenuStyle.pageAmount(
                    qualityFlip.update(extendedQuality, SPlayerStyle.frameNanos(), SheetClock.speed()));
            qualityChoice.update(false);
        }
        if (qualityOptions != null) {
            for (RoundedRectWidget menuOption : qualityOptions) {
                if (menuOption != null) menuOption.setHidden(!menuVisible);
            }
        }
    }

    /**
     * 音质菜单：从音质标签向上长出的一块 {@code bg-surface-bright} 小板（SPlayer {@code SPopselect}），
     * 单列五档，名称、短码和选中标记分别对齐，窄屏回退到完整标签。
     * 探到「这一首没有这一档」时淡下去。
     */
    private void buildQualityMenu(QualityChip qualitySelector) {
        final Quality[] selectableQualities = MENU_QUALITIES;
        final int qualityRows = selectableQualities.length;
        // 整块菜单一个宽度：取最宽的一行，再和 SPopselect 的 minWidth 比一下。
        double widestRow = 0.0;
        for (Quality quality : Quality.values()) {
            widestRow = Math.max(widestRow, qualityRowWidth(menuQualityLabel(quality)));
        }
        widestRow = Math.max(widestRow, SPlayerStyle.textXs(false).getStringWidthD("下次播放生效")
                + QUALITY_HEADER_PAD_X * 2 + SPlayerStyle.px(56));
        final double menuWidth = Math.max(QUALITY_MENU_MIN_WIDTH, QUALITY_MENU_PADDING * 2.0 + widestRow);
        final double menuHeight = QUALITY_HEADER_HEIGHT + QUALITY_MENU_PADDING * 2.0
                + qualityRows * QUALITY_OPTION_HEIGHT;

        buildQualityBackground(qualitySelector, menuWidth, menuHeight);
        buildQualityPage();
        buildQualityOptions(qualitySelector, menuWidth, selectableQualities);
    }

    private void buildQualityBackground(QualityChip qualitySelector, double menuWidth, double menuHeight) {
        // 菜单声明在所有控件之后，因此它在底栏之上渲染并命中测试。它向上增长，因此从不覆盖紧凑控件。
        qualityMenuBackground = new RoundedRectWidget() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                if (getAlpha() <= .001f) return;
                Canvas canvas = SkijaGfx.canvas();
                if (canvas != null) {
                    canvas.drawRRect(RRect.makeXYWH((float) getX(), (float) (getY() + SPlayerStyle.px(4)),
                            (float) getWidth(), (float) getHeight(), (float) SPlayerStyle.RADIUS_XL),
                            SkijaGfx.fillBlurred(SPlayerStyle.a(0, .20, getAlpha()), (float) SPlayerStyle.px(9)));
                }
                super.onRender(mouseX, mouseY);
                SPlayerStyle.stroke(getX(), getY(), getWidth(), getHeight(), SPlayerStyle.RADIUS_XL, SPlayerStyle.px(1),
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .08, this.getAlpha()));
                // 标题随面板上沿移动，按钮采用同一组几何。
                if (qualityHeaderReveal > 0) drawQualityHeader();
            }
        };
        this.addChild(qualityMenuBackground);
        qualityMenuBackground
                .setClickable(false)
                .setHidden(true)
                // 那圈「音质」选项是从标签里长出来的一块小玻璃：玻璃主题下它背后就是这一帧采进来的画面，
                // 所以贴真背景 + 薄折射 + 边光；非玻璃主题下就是 SPlayer 的 surfaceBright 实心浮层。
                .setGlassPlate(GlassLook.Surface.PLAYER)
                .setBeforeRenderCallback(() -> {
                    // 底边固定贴在标签上方，只有上边沿随进度向上展开，看起来是从标签里长出来的。
                    double progress = smoothProgress(qualityMenuAnimation.value());
                    double bottom = qualitySelector.getRelativeY() - SPlayerStyle.px(8);
                    double room = ControlsBar.this.getY() + bottom - SPlayerStyle.px(8);
                    qualityRowHeight = QualityMenuStyle.rowHeight(room, QUALITY_HEADER_HEIGHT,
                            QUALITY_MENU_PADDING, QUALITY_OPTION_HEIGHT, MENU_QUALITIES.length);
                    double full = menuHeight - (QUALITY_OPTION_HEIGHT - qualityRowHeight) * MENU_QUALITIES.length;
                    double visibleHeight = full - SPlayerStyle.px(18) * (1 - progress);
                    double width = Math.min(menuWidth, Math.max(1, ControlsBar.this.getWidth() - 8));
                    qualityHeaderReveal = PlaybackBarMotion.smooth(qualityMenuAnimation.value(), .12, .85);
                    qualityMenuBackground
                            .setBounds(width, visibleHeight)
                            .setPosition(Math.max(4.0, qualitySelector.getRelativeX()
                                    + qualitySelector.getWidth() - menuWidth), bottom - visibleHeight)
                            .setRadius(SPlayerStyle.RADIUS_XL)
                            .setColor(SPlayerStyle.bright())
                            // 底色压薄，让玻璃主题下贴上去的糊背景透出来（非玻璃主题 washAlpha 就是 1）。
                            .setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f))
                            .setAlpha((float) progress);
                });

    }

    private void buildQualityPage() {
        qualityPage = new SPlayerButton(() -> extendedQuality ? SPlayerIcons.CHEVRON_LEFT : SPlayerIcons.CHEVRON_RIGHT,
                () -> extendedQuality ? "常用" : "更多", SPlayerButton.Variant.TERTIARY)
                .iconSize(SPlayerStyle.px(13))
                .font(SPlayerStyle.textXs(true)).primaryTint(true);
        qualityPage.disabled(() -> !qualityMenuOpen || qualityHeaderReveal < .8f);
        qualityPage.setHidden(true);
        qualityPage.setTooltip(() -> extendedQuality ? "常用音质" : "高清环绕、沉浸音质和母带");
        qualityPage.setBeforeRenderCallback(() -> {
            double width = SPlayerStyle.px(62);
            double height = SPlayerStyle.px(28);
            qualityPage.setBounds(qualityMenuBackground.getRelativeX() + qualityMenuBackground.getWidth() - width - QUALITY_HEADER_PAD_X,
                    qualityMenuBackground.getRelativeY() + (QUALITY_HEADER_HEIGHT - height) * .5, width, height);
            qualityPage.setAlpha(qualityHeaderReveal * qualityMenuBackground.getWidgetAlpha());
        });
        qualityPage.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            extendedQuality = !extendedQuality;
            touchedQuality = -1;
            qualityChoice.reset();
            return true;
        });
        this.addChild(qualityPage);
    }

    private void buildQualityOptions(QualityChip qualitySelector, double menuWidth, Quality[] selectableQualities) {
        qualityOptions = new RoundedRectWidget[selectableQualities.length];
        float[] hover = new float[selectableQualities.length];
        for (int index = 0; index < selectableQualities.length; index++) {
            buildQualityOption(qualitySelector, menuWidth, hover, index);
        }
    }

    private void buildQualityOption(QualityChip qualitySelector, double menuWidth, float[] hover, int optionRow) {
        final int qualityRows = hover.length;
        RoundedRectWidget qualityOption = new RoundedRectWidget() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                Quality option = qualityAt(optionRow);
                boolean selected = option == (CloudMusic.quality == null ? Quality.LOSSLESS : CloudMusic.quality);
                boolean unavailable = isQualityUnavailable(option);
                float alpha = this.getAlpha();
                if (alpha <= .001f) return;
                super.onRender(mouseX, mouseY);
                int ink = selected && !unavailable ? SPlayerStyle.primary()
                        : SPlayerStyle.mix(SPlayerStyle.onSurface(), SPlayerStyle.primary(), .75 * hover[optionRow]);
                float inkAlpha = unavailable ? .38f : 1f;
                double press = touchedQuality == optionRow ? qualityChoice.press() : 0;
                double shift = (qualityFlip.value() < .5 ? -1 : 1) * (1 - qualityPageReveal);
                double dx = SPlayerStyle.px(2 * hover[optionRow] + 6 * shift - 2 * press);
                if (rejectedQuality && touchedQuality == optionRow) dx += SPlayerStyle.px(3 * qualityChoice.rebound());
                double centerY = getY() + getHeight() * .5;
                double left = getX() + QUALITY_ROW_INSET + dx;
                double right = getX() + getWidth() - QUALITY_CHECK_RIGHT - SPlayerStyle.px(16);
                if (getWidth() < SPlayerStyle.px(199)) {
                    SPlayerStyle.text(SPlayerStyle.textSm(false), menuQualityLabel(option), left, centerY,
                            Math.max(1, right - left), SPlayerStyle.a(ink, inkAlpha, alpha));
                } else {
                    QualityMenuStyle.row(option, left, right, centerY, ink, alpha, selected, unavailable, hover[optionRow]);
                }
                if (selected) {
                    // SelectItemIndicator：absolute right-2，size-3.5，text-primary。
                    SPlayerIcons.draw(SPlayerIcons.CHECK, getX() + getWidth() - QUALITY_CHECK_RIGHT, centerY,
                            QUALITY_CHECK_SIZE * (.8 + .2 * qualityPageReveal + .12 * hover[optionRow] + .24 * press),
                            SPlayerStyle.a(SPlayerStyle.primary(), inkAlpha, alpha));
                }
            }
        };
        qualityOption.useClickBounds();
        qualityOptions[optionRow] = qualityOption;
        this.addChild(qualityOption);
        qualityOption
                .setShouldOverrideMouseCursor(true)
                .setHidden(true)
                .setBeforeRenderCallback(() -> {
                    double optionHeight = qualityRowHeight;
                    // 与背景共用同一条固定底边，所以展开过程里选项不会整体滑动，只是逐行露出来。
                    double bottom = qualitySelector.getRelativeY() - SPlayerStyle.px(8);
                    double slotY = bottom - QUALITY_MENU_PADDING - (qualityRows - optionRow) * optionHeight;
                    double delay = .065 * (qualityRows - optionRow - 1);
                    float shown = PlaybackBarMotion.smooth(qualityMenuAnimation.value(), delay, delay + .71);
                    double reveal = qualityPageReveal * shown;
                    slotY += SPlayerStyle.px(5) * (1 - shown);
                    double slotX = qualityMenuBackground.getRelativeX() + QUALITY_MENU_PADDING;
                    Quality option = qualityAt(optionRow);
                    boolean unavailable = isQualityUnavailable(option);
                    hover[optionRow] = unavailable || reveal <= 0 ? 0f
                            : SPlayerStyle.approach(hover[optionRow],
                                    qualityMenuOpen && qualityOption.isHovering() ? 1f : 0f);
                    qualityOption
                            .setBounds(Math.min(menuWidth, qualityMenuBackground.getWidth()) - QUALITY_MENU_PADDING * 2.0, optionHeight)
                            .setPosition(slotX, slotY)
                            .setRadius(SPlayerStyle.RADIUS_MD)
                            // 选项排在菜单那块玻璃<em>里面</em>，不能再各自去贴一遍真背景：
                            // 那样每格透的是比周围更清楚的画面。所以走 RIM —— 只上那一圈边缘光。
                            .setGlassRim(GlassLook.Surface.PLAYER)
                            // SPopselect：只有悬停有底色（on-surface/8），选中项不铺底、靠文字主色和对勾表示。
                            .setFillAlpha(.08f * hover[optionRow])
                            .setColor(SPlayerStyle.onSurface())
                            .setAlpha((float) reveal);
                    // 收起动画期间不再接受点击，避免"已经看不清"的选项还能被误中。
                    qualityOption.setClickable(qualityMenuOpen && reveal > .35
                            && (qualityFlip.value() >= .5) == extendedQuality);
                })
                .setOnClickCallback((relativeX, doubleY, mouseButton) -> {
                    if (mouseButton != 0) return true;
                    if ((qualityFlip.value() >= .5) != extendedQuality) return true;
                    Quality option = qualityAt(optionRow);
                    touchedQuality = optionRow;
                    qualityChoice.click();
                    rejectedQuality = isQualityUnavailable(option);
                    if (rejectedQuality) {
                        // 不切、也不关菜单：用户多半是怀疑这一档被吞了，留在看得见的位置上
                        // 并说清楚原因，比换一个「看起来没反应」的界面有用得多。
                        DownloadDynamicIsland.showPlaybackQuality("这首歌没有「" + formatQuality(option) + "」",
                                "酷狗没有给这一档，换一档或换一首");
                        return true;
                    }
                    CloudMusic.quality = option;
                    NCMPlayerConfig.setAudioQuality(option);
                    // 收起同样走动画，弹出层由 isQualityMenuVisible() 保留到播完。
                    qualityMenuOpen = false;
                    DownloadDynamicIsland.showPlaybackQuality("已切换 " + formatQuality(option), "下次播放生效");
                    return true;
                });
    }

    private static String formatQuality(Quality quality) {
        // 档位短名与播放条那枚音质标签共用 Quality.displayNameOf(quality)：两处各写一套词，
        // 用户就会看到「我选的是极高、标签上却写着 EXHIGH」这种对不上的说法。
        return Quality.displayNameOf(quality);
    }

}
