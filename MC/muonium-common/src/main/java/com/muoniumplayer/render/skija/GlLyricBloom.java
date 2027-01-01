package com.muoniumplayer.render.skija;

import java.nio.ByteBuffer;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL14.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL21.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL33.glBindSampler;

/** Window-owned local HDR layer. Each level reads only the active rectangle, not spare capacity. */
final class GlLyricBloom implements AutoCloseable {
    private static final String VERTEX = """
            #version 150
            void main() {
                vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
            }
            """;
    private static final String FILTER = """
            #version 150
            uniform sampler2D image;
            uniform vec2 scale;
            uniform vec2 valid;
            uniform vec2 stepSize;
            out vec4 result;
            vec3 tap(vec2 shift) {
                vec2 pixel = clamp(gl_FragCoord.xy * scale + shift * stepSize, vec2(0.5), valid - 0.5);
                return texture(image, pixel / vec2(textureSize(image, 0))).rgb;
            }
            void main() {
                vec3 center = tap(vec2(0));
                vec3 corners = tap(vec2(-1,-1)) + tap(vec2(1,-1)) + tap(vec2(1,1)) + tap(vec2(-1,1));
                result = vec4(center * 0.5 + corners * 0.125, 0);
            }
            """;
    private static final String COMPOSITE = """
            #version 150
            uniform sampler2D ink, light;
            uniform vec2 origin, valid;
            uniform vec4 tint;
            uniform float gain;
            out vec4 result;
            void main() {
                vec2 p = gl_FragCoord.xy - origin;
                vec4 src = texelFetch(ink, ivec2(p), 0);
                if (gain < 0.0) {
                    result = src * (-gain);
                    return;
                }
                vec2 low = ceil(valid * 0.5);
                vec2 sampleAt = clamp(p * low / valid, vec2(0.5), low - 0.5);
                vec3 halo = texture(light, sampleAt / vec2(textureSize(light, 0))).rgb;
                halo = mix(halo, tint.rgb * max(halo.r, max(halo.g, halo.b)), tint.a);
                vec3 hdr = max(vec3(0), src.rgb / max(src.a, 0.0001));
                vec3 mapped = hdr / (1.0 + 0.4 * hdr);
                vec3 base = pow(mapped, vec3(1.0/2.2)) * src.a;
                result = vec4(base + sqrt(max(halo, vec3(0))) * gain, src.a);
            }
            """;
    private static final int MAX_LEVEL = 5;
    private static final float[] CLEAR = new float[4];
    private final int[] textures = new int[MAX_LEVEL + 1];
    private final int[] targets = new int[MAX_LEVEL + 1];
    private final int[] widths = new int[MAX_LEVEL + 1], heights = new int[MAX_LEVEL + 1];
    private int filter, composite, scale, valid, stepSize, origin, extent, tint, gain;
    private int capacityW, capacityH, levels, left, bottom;
    private float radius;

    void prepare() {
        if (composite != 0) return;
        filter = SkijaTrailRenderer.linkProgram(VERTEX, FILTER);
        glUseProgram(filter);
        glUniform1i(glGetUniformLocation(filter, "image"), 0);
        scale = glGetUniformLocation(filter, "scale");
        valid = glGetUniformLocation(filter, "valid");
        stepSize = glGetUniformLocation(filter, "stepSize");
        composite = SkijaTrailRenderer.linkProgram(VERTEX, COMPOSITE);
        glUseProgram(composite);
        glUniform1i(glGetUniformLocation(composite, "ink"), 0);
        glUniform1i(glGetUniformLocation(composite, "light"), 1);
        origin = glGetUniformLocation(composite, "origin");
        extent = glGetUniformLocation(composite, "valid");
        tint = glGetUniformLocation(composite, "tint");
        gain = glGetUniformLocation(composite, "gain");
    }

    void begin(int[] box, int width, int height, float spread) {
        levels = spread < 0 ? 0 : spread < .9f ? 3 : spread < 1.8f ? 4 : 5;
        radius = Math.max(.55f, Math.min(1.4f, spread * .7f));
        // Snap to the coarsest texel. Translation must not move the blur's sampling lattice.
        int grid = 1 << levels, pad = grid * 5;
        left = Math.max(0, box[0] - pad) & -grid;
        bottom = Math.max(0, box[1] - pad) & -grid;
        widths[0] = Math.min(width, (box[2] + pad + grid - 1) & -grid) - left;
        heights[0] = Math.min(height, (box[3] + pad + grid - 1) & -grid) - bottom;
        for (int i = 1; i <= levels; i++) {
            widths[i] = (widths[i - 1] + 1) / 2;
            heights[i] = (heights[i - 1] + 1) / 2;
        }
        if (widths[0] > capacityW || heights[0] > capacityH || levels > 0 && textures[1] == 0) allocate();
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, targets[0]);
        glViewport(-left, -bottom, width, height);
        glScissor(0, 0, widths[0], heights[0]);
        glColorMaski(0, true, true, true, true);
        glClearBufferfv(GL_COLOR, 0, CLEAR);
        GlLyricState.factors(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    }

    private void allocate() {
        int w = Math.max(capacityW, (widths[0] + 127) & ~127);
        int h = Math.max(capacityH, (heights[0] + 127) & ~127);
        releaseTargets();
        int unpack = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        try {
            if (unpack != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            glActiveTexture(GL_TEXTURE0);
            for (int i = 0; i <= (levels > 0 ? MAX_LEVEL : 0); i++) {
                textures[i] = glGenTextures();
                glBindTexture(GL_TEXTURE_2D, textures[i]);
                glTexImage2D(GL_TEXTURE_2D, 0, levels == 0 ? GL_RGBA8 : GL_RGBA16F, w >> i, h >> i, 0, GL_RGBA, GL_HALF_FLOAT,
                        (ByteBuffer) null);
                targets[i] = glGenFramebuffers();
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, targets[i]);
                glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures[i], 0);
                if (glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
                    throw new IllegalStateException("No RGBA16F lyric target");
            }
            capacityW = w;
            capacityH = h;
        } finally {
            if (unpack != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack);
        }
    }

    void finish(int out, int width, int height, int sampler, int color, boolean fixedColor, float strength) {
        glUseProgram(filter);
        glActiveTexture(GL_TEXTURE0);
        glBindSampler(0, sampler);
        glDisablei(GL_BLEND, 0);
        for (int i = 1; i <= levels; i++) filter(i - 1, i);
        glEnablei(GL_BLEND, 0);
        GlLyricState.factors(GL_ONE, GL_ONE, GL_ZERO, GL_ONE);
        for (int i = levels; i > 1; i--) filter(i, i - 1);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, out);
        glViewport(0, 0, width, height);
        glScissor(left, bottom, widths[0], heights[0]);
        glColorMaski(0, true, true, true, false);
        GlLyricState.factors(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);
        glUseProgram(composite);
        glBindTexture(GL_TEXTURE_2D, textures[0]);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, textures[levels == 0 ? 0 : 1]);
        glBindSampler(1, sampler);
        glUniform2f(origin, left, bottom);
        glUniform2f(extent, widths[0], heights[0]);
        glUniform4f(tint, (color >>> 16 & 255) / 255f, (color >>> 8 & 255) / 255f,
                (color & 255) / 255f, fixedColor ? 1 : 0);
        glUniform1f(gain, levels == 0 ? -strength : strength / (float) Math.sqrt(levels));
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    private void filter(int src, int dst) {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, targets[dst]);
        int w = widths[dst], h = heights[dst];
        glViewport(0, 0, w, h);
        glScissor(0, 0, w, h);
        glBindTexture(GL_TEXTURE_2D, textures[src]);
        glUniform2f(scale, (float) widths[src] / w, (float) heights[src] / h);
        glUniform2f(valid, widths[src], heights[src]);
        glUniform2f(stepSize, radius, radius);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    private void releaseTargets() {
        for (int i = 0; i <= MAX_LEVEL; i++) {
            if (targets[i] != 0) glDeleteFramebuffers(targets[i]);
            if (textures[i] != 0) glDeleteTextures(textures[i]);
            targets[i] = textures[i] = 0;
        }
        capacityW = capacityH = 0;
    }

    @Override public void close() {
        releaseTargets();
        if (composite != 0) glDeleteProgram(composite);
        if (filter != 0) glDeleteProgram(filter);
        composite = filter = 0;
    }
}
