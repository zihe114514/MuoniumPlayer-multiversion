package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.MotionTextMasks;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaNatives;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.RRect;

/** 渲染线程上的首帧准备与短期遮罩复用。离屏画布由各自的调用持有。 */
final class PlayerMotionPaint {
    private static final long KEEP_NANOS = 4_000_000_000L;
    private static boolean parked;
    private static long parkedAt;
    private static double scale;

    private PlayerMotionPaint() {}

    static void begin(double pixelsPerUnit, boolean moving) {
        if (parked) expire(System.nanoTime());
        parked = false;
        if (scale != pixelsPerUnit) clear();
        scale = pixelsPerUnit;
        SPlayerIcons.beginPlayer(pixelsPerUnit);
        if (moving) MotionTextMasks.begin(SkijaGfx.canvas(), pixelsPerUnit);
    }

    static void end(boolean moving) {
        if (moving) MotionTextMasks.end();
        SPlayerIcons.endPlayer();
    }

    /** 快速重开只保留 CPU 侧的单通道图标和字形。GPU 图层仍在关屏时立即释放。 */
    static void park(long nowNanos) {
        parkedAt = nowNanos;
        parked = true;
    }

    static void expire(long nowNanos) {
        if (parked && nowNanos - parkedAt >= KEEP_NANOS) clear();
    }

    static void clear() {
        parked = false;
        scale = 0;
        SPlayerIcons.clearPlayerMasks();
        MotionTextMasks.clear();
    }

    /** 一个空闲 tick 只准备一组。用 CPU 画布跑真实字形和图标路径，既不读屏也不分派输入。 */
    static void prepare(Runnable group) {
        if (!SkijaNatives.status().loaded() || SkijaHost.inFrame()) return;
        try (Surface scratch = Surface.makeRaster(ImageInfo.makeN32Premul(256, 96))) {
            if (scratch == null) return;
            Canvas target = scratch.getCanvas();
            SkijaGfx.renderTo(target, () -> prepareOn(target, group));
        }
    }

    /** 只借宿主已开启的 HUD 帧，避免从 tick 主动建立或提交窗口图层。 */
    static void prepareHud() {
        DirectContext device = SkijaGfx.context();
        if (device == null || !SkijaHost.inFrame()) return;
        try (Surface scratch = Surface.makeRenderTarget(device, true, ImageInfo.makeN32Premul(256, 96))) {
            if (scratch == null) return;
            Canvas target = scratch.getCanvas();
            SkijaGfx.renderLayer(target, () -> prepareOn(target, PlayerMotionPaint::prepareSurface));
        }
    }

    private static void prepareOn(Canvas target, Runnable group) {
        target.clear(0).scale(2, 2);
        begin(2, true);
        try {
            group.run();
        } finally {
            end(true);
        }
    }

    static void prepareHomeText() {
        var label = SPlayerStyle.textSm(false);
        label.prepareText("正在加载…");
        label.prepareText("为你量身定制的歌单精选");
        SPlayerStyle.textBase(true).prepareText("推荐歌单");
    }

    static void prepareClockText() {
        var clock = SPlayerStyle.textXs(false);
        clock.prepareText("0123456789:/ -");
        var music = com.muoniumplayer.core.ncm.music.CloudMusic.currentlyPlaying;
        if (music != null && music.getName() != null) SPlayerStyle.textBase(true).prepareText(music.getName());
    }

    static void prepareSurface() {
        Canvas target = SkijaGfx.canvas();
        PlayerIslandMotion.Sample outline = new PlayerIslandMotion.Sample();
        outline.width = 120;
        outline.height = 42;
        outline.radius = 12;
        outline.timeMillis = 8;
        outline.velocityWidth = 1600;
        PlayerIslandExposure.draw(outline, 0xFF202020);
        target.clipRRect(RRect.makeXYWH(0, 0, 120, 42, 12), true);
        SPlayerStyle.fill(0, 0, 120, 42, 12, 0xFF202020);
        SPlayerStyle.stroke(0, 0, 120, 42, 12, .72, 0x26FFFFFF);
        SPlayerStyle.circle(12, 12, 8, 0x44FFFFFF);
        SPlayerIcons.draw(SPlayerIcons.MUSIC, 12, 12, SPlayerStyle.px(30) * .55, -1);
        SPlayerStyle.text(FontManager.pf24bold, "MuoniumPlayer", 24, 12, 0, SPlayerStyle.a(SPlayerStyle.primary(), 1));
        SPlayerStyle.text(SPlayerStyle.textXs(false), "00:00", 74, 30, 0, -1);
    }
}
