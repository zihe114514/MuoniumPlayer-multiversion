package com.muoniumplayer.core.lyrics3d;

/**
 * Device-independent coverage for the white Huiguang sprites. The render thread
 * owns the NativeImages and textures. Only fully built byte arrays are published.
 */
public enum HuiguangMask {
    STAR(256, 256), HALO(128, 128), STREAK(128, 32), RING(128, 128);

    public final int width, height;
    private volatile byte[] coverage;

    /** One per window. Separate billboard class initialization, each texture and the first ink raster. */
    public static final class Warmup {
        private static final HuiguangMask[] ORDER = {HALO, STREAK, RING, STAR};
        private int step = -1;
        private long due;

        public void reset() { step = -1; }

        public HuiguangMask next(long now) {
            if (step > ORDER.length || (step >= 0 && now - due < 0)) return null;
            due = now + 40_000_000L;
            int current = step++;
            if (current < 0) return null;
            if (current < ORDER.length) return ORDER[current];
            LyricGlyphAtlas.prepareInk();
            return null;
        }
    }

    HuiguangMask(int width, int height) {
        this.width = width;
        this.height = height;
    }

    @FunctionalInterface
    public interface PixelSink {
        void put(int x, int y, int color);
    }

    void prepare() {
        if (coverage == null) coverage = build();
    }

    /** A cold first frame may compute the same mask, but never waits for the worker. */
    public void writeTo(PixelSink sink) {
        byte[] pixels = coverage;
        if (pixels == null) coverage = pixels = build();
        int i = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                sink.put(x, y, (pixels[i++] << 24) | 0xffffff);
            }
        }
    }

    private byte[] build() {
        byte[] pixels = new byte[width * height];
        int half = width / 2;
        if (this == STREAK) {
            // The strip separates exactly into its two original float factors.
            float[] horizontal = new float[half];
            for (int x = 0; x < half; x++) {
                float u = (x + .5f) / half - 1f;
                horizontal[x] = (float) Math.exp(-u * u * 3.2f);
            }
            for (int y = 0; y < height / 2; y++) {
                float v = (y + .5f) / (height / 2) - 1f;
                float vertical = (float) Math.exp(-v * v * 3.5f);
                for (int x = 0; x < half; x++) {
                    reflect(pixels, x, y, (byte) (int) (255 * (horizontal[x] * vertical)));
                }
            }
        } else {
            // These three shapes are symmetric under both mirrors and the diagonal.
            // Pixel centers are exact binary fractions at their original resolutions.
            for (int y = 0; y < half; y++) {
                float ny = (y + .5f) / half - 1f;
                for (int x = 0; x <= y; x++) {
                    float nx = (x + .5f) / half - 1f;
                    byte value = (byte) (int) (255 * alpha(nx, ny));
                    reflect(pixels, x, y, value);
                    if (x != y) reflect(pixels, y, x, value);
                }
            }
        }
        return pixels;
    }

    private void reflect(byte[] pixels, int x, int y, byte alpha) {
        int row = y * width, mirror = pixels.length - width - row;
        int other = width - 1 - x;
        pixels[row + x] = pixels[row + other] = alpha;
        pixels[mirror + x] = pixels[mirror + other] = alpha;
    }

    private float alpha(float x, float y) {
        float r2 = x * x + y * y;
        if (this == HALO) return (float) Math.exp(-r2 * 9f) * .85f + (float) Math.exp(-r2 * 2.8f) * .15f;
        if (this == RING) {
            float d = (float) Math.sqrt(r2) - .62f;
            return (float) Math.exp(-(d * d) / (2f * .05f * .05f));
        }

        float v = (float) Math.exp(-r2 * 22f) + (float) Math.exp(-r2 * 4.5f) * .22f;
        float ax = Math.abs(x), ay = Math.abs(y);
        float horizontal = (float) Math.exp(-ax * 4.2f) * (float) Math.exp(-(y * y) * (90f + 260f * ax));
        float vertical = (float) Math.exp(-ay * 4.2f) * (float) Math.exp(-(x * x) * (90f + 260f * ay));
        v += (horizontal + vertical) * .85f;
        float dx = (x + y) * .7071f, dy = (y - x) * .7071f;
        float adx = Math.abs(dx), ady = Math.abs(dy);
        float diagonal = (float) Math.exp(-adx * 9f) * (float) Math.exp(-(dy * dy) * (160f + 380f * adx))
                + (float) Math.exp(-ady * 9f) * (float) Math.exp(-(dx * dx) * (160f + 380f * ady));
        return Math.min(1f, v + diagonal * .4f);
    }
}
