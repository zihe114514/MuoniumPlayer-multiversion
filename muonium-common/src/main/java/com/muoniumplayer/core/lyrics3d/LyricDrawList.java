package com.muoniumplayer.core.lyrics3d;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * One frame of camera-relative quads. A texture slot is local to a run, so changing pages
 * never moves one glyph past another. The renderer consumes the list before the next frame.
 */
public final class LyricDrawList implements HuiguangRibbon.Vertex {
    /** Eight resident pages, two handoff pages, plus the effect sheet. */
    public static final int UNITS = LyricGlyphAtlas.MAX_PAGES + 3;
    public static final int VERTEX_BYTES = 24;
    public static final int PLANE_VERTEX_BYTES = 20;
    private static final int QUAD_BYTES = 4 * VERTEX_BYTES;
    private static final boolean LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;
    private final float[] pose = new float[9];
    private ByteBuffer data = allocate(1024);
    private ByteBuffer upload = data.asReadOnlyBuffer().order(data.order());
    private int[] textures = new int[UNITS * 4];
    private int[] starts = new int[4];
    private float[] opacity = new float[4];
    private float layerAlpha;
    private boolean newLayer;
    private int runs, used, peakUnits;
    private int material;
    private float x0, y0, z0, x1, y1, z1;
    private float[] planes;
    private boolean local;
    private float left, right, top, bottom;

    private static ByteBuffer allocate(int quads) {
        return ByteBuffer.allocateDirect(Math.multiplyExact(quads, QUAD_BYTES)).order(ByteOrder.nativeOrder());
    }

    public static void camera(float[] projection, float[] view, float[] out) {
        if (view == null) {
            System.arraycopy(projection, 0, out, 0, 16);
            return;
        }
        for (int c = 0; c < 16; c += 4) {
            for (int r = 0; r < 4; r++) {
                out[c + r] = projection[r] * view[c] + projection[r + 4] * view[c + 1]
                        + projection[r + 8] * view[c + 2] + projection[r + 12] * view[c + 3];
            }
        }
    }

    public void clear() {
        data.clear();
        runs = used = peakUnits = 0;
        layerAlpha = 1;
        newLayer = false;
        local = false;
        left = top = Float.POSITIVE_INFINITY;
        right = bottom = Float.NEGATIVE_INFINITY;
        x0 = y0 = z0 = Float.POSITIVE_INFINITY;
        x1 = y1 = z1 = Float.NEGATIVE_INFINITY;
    }

    /** First two axes and translation of base * T * Ry(-yaw) * Rx(pitch) * S(-s,-s,s). */
    public void plane(float[] base, double x, double y, double z, double yaw, double pitch, float scale) {
        if (local) {
            finishBounds();
            newLayer = true;
        }
        double horizontal = Math.toRadians(yaw), vertical = Math.toRadians(pitch);
        float c = (float) Math.cos(horizontal), s = (float) Math.sin(horizontal);
        float u = (float) Math.cos(vertical), v = (float) Math.sin(vertical);
        for (int i = 0; i < 3; i++) {
            float a = base[i], b = base[4 + i], d = base[8 + i];
            pose[i] = -(a * c + d * s) * scale;
            pose[3 + i] = -(b * u + (d * c - a * s) * v) * scale;
            pose[6 + i] = a * (float) x + b * (float) y + d * (float) z + base[12 + i];
        }
    }

    /**
     * Flowers already need a separate composite for each fading row. Keep those thousands of
     * vertices in 2D and combine the camera and billboard matrices once per run on submission.
     */
    void localPlanes() {
        if (runs != 0) throw new IllegalStateException("Cannot change format inside a batch");
        local = true;
        if (planes == null) planes = new float[9 * starts.length];
    }

    public boolean local() { return local; }

    public void matrix(int run, float[] camera, float[] out) {
        int k = run * 9;
        for (int i = 0; i < 4; i++) {
            float x = camera[i], y = camera[4 + i], z = camera[8 + i];
            out[i] = x * planes[k] + y * planes[k + 1] + z * planes[k + 2];
            out[4 + i] = x * planes[k + 3] + y * planes[k + 4] + z * planes[k + 5];
            out[8 + i] = 0;
            out[12 + i] = x * planes[k + 6] + y * planes[k + 7] + z * planes[k + 8] + camera[12 + i];
        }
    }

    private void finishBounds() {
        if (left > right) return;
        include(left, top);
        include(left, bottom);
        include(right, top);
        include(right, bottom);
        left = top = Float.POSITIVE_INFINITY;
        right = bottom = Float.NEGATIVE_INFINITY;
    }

    private void include(float x, float y) {
        bounds(pose[0] * x + pose[3] * y + pose[6],
                pose[1] * x + pose[4] * y + pose[7],
                pose[2] * x + pose[5] * y + pose[8]);
    }

    public int runs() { return runs; }
    public int peakUnits() { return peakUnits; }
    public int start(int run) { return starts[run]; }
    public int end(int run) { return run + 1 == runs ? quads() : starts[run + 1]; }
    public int texture(int run, int unit) { return textures[run * UNITS + unit]; }
    public float opacity(int run) { return opacity[run]; }
    public int quads() { return local ? data.position() / (4 * PLANE_VERTEX_BYTES) : data.position() / QUAD_BYTES; }

    /** A read-only view of the occupied prefix. The next clear invalidates its contents. */
    public ByteBuffer vertices() {
        if (data.position() % (local ? PLANE_VERTEX_BYTES * 4 : QUAD_BYTES) != 0)
            throw new IllegalStateException("Incomplete lyric quad");
        return data.asReadOnlyBuffer().order(data.order()).flip();
    }

    /** Borrowed only through the synchronous GL upload or RenderPearl transient copy. */
    public ByteBuffer uploadView() {
        if (data.position() % (local ? PLANE_VERTEX_BYTES * 4 : QUAD_BYTES) != 0)
            throw new IllegalStateException("Incomplete lyric quad");
        return upload.clear().limit(data.position());
    }

    private int slot(int id) {
        if (id <= 0) throw new IllegalArgumentException("Missing lyric texture");
        int first = (runs - 1) * UNITS;
        if (newLayer) used = 0;
        for (int i = 0; i < used; i++) if (textures[first + i] == id) return i;
        if (runs == 0 || used == UNITS || newLayer) {
            if (runs == starts.length) {
                starts = Arrays.copyOf(starts, runs * 2);
                textures = Arrays.copyOf(textures, runs * 2 * UNITS);
                opacity = Arrays.copyOf(opacity, runs * 2);
            }
            first = runs * UNITS;
            if (local) {
                if (runs * 9 == planes.length) planes = Arrays.copyOf(planes, planes.length * 2);
                System.arraycopy(pose, 0, planes, runs * 9, 9);
            }
            opacity[runs] = layerAlpha;
            newLayer = false;
            starts[runs++] = quads();
            used = 0;
            Arrays.fill(textures, first, first + UNITS, 0);
        }
        int index = used++;
        textures[first + index] = id;
        peakUnits = Math.max(peakUnits, used);
        return index;
    }

    /** The low nibble selects a sampler. The high nibble selects the compositing rule. */
    public static final int INK = 0, LIGHT = 16, SOFT = 32;
    static final int SPRITE = 64, MASK = 80, REVEAL = 96, STRIP = 112;

    /** Flower layers bind just two textures. Their group opacity applies after composing the row. */
    void layer(float alpha) {
        layerAlpha = alpha;
        newLayer = true;
    }

    void reveal(float x, float y, float radius) {
        material = (material & 255) | pack(x * 8 + 128) << 8 | pack(y * 8 + 128) << 16 | pack(radius * 12) << 24;
    }

    private static int pack(float value) { return Math.max(0, Math.min(255, Math.round(value))); }

    /** Format bit and the requested RGB occupy the same four bytes as the other materials. */
    public static int glowBasis(int rgb) { return 48 | rgb << 8; }

    public void material(int texture, int mode) {
        material = slot(texture) | mode;
    }

    public void quad(float l, float t, float r, float b, float cx, float cy,
                     float cos, float sin, float scale, int argb, float u0, float v0, float u1, float v1) {
        packedQuad(l, t, r, b, cx, cy, cos, sin, scale, argb, coords(u0, v0), coords(u1, v1));
    }

    void packedQuad(float l, float t, float r, float b, float cx, float cy, float cos, float sin,
                    float scale, int argb, int lt, int rb) {
        if ((argb >>> 24) == 0) return;
        if (cos == 1 && sin == 0 && scale == 1) {
            packedPatch(l, t, l, b, r, b, r, t, argb, argb, lt, rb);
            return;
        }
        float lx = (l - cx) * cos, ly = (l - cx) * sin, rx = (r - cx) * cos, ry = (r - cx) * sin;
        float tx = (t - cy) * sin, ty = (t - cy) * cos, bx = (b - cy) * sin, by = (b - cy) * cos;
        packedPatch(cx + (lx - tx) * scale, cy + (ly + ty) * scale,
                cx + (lx - bx) * scale, cy + (ly + by) * scale,
                cx + (rx - bx) * scale, cy + (ry + by) * scale,
                cx + (rx - tx) * scale, cy + (ry + ty) * scale, argb, argb, lt, rb);
    }

    private void bounds(float px, float py, float pz) {
        x0 = Math.min(x0, px); y0 = Math.min(y0, py); z0 = Math.min(z0, pz);
        x1 = Math.max(x1, px); y1 = Math.max(y1, py); z1 = Math.max(z1, pz);
    }

    private void grow() {
        ByteBuffer larger = ByteBuffer.allocateDirect(Math.multiplyExact(data.capacity(), 2)).order(data.order());
        larger.put(data.flip());
        data = larger;
        upload = larger.asReadOnlyBuffer().order(larger.order());
    }

    private static int tint(int argb) {
        int rgba = Integer.rotateLeft(argb, 8);
        return LITTLE_ENDIAN ? Integer.reverseBytes(rgba) : rgba;
    }

    static int coords(float u, float v) {
        int uv = (Math.round(u * 65535f) << 16) | Math.round(v * 65535f);
        return LITTLE_ENDIAN ? Integer.rotateLeft(uv, 16) : uv;
    }

    @Override public void put(float x, float y, float u, float v, int argb) {
        if (local) {
            if (data.remaining() < PLANE_VERTEX_BYTES) grow();
            left = Math.min(x, left); right = Math.max(x, right);
            top = Math.min(y, top); bottom = Math.max(y, bottom);
            data.putFloat(x).putFloat(y);
        } else {
            if (data.remaining() < VERTEX_BYTES) grow();
            worldVertex(x, y, tint(argb), coords(u, v), LITTLE_ENDIAN ? material : Integer.reverseBytes(material));
            return;
        }
        data.putInt(tint(argb)).putInt(coords(u, v)).putInt(LITTLE_ENDIAN ? material : Integer.reverseBytes(material));
    }

    /** A ribbon join has identical pose, UVs, ink, material and bounds on both segments. */
    @Override public boolean repeatEdge() {
        int stride = local ? PLANE_VERTEX_BYTES : VERTEX_BYTES;
        int end = data.position();
        if (end < stride * 4 || end % (stride * 4) != 0) return false;
        if (data.remaining() < stride * 2) grow();
        copyVertex(end - stride);
        copyVertex(end - 2 * stride);
        return true;
    }

    private void copyVertex(int at) {
        data.putLong(data.getLong(at)).putLong(data.getLong(at + 8));
        if (local) data.putInt(data.getInt(at + 16));
        else data.putLong(data.getLong(at + 16));
    }

    private void worldVertex(float x, float y, int rgba, int uv, int type) {
        float px = pose[0] * x + pose[3] * y + pose[6];
        float py = pose[1] * x + pose[4] * y + pose[7];
        float pz = pose[2] * x + pose[5] * y + pose[8];
        bounds(px, py, pz);
        data.putFloat(px).putFloat(py).putFloat(pz).putInt(rgba).putInt(uv).putInt(type);
    }

    /** Two colors, one material and one UV rectangle for an entire ribbon segment or sprite. */
    void patch(float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
               int first, int second, float l, float t, float r, float b) {
        packedPatch(ax, ay, bx, by, cx, cy, dx, dy, first, second, coords(l, t), coords(r, b));
    }

    private void packedPatch(float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
                             int first, int second, int lt, int rb) {
        int a = tint(first), c = first == second ? a : tint(second);
        int m = LITTLE_ENDIAN ? material : Integer.reverseBytes(material);
        int lb = LITTLE_ENDIAN ? (lt & 0xffff) | (rb & 0xffff0000) : (lt & 0xffff0000) | (rb & 0xffff);
        int rt = lt ^ rb ^ lb;
        if (!local) {
            if (data.remaining() < QUAD_BYTES) grow();
            worldVertex(ax, ay, a, lt, m);
            worldVertex(bx, by, c, lb, m);
            worldVertex(cx, cy, c, rb, m);
            worldVertex(dx, dy, a, rt, m);
            return;
        }
        if (data.remaining() < PLANE_VERTEX_BYTES * 4) grow();
        left = Math.min(left, Math.min(Math.min(ax, bx), Math.min(cx, dx)));
        right = Math.max(right, Math.max(Math.max(ax, bx), Math.max(cx, dx)));
        top = Math.min(top, Math.min(Math.min(ay, by), Math.min(cy, dy)));
        bottom = Math.max(bottom, Math.max(Math.max(ay, by), Math.max(cy, dy)));
        data.putFloat(ax).putFloat(ay).putInt(a).putInt(lt).putInt(m);
        data.putFloat(bx).putFloat(by).putInt(c).putInt(lb).putInt(m);
        data.putFloat(cx).putFloat(cy).putInt(c).putInt(rb).putInt(m);
        data.putFloat(dx).putFloat(dy).putInt(a).putInt(rt).putInt(m);
    }

    /** Lower-left origin. Project all eight corners conservatively, including eye-plane crossings. */
    public boolean project(float[] m, int width, int height, int[] box) {
        if (data.position() == 0 || width <= 0 || height <= 0) return false;
        if (local) finishBounds();
        float l = Float.POSITIVE_INFINITY, b = l, r = -l, t = -l;
        int behind = 0;
        for (int i = 0; i < 8; i++) {
            float x = (i & 1) == 0 ? x0 : x1, y = (i & 2) == 0 ? y0 : y1, z = (i & 4) == 0 ? z0 : z1;
            float w = x * m[3] + y * m[7] + z * m[11] + m[15];
            if (w < -.0001f) { behind++; continue; }
            float px = (x * m[0] + y * m[4] + z * m[8] + m[12]) / w;
            float py = (x * m[1] + y * m[5] + z * m[9] + m[13]) / w;
            if (!(w > .0001f) || !Float.isFinite(px + py)) return full(width, height, box);
            l = Math.min(l, px); r = Math.max(r, px);
            b = Math.min(b, py); t = Math.max(t, py);
        }
        if (behind == 8) return false;
        if (behind != 0) return full(width, height, box);
        if (r < -1 || l > 1 || t < -1 || b > 1) return false;
        box[0] = Math.max(0, (int) Math.floor((Math.max(l, -1) + 1) * .5 * width) - 2);
        box[1] = Math.max(0, (int) Math.floor((Math.max(b, -1) + 1) * .5 * height) - 2);
        box[2] = Math.min(width, (int) Math.ceil((Math.min(r, 1) + 1) * .5 * width) + 2);
        box[3] = Math.min(height, (int) Math.ceil((Math.min(t, 1) + 1) * .5 * height) + 2);
        return true;
    }

    private static boolean full(int width, int height, int[] box) {
        box[0] = box[1] = 0;
        box[2] = width; box[3] = height;
        return true;
    }
}
