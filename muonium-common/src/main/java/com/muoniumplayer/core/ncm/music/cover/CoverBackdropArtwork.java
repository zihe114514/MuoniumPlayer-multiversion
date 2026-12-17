package com.muoniumplayer.core.ncm.music.cover;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.imageio.ImageIO;

/** A bounded cache of deliberately low-frequency cover pixels, prepared with the decoded cover. */
public final class CoverBackdropArtwork {
    private static final int SIZE = 32;
    private static final int PADDING = 4;
    private static final float[] WEIGHTS = buildWeights();
    private static final Map<String, byte[]> CACHE = new LinkedHashMap<String, byte[]>(32, .75f, true);

    private CoverBackdropArtwork() {}

    public static void publish(String trackKey, BufferedImage cover) {
        if (trackKey == null || trackKey.isBlank()) return;
        byte[] bytes;
        try {
            bytes = sample(cover);
        } catch (IOException e) {
            return;
        }
        synchronized (CACHE) {
            CACHE.put(trackKey, bytes);
            if (CACHE.size() > 128) {
                Iterator<Map.Entry<String, byte[]>> entries = CACHE.entrySet().iterator();
                entries.next();
                entries.remove();
            }
        }
    }

    public static byte[] find(String trackKey) {
        synchronized (CACHE) {
            return CACHE.get(trackKey);
        }
    }

    private static float[] buildWeights() {
        float[] values = new float[PADDING * 2 + 1];
        float total = 0f;
        for (int i = 0; i < values.length; i++) {
            double x = (i - PADDING) / 2.2;
            values[i] = (float) Math.exp(-.5 * x * x);
            total += values[i];
        }
        for (int i = 0; i < values.length; i++) values[i] /= total;
        return values;
    }

    private static byte[] sample(BufferedImage cover) throws IOException {
        int side = SIZE + PADDING * 2;
        BufferedImage source = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = source.createGraphics();
        try {
            graphics.setColor(new Color(22, 21, 24));
            graphics.fillRect(0, 0, side, side);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(cover, 0, 0, side, side, null);
        } finally {
            graphics.dispose();
        }
        BufferedImage horizontal = new ConvolveOp(
                new Kernel(WEIGHTS.length, 1, WEIGHTS), ConvolveOp.EDGE_NO_OP, null).filter(source, null);
        BufferedImage smoothed = new ConvolveOp(
                new Kernel(1, WEIGHTS.length, WEIGHTS), ConvolveOp.EDGE_NO_OP, null).filter(horizontal, null);
        BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                int rgb = smoothed.getRGB(x + PADDING, y + PADDING);
                int r = (rgb >> 16) & 255;
                int g = (rgb >> 8) & 255;
                int b = rgb & 255;
                double neutral = (r * .21 + g * .72 + b * .07) * .14 + 12;
                image.setRGB(x, y, ((int) (neutral + r * .29) << 16)
                        | ((int) (neutral + g * .29) << 8) | (int) (neutral + b * .29));
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) throw new IOException("PNG encoder unavailable");
        return out.toByteArray();
    }
}
