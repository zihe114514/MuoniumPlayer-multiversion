package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import com.muoniumplayer.automix.inference.PortablePlatform;
import com.muoniumplayer.core.rendering.entities.impl.TextField;
import com.muoniumplayer.core.screens.ncm.NcmSheet;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale;
import com.muoniumplayer.core.viper.ViperDynamicEqModel;
import com.muoniumplayer.core.viper.ViperEqualizerModel;
import com.muoniumplayer.core.viper.ViperPresetEditor;
import com.muoniumplayer.core.viper.ViperWorkbenchCatalog;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.EncodedImageFormat;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Surface;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayDebug;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsRuntimeTest;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerSetupTest;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerState;
import com.muoniumplayer.core.ncm.music.acoustics.PortableTracks;
import com.muoniumplayer.core.ncm.music.acoustics.TrackField;
import com.muoniumplayer.compat.mc.SpeakerManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import static com.muoniumplayer.core.screens.ncm.effects.EffectsLayout.Box;
import static org.junit.jupiter.api.Assertions.*;

/** 真实工作台的离屏图与命中回归，不使用 HTML 代替 Skija 界面。 */
@RequiresSkijaNative
class EffectsWorkbenchRenderTest {

    private static final long FRAME_TIME = 10_000_000_000L;
    private static final String[] PAGES = {"PRESETS", "EQ", "LOUDNESS", "EFFECTS", "ACOUSTICS", "AMBIENT"};
    private static final HostSize[] HOSTS = {
            new HostSize(1000, 650), new HostSize(928, 508), new HostSize(560, 430),
            new HostSize(360, 430), new HostSize(900, 270)
    };
    private static final Theme[] THEMES = {
            new Theme("dark-plum", EffectsPalette.fromColors(0x211821, 0x30212C, 0x493342, 0x604252,
                    0xFFF7FB, 0xC2AAB7, 0xE48AAB, 0xF4A9C4, 0x2A1D27, 0x1A1219)),
            new Theme("light-clay", EffectsPalette.fromColors(0xF4F0EA, 0xFFFCF7, 0xE7DDD1, 0xD4C6B8,
                    0x2A2723, 0x817970, 0xB85C38, 0xD37B54, 0xEEE7DF, 0xE7DED5)),
            new Theme("dark-cyan", EffectsPalette.fromColors(0x211821, 0x30212C, 0x493342, 0x604252,
                    0xFFF7FB, 0xC2AAB7, 0x5DCFE0, 0x9BE9F0, 0x2A1D27, 0x1A1219))
    };

    private record HostSize(int width, int height) {
        String name() { return width + "x" + height; }
    }
    private record Theme(String name, EffectsPalette palette) { }
    private record Frame(long pixels, GeometryProbe geometry) { }
    private record TextInk(String source, String shown, Box ink, Box allowed) { }
    private record ButtonInk(String label, Box button, Box icon, Box text, Box content) { }

    /** 观察实际绘制提交的字形度量，不另写一份工作台布局或文字渲染器。 */
    private static final class GeometryProbe implements EffectsPaint.Probe {
        final List<TextInk> texts = new ArrayList<>();
        final List<ButtonInk> buttons = new ArrayList<>();

        @Override public void text(String source, String shown, Box ink, Box allowed) {
            texts.add(new TextInk(source, shown, ink, allowed));
        }
        @Override public void button(String label, Box button, Box icon, Box text, Box content) {
            buttons.add(new ButtonInk(label, button, icon, text, content));
        }

        void assertContained() {
            assertFalse(texts.isEmpty(), "探针必须观察到生产绘字，不能仅验证背景板");
            for (TextInk text : texts) {
                assertInside(text.ink(), text.allowed(), .75, "文字溢出：" + text.source());
            }
            for (ButtonInk button : buttons) {
                assertInside(button.content(), button.button(), .01, "按钮内容溢出：" + button.label());
                assertEquals(button.button().centerX(), button.content().centerX(), .01,
                        "图标与文字必须作为一组居中：" + button.label());
                assertInside(button.icon(), button.button(), .01, "按钮图标溢出：" + button.label());
            }
        }
    }

    private static void assertInside(Box inner, Box outer, double tolerance, String message) {
        assertTrue(Double.isFinite(inner.x()) && Double.isFinite(inner.y())
                && Double.isFinite(inner.width()) && Double.isFinite(inner.height()), message + "（非有限几何）");
        assertTrue(inner.x() >= outer.x() - tolerance && inner.right() <= outer.right() + tolerance
                && inner.y() >= outer.y() - tolerance && inner.bottom() <= outer.bottom() + tolerance,
                message + " ink=" + inner + " allowed=" + outer);
    }

    @BeforeAll
    static void fonts() {
        assertTrue(SkijaNatives.ensureLoaded());
        FontManager.loadFonts();
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static EffectsWorkbench fixture(int width, int height, String page) throws Exception {
        EffectsWorkbench workbench = new EffectsWorkbench();
        EffectsLayout.Viewport viewport = new EffectsLayout.Viewport(width, height, WindowAdaptiveScale.DESIGN_PER_LAYOUT);
        workbench.setBounds(0, 0, width, height);
        workbench.setAlpha(1);
        field(EffectsWorkbench.class, "viewport").set(workbench, viewport);
        ViperPresetEditor editor = ViperPresetEditor.overDefaults();
        editor.setNumberQuiet(editor.groupIndex("masterLimiter"), editor.fieldIndex(editor.groupIndex("masterLimiter"), "outputVolume"), .8);
        com.muoniumplayer.core.viper.ViperEqualizerModel eq = new com.muoniumplayer.core.viper.ViperEqualizerModel(editor);
        eq.applyPresetQuiet("rock");
        field(EffectsWorkbench.class, "editor").set(workbench, editor);
        field(EffectsWorkbench.class, "loading").set(workbench, false);
        field(EffectsWorkbench.class, "enabled").set(workbench, true);
        field(EffectsWorkbench.class, "active").set(workbench, "自然低音 · 温暖声场");
        field(EffectsWorkbench.class, "notice").set(workbench, "已保存并应用 · 自定义");
        field(EffectsWorkbench.class, "presets").set(workbench, List.of("自然低音 · 温暖声场", "人声与钢琴", "空间感 · 轻混响", "夜间聆听", "导入的耳机方案", "一个名字非常长的自定义音效预设用于检验截断与按钮互不遮挡"));
        field(EffectsWorkbench.class, "kernels").set(workbench, List.of("Studio.irs", "Room.wav"));
        field(EffectsWorkbench.class, "ddc").set(workbench, List.of("My Headphones"));
        field(EffectsWorkbench.class, "acoustics").set(workbench, true);
        field(EffectsWorkbench.class, "submersion").set(workbench, true);
        field(EffectsWorkbench.class, "enclosure").set(workbench, true);
        field(EffectsWorkbench.class, "rainfall").set(workbench, true);
        Field current = field(EffectsWorkbench.class, "current");
        Object selected = Enum.valueOf((Class<Enum>) current.getType(), page);
        current.set(workbench, selected);
        Object indicator = field(EffectsWorkbench.class, "navigationIndicator").get(workbench);
        indicator.getClass().getMethod("snap", double.class).invoke(indicator, (double) ((Enum<?>) selected).ordinal());
        TextField search = (TextField) field(EffectsWorkbench.class, "search").get(workbench);
        search.setFontRenderer(EffectsTypography.body());
        search.setPlaceholder("PRESETS".equals(page) ? "搜索音效方案" : "搜索效果器");
        ((TextField) field(EffectsWorkbench.class, "input").get(workbench)).setFontRenderer(EffectsTypography.body());
        EffectsLayout layout = EffectsLayout.calculate(viewport.width(), viewport.height(), 0);
        field(EffectsWorkbench.class, "layout").set(workbench, layout);
        field(EffectsWorkbench.class, "pageClip").set(workbench, layout.viewport);
        field(EffectsWorkbench.class, "now").set(workbench, FRAME_TIME);
        field(EffectsWorkbench.class, "mouseX").set(workbench, -1000.0);
        field(EffectsWorkbench.class, "mouseY").set(workbench, -1000.0);
        field(EffectsWorkbench.class, "painter").set(workbench, new EffectsPaint());
        field(NcmSheet.class, "presentation").set(workbench, 1.0);
        field(NcmSheet.class, "pageFade").set(workbench, 1.0);
        return workbench;
    }

    private static Frame render(EffectsWorkbench workbench, int width, int height, Path output) throws Exception {
        return render(workbench, width, height, output, null);
    }

    private static Frame render(EffectsWorkbench workbench, int width, int height, Path output,
                                Consumer<Bitmap> check) throws Exception {
        Field host = field(SkijaHost.class, "canvas");
        Object previous = host.get(null);
        EffectsPaint painter = (EffectsPaint) field(EffectsWorkbench.class, "painter").get(workbench);
        GeometryProbe geometry = new GeometryProbe();
        painter.setProbe(geometry);
        long fingerprint = 0xcbf29ce484222325L;
        try (Surface surface = Surface.makeRasterN32Premul(width * 2, height * 2)) {
            host.set(null, surface.getCanvas());
            surface.getCanvas().clear(0xFF38343D);
            surface.getCanvas().scale(2, 2);
            int depth = surface.getCanvas().getSaveCount();
            ((List<?>) field(EffectsWorkbench.class, "hits").get(workbench)).clear();
            Method draw = EffectsWorkbench.class.getDeclaredMethod("drawInHost", io.github.humbleui.skija.Canvas.class, double.class);
            draw.setAccessible(true);
            assertTrue(SkijaGfx.renderTo(surface.getCanvas(), () -> {
                try { draw.invoke(workbench, surface.getCanvas(), 1.0); }
                catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            }), "离屏绘制必须进入播放器图标使用的画布上下文");
            assertEquals(depth, surface.getCanvas().getSaveCount(), "工作台不得泄漏变换或裁剪栈");
            try (Image image = surface.makeImageSnapshot(); Bitmap bitmap = new Bitmap()) {
                assertTrue(bitmap.allocN32Pixels(width * 2, height * 2, false));
                assertTrue(image.readPixels(bitmap, 0, 0));
                int textPixels = 0;
                int ink = ((EffectsPalette) field(EffectsWorkbench.class, "palette").get(workbench)).text();
                for (int y = 0; y < height * 2; y++) {
                    for (int x = 0; x < width * 2; x++) {
                        int color = bitmap.getColor(x, y);
                        fingerprint = (fingerprint ^ (color & 0xffffffffL)) * 0x100000001b3L;
                        if (Math.abs((color >>> 16 & 255) - (ink >>> 16 & 255)) <= 6
                                && Math.abs((color >>> 8 & 255) - (ink >>> 8 & 255)) <= 6
                                && Math.abs((color & 255) - (ink & 255)) <= 6) textPixels++;
                    }
                }
                boolean fadingDialog = field(EffectsWorkbench.class, "retiringDialog").get(workbench) != null
                        && field(EffectsWorkbench.class, "dialogTitle").get(workbench) == null;
                assertTrue(fadingDialog ? visibleGlyphPixels(bitmap, geometry.texts) > 500 : textPixels > 500,
                        "真实文字必须可见，退场混合色按字形周围底色对照；不能把底板当成文字像素：" + output);
                geometry.assertContained();
                if (check != null) check.accept(bitmap);
                if (output != null) {
                    Files.createDirectories(output.getParent());
                    try (Data data = image.encodeToData(EncodedImageFormat.PNG)) {
                        assertNotNull(data, "Skija PNG 编码不能返回空结果");
                        Files.write(output, data.getBytes());
                    }
                }
            }
            return new Frame(fingerprint, geometry);
        } finally {
            painter.setProbe(null);
            host.set(null, previous);
        }
    }

    private static int visibleGlyphPixels(Bitmap bitmap, List<TextInk> texts) {
        int visible = 0;
        int width = bitmap.getWidth(), height = bitmap.getHeight();
        for (TextInk text : texts) {
            Box ink = text.ink();
            int left = Math.max(0, (int) Math.ceil(ink.x())), right = Math.min(width - 1, (int) Math.floor(ink.right()));
            int top = Math.max(0, (int) Math.ceil(ink.y())), bottom = Math.min(height - 1, (int) Math.floor(ink.bottom()));
            if (left >= right || top >= bottom) continue;
            int sample = bitmap.getColor(Math.max(0, left - 3), top + (bottom - top) / 2);
            for (int y = top; y <= bottom; y++) for (int x = left; x <= right; x++) {
                int color = bitmap.getColor(x, y);
                if (Math.abs((color >>> 16 & 255) - (sample >>> 16 & 255)) > 40
                        || Math.abs((color >>> 8 & 255) - (sample >>> 8 & 255)) > 40
                        || Math.abs((color & 255) - (sample & 255)) > 40) visible++;
            }
        }
        return visible;
    }

    private static Path output(String name) {
        String path = System.getProperty("muonium.effects.previewDir");
        return path == null || path.isBlank() ? null : Path.of(path).resolve(name + ".png");
    }

    private static void theme(EffectsWorkbench workbench, EffectsPalette palette) throws Exception {
        Method apply = EffectsWorkbench.class.getDeclaredMethod("applyPalette", EffectsPalette.class);
        apply.setAccessible(true);
        apply.invoke(workbench, palette);
    }

    private static void settle(EffectsWorkbench workbench) throws Exception {
        field(EffectsWorkbench.class, "now").setLong(workbench, field(EffectsWorkbench.class, "now").getLong(workbench) + 4_000_000_000L);
    }

    private static void scrollTo(EffectsWorkbench workbench, String name, double fraction) throws Exception {
        EffectsMotion.Scroll position = (EffectsMotion.Scroll) field(EffectsWorkbench.class, name).get(workbench);
        position.drag(position.max() * fraction - position.target(), field(EffectsWorkbench.class, "now").getLong(workbench));
    }

    private static void invoke(EffectsWorkbench workbench, String name) throws Exception {
        Method method = EffectsWorkbench.class.getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(workbench);
    }

    @Test
    void speakerCalibrationFitsNarrowAndWideLayouts() throws Exception {
        var anchor = SpeakerState.get();
        Field session = field(SpeakerManager.class, "session");
        Object previous = session.get(null);
        try {
            session.set(null, SpeakerSetupTest.calibratedPair());
            for (int width : new int[]{360, 928}) {
                EffectsWorkbench workbench = fixture(width, 600, "ACOUSTICS");
                try {
                    field(EffectsWorkbench.class, "speakerDetails").setBoolean(workbench, true);
                    render(workbench, width, 600, null);
                    scrollTo(workbench, "scroll", 1);
                    render(workbench, width, 600, output("acoustics-seat-" + width));
                    List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(workbench);
                    for (String key : new String[]{"compare", "calibrate", "reset"}) {
                        assertNotNull(findHit(hits, "speaker." + key));
                    }
                } finally { workbench.onHostClosed(); }
            }
        } finally {
            session.set(null, previous);
            SpeakerState.set(anchor);
        }
    }

    @Test
    void portableTrackPanelHasIndependentSwitchAndDraggableMuteTargets() throws Exception {
        var tracks = com.muoniumplayer.core.ncm.music.acoustics.PortableTracks.INSTANCE;
        var state = field(tracks.getClass(), "field");
        var configured = field(tracks.getClass(), "configured");
        var preferred = field(tracks.getClass(), "preferred");
        boolean wasConfigured = tracks.configured();
        Object originalProfile = preferred.get(tracks);
        Object previous = state.get(tracks);
        try {
            // 离屏测试没有客户端 tick。直接布置加载完成的状态，避免改写本机偏好。
            configured.setBoolean(tracks, PortablePlatform.SUPPORTED);
            for (int width : new int[]{360, 928}) {
                EffectsWorkbench sheet = fixture(width, 600, "TRACKS");
                try {
                    if (!PortablePlatform.SUPPORTED) {
                        render(sheet, width, 600, null).geometry.assertContained();
                        assertFalse(tracks.available());
                        assertFalse(tracks.canSelect());
                        continue;
                    }
                    preferred.set(tracks, Profile.FOUR);
                    state.set(tracks, com.muoniumplayer.core.ncm.music.acoustics.TrackField.initial(2));
                    render(sheet, width, 600, output("portable-stereo-" + width)).geometry.assertContained();
                    state.set(tracks, com.muoniumplayer.core.ncm.music.acoustics.TrackField.initial(4));
                    render(sheet, width, 600, output("portable-" + width)).geometry.assertContained();
                    var hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
                    for (String id : new String[]{"nav.TRACKS", "page.master", "tracks.prepare", "tracks.preset.VOCAL",
                            "tracks.auto", "tracks.next", "tracks.mute.1", "tracks.solo.2", "tracks.level.3"}) assertNotNull(findHit(hits, id));
                    Object node = findHit(hits, "tracks.node.2");
                    Box box = hitBox(node);
                    field(EffectsWorkbench.class, "mouseX").setDouble(sheet, box.centerX());
                    field(EffectsWorkbench.class, "mouseY").setDouble(sheet, box.centerY());
                    Method start = EffectsWorkbench.class.getDeclaredMethod("beginDrag", node.getClass());
                    Method drag = EffectsWorkbench.class.getDeclaredMethod("applyDrag", double.class, double.class);
                    Method end = EffectsWorkbench.class.getDeclaredMethod("finishDrag", boolean.class);
                    start.setAccessible(true);
                    drag.setAccessible(true);
                    end.setAccessible(true);
                    start.invoke(sheet, node);
                    drag.invoke(sheet, box.centerX() - 45, box.centerY() + 22);
                    end.invoke(sheet, true);
                    assertTrue(tracks.field().x(2, 0) < 0);
                    assertFalse(tracks.field().muted(2));
                    render(sheet, width, 600, null);
                    start.invoke(sheet, findHit(hits, "tracks.node.2"));
                    end.invoke(sheet, true);
                    assertTrue(tracks.field().muted(2));
                    preferred.set(tracks, Profile.SIX);
                    state.set(tracks, com.muoniumplayer.core.ncm.music.acoustics.TrackField.initial(6));
                    render(sheet, width, 600, null);
                    settle(sheet);
                    render(sheet, width, 600, output("portable-six-" + width)).geometry.assertContained();
                    for (String id : new String[]{"tracks.four", "tracks.six", "tracks.space", "tracks.node.4",
                            "tracks.node.5", "tracks.unity.4", "tracks.level.5"}) assertNotNull(findHit(hits, id));
                    tracks.preset(com.muoniumplayer.core.ncm.music.acoustics.TrackField.Preset.CLOCKWISE);
                    render(sheet, width, 600, null);
                    settle(sheet);
                    render(sheet, width, 600, output("portable-rotate-" + width)).geometry.assertContained();
                    assertNotNull(findHit(hits, "tracks.speed.2"));
                } finally { sheet.onHostClosed(); }
            }
        } finally {
            preferred.set(tracks, originalProfile);
            configured.setBoolean(tracks, wasConfigured);
            state.set(tracks, previous);
        }
    }

    @Test
    void resetMovesTheRenderedHitTargetAndInterruptedDragUsesItsDisplayedPosition() throws Exception {
        if (!PortablePlatform.SUPPORTED) return;
        PortableTracks tracks = PortableTracks.INSTANCE;
        Field state = field(tracks.getClass(), "field"), configured = field(tracks.getClass(), "configured");
        Field profile = field(tracks.getClass(), "preferred");
        Object before = state.get(tracks), preference = profile.get(tracks);
        boolean ready = tracks.configured();
        int width = 700, height = 445;
        EffectsWorkbench sheet = fixture(width, height, "TRACKS");
        try {
            configured.setBoolean(tracks, true);
            profile.set(tracks, Profile.SIX);
            state.set(tracks, TrackField.initial(2));
            tracks.move(0, .18, -.79);
            tracks.gain(0, -18);
            tracks.solo(0);
            render(sheet, width, height, output("orbit-before"));
            List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
            Box start = hitBox(findHit(hits, "tracks.node.0"));
            Box reset = hitBox(findHit(hits, "tracks.reset"));
            sheet.onMouseClicked(reset.centerX() / 2, reset.centerY() / 2, 0);
            TrackField destination = tracks.field();
            assertEquals(0, destination.gain(0));
            assertEquals(-1, destination.solo);
            render(sheet, width, height, null);
            assertEquals(start, hitBox(findHit(hits, "tracks.node.0")));
            Field time = field(EffectsWorkbench.class, "now");
            time.setLong(sheet, FRAME_TIME + 75_000_000);
            render(sheet, width, height, output("orbit-moving"));
            Box middle = hitBox(findHit(hits, "tracks.node.0"));
            Box space = hitBox(findHit(hits, "tracks.space"));
            double radius = space.width() / 2;
            double endX = space.centerX() + destination.x(0, 0) * radius;
            assertTrue(endX < middle.centerX() && middle.centerX() < start.centerX());
            assertSame(destination, tracks.field(), "补间不能写回声场");
            Object node = findHit(hits, "tracks.node.0");
            field(EffectsWorkbench.class, "mouseX").setDouble(sheet, middle.centerX());
            field(EffectsWorkbench.class, "mouseY").setDouble(sheet, middle.centerY());
            Method begin = EffectsWorkbench.class.getDeclaredMethod("beginDrag", node.getClass());
            Method move = EffectsWorkbench.class.getDeclaredMethod("applyDrag", double.class, double.class);
            Method finish = EffectsWorkbench.class.getDeclaredMethod("finishDrag", boolean.class);
            begin.setAccessible(true);
            move.setAccessible(true);
            finish.setAccessible(true);
            begin.invoke(sheet, node);
            move.invoke(sheet, middle.centerX() + 8, middle.centerY());
            finish.invoke(sheet, true);
            assertEquals((middle.centerX() + 8 - space.centerX()) / radius, tracks.field().x(0, 0), 1e-8);
            render(sheet, width, height, null);
            assertEquals(middle.centerX() + 8, hitBox(findHit(hits, "tracks.node.0")).centerX(), 1e-8);
            tracks.reset();
            render(sheet, width, height, null);
            settle(sheet);
            render(sheet, width, height, output("orbit-rest"));
            assertEquals(endX, hitBox(findHit(hits, "tracks.node.0")).centerX(), 1e-8);
            invoke(sheet, "flipReducedMotion");
            tracks.preset(TrackField.Preset.WIDE);
            render(sheet, width, height, null);
            assertEquals(space.centerX() + tracks.field().x(0, 0) * radius,
                    hitBox(findHit(hits, "tracks.node.0")).centerX(), 1e-8);
        } finally {
            sheet.onHostClosed();
            state.set(tracks, before);
            configured.setBoolean(tracks, ready);
            profile.set(tracks, preference);
        }
    }

    @Test
    void concertSixBoxesShowFullRangeRoutingOnBothWidths(@org.junit.jupiter.api.io.TempDir Path folder) throws Exception {
        var anchor = SpeakerState.get();
        Field session = field(SpeakerManager.class, "session");
        Object previous = session.get(null);
        try {
            session.set(null, com.muoniumplayer.core.ncm.music.acoustics.StageMixTest.sixStage(folder));
            for (int width : new int[]{360, 928}) {
                EffectsWorkbench sheet = fixture(width, 600, "ACOUSTICS");
                try {
                    field(EffectsWorkbench.class, "speakerDetails").setBoolean(sheet, true);
                    field(EffectsWorkbench.class, "stageBox").setInt(sheet, 5);
                    render(sheet, width, 600, null);
                    scrollTo(sheet, "scroll", .82);
                    render(sheet, width, 600, output("concert-six-" + width)).geometry.assertContained();
                    var hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
                    for (String id : new String[]{"stage.face", "stage.place", "stage.solo.5", "stage.mute.4",
                            "stage.gain.5", "stage.delay.5", "stage.align", "stage.route.5.4", "stage.route.5.5"})
                        assertNotNull(findHit(hits, id));
                } finally { sheet.onHostClosed(); }
            }
        } finally {
            session.set(null, previous);
            SpeakerState.set(anchor);
        }
    }

    @Test
    void stageBoxesExposeIndependentControlsAtBothWidths() throws Exception {
        var anchor = SpeakerState.get();
        Field session = field(SpeakerManager.class, "session");
        Object previous = session.get(null);
        try {
            session.set(null, SpeakerSetupTest.concertStage());
            for (int width : new int[]{360, 928}) {
                // 离屏图使用固定时钟，逐箱新建实例，避免上一张的切换动画停在首帧。
                for (int slot : new int[]{2, 4, 5}) {
                    EffectsWorkbench workbench = fixture(width, 600, "ACOUSTICS");
                    try {
                        field(EffectsWorkbench.class, "speakerDetails").setBoolean(workbench, true);
                        field(EffectsWorkbench.class, "stageBox").setInt(workbench, slot);
                        render(workbench, width, 600, null);
                        scrollTo(workbench, "scroll", .80);
                        render(workbench, width, 600, output("stage-" + slot + "-" + width));
                        List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(workbench);
                        for (String id : new String[]{"stage.gain." + slot, "stage.delay." + slot,
                                "stage.align", "stage.resetDelay", "stage.place", "stage.box.5"}) {
                            assertTrue(hitBox(findHit(hits, id)).width() > 30);
                        }
                        if (slot != 5) assertNotNull(findHit(hits, "stage.face"));
                        if (slot == 4) assertNotNull(findHit(hits, "stage.route.4.4"));
                        if (slot >= 4) assertNotNull(findHit(hits, "stage.remove"));
                    } finally { workbench.onHostClosed(); }
                }
            }
        } finally {
            session.set(null, previous);
            SpeakerState.set(anchor);
        }
    }

    @Test
    void stereoDebugControlsStayReachableInNarrowAndWideLayouts() throws Exception {
        AcousticRayDebug.setEnabled(true);
        try {
            AcousticsRuntimeTest.publishDebugPair();
            AcousticRayDebug.toggleFreeze();
            for (int width : new int[]{360, 928}) {
                EffectsWorkbench workbench = fixture(width, 560, "ACOUSTICS");
                try {
                    render(workbench, width, 560, null);
                    scrollTo(workbench, "scroll", 1);
                    render(workbench, width, 560, output("acoustics-debug-" + width));
                    List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(workbench);
                    for (String key : new String[]{"all", "left", "right", "freeze"}) {
                        assertNotNull(findHit(hits, "acoustics.rays." + key));
                    }
                } finally { workbench.onHostClosed(); }
            }
        } finally { AcousticRayDebug.setEnabled(false); }
    }

    @Test
    void expressiveThemesAndHostSizesRenderWithoutTextOrButtonOverflow() throws Exception {
        for (Theme theme : THEMES) {
            for (HostSize host : HOSTS) {
                for (String page : PAGES) {
                    EffectsWorkbench workbench = fixture(host.width, host.height, page);
                    try {
                        theme(workbench, theme.palette);
                        render(workbench, host.width, host.height, output("matrix-" + theme.name + "-" + host.name() + "-" + page.toLowerCase(Locale.ROOT)));
                    } finally { workbench.onHostClosed(); }
                }
            }
        }
    }

    @Test
    void rotatingTargetsFollowTheRealPhaseAfterOneTransitionAndInputLossDoesNotMute() throws Exception {
        if (!PortablePlatform.SUPPORTED) return;
        PortableTracks tracks = PortableTracks.INSTANCE;
        Field state = field(tracks.getClass(), "field");
        TrackField original = tracks.field();
        EffectsWorkbench sheet = fixture(700, 445, "TRACKS");
        try {
            TrackMotion motion = new TrackMotion();
            state.set(tracks, TrackField.initial(6));
            motion.sample(tracks.field(), 0, 0, 300, -1);
            tracks.preset(TrackField.Preset.CLOCKWISE);
            motion.sample(tracks.field(), .5, 0, 300, -1);
            assertEquals(TrackField.initial(6).x(0, 0), motion.x(0));
            for (int frame = 1; frame <= 30; frame++) {
                double phase = .5 + .1 * frame;
                if (frame == 8) tracks.gain(2, -6);
                if (frame == 12) tracks.speed(2);
                motion.sample(tracks.field(), phase, frame * 20_000_000L, 300, -1);
                if (frame >= 15) {
                    assertEquals(tracks.field().x(0, phase), motion.x(0), 1e-9);
                    assertEquals(tracks.field().y(4, phase), motion.y(4), 1e-9);
                }
            }
            render(sheet, 700, 445, null);
            List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
            Object node = findHit(hits, "tracks.node.0");
            Box box = hitBox(node);
            field(EffectsWorkbench.class, "mouseX").setDouble(sheet, box.centerX());
            field(EffectsWorkbench.class, "mouseY").setDouble(sheet, box.centerY());
            Method begin = EffectsWorkbench.class.getDeclaredMethod("beginDrag", node.getClass());
            begin.setAccessible(true);
            begin.invoke(sheet, node);
            sheet.setInteractionOwned(false);
            assertFalse(tracks.field().muted(0));
            assertNull(field(EffectsWorkbench.class, "trackGesture").get(sheet));
        } finally {
            sheet.onHostClosed();
            state.set(tracks, original);
        }
    }

    @Test
    void equalizerAndFaderValuesEaseTogetherWithoutChangingEditorAndCloseWithoutStaleHits() throws Exception {
        EffectsWorkbench sheet = fixture(700, 445, "EQ");
        try {
            ViperPresetEditor editor = (ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(sheet);
            ViperEqualizerModel model = new ViperEqualizerModel(editor);
            Frame initial = render(sheet, 700, 445, null);
            assertTrue(initial.geometry.texts.stream().anyMatch(t -> t.source.equals("+3.0 dB")));
            model.flattenQuiet();
            render(sheet, 700, 445, null);
            field(EffectsWorkbench.class, "now").setLong(sheet, FRAME_TIME + 60_000_000);
            Frame middle = render(sheet, 700, 445, output("eq-flattening"));
            String value = middle.geometry.texts.stream().map(TextInk::source).filter(t -> t.startsWith("+") && t.endsWith(" dB"))
                    .findFirst().orElseThrow();
            assertNotEquals("+0.0 dB", value);
            assertNotEquals("+3.0 dB", value);
            assertTrue(middle.geometry.texts.stream().anyMatch(t -> t.source.equals(value.replace(" dB", ""))));
            assertEquals(0, model.gains()[0]);
            settle(sheet);
            Frame finalFrame = render(sheet, 700, 445, null);
            assertTrue(finalFrame.geometry.texts.stream().anyMatch(t -> t.source.equals("+0.0 dB")));
            List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
            Box toggle = hitBox(findHit(hits, "eq.view"));
            sheet.onMouseClicked(toggle.centerX() / 2, toggle.centerY() / 2, 0);
            render(sheet, 700, 445, null);
            for (Object hit : hits) assertFalse(field(hit.getClass(), "id").get(hit).toString().startsWith("eq.fader."));
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void splitEffectsKeepFilterSelectionAndScrollingInSeparatePanes() throws Exception {
        int width = 700, height = 445;
        EffectsWorkbench sheet = fixture(width, height, "EFFECTS");
        try {
            ViperPresetEditor editor = (ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(sheet);
            var hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
            render(sheet, width, height, output("browser"));
            EffectsLayout layout = (EffectsLayout) field(EffectsWorkbench.class, "layout").get(sheet);
            var browser = layout.browser();
            Box name = hitBox(findHit(hits, "group.title.bass"));
            Box toggle = hitBox(findHit(hits, "group.toggle.bass"));
            assertTrue(name.right() <= toggle.x());
            assertTrue(toggle.bottom() < browser.detail().y(), "选择和开关均在上排，下方编辑区应保持独立");
            assertEquals(3, browser.columns());
            assertEquals(2, browser.rows());
            assertTrue(browser.filters().right() < browser.search().x());
            assertEquals(browser.filters().centerY(), browser.search().centerY(), .001);
            for (String key : ViperWorkbenchCatalog.COMMON_GROUPS) {
                Box cell = hitBox(findHit(hits, "group.title." + key));
                assertTrue(browser.list().contains(cell.centerX(), cell.centerY()));
                assertTrue(cell.right() <= hitBox(findHit(hits, "group.toggle." + key)).x());
            }
            assertTrue(hitBox(findHit(hits, "field.convolver.wet.slider")).x() > browser.detail().x());
            sheet.onMouseClicked(name.centerX() / 2, name.centerY() / 2, 0);
            settle(sheet);
            render(sheet, width, height, output("browser-bass"));
            assertEquals(editor.groupIndex("bass"), field(EffectsWorkbench.class, "selectedGroup").getInt(sheet));
            assertNotNull(findHit(hits, "field.bass.mode"));
            var listScroll = (EffectsMotion.Scroll) field(EffectsWorkbench.class, "browserScroll").get(sheet);
            var detailScroll = (EffectsMotion.Scroll) field(EffectsWorkbench.class, "scroll").get(sheet);
            sheet.onDWheelReceived(browser.list().centerX() / 2, browser.list().centerY() / 2, -120);
            assertEquals(54, listScroll.target());
            assertEquals(0, detailScroll.target());
            sheet.onDWheelReceived(browser.detail().centerX() / 2, browser.detail().centerY() / 2, -120);
            assertEquals(54, listScroll.target());
            Box enabledOnly = hitBox(findHit(hits, "category.ENABLED"));
            sheet.onMouseClicked(enabledOnly.centerX() / 2, enabledOnly.centerY() / 2, 0);
            settle(sheet);
            render(sheet, width, height, output("browser-enabled"));
            assertEquals(0, listScroll.target());
            assertEquals(ViperWorkbenchCatalog.Category.ENABLED, field(EffectsWorkbench.class, "category").get(sheet));
            assertEquals(-1, field(EffectsWorkbench.class, "selectedGroup").getInt(sheet));
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void pagingAndFilteringEffectsLeaveTheSelectedEditorAndItsHitBoxesIndependent() throws Exception {
        EffectsWorkbench sheet = fixture(928, 473, "EFFECTS");
        try {
            List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
            render(sheet, 928, 473, null);
            Box initial = hitBox(findHit(hits, "field.convolver.wet.slider"));
            Box next = hitBox(findHit(hits, "effects.next"));
            sheet.onMouseClicked(next.centerX() / 2, next.centerY() / 2, 0);
            settle(sheet);
            render(sheet, 928, 473, output("effects-next-page"));
            assertEquals(initial, hitBox(findHit(hits, "field.convolver.wet.slider")));
            assertNotNull(findHit(hits, "group.title.dynamicEq"));
            Box back = hitBox(findHit(hits, "effects.previous"));
            sheet.onMouseClicked(back.centerX() / 2, back.centerY() / 2, 0);
            settle(sheet);
            render(sheet, 928, 473, null);
            assertNotNull(findHit(hits, "group.title.convolver"));
            Box bass = hitBox(findHit(hits, "category.BASS"));
            sheet.onMouseClicked(bass.centerX() / 2, bass.centerY() / 2, 0);
            assertTrue(hits.isEmpty(), "更换分类后不能继续操作上一个模块");
            settle(sheet);
            render(sheet, 928, 473, output("effects-bass-category"));
            assertEquals(ViperWorkbenchCatalog.Category.BASS, field(EffectsWorkbench.class, "category").get(sheet));
            Box effect = hitBox(findHit(hits, "group.title.bass"));
            sheet.onMouseClicked(effect.centerX() / 2, effect.centerY() / 2, 0);
            settle(sheet);
            render(sheet, 928, 473, output("effects-bass-edited"));
            assertNotNull(findHit(hits, "field.bass.mode"));
            assertNotNull(findHit(hits, "field.bass.frequency.value"));
            for (Object hit : hits) {
                String id = (String) field(hit.getClass(), "id").get(hit);
                assertFalse(id.startsWith("field.convolver.") || id.equals("group.title.convolver"), id);
            }
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void inlineEqualizerSharesTheRealCurveAndOpensTheFullBandEditor() throws Exception {
        EffectsWorkbench sheet = fixture(700, 445, "EFFECTS");
        try {
            List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
            render(sheet, 700, 445, null);
            Box equalizer = hitBox(findHit(hits, "group.title.equalizer"));
            sheet.onMouseClicked(equalizer.centerX() / 2, equalizer.centerY() / 2, 0);
            settle(sheet);
            render(sheet, 700, 445, output("effects-embedded-eq"));
            assertEquals("EFFECTS", field(EffectsWorkbench.class, "current").get(sheet).toString());
            assertNotNull(findHit(hits, "eq.graph"));
            assertNotNull(findHit(hits, "eq.value"));
            Box enabled = hitBox(findHit(hits, "category.ENABLED"));
            sheet.onMouseClicked(enabled.centerX() / 2, enabled.centerY() / 2, 0);
            settle(sheet);
            Frame frame = render(sheet, 700, 445, output("effects-enabled-eq"));
            assertTrue(frame.geometry.texts.stream().anyMatch(t -> t.shown.equals("目标增益曲线")));
            Box full = hitBox(findHit(hits, "group.eq.editor"));
            Box only = hitBox(findHit(hits, "group.title.equalizer"));
            assertTrue(full.y() > only.bottom() && full.y() - only.bottom() < EffectsLayout.Browser.PITCH);
            sheet.onMouseClicked(full.centerX() / 2, full.centerY() / 2, 0);
            assertEquals("EQ", field(EffectsWorkbench.class, "current").get(sheet).toString());
            settle(sheet);
            render(sheet, 700, 445, null);
            assertNotNull(findHit(hits, "eq.fader.0"));
        } finally { sheet.onHostClosed(); }
    }

    private static long coverPixels(Bitmap pixels, Box cover) {
        long signature = 0;
        for (int y = (int) cover.y() + 115; y < cover.bottom() - 158; y++) {
            for (int x = (int) cover.x() + 25; x < cover.right() - 25; x++) {
                signature = signature * 31 + pixels.getColor(x, y);
            }
        }
        return signature;
    }

    @Test
    void presetSelectionDoesNotFlashUnrelatedButtons() throws Exception {
        EffectsWorkbench sheet = fixture(928, 473, "PRESETS");
        try {
            var hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
            render(sheet, 928, 473, null);
            Box other = hitBox(findHit(hits, "preset.use.夜间聆听"));
            Box master = hitBox(findHit(hits, "rail.master"));
            assertTrue(hitBox(findHit(hits, "preset.body.人声与钢琴")).right()
                    <= hitBox(findHit(hits, "preset.use.人声与钢琴")).x());
            long[] signature = new long[1];
            Consumer<Bitmap> sample = pixels -> {
                long result = 0;
                for (int y = (int) other.y(); y < other.bottom(); y++)
                    for (int x = (int) other.x(); x < other.right(); x++) result = result * 31 + pixels.getColor(x, y);
                for (int y = (int) master.y(); y < master.bottom(); y++)
                    for (int x = (int) master.x(); x < master.right(); x++) result = result * 31 + pixels.getColor(x, y);
                signature[0] = result;
            };
            render(sheet, 928, 473, null, sample);
            long before = signature[0];
            Field clock = field(EffectsWorkbench.class, "now");
            field(EffectsWorkbench.class, "pendingPreset").set(sheet, "人声与钢琴");
            field(EffectsWorkbench.class, "pendingSince").setLong(sheet, FRAME_TIME);
            field(EffectsWorkbench.class, "busy").setBoolean(sheet, true);
            clock.setLong(sheet, FRAME_TIME + 180_000_000L);
            render(sheet, 928, 473, null);
            clock.setLong(sheet, FRAME_TIME + 340_000_000L);
            render(sheet, 928, 473, output("plan-pending"), sample);
            assertEquals(before, signature[0]);
            assertEquals("自然低音 · 温暖声场", field(EffectsWorkbench.class, "active").get(sheet));
            field(EffectsWorkbench.class, "pendingPreset").set(sheet, null);
            field(EffectsWorkbench.class, "busy").setBoolean(sheet, false);
            field(EffectsWorkbench.class, "active").set(sheet, "人声与钢琴");
            render(sheet, 928, 473, null);
            clock.setLong(sheet, FRAME_TIME + 470_000_000L);
            Frame changing = render(sheet, 928, 473, output("plan-changing"), sample);
            assertEquals(before, signature[0]);
            settle(sheet);
            Frame done = render(sheet, 928, 473, output("plan-applied"), sample);
            assertNotEquals(changing.pixels, done.pixels);
            assertEquals(before, signature[0]);
            assertEquals(other, hitBox(findHit(hits, "preset.use.夜间聆听")));
            assertNotNull(findHit(hits, "preset.use.自然低音 · 温暖声场"));
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void presetGraphRetargetsAcrossDifferentBandCounts() {
        PresetMotion motion = new PresetMotion();
        double[] endpoints = {20, 20000};
        motion.sample(endpoints, new double[]{0, 0}, 0, 1);
        motion.sample(new double[]{20, 1000, 20000}, new double[]{8, 8, 8}, 0, 1);
        assertEquals(0, motion.gain(24), .001);
        motion.sample(endpoints, new double[]{8, 8}, 90_000_000L, 1);
        double mid = motion.gain(24);
        assertTrue(mid > 0 && mid < 8);
        motion.sample(endpoints, new double[]{-6, -6}, 90_000_000L, 1);
        assertEquals(mid, motion.gain(24), .001);
        motion.sample(endpoints, new double[]{-6, -6}, 95_000_000L, 0);
        assertEquals(-6, motion.gain(24), .001);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void acousticCompletionsIgnoreStaleWritesAndReplayMatchingSuccessTips() throws Exception {
        EffectsWorkbench sheet = fixture(700, 445, "ACOUSTICS");
        try {
            Class<?> type = Arrays.stream(EffectsWorkbench.class.getDeclaredClasses())
                    .filter(c -> c.getSimpleName().equals("AcousticSwitch")).findFirst().orElseThrow();
            Object water = Enum.valueOf((Class<Enum>) type, "WATER");
            Map<Object, Long> pending = (Map<Object, Long>) field(EffectsWorkbench.class, "pendingAcoustics").get(sheet);
            Method finish = EffectsWorkbench.class.getDeclaredMethod("finishAcousticSwitch", type, long.class, boolean.class, Exception.class);
            finish.setAccessible(true);
            pending.put(water, 2L);
            finish.invoke(sheet, water, 1L, false, null);
            assertTrue(field(EffectsWorkbench.class, "submersion").getBoolean(sheet));
            assertEquals(2L, pending.get(water));
            finish.invoke(sheet, water, 2L, true, null);
            render(sheet, 700, 445, null);
            settle(sheet);
            render(sheet, 700, 445, output("scene-saved"));
            pending.put(water, 3L);
            finish.invoke(sheet, water, 3L, true, null);
            render(sheet, 700, 445, null);
            assertEquals(field(EffectsWorkbench.class, "now").getLong(sheet), field(EffectsWorkbench.class, "feedbackAt").getLong(sheet));
            clickPage(sheet, "EFFECTS");
            settle(sheet);
            render(sheet, 700, 445, null);
            assertEquals("参数修改后自动保存", field(EffectsWorkbench.class, "shownStatus").get(sheet));
            pending.put(water, 4L);
            finish.invoke(sheet, water, 4L, false, new IllegalStateException("测试失败"));
            assertFalse(field(EffectsWorkbench.class, "submersion").getBoolean(sheet));
            assertTrue(field(EffectsWorkbench.class, "rainfall").getBoolean(sheet));
            assertTrue(pending.isEmpty());
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void changingTheEffectAgainInMidFlightDoesNotReplaceTheVisibleWave() throws Exception {
        EffectsWorkbench sheet = fixture(700, 445, "EFFECTS");
        try {
            var hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
            Box detail = ((EffectsLayout) field(EffectsWorkbench.class, "layout").get(sheet)).toolbarRows(false).browser().detail();
            Box cover = EffectsLayout.Editor.fit(detail).cover();
            assertNotNull(cover);
            long[] shape = new long[1];
            Consumer<Bitmap> capture = image -> shape[0] = coverPixels(image, cover);
            render(sheet, 700, 445, null, capture);
            long initial = shape[0];
            Box bass = hitBox(findHit(hits, "group.title.bass"));
            sheet.onMouseClicked(bass.centerX() / 2, bass.centerY() / 2, 0);
            render(sheet, 700, 445, null, capture);
            assertEquals(initial, shape[0], "点击瞬间不能把旧波形替换掉");
            field(EffectsWorkbench.class, "now").setLong(sheet, FRAME_TIME + 94_000_000L);
            render(sheet, 700, 445, output("effect-morph-middle"), capture);
            assertNotEquals(initial, shape[0]);
            long intermediate = shape[0];
            Box equalizer = hitBox(findHit(hits, "group.title.equalizer"));
            sheet.onMouseClicked(equalizer.centerX() / 2, equalizer.centerY() / 2, 0);
            render(sheet, 700, 445, output("effect-morph-interrupted"), capture);
            assertEquals(intermediate, shape[0], "同一时刻改向不能改变已显示的线条");
            settle(sheet);
            render(sheet, 700, 445, null, capture);
            assertNotEquals(intermediate, shape[0]);
            assertNotNull(findHit(hits, "eq.graph"));
            assertTrue(((List<?>) field(EffectsWorkbench.class, "oldDetails").get(sheet)).isEmpty());
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void parameterDragRedrawsTheArtworkAndCancellationRestoresTheOriginalValue() throws Exception {
        EffectsWorkbench sheet = fixture(700, 445, "EFFECTS");
        try {
            var hits = (List<?>) field(EffectsWorkbench.class, "hits").get(sheet);
            Box detail = ((EffectsLayout) field(EffectsWorkbench.class, "layout").get(sheet)).toolbarRows(false).browser().detail();
            Box cover = EffectsLayout.Editor.fit(detail).cover();
            assertNotNull(cover);
            long[] captured = new long[1];
            Consumer<Bitmap> sample = pixels -> captured[0] = coverPixels(pixels, cover);
            render(sheet, 700, 445, null, sample);
            long before = captured[0];
            var target = findHit(hits, "field.convolver.wet.slider");
            Box track = hitBox(target);
            assertTrue(track.x() > cover.right());
            assertTrue(track.width() > detail.width() * .5);
            Method begin = EffectsWorkbench.class.getDeclaredMethod("beginDrag", target.getClass());
            Method drag = EffectsWorkbench.class.getDeclaredMethod("applyDrag", double.class, double.class);
            Method finish = EffectsWorkbench.class.getDeclaredMethod("finishDrag", boolean.class);
            begin.setAccessible(true);
            drag.setAccessible(true);
            finish.setAccessible(true);
            begin.invoke(sheet, target);
            drag.invoke(sheet, track.x() + track.width() * .3, track.centerY());
            render(sheet, 700, 445, output("effects-parameter-drag"), sample);
            assertNotEquals(before, captured[0], "拖动卷积比例时封面的线条要跟手");
            finish.invoke(sheet, false);
            render(sheet, 700, 445, null);
            settle(sheet);
            render(sheet, 700, 445, output("effects-parameter-cancel"), sample);
            assertEquals(before, captured[0], "取消拖动后应平滑回到原图形");
            ViperPresetEditor editor = (ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(sheet);
            int group = editor.groupIndex("convolver");
            assertEquals(1, editor.getNumber(group, editor.fieldIndex(group, "wet"), 0), .0001);
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void allCategoriesAndDeepEditorScrollPositionsStayContained() throws Exception {
        for (ViperWorkbenchCatalog.Category category : ViperWorkbenchCatalog.Category.values()) {
            EffectsWorkbench workbench = fixture(928, 508, "EFFECTS");
            try {
                field(EffectsWorkbench.class, "category").set(workbench, category);
                render(workbench, 928, 508, output("category-" + category.name().toLowerCase(Locale.ROOT)));
                scrollTo(workbench, "scroll", 1);
                render(workbench, 928, 508, output("category-" + category.name().toLowerCase(Locale.ROOT) + "-end"));
            } finally { workbench.onHostClosed(); }
        }
        for (int width : new int[]{928, 360}) {
            for (String group : new String[]{"fetCompressor", "jdspReverb", "multibandCompressor", "dynamicEq"}) {
                EffectsWorkbench workbench = fixture(width, 508, "EFFECTS");
                try {
                    ViperPresetEditor editor = (ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(workbench);
                    field(EffectsWorkbench.class, "selectedGroup").setInt(workbench, editor.groupIndex(group));
                    field(EffectsWorkbench.class, "advanced").setBoolean(workbench, true);
                    if ("dynamicEq".equals(group)) new ViperDynamicEqModel(editor).setBandCountQuiet(10);
                    for (double fraction : new double[]{0, .5, 1}) {
                        render(workbench, width, 508, null);
                        scrollTo(workbench, "scroll", fraction);
                        render(workbench, width, 508, output("editor-" + group + "-" + width + "-" + (int) (fraction * 100)));
                    }
                } finally { workbench.onHostClosed(); }
            }
        }
    }

    @Test
    void tenAndThirtyOneBandEqualizersRenderAtTopFadersAndOutput() throws Exception {
        for (int count : new int[]{10, 31}) {
            for (int width : new int[]{928, 360}) {
                EffectsWorkbench workbench = fixture(width, 560, "EQ");
                try {
                    new ViperEqualizerModel((ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(workbench)).setBandCountQuiet(count);
                    for (double fraction : new double[]{0, .45, 1}) {
                        render(workbench, width, 560, null);
                        scrollTo(workbench, "scroll", fraction);
                        render(workbench, width, 560, output("eq-" + count + "bands-" + width + "-" + (int) (fraction * 100)));
                    }
                } finally { workbench.onHostClosed(); }
            }
        }
    }

    @Test
    void popupAndLongErrorDialogsUseActualAnimatedAndClippedRenderer() throws Exception {
        for (Theme theme : Arrays.copyOf(THEMES, 2)) {
            EffectsWorkbench workbench = fixture(360, 430, "EQ");
            try {
                theme(workbench, theme.palette);
                render(workbench, 360, 430, null);
                Method open = EffectsWorkbench.class.getDeclaredMethod("openEqPresets", Box.class);
                open.setAccessible(true);
                open.invoke(workbench, new Box(180, 220, 140, 32));
                settle(workbench);
                render(workbench, 360, 430, output("menu-" + theme.name));
                invoke(workbench, "closeMenu");
                field(EffectsWorkbench.class, "now").setLong(workbench, field(EffectsWorkbench.class, "now").getLong(workbench) + 60_000_000L);
                render(workbench, 360, 430, output("menu-exit-" + theme.name));
                settle(workbench);
                render(workbench, 360, 430, null);
                invoke(workbench, "openSaveAs");
                field(EffectsWorkbench.class, "dialogTitle").set(workbench, "保存为独立方案 · 不覆盖原文件与同名方案");
                field(EffectsWorkbench.class, "dialogBody").set(workbench, "保存全部效果参数并选用新方案。原文件保留，不覆盖同名文件。\n请确认完整名称与文件目录。长文本必须能滚动，底部按钮固定。");
                field(EffectsWorkbench.class, "inputError").set(workbench, "这个名字已经存在，请换一个名称。\n不要包含路径分隔符、非法字符或仅包含空白。\n这里的长错误提示必须完整显示在独立可滚动正文中，而不是盖住确认按钮。".repeat(3));
                ((TextField) field(EffectsWorkbench.class, "input").get(workbench)).setText("名称很长的独立预设 · 保留原方案 · 精细调音与空间环境测试");
                settle(workbench);
                render(workbench, 360, 430, output("dialog-long-" + theme.name));
                scrollTo(workbench, "dialogScroll", 1);
                render(workbench, 360, 430, output("dialog-long-end-" + theme.name));
                List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(workbench);
                Box accept = hitBox(findHit(hits, "dialog.accept"));
                Box clip = (Box) field(EffectsWorkbench.class, "dialogViewport").get(workbench);
                assertTrue(clip.bottom() <= accept.y() - 2, "长错误不能压到固定按钮");
                invoke(workbench, "closeDialog");
                field(EffectsWorkbench.class, "now").setLong(workbench, field(EffectsWorkbench.class, "now").getLong(workbench) + 60_000_000L);
                render(workbench, 360, 430, output("dialog-exit-" + theme.name));
                assertTrue(((List<?>) field(EffectsWorkbench.class, "hits").get(workbench)).isEmpty(), "退场期间不得误点下层");
            } finally { workbench.onHostClosed(); }
        }
    }

    @Test
    void pressFeedbackAndInterruptedNavigationKeepTheirActualHitTargets() throws Exception {
        EffectsWorkbench workbench = fixture(928, 508, "PRESETS");
        try {
            Frame idle = render(workbench, 928, 508, output("interaction-idle"));
            Object target = findHit((List<?>) field(EffectsWorkbench.class, "hits").get(workbench), "preset.create");
            Box targetBox = hitBox(target);
            field(EffectsWorkbench.class, "mouseX").setDouble(workbench, targetBox.centerX());
            field(EffectsWorkbench.class, "mouseY").setDouble(workbench, targetBox.centerY());
            Method sample = EffectsWorkbench.class.getDeclaredMethod("samplePress", boolean.class);
            sample.setAccessible(true);
            sample.invoke(workbench, true);
            render(workbench, 928, 508, null);
            field(EffectsWorkbench.class, "now").setLong(workbench, FRAME_TIME + 120_000_000L);
            Frame pressed = render(workbench, 928, 508, output("interaction-pressed"));
            assertNotEquals(idle.pixels, pressed.pixels);
            assertEquals(targetBox, hitBox(findHit((List<?>) field(EffectsWorkbench.class, "hits").get(workbench), "preset.create")), "按压形状不改稳定命中盒");
            sample.invoke(workbench, false);
            render(workbench, 928, 508, null);
            settle(workbench);
            render(workbench, 928, 508, output("interaction-release"));
            Field current = field(EffectsWorkbench.class, "current");
            Method navigate = EffectsWorkbench.class.getDeclaredMethod("navigate", current.getType(), int.class);
            navigate.setAccessible(true);
            @SuppressWarnings({"rawtypes", "unchecked"}) Object eq = Enum.valueOf((Class<Enum>) current.getType(), "EQ");
            @SuppressWarnings({"rawtypes", "unchecked"}) Object ambient = Enum.valueOf((Class<Enum>) current.getType(), "AMBIENT");
            navigate.invoke(workbench, eq, -1);
            for (int milliseconds : new int[]{0, 60, 120, 200, 350}) {
                field(EffectsWorkbench.class, "now").setLong(workbench, FRAME_TIME + 4_120_000_000L + milliseconds * 1_000_000L);
                render(workbench, 928, 508, output("navigation-" + milliseconds));
            }
            navigate.invoke(workbench, ambient, -1);
            field(EffectsWorkbench.class, "now").setLong(workbench, field(EffectsWorkbench.class, "now").getLong(workbench) + 60_000_000L);
            navigate.invoke(workbench, eq, -1);
            render(workbench, 928, 508, output("navigation-interrupted"));
            for (int i = 0; i < 4; i++) {
                Field now = field(EffectsWorkbench.class, "now");
                now.setLong(workbench, now.getLong(workbench) + Math.round(330_000_000 / SheetClock.speed()));
                render(workbench, 928, 508, null);
            }
            settle(workbench);
            render(workbench, 928, 508, output("navigation-settled"));
            assertTrue(((List<?>) field(EffectsWorkbench.class, "departing").get(workbench)).isEmpty());
            invoke(workbench, "flipReducedMotion");
            render(workbench, 928, 508, output("reduced-motion"));
            assertEquals(0, ((EffectsMotion.Spring) field(EffectsWorkbench.class, "pageOffset").get(workbench)).value(FRAME_TIME + 10_000_000_000L));
        } finally { workbench.onHostClosed(); }
    }

    private static int contrastAt(Bitmap image, double x, double cy, double width, int halfHeight) {
        int background = image.getColor((int) x, (int) cy - halfHeight - 1) & 255;
        int peak = 0;
        for (int iy = (int) cy - halfHeight; iy <= cy + halfHeight; iy++) {
            for (int ix = (int) Math.ceil(x + 1); ix < x + width - 1; ix++) {
                peak = Math.max(peak, Math.abs((image.getColor(ix, iy) & 255) - background));
            }
        }
        return peak;
    }

    private static void clickPage(EffectsWorkbench sheet, String page) throws Exception {
        Box box = hitBox(findHit((List<?>) field(EffectsWorkbench.class, "hits").get(sheet), "nav." + page));
        sheet.onMouseClicked(box.centerX() / 2, box.centerY() / 2, 0);
    }

    @Test
    void reversingPageNavigationCarriesTheDepartingOpacityPositionAndSpeed() throws Exception {
        EffectsWorkbench sheet = fixture(700, 445, "PRESETS");
        try {
            render(sheet, 700, 445, null);
            clickPage(sheet, "EQ");
            long now = FRAME_TIME + Math.round(270_000_000.0 / SheetClock.speed());
            field(EffectsWorkbench.class, "now").setLong(sheet, now);
            render(sheet, 700, 445, output("page-midway"));
            var exits = (List<?>) field(EffectsWorkbench.class, "departing").get(sheet);
            Object plan = exits.get(0);
            var fade = (EffectsMotion) field(plan.getClass(), "opacity").get(plan);
            var slide = (EffectsMotion.Spring) field(plan.getClass(), "offset").get(plan);
            double opacity = fade.value(now), position = slide.value(now), velocity = slide.velocity(now);
            assertTrue(opacity > 0 && opacity < 1);
            assertTrue(position < 0 && velocity < 0);
            clickPage(sheet, "PRESETS");
            var arrival = (EffectsMotion.Spring) field(EffectsWorkbench.class, "pageOffset").get(sheet);
            assertEquals(opacity, ((EffectsMotion) field(EffectsWorkbench.class, "pageOpacity").get(sheet)).value(now), .0001);
            assertEquals(position, arrival.value(now), .0001);
            assertEquals(velocity, arrival.velocity(now), .0001);
            settle(sheet);
            render(sheet, 700, 445, null);
            assertTrue(exits.isEmpty());
            assertNotNull(findHit((List<?>) field(EffectsWorkbench.class, "hits").get(sheet), "preset.create"));
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void realHeadingGlyphsAppearInOrderAndAnInterruptionNeverRevealsTheHiddenTail() throws Exception {
        int width = 928, height = 473;
        EffectsWorkbench sheet = fixture(width, height, "PRESETS");
        try {
            render(sheet, width, height, null);
            Box bar = ((EffectsLayout) field(EffectsWorkbench.class, "layout").get(sheet)).toolbar;
            double x = bar.x() + 53, cy = bar.y() + 27;
            double head = EffectsTypography.heading().getStringWidthD("响");
            double tail = x + EffectsTypography.heading().getStringWidthD("响度均");
            double sub = EffectsTypography.caption().getStringWidthD("自");
            double last = x + EffectsTypography.caption().getStringWidthD("自动平衡不同曲目的音");
            Field time = field(EffectsWorkbench.class, "now");
            double unit = 3_000_000.0 / SheetClock.speed();
            clickPage(sheet, "LOUDNESS");
            time.setLong(sheet, FRAME_TIME + Math.round(120 * unit));
            render(sheet, width, height, output("heading-first"), image -> {
                assertTrue(contrastAt(image, x, cy - 9, head, 10) > 60);
                assertEquals(0, contrastAt(image, tail, cy - 9, head, 10));
                assertEquals(0, contrastAt(image, last, cy + 12, sub, 7));
            });
            clickPage(sheet, "AMBIENT");
            time.setLong(sheet, FRAME_TIME + Math.round(140 * unit));
            render(sheet, width, height, output("heading-reversed"), image -> {
                assertTrue(contrastAt(image, x, cy - 9, head, 10) > 20);
                assertEquals(0, contrastAt(image, tail, cy - 9, head, 10));
            });
            clickPage(sheet, "LOUDNESS");
            time.setLong(sheet, FRAME_TIME + Math.round(146 * unit));
            render(sheet, width, height, output("heading-rapid"), image -> {
                assertTrue(contrastAt(image, x, cy - 9, head, 10) > 20, "两次连按时上个可见的首字应继续淡出");
                assertEquals(0, contrastAt(image, tail, cy - 9, head, 10));
            });
            time.setLong(sheet, FRAME_TIME + Math.round(250 * unit));
            render(sheet, width, height, null);
            time.setLong(sheet, FRAME_TIME + Math.round(360 * unit));
            render(sheet, width, height, output("heading-caption"), image -> {
                assertTrue(contrastAt(image, tail, cy - 9, head, 10) > 35);
                assertTrue(contrastAt(image, x, cy + 12, sub, 7) > 70);
                assertEquals(0, contrastAt(image, last, cy + 12, sub, 7));
            });
            time.setLong(sheet, FRAME_TIME + Math.round(480 * unit));
            render(sheet, width, height, null);
            time.setLong(sheet, FRAME_TIME + Math.round(600 * unit));
            render(sheet, width, height, output("heading-rest"), image -> {
                assertTrue(contrastAt(image, tail, cy - 9, head, 10) > 150);
                assertTrue(contrastAt(image, last, cy + 12, sub, 7) > 80);
            });
            invoke(sheet, "flipReducedMotion");
            clickPage(sheet, "PRESETS");
            time.setLong(sheet, time.getLong(sheet) + 100_000_000L);
            Frame reduced = render(sheet, width, height, output("heading-reduced"), image ->
                    assertTrue(contrastAt(image, tail, cy - 9, head, 10) > 150));
            assertTrue(reduced.geometry.texts.stream().anyMatch(t -> t.shown.equals("ViPER · 选择并管理音效方案")));
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void aLongFirstFrameResumesTheHeadingInsteadOfSkippingTheCascade() throws Exception {
        EffectsWorkbench sheet = fixture(700, 445, "PRESETS");
        try {
            render(sheet, 700, 445, null);
            clickPage(sheet, "LOUDNESS");
            Box bar = ((EffectsLayout) field(EffectsWorkbench.class, "layout").get(sheet)).toolbar;
            Field time = field(EffectsWorkbench.class, "now");
            double x = bar.x() + 53, cy = bar.y() + 18;
            double width = EffectsTypography.heading().getStringWidthD("响");
            double last = x + EffectsTypography.heading().getStringWidthD("响度均");
            double unit = 3_000_000.0 / SheetClock.speed();
            time.setLong(sheet, FRAME_TIME + Math.round(69 * unit));
            render(sheet, 700, 445, null);
            // 首次载入页面时的长帧。下一次绘制仍有明显的首尾亮度差，随后正常收尾。
            time.setLong(sheet, FRAME_TIME + Math.round(1768 * unit));
            render(sheet, 700, 445, output("heading-resume"), image -> {
                assertTrue(contrastAt(image, x, cy, width, 10) > 140);
                assertTrue(contrastAt(image, last, cy, width, 10) < 60);
            });
            for (int ms : new int[]{1868, 1968, 2068}) {
                time.setLong(sheet, FRAME_TIME + Math.round(ms * unit));
                render(sheet, 700, 445, null);
            }
            Frame end = render(sheet, 700, 445, null, image ->
                    assertTrue(contrastAt(image, last, cy, width, 10) > 150));
            assertTrue(end.geometry.texts.stream().anyMatch(t -> t.shown.equals("自动平衡不同曲目的音量")));
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void compactCaptionFitsBeforeUndoAndEditingTheNameDoesNotRestartTheHeading() throws Exception {
        EffectsWorkbench sheet = fixture(360, 430, "PRESETS");
        try {
            ViperPresetEditor editor = (ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(sheet);
            ViperPresetEditor before = editor.copy();
            new ViperEqualizerModel(editor).flattenQuiet();
            EffectsEdits edits = (EffectsEdits) field(EffectsWorkbench.class, "edits").get(sheet);
            assertTrue(edits.finish(before, editor), "预先做一次编辑，使撤销按钮可命中");
            Field name = field(ViperPresetEditor.class, "targetName");
            name.set(editor, "Studio · 音乐现场（爵士与弦乐）".repeat(4));
            render(sheet, 360, 430, null);
            clickPage(sheet, "EQ");
            Field clock = field(EffectsWorkbench.class, "now");
            for (int ms : new int[]{100, 200}) {
                clock.setLong(sheet, FRAME_TIME + Math.round(3_000_000.0 * ms / SheetClock.speed()));
                render(sheet, 360, 430, null);
            }
            clock.setLong(sheet, FRAME_TIME + Math.round(3_000_000.0 * 260 / SheetClock.speed()));
            render(sheet, 360, 430, output("heading-narrow-mid"));
            clock.setLong(sheet, FRAME_TIME + Math.round(3_000_000.0 * 370 / SheetClock.speed()));
            render(sheet, 360, 430, null);
            clock.setLong(sheet, FRAME_TIME + Math.round(3_000_000.0 * 480 / SheetClock.speed()));
            Frame full = render(sheet, 360, 430, output("heading-narrow-rest"));
            TextInk caption = full.geometry.texts.stream().filter(t -> t.shown.startsWith("正在编辑")).findFirst().orElseThrow();
            assertTrue(caption.shown.endsWith("…"));
            Box undo = hitBox(findHit((List<?>) field(EffectsWorkbench.class, "hits").get(sheet), "undo"));
            assertTrue(caption.ink.right() < undo.x());
            name.set(editor, "短名");
            Frame renamed = render(sheet, 360, 430, null);
            assertTrue(renamed.geometry.texts.stream().anyMatch(t -> t.shown.startsWith("正在编辑 · 短名")));
        } finally { sheet.onHostClosed(); }
    }

    @Test
    void workbenchFontsUseReadablePixelSizesInsteadOfHalfSizeNames() {
        assertEquals(20, EffectsTypography.title().sizePx, .001);
        assertEquals(20, EffectsTypography.heading().sizePx, .001);
        assertEquals(17, EffectsTypography.section().sizePx, .001);
        assertEquals(14, EffectsTypography.label().sizePx, .001);
        assertEquals(16, EffectsTypography.body().sizePx, .001);
        assertEquals(12.5, EffectsTypography.caption().sizePx, .001);
        assertEquals(12.5, EffectsTypography.captionStrong().sizePx, .001);
        assertSame(FontManager.pf32, EffectsTypography.body(), "借用已登记的字体，保持换字体与回退链一致");
        assertSame(FontManager.pf28bold, EffectsTypography.label());
        assertTrue(EffectsTypography.label().getStringWidthD("导入预设") + 42 < 156,
                "新字号与工具栏按钮必须同时适配，不能靠截断压回去");
    }

    @Test
    void lightAndDarkThemeSnapshotsRenderAndKeepSemanticMessagesLive() throws Exception {
        EffectsPalette[] palettes = {
                EffectsPalette.fromColors(0x211821, 0x30212C, 0x493342, 0x604252, 0xFFF7FB, 0xC2AAB7, 0xE48AAB),
                EffectsPalette.fromColors(0xF4F0EA, 0xFFFCF7, 0xE7DDD1, 0xD4C6B8, 0x2A2723, 0x817970, 0xB85C38)
        };
        Method apply = EffectsWorkbench.class.getDeclaredMethod("applyPalette", EffectsPalette.class);
        apply.setAccessible(true);
        for (int i = 0; i < palettes.length; i++) {
            for (String page : new String[]{"PRESETS", "EQ", "LOUDNESS", "EFFECTS", "ACOUSTICS", "AMBIENT"}) {
                EffectsWorkbench workbench = fixture(928, 508, page);
                try {
                    apply.invoke(workbench, palettes[i]);
                    render(workbench, 928, 508, output("theme-" + i + "-" + page.toLowerCase()));
                    assertEquals(palettes[i].background(), field(EffectsWorkbench.class, "BACKGROUND").getInt(workbench));
                    assertEquals(palettes[i].primary(), field(EffectsWorkbench.class, "PRIMARY").getInt(workbench));
                    assertEquals(palettes[i].text(), field(EffectsWorkbench.class, "TEXT").getInt(workbench));
                } finally { workbench.onHostClosed(); }
            }
        }
        EffectsWorkbench workbench = fixture(928, 508, "PRESETS");
        try {
            Field tone = field(EffectsWorkbench.class, "noticeTone");
            @SuppressWarnings({"unchecked", "rawtypes"})
            Object success = Enum.valueOf((Class<Enum>) tone.getType(), "SUCCESS");
            tone.set(workbench, success);
            apply.invoke(workbench, palettes[0]);
            int first = field(EffectsWorkbench.class, "GREEN").getInt(workbench);
            apply.invoke(workbench, palettes[1]);
            assertNotEquals(first, field(EffectsWorkbench.class, "GREEN").getInt(workbench));
            assertSame(success, tone.get(workbench), "消息只保存语义，主题切换不得冻结旧提示色");
        } finally { workbench.onHostClosed(); }
    }

    @Test
    void shortWindowsUseTopNavigationAndNarrowEqStillOffersItsViewControl() throws Exception {
        assertFalse(EffectsLayout.calculate(1800, 450, 0).rail, "矮窗口不能裁掉侧栏底部分类");
        EffectsWorkbench workbench = fixture(360, 560, "EQ");
        try {
            render(workbench, 360, 560, output("narrow-eq-controls"));
            List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(workbench);
            assertNotNull(findHit(hits, "eq.view.compact"));
        } finally { workbench.onHostClosed(); }
    }

    @Test
    void wrappedNumericControlsDoNotOverlapTheirHintOrSlider() throws Exception {
        EffectsWorkbench workbench = fixture(360, 560, "EFFECTS");
        try {
            ViperPresetEditor editor = (ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(workbench);
            field(EffectsWorkbench.class, "selectedGroup").set(workbench, editor.groupIndex("fetCompressor"));
            field(EffectsWorkbench.class, "advanced").set(workbench, true);
            render(workbench, 360, 560, output("narrow-fet-fields"));
            List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(workbench);
            EffectsLayout.Box value = hitBox(findHit(hits, "field.fetCompressor.threshold.value"));
            EffectsLayout.Box slider = hitBox(findHit(hits, "field.fetCompressor.threshold.slider"));
            assertTrue(slider.y() >= value.bottom() + 4);
            assertTrue(value.width() >= EffectsTypography.label().getStringWidthD("-18.0 dB 配置") + 12);
        } finally { workbench.onHostClosed(); }
    }

    @Test
    void renderAllMajorPagesAtWideAndCompactWidths() throws Exception {
        for (String page : new String[]{"PRESETS", "EQ", "LOUDNESS", "EFFECTS", "ACOUSTICS", "AMBIENT"}) {
            for (int width : new int[]{1000, 560, 360}) {
                int height = width == 360 ? 560 : 670;
                EffectsWorkbench workbench = fixture(width, height, page);
                try { render(workbench, width, height, output(page.toLowerCase() + "-" + width)); }
                finally { workbench.onHostClosed(); }
            }
        }
    }

    @Test
    void commonEffectsLeadWithConvolutionAndExposeOnlyApplicableSettings() throws Exception {
        EffectsWorkbench workbench = fixture(1000, 670, "EFFECTS");
        try {
            ViperPresetEditor editor = (ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(workbench);
            Frame common = render(workbench, 1000, 670, output("common-effects"));
            List<String> labels = common.geometry.texts.stream().map(TextInk::source).toList();
            String convolution = editor.groupDisplayName(editor.groupIndex("convolver"));
            assertTrue(labels.contains(convolution));
            List<?> cards = (List<?>) field(EffectsWorkbench.class, "hits").get(workbench);
            Box first = hitBox(findHit(cards, "group.title.convolver"));
            Box second = hitBox(findHit(cards, "group.title.equalizer"));
            assertEquals(first.y(), second.y(), .001);
            assertTrue(first.right() < second.x(), "第一行应按从左到右的顺序展示卷积和均衡器");
            assertTrue(labels.contains("需选择卷积文件"));
            field(EffectsWorkbench.class, "selectedGroup").set(workbench, editor.groupIndex("convolver"));
            render(workbench, 1000, 670, output("convolver-mix"));
            assertNotNull(findHit((List<?>) field(EffectsWorkbench.class, "hits").get(workbench),
                    "field.convolver.wet.slider"));
            field(EffectsWorkbench.class, "selectedGroup").set(workbench, -1);
            Box filter = hitBox(findHit(cards, "category.ENABLED"));
            workbench.onMouseClicked(filter.centerX() / 2, filter.centerY() / 2, 0);
            Frame leaving = render(workbench, 1000, 670, output("effects-retiring"));
            assertTrue(leaving.geometry.texts.stream().anyMatch(t -> t.source.equals(convolution)),
                    "切换的第一帧仍需显示刚才的效果");
            for (Object hit : cards) {
                String id = (String) field(hit.getClass(), "id").get(hit);
                assertFalse(id.equals("group.title.convolver") || id.equals("group.toggle.convolver") || id.startsWith("field.convolver."),
                        "退场时不能响应点击");
            }
            settle(workbench);
            Frame enabled = render(workbench, 1000, 670, null);
            assertTrue(enabled.geometry.texts.stream().noneMatch(t -> t.source.equals(convolution)));
            field(EffectsWorkbench.class, "selectedGroup").set(workbench, editor.groupIndex("ddc"));
            render(workbench, 1000, 670, null);
            assertNotNull(findHit((List<?>) field(EffectsWorkbench.class, "hits").get(workbench), "field.ddc.device"));
            int room = editor.groupIndex("jdspReverb");
            field(EffectsWorkbench.class, "selectedGroup").set(workbench, room);
            String wet = editor.fieldDisplayName(room, editor.fieldIndex(room, "wet"));
            Frame preset = render(workbench, 1000, 670, null);
            assertTrue(preset.geometry.texts.stream().noneMatch(t -> t.source.equals(wet)));
            editor.setBooleanQuiet(room, editor.fieldIndex(room, "custom"), true);
            Frame custom = render(workbench, 1000, 670, null);
            assertTrue(custom.geometry.texts.stream().anyMatch(t -> t.source.equals(wet)));
        } finally { workbench.onHostClosed(); }
    }

    @Test
    void loudnessPageKeepsOneShortSummaryAndItsIndependentMasterToggle() throws Exception {
        EffectsWorkbench workbench = fixture(928, 508, "LOUDNESS");
        try {
            Frame frame = render(workbench, 960, 540, null);
            List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(workbench);
            assertNotNull(findHit(hits, "page.master"), "响度均衡页应提供独立的开关入口");
            List<String> sources = frame.geometry().texts.stream().map(TextInk::source).toList();
            assertTrue(sources.contains("自动平衡不同曲目的音量"), "工具栏要用用户可理解的简短说明");
            assertTrue(sources.contains("只调整曲目间的平均响度，不改变单曲内部的强弱变化。"),
                    "正文只保留一句作用说明");
            assertFalse(sources.stream().anyMatch(text -> text.contains("LUFS")),
                    "响度目标值不应占据常规界面");
            assertFalse(sources.stream().anyMatch(text -> text.contains("整曲测量")
                    || text.contains("峰值保护范围") || text.contains("适用范围")),
                    "单开关小功能不再铺开实现细节");
        } finally { workbench.onHostClosed(); }
    }

    @Test
    void deepEditorsAndMenusUseTheSameProductionRenderer() throws Exception {
        for (String group : new String[]{"fetCompressor", "jdspReverb", "multibandCompressor", "dynamicEq"}) {
            EffectsWorkbench workbench = fixture(1000, 670, "EFFECTS");
            ViperPresetEditor editor = (ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(workbench);
            field(EffectsWorkbench.class, "selectedGroup").set(workbench, editor.groupIndex(group));
            field(EffectsWorkbench.class, "advanced").set(workbench, true);
            try { render(workbench, 1000, 670, output("detail-" + group)); }
            finally { workbench.onHostClosed(); }
        }
        EffectsWorkbench workbench = fixture(560, 670, "EQ");
        try {
            field(EffectsWorkbench.class, "dialogTitle").set(workbench, "保存为独立方案");
            field(EffectsWorkbench.class, "dialogBody").set(workbench, "保存全部效果参数并选用新方案。原文件保留，不覆盖同名文件。");
            field(EffectsWorkbench.class, "naming").set(workbench, true);
            com.muoniumplayer.core.rendering.entities.impl.TextField input = (com.muoniumplayer.core.rendering.entities.impl.TextField) field(EffectsWorkbench.class, "input").get(workbench);
            input.setText("夜间聆听 · 我的方案");
            render(workbench, 560, 670, output("save-dialog"));
        } finally { workbench.onHostClosed(); }
    }

    /** 只替代需要游戏 OpenAPI 的输入宿主入口；仍检查工作台传给它的真实设计坐标。 */
    private static final class CoordinateTextField extends com.muoniumplayer.core.rendering.entities.impl.TextField {
        private double clickX, clickY;

        CoordinateTextField() { super(0, 0, 0, 1, 1); }

        @Override
        public boolean mouseClicked(double x, double y, int button) {
            clickX = x;
            clickY = y;
            return button == 0 && x >= xPosition && x < xPosition + width
                    && y >= yPosition && y < yPosition + height;
        }
    }

    @Test
    void scaledNavigationSearchAndMenusUseTheSameCoordinatesAsDrawing() throws Exception {
        EffectsWorkbench workbench = fixture(928, 508, "PRESETS");
        try {
            workbench.setPosition(16, 18);
            render(workbench, 960, 540, null);
            List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(workbench);
            Object target = findHit(hits, "nav.EQ");
            EffectsLayout.Box box = hitBox(target);
            EffectsLayout.Viewport viewport = (EffectsLayout.Viewport) field(EffectsWorkbench.class, "viewport").get(workbench);
            workbench.onMouseClicked(viewport.toLayout(box.centerX()), viewport.toLayout(box.centerY()), 0);
            assertEquals("EQ", ((Enum<?>) field(EffectsWorkbench.class, "current").get(workbench)).name());
            workbench.onDWheelReceived(workbench.getX() + viewport.toLayout(box.centerX()),
                    workbench.getY() + viewport.toLayout(box.centerY()), -120);
            assertTrue(((EffectsMotion.Scroll) field(EffectsWorkbench.class, "scroll").get(workbench)).target() > 0);
        } finally { workbench.onHostClosed(); }

        EffectsWorkbench search = fixture(928, 508, "PRESETS");
        CoordinateTextField input = new CoordinateTextField();
        field(EffectsWorkbench.class, "search").set(search, input);
        try {
            search.setPosition(16, 18);
            render(search, 960, 540, null);
            EffectsLayout.Box box = hitBox(findHit((List<?>) field(EffectsWorkbench.class, "hits").get(search), "search"));
            EffectsLayout.Viewport viewport = (EffectsLayout.Viewport) field(EffectsWorkbench.class, "viewport").get(search);
            search.onMouseClicked(viewport.toLayout(box.centerX()), viewport.toLayout(box.centerY()), 0);
            assertTrue(input.isFocused());
            assertEquals(box.x() + 12, input.xPosition, .001, "输入选择也必须用设计坐标，不能叠加宿主原点");
            assertEquals(box.width() - 24, input.width, .001);
            assertEquals(box.centerX(), input.clickX, .001);
            assertEquals(box.centerY(), input.clickY, .001);
        } finally { search.onHostClosed(); }
    }

    @Test
    void scaledGraphMapsTheRenderedPointBackToItsBandGain() throws Exception {
        EffectsWorkbench workbench = fixture(928, 508, "EQ");
        try {
            render(workbench, 928, 508, null);
            Object graph = findHit((List<?>) field(EffectsWorkbench.class, "hits").get(workbench), "eq.graph");
            EffectsLayout.Box box = hitBox(graph);
            EffectsLayout.Viewport viewport = (EffectsLayout.Viewport) field(EffectsWorkbench.class, "viewport").get(workbench);
            double x = EffectsLayout.frequencyX(1000, box), y = EffectsLayout.gainY(4.5, box);
            field(EffectsWorkbench.class, "mouseX").set(workbench, viewport.toDesign(viewport.toLayout(x)));
            field(EffectsWorkbench.class, "mouseY").set(workbench, viewport.toDesign(viewport.toLayout(y)));
            Method begin = EffectsWorkbench.class.getDeclaredMethod("beginDrag", graph.getClass());
            begin.setAccessible(true);
            begin.invoke(workbench, graph);
            Method apply = EffectsWorkbench.class.getDeclaredMethod("applyDrag", double.class, double.class);
            apply.setAccessible(true);
            apply.invoke(workbench, viewport.toDesign(viewport.toLayout(x)), viewport.toDesign(viewport.toLayout(y)));
            ViperPresetEditor editor = (ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(workbench);
            assertEquals(4.5, new com.muoniumplayer.core.viper.ViperEqualizerModel(editor).gains()[5], 1e-9);
            Method finish = EffectsWorkbench.class.getDeclaredMethod("finishDrag", boolean.class);
            finish.setAccessible(true);
            finish.invoke(workbench, false);
            assertEquals(.5, new com.muoniumplayer.core.viper.ViperEqualizerModel(
                    (ViperPresetEditor) field(EffectsWorkbench.class, "editor").get(workbench)).gains()[5], 1e-9);
        } finally { workbench.onHostClosed(); }
    }

    private static Object findHit(List<?> hits, String key) throws Exception {
        for (Object hit : hits) {
            Method id = hit.getClass().getDeclaredMethod("id");
            id.setAccessible(true);
            if (key.equals(id.invoke(hit))) return hit;
        }
        throw new AssertionError("缺少命中目标：" + key);
    }

    private static EffectsLayout.Box hitBox(Object hit) throws Exception {
        Method box = hit.getClass().getDeclaredMethod("box");
        box.setAccessible(true);
        return (EffectsLayout.Box) box.invoke(hit);
    }

    @Test
    void graphHitsAreClippedAndGlobalWheelIsDeliveredOnlyOnce() throws Exception {
        EffectsWorkbench workbench = fixture(560, 670, "EQ");
        try {
            render(workbench, 560, 670, null);
            assertTrue(workbench.getChildren().isEmpty(), "不能生成第二条 ScrollPanel 滚轮派发路径");
            List<?> hits = (List<?>) field(EffectsWorkbench.class, "hits").get(workbench);
            Object graph = hits.stream().filter(hit -> {
                try { Method id = hit.getClass().getDeclaredMethod("id"); id.setAccessible(true); return "eq.graph".equals(id.invoke(hit)); }
                catch (Exception failure) { throw new RuntimeException(failure); }
            }).findFirst().orElseThrow();
            Method contains = graph.getClass().getDeclaredMethod("contains", double.class, double.class);
            contains.setAccessible(true);
            assertFalse((boolean) contains.invoke(graph, 280, 40), "图表不应接收工具栏的按下");
            EffectsLayout layout = (EffectsLayout) field(EffectsWorkbench.class, "layout").get(workbench);
            EffectsLayout.Viewport viewport = (EffectsLayout.Viewport) field(EffectsWorkbench.class, "viewport").get(workbench);
            double x = viewport.toLayout(layout.viewport.centerX()), y = viewport.toLayout(layout.viewport.centerY());
            EffectsMotion.Scroll scroll = (EffectsMotion.Scroll) field(EffectsWorkbench.class, "scroll").get(workbench);
            assertEquals(0, scroll.target());
            workbench.onDWheelReceived(x, y, -120);
            assertEquals(54, scroll.target(), 1e-9);
            workbench.setInteractionOwned(false);
            workbench.onDWheelReceived(x, y, -120);
            assertEquals(54, scroll.target(), 1e-9, "盖住工作台后禁止滚轮和原始拖动");
        } finally { workbench.onHostClosed(); }
    }
}
