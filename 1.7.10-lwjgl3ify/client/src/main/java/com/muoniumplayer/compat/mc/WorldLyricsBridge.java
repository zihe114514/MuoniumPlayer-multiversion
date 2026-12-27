package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer;
import com.muoniumplayer.core.lyrics3d.WorldLyricsSettings;
import com.muoniumplayer.core.lyrics3d.WorldLyricsState;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.utils.logging.LogManager;
import com.muoniumplayer.core.utils.logging.Logger;
import com.muoniumplayer.render.skija.GlLyricBatch;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.util.ChatComponentText;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;

/**
 * 1.7.10 3D 世界歌词渲染桥接：
 * 挂在 {@code RenderWorldLastEvent}（常规 / 光影世界阶段）及
 * {@code RenderGameOverlayEvent.Pre}（光影下「更激进的适配」HUD 阶段直画）。
 */
public final class WorldLyricsBridge {

    private static final Logger LOGGER = LogManager.getLogger("MuoniumPlayer/WorldLyrics");

    static volatile WorldLyricsSettings currentSettings;

    private static boolean broken;
    private static boolean hostInstalled;
    private static boolean shaderChatWarned;
    private static long lastRenderEndNanos;

    // 光影 HUD 直画缓存（本帧世界投影矩阵 + 相机快照）
    private static final FloatBuffer HUD_PROJECTION = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer WORLD_MATRIX = BufferUtils.createFloatBuffer(16);
    private static final GlLyricBatch.Matrices MATRICES = new GlLyricBatch.Matrices();
    private static boolean hudDeferredValid;
    private static CameraAccess hudDeferredCamera;
    private static int hudDrawMisses;
    private static boolean tracedHudDraw;

    private WorldLyricsBridge() {
    }

    public static void install() {
        if (hostInstalled) return;
        hostInstalled = true;
        try {
            LyricGlyphAtlas.setHost(LyricGlyphAtlasBridge.INSTANCE);
        } catch (Throwable t) {
            LOGGER.error("3D 歌词字形图集宿主装配失败，现代档将回退像素字", t);
        }
    }

    private static void warnShaderPackIfNeeded(boolean shaderActive) {
        if (!shaderActive || shaderChatWarned) return;
        if (HudConfig.worldLyricsHudDraw) return;
        shaderChatWarned = true;
        try {
            String hint = "检测到光影包：3D 歌词可能受光影后处理影响，如遇异常可在全局设置 → 3D 歌词中开启「更激进的适配」。";
            Minecraft mc = Minecraft.getMinecraft();
            if (mc != null && mc.ingameGUI != null && mc.ingameGUI.getChatGUI() != null) {
                mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(hint));
            }
        } catch (Throwable ignored) {
        }
    }

    public static void worldRenderEnd(float partialTicks) {
        // HUD 可能整段复用缓存，关闭歌词时仍需在渲染线程推进闲置回收。
        GlLyricBatch.releaseIfIdle(System.nanoTime());
        LyricGlyphAtlasBridge.drainPendingDeletes();
        if (!HudConfig.worldLyricsEnabled) {
            WorldLyricsRenderer.releaseResources();
            hudDeferredValid = false;
            return;
        }
        if (broken) {
            hudDeferredValid = false;
            return;
        }
        long now = System.nanoTime();
        if (now - lastRenderEndNanos < 1_000_000L) {
            return;
        }
        lastRenderEndNanos = now;
        hudDeferredValid = false;
        install();

        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null || mc.thePlayer == null || mc.theWorld == null) {
                return;
            }
            CameraAccess camera = CameraAccess.capture(partialTicks);
            if (camera == null) {
                return;
            }

            ShaderPackProbe.refresh();
            warnShaderPackIfNeeded(ShaderPackProbe.isActive());

            if (tracedHudDraw && !HudConfig.worldLyricsHudDraw) {
                WorldLyricsRenderer.clearBrokenLatch();
                hudDrawMisses = 0;
            }
            tracedHudDraw = HudConfig.worldLyricsHudDraw;

            if (ShaderPackProbe.isActive() && HudConfig.worldLyricsHudDraw) {
                HUD_PROJECTION.clear();
                GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, HUD_PROJECTION);
                HUD_PROJECTION.rewind();
                hudDeferredCamera = camera;
                hudDeferredValid = true;
                if (hudDrawMisses < 12) {
                    hudDrawMisses++;
                    return;
                }
                if (hudDrawMisses == 12) {
                    hudDrawMisses++;
                    WorldLyricsRenderer.clearBrokenLatch();
                }
            } else {
                hudDrawMisses = 0;
            }
            hudDeferredValid = false;

            drawWithCurrentProjection(camera);
        } catch (Throwable t) {
            broken = true;
            LOGGER.error("3D 歌词渲染失败，已停用（重启游戏恢复）", t);
        }
    }

    public static void hudPhaseDraw() {
        if (!HudConfig.worldLyricsEnabled) {
            WorldLyricsRenderer.releaseResources();
            hudDeferredValid = false;
            return;
        }
        if (broken || !hudDeferredValid || hudDeferredCamera == null) {
            return;
        }
        hudDeferredValid = false;
        if (!ShaderPackProbe.isActive() || !HudConfig.worldLyricsHudDraw) {
            hudDrawMisses = 0;
            return;
        }
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null || mc.thePlayer == null || mc.theWorld == null) {
                WorldLyricsRenderer.releaseResources();
                return;
            }
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glPushMatrix();
            HUD_PROJECTION.rewind();
            GL11.glLoadMatrixf(HUD_PROJECTION);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            try {
                if (drawWithCurrentProjection(hudDeferredCamera)) {
                    hudDrawMisses = 0;
                }
            } finally {
                GL11.glMatrixMode(GL11.GL_PROJECTION);
                GL11.glPopMatrix();
                GL11.glMatrixMode(GL11.GL_MODELVIEW);
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean drawWithCurrentProjection(CameraAccess camera) {
        WorldLyricsSettings settings = WorldLyricsSettings.snapshot();
        if (!settings.enabled) {
            return true;
        }
        if (!WorldLyricsState.hasLyrics()) {
            WorldLyricsRenderer.releaseResources();
            return true;
        }
        HudSettingsModel.syncWorldLyricsQuality();
        currentSettings = settings;

        boolean lightingWas = GL11.glIsEnabled(GL11.GL_LIGHTING);
        boolean fogWas = GL11.glIsEnabled(GL11.GL_FOG);
        boolean alphaWas = GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
        boolean depthWas = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean cullWas = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean blendWas = GL11.glIsEnabled(GL11.GL_BLEND);

        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        GL11.glLoadIdentity();
        if (camera.rollDeg() != 0) GL11.glRotatef((float) camera.rollDeg(), 0f, 0f, 1f);
        GL11.glRotatef((float) camera.pitchDeg(), 1f, 0f, 0f);
        GL11.glRotatef((float) (camera.yawDeg() + 180.0), 0f, 1f, 0f);

        OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        boolean lightmapTexWas = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GL11.glEnable(GL11.GL_TEXTURE_2D);

        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_BLEND);
        OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GL11.glColor4f(1f, 1f, 1f, 1f);

        WorldBillboard.INSTANCE.begin(camera.eyeX(), camera.eyeY(), camera.eyeZ());
        try {
            WorldLyricsRenderer.Host host = WorldBillboard.INSTANCE;
            var target = Minecraft.getMinecraft().getFramebuffer();
            if (!ShaderPackProbe.isActive() && OpenGlHelper.isFramebufferEnabled() && target != null
                    && target.framebufferTexture > 0 && target.framebufferWidth > 0 && target.framebufferHeight > 0) {
                // 与 HUD 交接相同，读本帧实际 FFP 矩阵，保留相机滚转。批次内部才走原生 GL。
                GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, WORLD_MATRIX.clear());
                WORLD_MATRIX.rewind().get(MATRICES.base);
                GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, WORLD_MATRIX.clear());
                WORLD_MATRIX.rewind().get(MATRICES.projection);
                host = GlLyricBatch.collect(host, settings, MATRICES.base, LyricGlyphAtlasBridge.INSTANCE);
            }
            if (settings.huiguang && host == WorldBillboard.INSTANCE) WorldBillboard.INSTANCE.prewarmTextures();
            boolean ok = WorldLyricsRenderer.render(WorldLyricsState.get(), camera, settings, host, System.nanoTime());
            if (ok && target != null && GlLyricBatch.pending()) {
                GlLyricBatch.draw(MATRICES.projection, null, target.framebufferTexture,
                        target.framebufferWidth, target.framebufferHeight);
                com.muoniumplayer.compat.gl.AngelicaBridge.invalidateFfpProgram();
            }
            return ok;
        } finally {
            GlLyricBatch.discard();
            WorldBillboard.INSTANCE.end();
            currentSettings = null;
            GL11.glColor4f(1f, 1f, 1f, 1f);
            OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            if (!blendWas) GL11.glDisable(GL11.GL_BLEND);
            if (cullWas) GL11.glEnable(GL11.GL_CULL_FACE);
            GL11.glDepthMask(true);
            if (depthWas) GL11.glEnable(GL11.GL_DEPTH_TEST);
            if (alphaWas) GL11.glEnable(GL11.GL_ALPHA_TEST);
            if (fogWas) GL11.glEnable(GL11.GL_FOG);
            if (lightingWas) GL11.glEnable(GL11.GL_LIGHTING);
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            if (lightmapTexWas) GL11.glEnable(GL11.GL_TEXTURE_2D);
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GL11.glPopMatrix();
        }
    }
}
