package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.BlossomMesh;
import com.muoniumplayer.core.lyrics3d.LyricBatchMode;
import com.muoniumplayer.core.lyrics3d.LyricDrawList;
import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import com.muoniumplayer.core.lyrics3d.LyricScene;
import com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer;
import com.muoniumplayer.core.lyrics3d.WorldLyricsSettings;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.EnumMap;

/**
 * A world pass for the game's command encoder. The version adapter owns the exact view, buffer
 * and pipeline types. Every view returned by create() belongs to this instance. The game color
 * view and atlas pages are borrowed until the end of the current renderLevel callback only.
 */
public abstract class DeviceLyricBatch<V, B, P> implements LyricScene.Pages, BlossomMesh.Upload {
    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("muonium.lyrics3d.deviceBatch"));
    private static final boolean TRACE = Boolean.getBoolean("muonium.debug.worldLyrics");
    private static final long IDLE = 30_000_000_000L;
    private static final int SHEET = 1, SPRITES = 2, MASKS = 3, FIRST_PAGE = 4;
    protected enum ImageKind { COLOR, ALPHA, LAYER, HDR }
    protected enum Pass {
        INK, INK4, LINEAR, PLANE, PLANE4, GROUP, DOWN, UP, HALO, FADE;
        public boolean mesh() { return this == INK || this == INK4 || this == LINEAR || plane(); }
        public boolean plane() { return this == PLANE || this == PLANE4 || this == GROUP; }
        public boolean hdr() { return this == LINEAR || this == DOWN || this == UP; }
        public int units() { return this == INK4 || this == PLANE4 ? 4 : mesh() ? LyricDrawList.UNITS : this == HALO ? 2 : 1; }
    }

    protected abstract V create(ImageKind kind, int width, int height);
    protected abstract void destroy(V image);
    protected abstract void write(V image, int x, int y, int width, int height, ByteBuffer bytes);
    protected abstract V viewOf(Object page);
    protected abstract B upload(ByteBuffer vertices);
    protected abstract P pipeline(Pass pass);
    /** The shader variant and matching layout must both be provided by a verified port. */
    protected boolean compactInk() { return false; }
    protected abstract void submit(Pass pass, P pipeline, V target, B vertices, int first, int count,
                                   boolean clear, float[] uniforms);

    private final EnumMap<Pass, P> pipelines = new EnumMap<>(Pass.class);
    private P cachedPipeline(Pass mode) {
        P result = pipelines.get(mode);
        if (result == null) pipelines.put(mode, result = pipeline(mode));
        return result;
    }

    private final int[] box = new int[4];
    private final float[] mvp = new float[16], plane = new float[16], local = new float[16], params = new float[16];
    private final Object[] bound = new Object[LyricDrawList.UNITS];
    private Object[] pages = new Object[16];
    private final Object[] levels = new Object[6];
    private int pageCount, capacityWidth, capacityHeight, originX, originY, stages;
    private LyricScene scene;
    private V sheet, sprites, masks;
    private LyricBatchMode mode;
    private WorldLyricsSettings settings;
    private boolean failed, pending, traced;
    private long idle = Long.MIN_VALUE, flowerIdle = Long.MIN_VALUE, layerIdle = Long.MIN_VALUE;

    protected static final String[] NAMES = {"Page0", "Page1", "Page2", "Page3", "Page4", "Page5",
            "Page6", "Page7", "Page8", "Page9", "Page10"};

    @SuppressWarnings("unchecked")
    protected final V sample(int index) { return (V) bound[index]; }

    @SuppressWarnings("unchecked")
    private V level(int index) { return (V) levels[index]; }

    @Override public final int texture(Object page) {
        for (int i = 0; i < pageCount; i++) if (pages[i] == page) return FIRST_PAGE + i;
        if (pageCount == pages.length) pages = Arrays.copyOf(pages, pages.length * 2);
        pages[pageCount] = page;
        return FIRST_PAGE + pageCount++;
    }

    @Override public final void copy(int x, int y, int width, int height, ByteBuffer pixels) {
        write(masks, x, y, width, height, pixels);
    }

    public final boolean pending() { return pending; }

    public final WorldLyricsRenderer.Host collect(WorldLyricsRenderer.Host fallback,
                                                   WorldLyricsSettings snapshot, float[] base) {
        discard();
        mode = LyricBatchMode.select(snapshot);
        if (!ENABLED || failed || mode == null || !SkijaImages.usesRasterTextures()
                || !SkijaTrailRenderer.canReplayPicture() || !LyricGlyphAtlas.isFunctional()) return fallback;
        try {
            if (scene == null) scene = new LyricScene(true);
            idle = Long.MIN_VALUE;
            if (sheet == null) {
                sheet = create(ImageKind.COLOR, LyricScene.SHEET_WIDTH, LyricScene.SHEET_HEIGHT);
                int[] pixels = LyricScene.spriteSheet();
                ByteBuffer bytes = ByteBuffer.allocateDirect(pixels.length * 4).order(ByteOrder.LITTLE_ENDIAN);
                bytes.asIntBuffer().put(pixels);
                write(sheet, 0, 0, LyricScene.SHEET_WIDTH, LyricScene.SHEET_HEIGHT, bytes);
            }
            if (mode == LyricBatchMode.FLOWER) {
                flowerIdle = Long.MIN_VALUE;
                if (sprites == null) {
                    sprites = create(ImageKind.COLOR, BlossomMesh.SPRITE_WIDTH, BlossomMesh.SPRITE_HEIGHT);
                    write(sprites, 0, 0, BlossomMesh.SPRITE_WIDTH, BlossomMesh.SPRITE_HEIGHT, BlossomMesh.sprites());
                    masks = create(ImageKind.ALPHA, BlossomMesh.WIDTH, BlossomMesh.HEIGHT);
                }
            }
            settings = snapshot;
            pending = true;
            scene.begin(fallback, snapshot, base, this, SHEET, LyricGlyphAtlas.host().supportsInkTint());
            if (mode == LyricBatchMode.FLOWER) scene.prepareFlowers(SPRITES, MASKS);
            LyricBatchMode.enableLighting(snapshot);
            return scene;
        } catch (RuntimeException | LinkageError error) {
            fail(error);
            return fallback;
        }
    }

    public final void discard() {
        if (!pending) return;
        pending = false;
        scene.end();
        settings = null;
        Arrays.fill(pages, 0, pageCount, null);
        Arrays.fill(bound, null);
        pageCount = 0;
    }

    public final void draw(float[] projection, float[] view, V color, int width, int height) {
        if (!pending) return;
        try {
            if (mode == LyricBatchMode.FLOWER && scene.flowers().hasUploads()) scene.flowers().upload(this);
            LyricDrawList list = scene.list();
            LyricDrawList.camera(projection, view, mvp);
            if (color == null || !list.project(mvp, width, height, box)) return;
            boolean hdr = mode == LyricBatchMode.HDR;
            if (hdr) region(width, height, settings.glowSpread);
            B vertices = upload(list.uploadView());
            boolean small = compactInk() && list.peakUnits() <= Pass.INK4.units();
            Pass ink = list.local() ? (small ? Pass.PLANE4 : Pass.PLANE) : (small ? Pass.INK4 : Pass.INK);
            for (int run = 0; run < list.runs(); run++) {
                int first = list.start(run), count = list.end(run) - first;
                if (count == 0) continue;
                boolean group = list.local() && list.opacity(run) < 1;
                if (group) region(width, height, -1);
                Pass pass = hdr ? Pass.LINEAR : group ? Pass.GROUP : ink;
                if (list.local()) list.matrix(run, mvp, plane);
                float[] matrix = list.local() ? plane : mvp;
                if (group || hdr) {
                    crop(matrix, local, width, height, originX, originY, capacityWidth, capacityHeight);
                    matrix = local;
                }
                for (int i = 0; i < pass.units(); i++) {
                    int id = list.texture(run, i);
                    bound[i] = switch (id) {
                        case 0, SHEET -> sheet;
                        case SPRITES -> sprites;
                        case MASKS -> masks;
                        default -> viewOf(pages[id - FIRST_PAGE]);
                    };
                }
                submit(pass, cachedPipeline(pass), hdr || group ? level(0) : color,
                        vertices, first, count, group || hdr && first == 0, matrix);
                if (group) compose(color, list.opacity(run));
            }
            if (hdr) compose(color, scene.bloomPower());
            if (TRACE && !traced) {
                traced = true;
                System.out.println("[WorldLyrics/trace] Vulkan batch quads=" + list.quads() + " runs=" + list.runs());
            }
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        } finally {
            discard();
        }
    }

    private void fail(Throwable error) {
        discard();
        failed = true;
        System.err.println("[MuoniumPlayer/WorldLyrics] Vulkan batch unavailable, using host for later frames: " + error);
    }

    /** Local layer origin uses framebuffer coordinates. Keep the blur on a stable sampling lattice. */
    private void region(int width, int height, float spread) {
        layerIdle = Long.MIN_VALUE;
        stages = spread < 0 ? 0 : spread < .9f ? 3 : spread < 1.8f ? 4 : 5;
        int grid = 1 << stages, pad = 5 * grid;
        // Both Vulkan passes use positive-height viewports. project() already applied the
        // projection sign. These pixel offsets must agree with gl_FragCoord in lyric_layer.
        originX = Math.max(0, box[0] - pad) & -grid;
        originY = Math.max(0, box[1] - pad) & -grid;
        int w = (Math.min(width, box[2] + pad) - originX + 127) & ~127;
        int h = (Math.min(height, box[3] + pad) - originY + 127) & ~127;
        if (w > capacityWidth || h > capacityHeight || (stages > 0) != (levels[1] != null)) {
            w = Math.max(w, capacityWidth);
            h = Math.max(h, capacityHeight);
            releaseLevels();
            capacityWidth = w;
            capacityHeight = h;
            for (int i = 0; i <= (stages == 0 ? 0 : 5); i++)
                levels[i] = create(stages == 0 ? ImageKind.LAYER : ImageKind.HDR, w >> i, h >> i);
        }
    }

    /** Map clip coordinates into the allocated layer so that layerPixel + origin == worldPixel. */
    static void crop(float[] matrix, float[] local, int width, int height,
                     int originX, int originY, int capacityWidth, int capacityHeight) {
        float sx = (float) width / capacityWidth, sy = (float) height / capacityHeight;
        float tx = sx - 1 - 2f * originX / capacityWidth;
        float ty = sy - 1 - 2f * originY / capacityHeight;
        for (int i = 0; i < 16; i += 4) {
            local[i] = matrix[i] * sx + matrix[i + 3] * tx;
            local[i + 1] = matrix[i + 1] * sy + matrix[i + 3] * ty;
            local[i + 2] = matrix[i + 2];
            local[i + 3] = matrix[i + 3];
        }
    }

    private void compose(V color, float strength) {
        if (stages > 0) {
            params[0] = Math.max(.55f, Math.min(1.4f, settings.glowSpread * .7f));
            for (int i = 1; i <= stages; i++) filter(Pass.DOWN, i - 1, i);
            for (int i = stages; i > 1; i--) filter(Pass.UP, i, i - 1);
        }
        Pass pass = stages == 0 ? Pass.FADE : Pass.HALO;
        int tint = settings.glowColorRgb;
        params[0] = originX;
        params[1] = originY;
        params[2] = stages == 0 ? strength : strength / (float) Math.sqrt(stages);
        params[4] = ((tint >> 16) & 255) / 255f;
        params[5] = ((tint >> 8) & 255) / 255f;
        params[6] = (tint & 255) / 255f;
        params[7] = settings.glowColorMode == 1 ? 1 : 0;
        bound[0] = level(0);
        bound[1] = level(1);
        submit(pass, cachedPipeline(pass), color, null, 0, 0, false, params);
    }

    private void filter(Pass pass, int from, int to) {
        bound[0] = level(from);
        submit(pass, cachedPipeline(pass), level(to), null, 0, 0, pass == Pass.DOWN, params);
    }

    public final void heartbeat() {
        if (pending || scene == null) return;
        long now = System.nanoTime();
        if (idle == Long.MIN_VALUE) idle = now;
        else if (now - idle >= IDLE) {
            releaseResources();
            return;
        }
        if (sprites != null) {
            if (flowerIdle == Long.MIN_VALUE) flowerIdle = now;
            else if (now - flowerIdle >= IDLE) releaseFlowers();
        }
        if (levels[0] != null) {
            if (layerIdle == Long.MIN_VALUE) layerIdle = now;
            else if (now - layerIdle >= IDLE) releaseLevels();
        }
    }

    private void releaseLevels() {
        for (int i = 0; i < levels.length; i++) {
            if (levels[i] != null) destroy(level(i));
            levels[i] = null;
        }
        capacityWidth = capacityHeight = 0;
    }

    private void releaseFlowers() {
        if (scene != null) scene.releaseFlowers();
        if (sprites != null) destroy(sprites);
        if (masks != null) destroy(masks);
        sprites = masks = null;
    }

    private void releaseResources() {
        discard();
        releaseLevels();
        releaseFlowers();
        if (sheet != null) destroy(sheet);
        sheet = null;
        scene = null;
    }

    public final void shutdown() {
        releaseResources();
        pipelines.clear();
        failed = traced = false;
    }
}
