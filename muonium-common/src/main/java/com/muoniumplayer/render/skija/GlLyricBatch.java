package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.LyricBatchMode;
import com.muoniumplayer.core.lyrics3d.LyricDrawList;
import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import com.muoniumplayer.core.lyrics3d.LyricScene;
import com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer;
import com.muoniumplayer.core.lyrics3d.WorldLyricsSettings;
import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import io.github.humbleui.skija.DirectContext;
import org.lwjgl.opengl.GL;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL14.*;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL21.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL31.GL_PRIMITIVE_RESTART;
import static org.lwjgl.opengl.GL33.*;

/**
 * Render-thread only. Between collection and the end of the same world pass the list owns
 * numbers, never a texture, matrix or glyph borrowed from a game callback.
 */
public final class GlLyricBatch {
    private static final boolean TRACE = Boolean.getBoolean("muonium.debug.worldLyrics");
    private static final String VS = """
            #version 150
            uniform mat4 mvp;
            in vec3 position;
            in vec2 uv;
            in vec4 tint;
            in vec4 material;
            out vec2 st;
            out vec4 color;
            flat out int kind;
            flat out vec3 light;
            out vec3 reveal;
            void main() {
                gl_Position = mvp * vec4(position,1.0);
                st = uv;
                color = tint;
                kind = int(material.x);
                // The 0xRRGGBB light is packed above the material byte, low byte first.
                light = material.wzy / 255.0;
                reveal = vec3((material.yz - 128.0) / 8.0, material.w / 12.0);
            }
            """;
    // GLSL 1.50 requires constant sampler indices. All four vertices have the same material.
    private static final String FS = """
            #version 150
            uniform sampler2D tex0,tex1,tex2,tex3,tex4,tex5,tex6,tex7,tex8,tex9,tex10;
            uniform bool linearLight;
            in vec2 st;
            in vec4 color;
            flat in int kind;
            flat in vec3 light;
            in vec3 reveal;
            out vec4 outColor;
            vec4 glyph() {
                switch(kind & 15) {
                    case 0: return texture(tex0, st);
                    case 1: return texture(tex1, st);
                    case 2: return texture(tex2, st);
                    case 3: return texture(tex3, st);
                    case 4: return texture(tex4, st);
                    case 5: return texture(tex5, st);
                    case 6: return texture(tex6, st);
                    case 7: return texture(tex7, st);
                    case 8: return texture(tex8, st);
                    case 9: return texture(tex9, st);
                    default: return texture(tex10, st);
                }
            }
            void main() {
                if (kind >= 112) {
                    float d = abs(st.x * 2.0 - 1.0);
                    float aa = max(fwidth(st.x)*2.0, 0.0001);
                    float edge = clamp((st.y-d)/aa + .5, 0.0, 1.0);
                    float a = color.a * min(edge, 2.0*st.y/aa);
                    outColor = vec4(color.rgb*a, a);
                    return;
                }
                vec4 texel = glyph();
                if (kind >= 80) {
                    float a = texel.r * color.a;
                    if (kind >= 96) a *= clamp((1.0-length(reveal.xy)/max(reveal.z,.001))/.34, 0.0, 1.0);
                    outColor = vec4(color.rgb*a, a);
                    return;
                }
                if (kind >= 64) {
                    outColor = texel * vec4(color.rgb * color.a, color.a);
                    return;
                }
                if (kind >= 48) {
                    float gray = dot(light, vec3(0.299,0.587,0.114));
                    vec3 glow = light * (texel.r / 0.75) - (texel.g / 32.0) * gray + texel.b / 6.0;
                    outColor = vec4(max(glow,vec3(0)) * color.rgb * (0.5 * color.a), 0.0);
                    return;
                }
                vec4 src = texel * color;
                if (linearLight) src.rgb = pow(src.rgb, vec3(2.2)) * 1.65;
                else if (kind < 16 && src.a < 0.1) discard;
                // Premultiplication lets additive light (zero occlusion) and ink share a draw.
                outColor = vec4(src.rgb * src.a, (kind & 16) != 0 ? 0.0 : src.a);
            }
            """;

    private static GlLyricBatch current;
    private static boolean failed;
    private static final long IDLE_NANOS = 30_000_000_000L;
    private long idleSince = Long.MIN_VALUE;
    private long bloomIdleSince = Long.MIN_VALUE;
    private long flowerIdleSince = Long.MIN_VALUE;
    private final DirectContext owner;
    private final GlLyricState state = new GlLyricState();
    private final LyricScene scene = new LyricScene();
    /** Each host owns its column-major scratch. The shared path does not require a game matrix library. */
    public static final class Matrices {
        public final float[] base = new float[16];
        public final float[] projection = new float[16];
        public final float[] view = new float[16];
    }
    private final float[] mvp = new float[16];
    private final float[] planeMvp = new float[16];
    private final int[] box = new int[4];
    private final int[] textureUniforms = new int[LyricDrawList.UNITS];
    private int mappedUnits;
    private boolean pending, traced;
    private GlLyricBloom bloom;
    private boolean hdr, fixed;
    private GlFlowerAtlas flowerAtlas;
    private boolean flower;
    private int targetWidth, targetHeight;
    private int bloomColor, linearLight;
    private float spread;
    private int program, matrix, fbo, vao, planeVao, vbo, ebo, sampler, sheet, indexCapacity;

    private static final boolean STREAM = Boolean.parseBoolean(
            System.getProperty("muonium.performance.lyricStream", "true"));
    private final UploadRange stream = new UploadRange();

    // The ordinary and flower VAOs share one buffer, with different vertex strides.
    // A zero offset always starts a new store. No in-flight byte range is overwritten.
    static final class UploadRange {
        static final int QUADS = 8192;
        private int stride, next;

        int reserve(int count, int bytesPerQuad) {
            if (count > QUADS) {
                stride = next = 0;
                return -1;
            }
            if (stride != bytesPerQuad || count > QUADS - next) {
                stride = bytesPerQuad;
                next = 0;
            }
            int start = next;
            next += count;
            return start;
        }
    }

    private GlLyricBatch(DirectContext owner) {
        this.owner = owner;
    }

    /** Drop a stale frame before the host can retire any pages. Never replay on a later projection. */
    public static void discard() {
        if (current != null && current.pending) {
            current.pending = false;
            current.scene.end();
        }
    }

    public static boolean pending() { return current != null && current.pending; }

    /**
     * Hosts with a CPU page mirror and a GL texture. The direct pass samples base level only.
     * Never give a coefficient mask or white ink to an older baked-color renderer.
     */
    public interface Atlas extends LyricGlyphAtlas.Host, LyricScene.Pages {
        @Override default boolean supportsInkTint() { return pending(); }
        @Override default boolean acceptsBorrowedPixels() { return pending(); }
        @Override default boolean preparesGpuGlow() {
            return LyricBatchMode.ENABLED && !failed && GpuTextGlow.enabled() && SkijaTrailRenderer.available() && !DxSession.active();
        }
        @Override default boolean supportsGpuGlow() { return pending() && preparesGpuGlow(); }
        @Override default boolean drawGpuGlow(Object page, int x, int y, GpuTextGlow glow) {
            if (!supportsGpuGlow()) return false;
            try {
                return SkijaTrailRenderer.renderGlow(glow, texture(page), x, y,
                        LyricGlyphAtlas.PAGE_SIZE, LyricGlyphAtlas.PAGE_SIZE);
            } catch (RuntimeException | LinkageError error) {
                GpuTextGlow.disable(error);
                return false;
            }
        }
    }

    public static WorldLyricsRenderer.Host collect(WorldLyricsRenderer.Host host, WorldLyricsSettings settings,
                                                     float[] base, LyricScene.Pages pages) {
        discard();
        var mode = LyricBatchMode.select(settings);
        if (mode == null || failed
                || SkijaImages.usesRasterTextures() || DxSession.active() || !SkijaTrailRenderer.available()
                || !LyricGlyphAtlas.isFunctional()) return host;
        boolean flower = mode == LyricBatchMode.FLOWER;
        boolean hdr = mode == LyricBatchMode.HDR;
        try {
            var caps = GL.getCapabilities();
            if (!caps.OpenGL32 || !(caps.OpenGL33 || caps.GL_ARB_sampler_objects)) return host;
            DirectContext context = SkijaHost.context();
            if (context == null) return host;
            if (current != null && current.owner != context) return host;
            if (current == null) current = new GlLyricBatch(context);
            current.idleSince = Long.MIN_VALUE;
            if (hdr || flower) current.bloomIdleSince = Long.MIN_VALUE;
            if (flower) current.flowerIdleSince = Long.MIN_VALUE;
            current.hdr = hdr;
            current.flower = flower;
            if (current.program == 0 || (hdr || flower) && current.bloom == null
                    || flower && current.flowerAtlas == null) {
                current.state.take(true, 1);
                try { current.prepare(); }
                finally { current.state.restore(); }
            }
            current.spread = settings.glowSpread;
            current.bloomColor = settings.glowColorRgb;
            current.fixed = settings.glowColorMode == 1;
            LyricBatchMode.enableLighting(settings);
            current.pending = true;
            current.scene.begin(host, settings, base, pages, current.sheet, LyricGlyphAtlas.host().supportsInkTint());
            if (flower) current.scene.prepareFlowers(current.flowerAtlas.sprites, current.flowerAtlas.masks);
            return current.scene;
        } catch (RuntimeException | LinkageError e) {
            fail(e);
            return host;
        }
    }

    /** Host has finished all atlas writes. Texture is the live game color attachment, not FBO 0. */
    public static void draw(float[] projection, float[] view, int texture, int width, int height) {
        if (!pending()) return;
        GlLyricBatch batch = current;
        try {
            boolean uploads = batch.flower && batch.scene.flowers().hasUploads();
            if (!uploads && batch.scene.list().quads() == 0) return;
            if (batch.owner != SkijaHost.context() || texture <= 0 || width <= 0 || height <= 0) {
                throw new IllegalStateException("World color target unavailable");
            }
            LyricDrawList.camera(projection, view, batch.mvp);
            boolean visible = batch.scene.list().project(batch.mvp, width, height, batch.box);
            if (!visible && !uploads) return;
            int units = batch.scene.list().peakUnits();
            if (batch.hdr || batch.flower) units = Math.max(2, units);
            batch.state.take(uploads, units);
            try {
                if (uploads) batch.flowerAtlas.upload(batch.scene.flowers());
                if (visible) batch.render(texture, width, height);
            } finally {
                batch.state.restore();
            }
        } catch (RuntimeException | LinkageError e) {
            fail(e);
        } finally {
            discard();
        }
    }

    private static void fail(Throwable cause) {
        discard();
        failed = true;
        System.err.println("[MuoniumPlayer/WorldLyrics] GL 合批不可用，切回宿主世界提交 " + cause);
    }

    private void prepare() {
        if (flower && flowerAtlas == null) {
            flowerAtlas = new GlFlowerAtlas();
            flowerAtlas.create();
        }
        if ((hdr || flower) && bloom == null) {
            bloom = new GlLyricBloom();
            bloom.prepare();
        }
        if (program != 0) return;
        if (glGetInteger(GL_MAX_TEXTURE_IMAGE_UNITS) < LyricDrawList.UNITS)
            throw new IllegalStateException("Insufficient fragment texture units");
        program = linkInk();
        glUseProgram(program);
        matrix = glGetUniformLocation(program, "mvp");
        linearLight = glGetUniformLocation(program, "linearLight");
        for (int i = 0; i < textureUniforms.length; i++) {
            textureUniforms[i] = glGetUniformLocation(program, "tex" + i);
            if (textureUniforms[i] < 0) throw new IllegalStateException("Missing lyric sampler " + i);
        }
        vao = glGenVertexArrays();
        planeVao = glGenVertexArrays();
        vbo = glGenBuffers();
        ebo = glGenBuffers();
        fbo = glGenFramebuffers();
        configure(vao, LyricDrawList.VERTEX_BYTES, 3);
        configure(planeVao, LyricDrawList.PLANE_VERTEX_BYTES, 2);
        indices(STREAM ? UploadRange.QUADS : 2048);
        sampler = glGenSamplers();
        glSamplerParameteri(sampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glSamplerParameteri(sampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        sheet = glGenTextures();
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, sheet);
        int unpack = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        try {
            if (unpack != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, LyricScene.SHEET_WIDTH, LyricScene.SHEET_HEIGHT,
                    0, GL_RGBA, GL_UNSIGNED_BYTE, LyricScene.spriteSheet());
        } finally {
            if (unpack != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack);
        }
    }

    // Keep one stable program and attribute layout across single rows and page rollover.
    static int linkInk() { return SkijaTrailRenderer.linkProgram(VS, FS); }

    private void configure(int array, int stride, int dimensions) {
        glBindVertexArray(array);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo);
        attribute("position", dimensions, GL_FLOAT, false, stride, 0);
        attribute("tint", 4, GL_UNSIGNED_BYTE, true, stride, stride - 12);
        attribute("uv", 2, GL_UNSIGNED_SHORT, true, stride, stride - 8);
        attribute("material", 4, GL_UNSIGNED_BYTE, false, stride, stride - 4);
    }

    private void attribute(String name, int width, int type, boolean normalized, int stride, long offset) {
        int location = glGetAttribLocation(program, name);
        if (location < 0) throw new IllegalStateException("Missing lyric attribute " + name);
        glEnableVertexAttribArray(location);
        glVertexAttribPointer(location, width, type, normalized, stride, offset);
    }

    private void indices(int count) {
        if (count <= indexCapacity) return;
        int capacity = Math.max(count, indexCapacity * 2);
        int[] elements = new int[capacity * 6];
        for (int i = 0, v = 0; i < elements.length; i += 6, v += 4) {
            elements[i] = v;
            elements[i + 1] = v + 1;
            elements[i + 2] = elements[i + 3] = v + 2;
            elements[i + 4] = v + 3;
            elements[i + 5] = v;
        }
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, elements, GL_STATIC_DRAW);
        indexCapacity = capacity;
    }

    private void render(int texture, int width, int height) {
        targetWidth = width;
        targetHeight = height;
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        try {
            if (glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
                throw new IllegalStateException("Incomplete lyric framebuffer");
            state.beginWorld(width, height, box);
            if (hdr) bloom.begin(box, width, height, spread);
            emit(scene.list());
            if (hdr) bloom.finish(fbo, width, height, sampler, bloomColor, fixed, scene.bloomPower());
        } finally {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
        }
    }

    /** Called with our VAO and VBO bound. Return a quad index into the shared element buffer. */
    private int upload(LyricDrawList list) {
        int count = list.quads();
        int bytes = 4 * (list.local() ? LyricDrawList.PLANE_VERTEX_BYTES : LyricDrawList.VERTEX_BYTES);
        int first = STREAM ? stream.reserve(count, bytes) : -1;
        if (first < 0) {
            glBufferData(GL_ARRAY_BUFFER, list.uploadView(), GL_STREAM_DRAW);
            indices(count);
            return 0;
        }
        if (first == 0) glBufferData(GL_ARRAY_BUFFER, (long) UploadRange.QUADS * bytes, GL_STREAM_DRAW);
        glBufferSubData(GL_ARRAY_BUFFER, (long) first * bytes, list.uploadView());
        return first;
    }

    private void emit(LyricDrawList list) {
        glUseProgram(program);
        // Unused uniforms refer to unit 0. Never sample the game target through an unrelated unit.
        int units = list.peakUnits();
        for (int i = mappedUnits; i < units; i++) glUniform1i(textureUniforms[i], i);
        for (int i = units; i < mappedUnits; i++) glUniform1i(textureUniforms[i], 0);
        mappedUnits = units;
        for (int i = 0; i < units; i++) glBindSampler(i, sampler);
        if (!list.local()) glUniformMatrix4fv(matrix, false, mvp);
        glUniform1i(linearLight, hdr ? 1 : 0);
        glBindVertexArray(list.local() ? planeVao : vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        int first = upload(list);
        for (int run = 0; run < list.runs(); run++) {
            if (list.end(run) == list.start(run)) continue;
            if (list.local()) {
                list.matrix(run, mvp, planeMvp);
                glUniformMatrix4fv(matrix, false, planeMvp);
            }
            boolean group = flower && list.opacity(run) < 1f;
            if (group) bloom.begin(box, targetWidth, targetHeight, -1);
            for (int i = 0; i < units; i++) {
                int texture = list.texture(run, i);
                // Unused samplers must not point at the current destination or an incomplete texture.
                if (texture == 0) texture = sheet;
                glActiveTexture(GL_TEXTURE0 + i);
                glBindTexture(GL_TEXTURE_2D, texture);
            }
            glDrawElements(GL_TRIANGLES, (list.end(run) - list.start(run)) * 6,
                    GL_UNSIGNED_INT, (first + list.start(run)) * 6L * Integer.BYTES);
            if (group) {
                bloom.finish(fbo, targetWidth, targetHeight, sampler, 0, false, list.opacity(run));
                glUseProgram(program);
            }
        }
        if (TRACE && !traced) {
            traced = true;
            System.out.println("[WorldLyrics/trace] GL 合批 quads=" + list.quads() + " draws=" + list.runs() + " hdr=" + hdr);
        }
    }

    /** GUI heartbeat on the owning render thread. A single long frame cannot trigger eviction. */
    public static void releaseIfIdle(long now) {
        GlLyricBatch batch = current;
        if (batch == null || batch.pending || batch.owner != SkijaHost.context()) return;
        if (batch.idleSince == Long.MIN_VALUE) batch.idleSince = now;
        else if (now - batch.idleSince >= IDLE_NANOS) {
            dispose();
            return;
        }
        if (batch.flowerAtlas != null) {
            if (batch.flowerIdleSince == Long.MIN_VALUE) batch.flowerIdleSince = now;
            else if (now - batch.flowerIdleSince >= IDLE_NANOS) {
                batch.scene.releaseFlowers();
                batch.flowerAtlas.close();
                batch.flowerAtlas = null;
            }
        }
        if (batch.bloom != null) {
            if (batch.bloomIdleSince == Long.MIN_VALUE) batch.bloomIdleSince = now;
            else if (now - batch.bloomIdleSince >= IDLE_NANOS) {
                batch.bloom.close();
                batch.bloom = null;
            }
        }
    }

    public static void release() {
        failed = false;
        dispose();
    }

    private static void dispose() {
        discard();
        GlLyricBatch batch = current;
        current = null;
        if (batch == null) return;
        if (batch.flowerAtlas != null) batch.flowerAtlas.close();
        if (batch.bloom != null) batch.bloom.close();
        if (batch.fbo != 0) glDeleteFramebuffers(batch.fbo);
        if (batch.vao != 0) glDeleteVertexArrays(batch.vao);
        if (batch.planeVao != 0) glDeleteVertexArrays(batch.planeVao);
        if (batch.vbo != 0) glDeleteBuffers(batch.vbo);
        if (batch.ebo != 0) glDeleteBuffers(batch.ebo);
        if (batch.sheet != 0) glDeleteTextures(batch.sheet);
        if (batch.sampler != 0) glDeleteSamplers(batch.sampler);
        if (batch.program != 0) glDeleteProgram(batch.program);
    }
}
