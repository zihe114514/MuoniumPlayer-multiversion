package com.muoniumplayer.ui.player.panels;

import com.muoniumplayer.ui.components.motion.WidgetFeedback;
import com.muoniumplayer.ui.components.motion.ReversibleProgress;
import com.muoniumplayer.api.services.SharedConstants;
import com.muoniumplayer.render.assets.FontManager;
import com.muoniumplayer.player.CloudMusic;
import com.muoniumplayer.player.HeartModeManager;
import com.muoniumplayer.player.model.PlayList;
import com.muoniumplayer.render.DesktopFeedback;
import com.muoniumplayer.render.FoliaLucideIcons;
import com.muoniumplayer.render.FontelloIcons;
import com.muoniumplayer.render.MusicBrandIcons;
import com.muoniumplayer.render.SPlayerIcons;
import com.muoniumplayer.render.TextureManager;
import com.muoniumplayer.render.font.CFontRenderer;
import com.muoniumplayer.ui.components.container.Panel;
import com.muoniumplayer.ui.components.widgets.LabelWidget;
import com.muoniumplayer.ui.components.widgets.RoundedImageWidget;
import com.muoniumplayer.ui.components.widgets.ThemedTextureIconWidget;
import com.muoniumplayer.ui.player.PlayerScreen;
import com.muoniumplayer.ui.player.SPlayerStyle;
import com.muoniumplayer.util.Location;
import lombok.Getter;
import lombok.Setter;

import java.util.function.Supplier;

/**
 * 侧栏的一行（SPlayer {@code SMenu} 菜单项）。
 *
 * <p>外观：{@code h-10.5 px-3 gap-3 rounded-lg text-sm}，静止 {@code text-on-surface/80}、
 * 悬停 {@code bg-on-surface/5}；选中态文字与图标变主色，底色与左侧竖条由侧栏共享的那一条
 * 高亮（{@link NavigateBar#layoutSelectionIndicator}）画，切换时才能滑过去。歌单行带封面时是
 * {@code h-13}，图标位换成 {@code size-9 rounded-md} 的封面。</p>
 */
final class PlaylistItem extends Panel {

    private final Supplier<String> label;
    Runnable onClick;

    @Getter
    @Setter
    private boolean selected;

    @Getter
    @Setter
    private PlayList playlist;

    /** 退场时要钉住的那一格（上一次渲染留下的绝对 y），见 {@link SidebarTransitions#retireRows}。 */
    private double retireAbsY;
    private float retireAlpha;
    /** 退场进度（0 = 还在原位画满，1 = 已经让开）：淡出与左移共用这一条，见 {@link SidebarTransitions#advanceRetiringRows}。 */
    private double retireOut;

    /**
     * 可选的右键（副键）动作。默认不设置时右键沿用旧行为——被吞掉、什么都不做。
     * 目前只由「导入的汽水歌单」条目用来移除本地引用。
     */
    @Getter
    @Setter
    private Runnable onSecondaryClick;

    /** 行尾带一颗心动模式按钮（只给「我喜欢的音乐」那一行）；点亮 = 心动模式进行中。 */
    private boolean heartModeTrailing;
    private float heartHover;
    private boolean paintedHeart;

    /** 这一行用的 lucide 图标；null = 没有对应的矢量图标，退回原来的字形/贴图图标。 */
    private String splayerIcon;
    /** 「点＋新建」「登录后加载」这类提示行：没有图标，文字压暗一档。 */
    private final boolean hint;
    private float hover;
    private final IconGesture gesture = new IconGesture();
    private IconGesture heartBeat;
    private PlayerEntrance opening;
    private double delay;

    void onOpening(PlayerEntrance entrance, int order) {
        opening = entrance;
        delay = .045 + Math.min(order, 12) * .031;
    }
    private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();
    private boolean coverRequested;

    PlaylistItem(String icon, Supplier<String> label, Runnable onClick) {
        this(icon, FontManager.music18, null, label, onClick);
    }

    PlaylistItem(String icon, CFontRenderer iconFont, Supplier<String> label, Runnable onClick) {
        this(icon, iconFont, null, label, onClick);
    }

    PlaylistItem(Location iconLocation, Supplier<String> label, Runnable onClick) {
        this(null, FontManager.music18, iconLocation, label, onClick);
    }

    static PlaylistItem withLucideIcon(String icon, Supplier<String> label, Runnable onClick) {
        return new PlaylistItem(null, FontManager.music18, null, label, onClick, icon);
    }

    private PlaylistItem(String icon, CFontRenderer iconFont, Location iconLocation,
                         Supplier<String> label, Runnable onClick) {
        this(icon, iconFont, iconLocation, label, onClick, null);
    }

    private PlaylistItem(String icon, CFontRenderer iconFont, Location iconLocation,
                         Supplier<String> label, Runnable onClick,
                         String lucideIcon) {
        this.label = label;
        useClickBounds();
        this.onClick = onClick;
        this.hint = "·".equals(icon);
        this.splayerIcon = splayerIconFor(icon, lucideIcon);
        this.setBeforeRenderCallback(() -> {
            // 列表容器左右各让 px-3：行与 SPlayer 一样不顶到侧栏边。播放器缩放时按实时宽度扣。
            double inset = SPlayerStyle.px(compact() ? 8 : 12);
            this.setBounds(Math.max(1, this.getParentWidth() - inset * 2), this.rowHeight());
            this.setPosition(inset, this.getRelativeY());
        });

        RoundedImageWidget cover = new RoundedImageWidget(
                () -> this.showsCover() ? this.playlist.getCoverLocation() : null, 0, 0, 0, 0);
        cover.fadeIn();
        cover.setLinearFilter(true);
        cover.setClickable(false);
        cover.setBeforeRenderCallback(() -> {
            double size = coverSize();
            cover.setBounds(compact() ? (getWidth() - size) * .5 : SPlayerStyle.px(12), (this.getHeight() - size) * .5, size, size);
            cover.setRadius(SPlayerStyle.RADIUS_MD);
            if (this.showsCover()) this.requestCover();
        });
        this.addChild(cover);

        // 没有对应 lucide 图标的入口（品牌字形、贴图图标）保留原来的图标控件。
        if (this.splayerIcon == null && !this.hint) {
            if (iconLocation != null) {
                ThemedTextureIconWidget textureIcon = new ThemedTextureIconWidget(iconLocation, FontManager.music18,
                        0, 0, 12, 12);
                this.addChild(textureIcon);
                textureIcon.setBeforeRenderCallback(() -> {
                    textureIcon.setHidden(this.showsCover());
                    textureIcon.setColor(this.inkColor());
                    textureIcon.setPosition(iconCenter() - textureIcon.getWidth() * .5,
                            this.getHeight() * .5 - textureIcon.getHeight() * .5);
                });
                textureIcon.setClickable(false);
            } else if (icon != null) {
                LabelWidget glyphIcon = new LabelWidget(icon, iconFont == null ? FontManager.music18 : iconFont);
                this.addChild(glyphIcon);
                glyphIcon.setBeforeRenderCallback(() -> {
                    glyphIcon.setHidden(this.showsCover());
                    glyphIcon.setColor(this.inkColor());
                    glyphIcon.setPosition(iconCenter() - glyphIcon.getWidth() * .5,
                            this.getHeight() * .5 - glyphIcon.getHeight() * .5);
                });
                glyphIcon.setClickable(false);
            }
        }

        this.setOnClickCallback(this::handleClick);
    }

    private boolean handleClick(double relativeX, double relativeY, int mouseButton) {
        // 行尾那颗心动按钮先于整行处理：它不是「打开这张歌单」，点了不该导航。
        if (!compact() && this.heartModeTrailing && mouseButton == 0 && this.inHeartButton(relativeX, relativeY)) {
            this.toggleHeartMode();
            return true;
        }
        if (mouseButton == 0) {
            feedback.click();
            if (splayerIcon != null && !showsCover() && !hint) gesture.fire();
            this.selected = true;

            this.onClick.run();

            PlayerScreen.getInstance().getPlaylistsPanel().playlistPanel.getChildren().stream()
                    .filter(it -> it instanceof PlaylistItem && it != this)
                    .forEach(it -> ((PlaylistItem) it).setSelected(false));
            // 点击可能重建侧栏，失效当前实例的选中缓存。
            PlayerScreen.getInstance().getPlaylistsPanel().invalidateSelectionCache();
        } else if (mouseButton == 1 && this.onSecondaryClick != null) {
            feedback.click();
            this.onSecondaryClick.run();
        }

        return true;
    }

    /** 指定这一行的 lucide 图标（同一个旧字形在不同入口含义不同时用，如「最近播放」）。 */
    PlaylistItem withSPlayerIcon(String lucide) {
        this.splayerIcon = lucide;
        return this;
    }

    /** 给这一行装上心动模式按钮：「我喜欢的音乐」专属（SPlayer {@code renderHeartModeTrailing}）。 */
    PlaylistItem withHeartModeTrailing() {
        this.heartModeTrailing = true;
        return this;
    }

    /** 心动按钮的矩形（行内坐标）：{@code SButton size=26}，贴右缘留 6px。 */
    private double[] heartButton() {
        double size = SPlayerStyle.px(26);
        double left = this.getWidth() - SPlayerStyle.px(6) - size;
        return new double[]{left, (this.getHeight() - size) * .5, size};
    }

    private boolean inHeartButton(double localX, double localY) {
        double[] button = this.heartButton();
        double half = button[2] * .5;
        double dx = localX - (button[0] + half);
        double dy = localY - (button[1] + half);
        return dx * dx + dy * dy <= half * half;
    }

    /** 进入 / 退出心动模式。进行中时按钮点亮，再点一次退出；进入要走一次网络，期间防连点。 */
    private void toggleHeartMode() {
        boolean active = CloudMusic.isHeartModeActive();
        if (!active && HeartModeManager.isRequesting()) return;
        if (heartBeat == null) heartBeat = new IconGesture();
        heartBeat.fire();
        if (active) {
            CloudMusic.exitHeartMode();
            DesktopFeedback.showModelOperationResult("心动模式", "已退出，恢复原来的播放顺序", true);
            return;
        }
        DesktopFeedback.showModelOperationResult("心动模式", "正在根据你的红歌曲目准备推荐…", true);
        HeartModeManager.enterAsync(null, result ->
                DesktopFeedback.showModelOperationResult("心动模式", result.message, result.success));
    }

    /**
     * 旧字形 → SPlayer 用的 lucide 图标。旧侧栏用 music 字体里的字母当图标（A 主页、D 歌单、
     * C 我喜欢），汉字当徽记（台、每、控）。
     */
    private static String splayerIconFor(String glyph, String lucide) {
        if (lucide != null) {
            if (FoliaLucideIcons.ALBUM.equals(lucide)) return SPlayerIcons.DISC;
            if (FoliaLucideIcons.CLOUD_DOWNLOAD.equals(lucide)) return SPlayerIcons.CLOUD;
            return SPlayerIcons.has(lucide) ? lucide : null;
        }
        if (glyph == null) return null;
        switch (glyph) {
            case "A": return SPlayerIcons.HOME;
            case "D": return SPlayerIcons.LIST_MUSIC;
            case "C": return SPlayerIcons.HEART;
            case "台": return SPlayerIcons.PODCAST;
            case "每": return SPlayerIcons.CALENDAR_DAYS;
            case "控": return "cast";
            case "+": return SPlayerIcons.PLUS;
            default: break;
        }
        if (glyph.equals(FontelloIcons.LEADERBOARD)) return SPlayerIcons.TROPHY;
        if (glyph.equals(MusicBrandIcons.PERSONAL_FM)) return SPlayerIcons.RADIO;
        return null;
    }

    /** 歌单行有封面地址时按封面行画（SPlayer 侧栏「显示歌单封面」）。 */
    String labelAt(double x, double y) {
        return !isHidden() && testHovered(x, y) ? label.get() : null;
    }

    private boolean compact() { return getParentWidth() < SPlayerStyle.px(105); }
    private double iconCenter() { return compact() ? getWidth() * .5 : SPlayerStyle.px(22); }
    private double coverSize() { return SPlayerStyle.px(compact() ? 30 : 36); }

    private boolean showsCover() {
        PlayList list = this.playlist;
        return list != null && list.getCoverUrl() != null && !list.getCoverUrl().trim().isEmpty();
    }

    double rowHeight() {
        return this.showsCover() ? SPlayerStyle.NAV_COVER_ROW_HEIGHT : SPlayerStyle.NAV_ROW_HEIGHT;
    }

    boolean hoverActive() {
        return gesture.moving() || (heartBeat != null && heartBeat.moving()) || hover != 0f || heartHover != 0f || feedback.press() != 0;
    }

    boolean idleRow() {
        return activeProgress != null
                && activeProgress.value() == (selected ? 1.0 : 0.0)
                && (!selected || highlightOffset == 0)
                && (!heartModeTrailing || paintedHeart == CloudMusic.isHeartModeActive());
    }

    /** 固定入口没有封面加载。账号和歌单的动态行留给首次可见时处理。 */
    void prepareArtwork() {
        if (playlist != null || hint || splayerIcon == null) return;
        SPlayerIcons.draw(splayerIcon, 16, 16, SPlayerStyle.px(20), -1);
        SPlayerStyle.text(SPlayerStyle.textSm(false), label.get(), 0, 16, 0, inkColor());
    }

    private int inkColor() {
        float t = activeProgress == null ? (selected ? 1f : 0f) : (float) activeProgress.value();
        return this.inkColor(t);
    }

    /** 文字与图标同色：随 activeProgress 在 onSurface/80 与 primary 之间平滑渐变（SMenu.vue duration-250）。 */
    private int inkColor(float activeT) {
        int base = SPlayerStyle.a(SPlayerStyle.onSurface(), this.hint ? .55 : .80, this.getAlpha());
        if (activeT <= .005f) return base;
        int active = SPlayerStyle.a(SPlayerStyle.primary(), 1.0, this.getAlpha());
        return activeT >= .995f ? active : blendArgb(base, active, activeT);
    }

    private static int blendArgb(int c0, int c1, float t) {
        int a0 = (c0 >>> 24) & 0xFF, r0 = (c0 >>> 16) & 0xFF, g0 = (c0 >>> 8) & 0xFF, b0 = c0 & 0xFF;
        int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
        int a = Math.round(a0 + (a1 - a0) * t);
        int r = Math.round(r0 + (r1 - r0) * t);
        int g = Math.round(g0 + (g1 - g0) * t);
        int b = Math.round(b0 + (b1 - b0) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private ReversibleProgress activeProgress;
    private boolean paintedSelection;
    private double highlightOffset;

    private float advanceActiveProgress() {
        if (activeProgress == null) {
            activeProgress = new ReversibleProgress(220.0, 220.0, 64.0);
            activeProgress.jump(selected);
        } else if (selected && !paintedSelection && splayerIcon != null && !hint && !showsCover()
                && !gesture.moving()) {
            gesture.fire();
        }
        paintedSelection = selected;
        return (float) activeProgress.update(selected, SPlayerStyle.frameNanos(), 1);
    }

    /**
     * 封面只请求一次，口径与主页歌单卡片一致（{@code HomePanel} 的封面加载）：同一张封面
     * 落在同一个贴图位置，主页先下过的这里直接复用，反之亦然。
     */
    private void requestCover() {
        if (this.coverRequested) return;
        PlayList list = this.playlist;
        Location location = list.getCoverLocation();
        this.coverRequested = true;
        PlaylistWidget.requestCover(list, location);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        feedback.update(testHovered(mouseX, mouseY));
        this.hover = feedback.hover();
        float activeT = this.advanceActiveProgress();
        float alpha = this.getAlpha();
        double x = this.getX();
        double y = this.getY();
        double width = this.getWidth();
        double height = this.getHeight();
        double centerY = y + height * .5;
        if (this.hover > 0f && activeT < .995f) {
            SPlayerStyle.fill(x, y, width, height, SPlayerStyle.RADIUS_LG,
                    SPlayerStyle.a(SPlayerStyle.onSurface(), .05 * this.hover * (1f - activeT), alpha));
        }
        if (this.selected) {
            double top = y + this.highlightOffset;
            int primary = SPlayerStyle.primary();
            SPlayerStyle.fill(x, top, width, height, SPlayerStyle.RADIUS_LG,
                    SPlayerStyle.a(primary, .10, alpha));
            double inset = Math.min(SPlayerStyle.px(8), height * .3);
            double bar = SPlayerStyle.px(3);
            SPlayerStyle.fill(x, top + inset, bar, Math.max(0, height - inset * 2),
                    bar * .5, SPlayerStyle.a(primary, 1.0, alpha));
        }
        if (feedback.press() > 0) {
            double inset = SPlayerStyle.px(2) * feedback.press();
            SPlayerStyle.fill(x + inset, y + inset, width - inset * 2, height - inset * 2, SPlayerStyle.RADIUS_LG,
                    SPlayerStyle.a(SPlayerStyle.primary(), .13 * feedback.press(), alpha));
        }
        int ink = this.inkColor(activeT);
        double left = compact() ? x + (width - (showsCover() ? coverSize() : SPlayerStyle.px(20))) * .5 : x + SPlayerStyle.px(12);
        double textX;
        if (this.showsCover()) {
            double size = coverSize();
            if (TextureManager.getInstance().getTexture(this.playlist.getCoverLocation()) == null) {
                SPlayerStyle.fill(left, centerY - size * .5, size, size, SPlayerStyle.RADIUS_MD,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .08, alpha));
                SPlayerIcons.draw(SPlayerIcons.LIST_MUSIC, left + size * .5, centerY, size * .45,
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .6, alpha));
            }
            textX = left + size + SPlayerStyle.px(12);
        } else if (this.hint) {
            textX = left;
        } else {
            double iconBox = SPlayerStyle.px(20);
            if (this.splayerIcon != null) {
                float mark = opening == null ? 1 : opening.phase(delay, delay + .41);
                double cx = left + iconBox * .5, cy = centerY + PlayerEntrance.lift(mark);
                double side = iconBox * (.76 + .24 * mark);
                int tint = fadeInk(ink, mark);
                if (SPlayerIcons.HEART.equals(splayerIcon)) {
                    IconParts.likedMusic(gesture, cx, cy, side, tint, activeT, hover, feedback.press());
                } else {
                    gesture.draw(splayerIcon, cx, cy, side, tint, hover, feedback.press());
                }
            }
            textX = left + iconBox + SPlayerStyle.px(12);
        }
        if (compact()) {
            if (hint) SPlayerIcons.draw(SPlayerIcons.USER_ROUND, x + width * .5, centerY, SPlayerStyle.px(18), ink);
            return;
        }
        String text;
        try {
            text = this.label.get();
        } catch (RuntimeException error) {
            // 标签来自异步快照（账号名、歌单名），一次读失败不能带崩整列侧栏；下一帧再读。
            text = "";
        }
        float caption = opening == null ? 1 : opening.phase(delay + .095, delay + .58);
        textX += SPlayerStyle.px(2 * hover - feedback.press()) + PlayerEntrance.lift(caption);
        double textLimit = x + width - SPlayerStyle.px(12) - textX;
        if (this.heartModeTrailing) {
            double[] button = this.heartButton();
            boolean active = CloudMusic.isHeartModeActive();
            paintedHeart = active;
            boolean over = testHovered(mouseX, mouseY) && this.inHeartButton(mouseX - x, mouseY - y);
            this.heartHover = SPlayerStyle.approach(this.heartHover, over ? 1f : 0f);
            float inkAlpha = active ? 1f : .55f + .45f * this.heartHover;
            alpha *= caption;
            if (active || this.heartHover > .01f) {
                // SButton tertiary：点亮时 primary/16 的圆底，悬停 on-surface/8。
                SPlayerStyle.fill(x + button[0], y + button[1], button[2], button[2], button[2] * .5,
                        active
                                ? SPlayerStyle.a(SPlayerStyle.primary(), .16 + .10 * this.heartHover, alpha)
                                : SPlayerStyle.a(SPlayerStyle.onSurface(), .08 * this.heartHover, alpha));
            }
            if (heartBeat == null) heartBeat = new IconGesture();
            heartBeat.draw(SPlayerIcons.HEART_MODE, x + button[0] + button[2] * .5, centerY,
                    SPlayerStyle.px(16 + 1.8 * heartHover), active
                            ? SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha)
                            : SPlayerStyle.a(SPlayerStyle.onSurface(), inkAlpha, alpha));
            // 文字止于按钮左侧，不让歌单名压到按钮上。
            textLimit = x + button[0] - SPlayerStyle.px(6) - textX;
        }
        SPlayerStyle.text(SPlayerStyle.textSm(false), text, textX, centerY,
                Math.max(1, textLimit), fadeInk(ink, caption));
    }

    private static int fadeInk(int ink, float level) {
        return level == 1 ? ink : (ink & 0xffffff) | (Math.round((ink >>> 24) * level) << 24);
    }

    private static final double RETIRE_SLIDE_X = 12.0;

    void setHighlightOffset(double offset) {
        highlightOffset = offset;
    }

    void beginRetirement() {
        this.retireAbsY = this.getY();
        this.retireAlpha = this.getWidgetAlpha();
        this.setClickable(false);
        this.setShouldOverrideMouseCursor(false);
        this.setTransformations(() -> {
            SharedConstants.api.getGLStateManager().translate(-RETIRE_SLIDE_X * this.retireOut, 0.0, 0.0);
        });
    }

    void retireAt(double leftInset, double layerY, double progress) {
        setPosition(leftInset, retireAbsY - layerY);
        retireOut = Math.pow(Math.max(0.0, progress), .38);
        setAlpha((float) (retireAlpha * (1.0 - retireOut)));
    }
}
