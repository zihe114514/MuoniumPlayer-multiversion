package com.muoniumplayer.render.skija;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

/**
 * Pure OpenGL core-profile full-screen premultiplied-alpha texture blit.
 *
 * <p>Used by {@code SkijaHost} to composite the cached HUD offscreen texture onto
 * the target framebuffer without waking Skia's {@code DirectContext}, running
 * {@code GlSnapshot.capture()} across 12 texture units, or calling {@code context.resetAll()}.</p>
 */
public final class SkijaGlBlit {

    private static final String VERTEX_SHADER = """
            #version 150
            uniform vec4 uRegion[4];
            out vec2 vUv;
            void main() {
                if (gl_VertexID >= 24) {
                    vUv = gl_VertexID == 24 ? vec2(0.0) :
                          gl_VertexID == 25 ? vec2(2.0, 0.0) : vec2(0.0, 2.0);
                } else {
                    vec4 box = uRegion[gl_VertexID / 6];
                    int v = gl_VertexID % 6;
                    vUv = vec2(v == 1 || v == 2 || v == 4 ? box.z : box.x,
                               v == 2 || v == 4 || v == 5 ? box.w : box.y);
                }
                gl_Position = vec4(vUv * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String FRAGMENT_SHADER = """
            #version 150
            uniform sampler2D uTex;
            in vec2 vUv;
            out vec4 fragColor;
            void main() {
                fragColor = texture(uTex, vUv);
            }
            """;

    private static int program;
    private static int vao;
    private static boolean unavailable;
    private static boolean loggedFailure;
    private static boolean capabilitiesChecked;
    private static boolean gl32Supported;
    private static boolean samplersSupported;
    private static final int[] PREV_COLOR_MASK = new int[4];
    private static final int[] PREV_VIEWPORT = new int[4];
    private static final float[] BOXES = new float[16];
    private static int regionLocation, uploadedCount;

    private SkijaGlBlit() {
    }

    public static boolean isAvailable() {
        return !unavailable;
    }

    /**
     * Composites a premultiplied-alpha RGBA8 texture onto {@code targetFbo} using
     * minimal GL state save/restore. Returns {@code false} if GL 3.2 / shader setup
     * is unavailable so the caller can fall back to Skia compositing.
     */
    public static boolean blitPremul(int textureId, int targetFbo, int width, int height) {
        return blitPremul(textureId, targetFbo, width, height, null);
    }

    /** The full viewport keeps the UVs identical. Save state once for all disjoint draws. */
    public static boolean blitPremul(int textureId, int targetFbo, int width, int height, HudRegions regions) {
        if (unavailable || textureId <= 0 || width <= 0 || height <= 0) {
            return false;
        }
        if (!capabilitiesChecked) {
            capabilitiesChecked = true;
            var caps = GL.getCapabilities();
            gl32Supported = caps.OpenGL32;
            samplersSupported = caps.OpenGL33 || caps.GL_ARB_sampler_objects;
        }
        if (!gl32Supported) {
            unavailable = true;
            return false;
        }

        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        if (prevActiveTex != GL13.GL_TEXTURE0) GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean hasSamplers = samplersSupported;
        int prevSampler0 = hasSamplers ? GL11.glGetInteger(GL33.GL_SAMPLER_BINDING) : 0;

        boolean prevBlend = GL30.glIsEnabledi(GL11.GL_BLEND, 0);
        int prevSrcRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        int prevDstRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int prevSrcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        int prevDstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);

        boolean prevDepthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        boolean prevScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        int rectangles = regions == null ? 0 : regions.size(width, height);
        if (rectangles > BOXES.length / 4) rectangles = 0;
        boolean prevCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);

        int[] prevColorMask = PREV_COLOR_MASK;
        GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, 0, prevColorMask);
        int[] prevViewport = PREV_VIEWPORT;
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, prevViewport);
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean changeViewport = prevViewport[0] != 0 || prevViewport[1] != 0
                || prevViewport[2] != width || prevViewport[3] != height;
        boolean changeMask = prevColorMask[0] == 0 || prevColorMask[1] == 0
                || prevColorMask[2] == 0 || prevColorMask[3] == 0;

        try {
            ensureResources();
            if (prevDrawFbo != targetFbo) GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, targetFbo);
            if (changeViewport) GL11.glViewport(0, 0, width, height);
            if (prevScissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            if (prevDepthTest) GL11.glDisable(GL11.GL_DEPTH_TEST);
            if (prevDepthMask) GL11.glDepthMask(false);
            if (prevCull) GL11.glDisable(GL11.GL_CULL_FACE);
            if (changeMask) GL30.glColorMaski(0, true, true, true, true);
            if (!prevBlend) GL30.glEnablei(GL11.GL_BLEND, 0);
            GL14.glBlendFuncSeparate(
                    GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA,
                    GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);

            GL20.glUseProgram(program);
            GL30.glBindVertexArray(vao);
            if (hasSamplers && prevSampler0 != 0) {
                GL33.glBindSampler(0, 0);
            }
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
            if (rectangles == 0) {
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 24, 3);
            } else {
                bindRegions(regions, rectangles, width, height);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6 * rectangles);
            }
            return true;
        } catch (Throwable t) {
            unavailable = true;
            if (!loggedFailure) {
                loggedFailure = true;
                System.err.println("[MuoniumPlayer/SkijaGlBlit] 原生 GL 合成不可用，回退 Skia 合成: " + t);
            }
            release();
            return false;
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex0);
            if (hasSamplers && prevSampler0 != 0) {
                GL33.glBindSampler(0, prevSampler0);
            }
            if (prevActiveTex != GL13.GL_TEXTURE0) GL13.glActiveTexture(prevActiveTex);

            if (!prevBlend) GL30.glDisablei(GL11.GL_BLEND, 0);
            GL14.glBlendFuncSeparate(prevSrcRgb, prevDstRgb, prevSrcAlpha, prevDstAlpha);

            if (prevDepthTest) GL11.glEnable(GL11.GL_DEPTH_TEST);
            if (prevDepthMask) GL11.glDepthMask(prevDepthMask);

            if (prevScissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            if (prevCull) GL11.glEnable(GL11.GL_CULL_FACE);
            if (changeMask) GL30.glColorMaski(0,
                    prevColorMask[0] != 0, prevColorMask[1] != 0,
                    prevColorMask[2] != 0, prevColorMask[3] != 0);

            if (changeViewport) GL11.glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);
            GL20.glUseProgram(prevProgram);
            GL30.glBindVertexArray(prevVao);
            if (prevDrawFbo != targetFbo) GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
        }
    }

    // HudRegions has merged overlapping boxes. Submitting all of them at once must never blend a pixel twice.
    private static void bindRegions(HudRegions regions, int count, int width, int height) {
        boolean changed = count != uploadedCount;
        for (int i = 0; i < count; ++i) {
            int j = i * 4;
            int x = regions.x(i), y = regions.bottomUpY(i);
            float l = (float)x / width, b = (float)y / height;
            float r = (float)(x + regions.width(i)) / width, t = (float)(y + regions.height(i)) / height;
            if (BOXES[j] != l || BOXES[j+1] != b || BOXES[j+2] != r || BOXES[j+3] != t) {
                changed = true;
                BOXES[j] = l; BOXES[j+1] = b; BOXES[j+2] = r; BOXES[j+3] = t;
            }
        }
        if (changed) {
            GL20.glUniform4fv(regionLocation, BOXES);
            uploadedCount = count;
        }
    }

    private static void ensureResources() {
        if (program != 0) {
            return;
        }
        int vert = compileShader(GL20.GL_VERTEX_SHADER, VERTEX_SHADER);
        int frag = 0;
        try {
            frag = compileShader(GL20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
            int prog = GL20.glCreateProgram();
            GL20.glAttachShader(prog, vert);
            GL20.glAttachShader(prog, frag);
            GL20.glLinkProgram(prog);
            if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                String log = GL20.glGetProgramInfoLog(prog);
                GL20.glDeleteProgram(prog);
                throw new IllegalStateException("Program link failed: " + log);
            }
            program = prog;
            // Resource creation is inside blit's GL state guard; initialize only for this link.
            GL20.glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "uTex"), 0);
            regionLocation = GL20.glGetUniformLocation(program, "uRegion[0]");
            if (regionLocation < 0) throw new IllegalStateException("Missing HUD region uniform");
            uploadedCount = 0;
            vao = GL30.glGenVertexArrays();
        } finally {
            GL20.glDeleteShader(vert);
            if (frag != 0) {
                GL20.glDeleteShader(frag);
            }
        }
    }

    private static int compileShader(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(shader);
            GL20.glDeleteShader(shader);
            throw new IllegalStateException("Shader compile failed: " + log);
        }
        return shader;
    }

    public static void release() {
        if (vao != 0) {
            GL30.glDeleteVertexArrays(vao);
            vao = 0;
        }
        if (program != 0) {
            GL20.glDeleteProgram(program);
            program = 0;
        }
    }
}
