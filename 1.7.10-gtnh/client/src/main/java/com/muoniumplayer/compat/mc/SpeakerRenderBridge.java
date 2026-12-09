package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.ncm.music.acoustics.SpeakerState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.RenderManager;
import org.lwjgl.opengl.GL11;

/**
 * 1.7.10 世界声源（虚拟音箱）线框标记绘制，挂在 {@code RenderWorldLastEvent}。
 */
public final class SpeakerRenderBridge {

    private static final float HALF = 0.35f;
    private static final float BASE_R = 0.55f;
    private static boolean broken;

    private SpeakerRenderBridge() {
    }

    public static void render() {
        if (broken || !SpeakerManager.hasSpeaker()) {
            return;
        }
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null || mc.thePlayer == null || mc.theWorld == null) {
                return;
            }
            SpeakerState s = SpeakerState.get();
            if (s == null) {
                return;
            }
            int rgb = SpeakerManager.currentStatus() == SpeakerState.Status.ACTIVE
                    ? 0x3CE86A : 0xF0C440;
            float r = ((rgb >> 16) & 0xFF) / 255f;
            float g = ((rgb >> 8) & 0xFF) / 255f;
            float b = (rgb & 0xFF) / 255f;

            double cx = s.x() - RenderManager.renderPosX;
            double cy = s.y() - RenderManager.renderPosY;
            double cz = s.z() - RenderManager.renderPosZ;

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
                tess.setColorRGBA_F(r, g, b, 0.90f);
                drawBox(tess, cx, cy, cz, HALF);
                tess.setColorRGBA_F(r, g, b, 0.78f);
                drawCross(tess, cx, cy - HALF - 0.05, cz, BASE_R);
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

    private static void drawBox(Tessellator t, double cx, double cy, double cz, double h) {
        double x0 = cx - h, x1 = cx + h;
        double y0 = cy - h, y1 = cy + h;
        double z0 = cz - h, z1 = cz + h;
        line(t, x0, y0, z0, x1, y0, z0);
        line(t, x1, y0, z0, x1, y0, z1);
        line(t, x1, y0, z1, x0, y0, z1);
        line(t, x0, y0, z1, x0, y0, z0);
        line(t, x0, y1, z0, x1, y1, z0);
        line(t, x1, y1, z0, x1, y1, z1);
        line(t, x1, y1, z1, x0, y1, z1);
        line(t, x0, y1, z1, x0, y1, z0);
        line(t, x0, y0, z0, x0, y1, z0);
        line(t, x1, y0, z0, x1, y1, z0);
        line(t, x1, y0, z1, x1, y1, z1);
        line(t, x0, y0, z1, x0, y1, z1);
    }

    private static void drawCross(Tessellator t, double cx, double cy, double cz, double r) {
        line(t, cx - r, cy, cz, cx + r, cy, cz);
        line(t, cx, cy, cz - r, cx, cy, cz + r);
    }

    private static void line(Tessellator t, double ax, double ay, double az,
                             double bx, double by, double bz) {
        t.addVertex(ax, ay, az);
        t.addVertex(bx, by, bz);
    }
}
