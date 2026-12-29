package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.LyricDrawList;
import org.lwjgl.opengl.ARBDrawBuffersBlend;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL40;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL14.*;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL31.GL_PRIMITIVE_RESTART;
import static org.lwjgl.opengl.GL33.*;

/** Only for a raw world pass. No game state-manager or Skia device calls inside this guard. */
final class GlLyricState {
    private static final int[] FLAGS = {GL_DEPTH_TEST, GL_CULL_FACE, GL_STENCIL_TEST, GL_COLOR_LOGIC_OP,
            GL_PRIMITIVE_RESTART, GL_FRAMEBUFFER_SRGB, GL_RASTERIZER_DISCARD, GL_SCISSOR_TEST};
    private final int[] tex = new int[LyricDrawList.UNITS], sampler = new int[LyricDrawList.UNITS];
    private final int[] mask = new int[4], viewport = new int[4], scissor = new int[4];
    private int flags, active, fbo, vao, buffer, program, src, dst, srcA, dstA, rgbEquation, alphaEquation;
    private int rowLength, skipPixels, skipRows, alignment;
    private boolean blend, unpack;
    private int units;
    private boolean world;
    private static final int SCISSOR_BIT = 1 << (FLAGS.length - 1);

    // Only bloom changes viewport, mask and blend factors later. It never touches the seven
    // disabled capabilities. Restore only the flags we actually toggled on the world path.
    void beginWorld(int width, int height, int[] box) {
        world = true;
        for (int i = 0; i < FLAGS.length - 1; i++) if ((flags & (1 << i)) != 0) glDisable(FLAGS[i]);
        if ((flags & SCISSOR_BIT) == 0) glEnable(GL_SCISSOR_TEST);
        glScissor(box[0], box[1], box[2] - box[0], box[3] - box[1]);
        if (viewport[0] != 0 || viewport[1] != 0 || viewport[2] != width || viewport[3] != height)
            glViewport(0, 0, width, height);
        if (!blend) glEnablei(GL_BLEND, 0);
        glColorMaski(0, true, true, true, false);
        if (rgbEquation != GL_FUNC_ADD || alphaEquation != GL_FUNC_ADD) equation(GL_FUNC_ADD, GL_FUNC_ADD);
        factors(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);
    }

    void take(boolean uploads, int textureUnits) {
        world = false;
        unpack = uploads;
        units = textureUnits;
        fbo = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        vao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        buffer = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        program = glGetInteger(GL_CURRENT_PROGRAM);
        glGetIntegerv(GL_VIEWPORT, viewport);
        glGetIntegerv(GL_SCISSOR_BOX, scissor);
        glGetIntegeri_v(GL_COLOR_WRITEMASK, 0, mask);
        blend = glIsEnabledi(GL_BLEND, 0);
        src = glGetInteger(GL_BLEND_SRC_RGB);
        dst = glGetInteger(GL_BLEND_DST_RGB);
        srcA = glGetInteger(GL_BLEND_SRC_ALPHA);
        dstA = glGetInteger(GL_BLEND_DST_ALPHA);
        rgbEquation = glGetInteger(GL_BLEND_EQUATION_RGB);
        alphaEquation = glGetInteger(GL_BLEND_EQUATION_ALPHA);
        flags = 0;
        for (int i = 0; i < FLAGS.length; i++) if (glIsEnabled(FLAGS[i])) flags |= 1 << i;
        active = glGetInteger(GL_ACTIVE_TEXTURE);
        try {
            for (int i = 0; i < units; i++) {
                glActiveTexture(GL_TEXTURE0 + i);
                tex[i] = glGetInteger(GL_TEXTURE_BINDING_2D);
                sampler[i] = glGetInteger(GL_SAMPLER_BINDING);
            }
        } finally {
            glActiveTexture(active);
        }
        if (uploads) {
            rowLength = glGetInteger(GL_UNPACK_ROW_LENGTH);
            skipPixels = glGetInteger(GL_UNPACK_SKIP_PIXELS);
            skipRows = glGetInteger(GL_UNPACK_SKIP_ROWS);
            alignment = glGetInteger(GL_UNPACK_ALIGNMENT);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        }
    }

    static void factors(int src, int dst, int srcA, int dstA) {
        var caps = GL.getCapabilities();
        if (caps.OpenGL40) GL40.glBlendFuncSeparatei(0, src, dst, srcA, dstA);
        else if (caps.GL_ARB_draw_buffers_blend)
            ARBDrawBuffersBlend.glBlendFuncSeparateiARB(0, src, dst, srcA, dstA);
        else glBlendFuncSeparate(src, dst, srcA, dstA);
    }

    static void equation(int rgb, int alpha) {
        var caps = GL.getCapabilities();
        if (caps.OpenGL40) GL40.glBlendEquationSeparatei(0, rgb, alpha);
        else if (caps.GL_ARB_draw_buffers_blend) ARBDrawBuffersBlend.glBlendEquationSeparateiARB(0, rgb, alpha);
        else glBlendEquationSeparate(rgb, alpha);
    }

    void restore() {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
        glBindVertexArray(vao);
        // The old VAO already owns its element buffer, whose name may have been deleted.
        glBindBuffer(GL_ARRAY_BUFFER, buffer);
        glUseProgram(program);
        glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        glScissor(scissor[0], scissor[1], scissor[2], scissor[3]);
        for (int i = 0; i < FLAGS.length; i++) {
            int bit = 1 << i;
            if (world && ((flags ^ SCISSOR_BIT) & bit) == 0) continue;
            if ((flags & bit) != 0) glEnable(FLAGS[i]);
            else glDisable(FLAGS[i]);
        }
        if (blend) glEnablei(GL_BLEND, 0);
        else glDisablei(GL_BLEND, 0);
        glColorMaski(0, mask[0] != 0, mask[1] != 0, mask[2] != 0, mask[3] != 0);
        factors(src, dst, srcA, dstA);
        equation(rgbEquation, alphaEquation);
        for (int i = 0; i < units; i++) {
            glActiveTexture(GL_TEXTURE0 + i);
            glBindTexture(GL_TEXTURE_2D, tex[i]);
            glBindSampler(i, sampler[i]);
        }
        glActiveTexture(active);
        if (unpack) {
            glPixelStorei(GL_UNPACK_ROW_LENGTH, rowLength);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, skipPixels);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, skipRows);
            glPixelStorei(GL_UNPACK_ALIGNMENT, alignment);
        }
    }
}
