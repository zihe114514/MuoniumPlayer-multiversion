package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayDebug;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerMarkers;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.RenderManager;
import org.lwjgl.opengl.GL11;

/**
 * 1.7.10 世界声源标记与声线路径调试绘制，挂在 {@code RenderWorldLastEvent}。
 */
public final class SpeakerRenderBridge {

    private static boolean broken;

    private SpeakerRenderBridge() {
    }

    public static void render() {
        AcousticRayDebug.Paths rays = AcousticRayDebug.current();
        SpeakerSession session = SpeakerManager.controls();
        SpeakerMarkers markers = session == null ? null : session.markers();
        if (broken || (rays == null && markers == null)) {
            return;
        }
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null || mc.thePlayer == null || mc.theWorld == null) {
                return;
            }
            double camX = RenderManager.renderPosX;
            double camY = RenderManager.renderPosY;
            double camZ = RenderManager.renderPosZ;

            GL11.glPushMatrix();
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glDepthMask(false);
            GL11.glLineWidth(2.0f);
            try {
                Tessellator tess = Tessellator.instance;
                tess.startDrawing(GL11.GL_LINES);
                AcousticRayDebug.LineSink sink = (ax, ay, az, bx, by, bz, rgb, alpha) -> {
                    int r = (rgb >> 16) & 0xFF;
                    int g = (rgb >> 8) & 0xFF;
                    int b = rgb & 0xFF;
                    tess.setColorRGBA(r, g, b, Math.max(0, Math.min(255, alpha)));
                    tess.addVertex(ax, ay, az);
                    tess.addVertex(bx, by, bz);
                };
                if (rays != null) {
                    rays.draw(camX, camY, camZ, sink);
                }
                if (markers != null) {
                    markers.draw(camX, camY, camZ, sink);
                }
                tess.draw();
            } finally {
                GL11.glDepthMask(true);
                GL11.glDisable(GL11.GL_BLEND);
                GL11.glEnable(GL11.GL_TEXTURE_2D);
                GL11.glPopMatrix();
            }
        } catch (Throwable ignored) {
            broken = true;
        }
    }
}
