package com.muoniumplayer.core.lyrics3d;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.skija.Shader;

/** The petals, leaves and wings of the 「花信」 style; see {@link BlossomCanvas}. */
final class BlossomSprites {
    static final int PETAL = 0, PETAL_SMALL = 1, BLOOM = 2, FLOWER = 3, CORE = 4, HEART = 5, LEAF = 6, BELL = 7, WING = 8, BUD = 9, COUNT = 10;

    private static final int[] PIXELS = {96, 28, 144, 56, 56, 40, 48, 34, 72, 52};

    private BlossomSprites() {
    }

    static int pixels(int sprite) {
        return PIXELS[sprite];
    }

    static void draw(Canvas c, int sprite) {
        switch (sprite) {
            case PETAL -> {
                c.translate(0.5f, 1f);
                petal(c, 1f, 0.74f, true);
            }
            case PETAL_SMALL -> {
                c.translate(0.5f, 0.98f);
                petal(c, 0.96f, 0.8f, false);
            }
            case BLOOM -> {
                c.translate(0.5f, 0.5f);
                for (int n = 0; n < 5; n++) {
                    petal(c, 0.49f, 0.72f, true);
                    c.rotate(72f);
                }
            }
            case FLOWER -> {
                c.translate(0.5f, 0.5f);
                for (int n = 0; n < 5; n++) {
                    petal(c, 0.49f, 0.86f, false);
                    c.rotate(72f);
                }
            }
            case CORE -> core(c);
            case HEART -> heart(c);
            case LEAF -> leaf(c);
            case BELL -> bell(c);
            case WING -> wing(c);
            default -> {
                c.translate(0.5f, 1f);
                for (int n : new int[] {-1, 1, 0}) {
                    c.save();
                    c.rotate(n * 17f);
                    petal(c, n == 0 ? 0.98f : 0.86f, 0.78f, false);
                    c.restore();
                }
            }
        }
    }

    /** A cherry petal standing on the origin, notched at its top. */
    private static Path petalPath(float r) {
        float w = r * 0.46f;
        try (PathBuilder b = new PathBuilder()) {
            b.moveTo(0f, 0f);
            b.cubicTo(-w * 0.75f, -r * 0.18f, -w * 1.25f, -r * 0.62f, -w * 0.42f, -r * 0.97f);
            b.lineTo(0f, -r * 0.89f);
            b.lineTo(w * 0.42f, -r * 0.97f);
            b.cubicTo(w * 1.25f, -r * 0.62f, w * 0.75f, -r * 0.18f, 0f, 0f);
            b.closePath();
            return b.build();
        }
    }

    private static void petal(Canvas c, float r, float base, boolean veins) {
        try (Path path = petalPath(r);
             Shader shade = Shader.makeRadialGradient(0f, 0f, r, new int[] {grey(base, 1f), grey(0.5f + base * 0.45f, 0.94f), grey(0.97f, 1f)}, new float[] {0f, 0.5f, 1f});
             Paint fill = new Paint().setAntiAlias(true).setShader(shade)) {
            c.drawPath(path, fill);
            stroke(c, path, grey(1f, 0.6f), r * 0.03f);
        }
        if (!veins) return;
        for (int n = -2; n <= 2; n++) {
            line(c, n * r * 0.012f, -r * 0.12f, n * r * 0.12f, -r * (0.82f - 0.07f * Math.abs(n)), grey(1f, 0.30f), r * 0.012f);
        }
    }

    /** The deeper colour towards the middle of a flower. */
    private static void core(Canvas c) {
        c.translate(0.5f, 0.5f);
        for (int n = 0; n < 5; n++) {
            try (Path path = petalPath(0.49f);
                 Shader shade = Shader.makeRadialGradient(0f, 0f, 0.42f, new int[] {grey(1f, 1f), grey(1f, 0.55f), grey(1f, 0f)}, new float[] {0f, 0.45f, 1f});
                 Paint fill = new Paint().setAntiAlias(true).setShader(shade)) {
                c.drawPath(path, fill);
            }
            c.rotate(72f);
        }
    }

    private static void heart(Canvas c) {
        c.translate(0.5f, 0.5f);
        for (int n = 0; n < 8; n++) {
            double angle = n * Math.PI / 4;
            float x = (float) Math.cos(angle) * 0.40f, y = (float) Math.sin(angle) * 0.40f;
            line(c, 0f, 0f, x, y, grey(1f, 0.85f), 0.035f);
            dot(c, x, y, 0.075f, grey(1f, 1f));
        }
        dot(c, 0f, 0f, 0.13f, grey(0.9f, 1f));
    }

    private static void leaf(Canvas c) {
        c.translate(0.5f, 1f);
        for (int half = -1; half <= 1; half += 2) {
            try (PathBuilder b = new PathBuilder()) {
                b.moveTo(0f, 0f);
                b.cubicTo(half * 0.46f, -0.25f, half * 0.36f, -0.72f, 0f, -1f);
                b.closePath();
                try (Path path = b.build(); Paint fill = new Paint().setAntiAlias(true).setColor(grey(half < 0 ? 0.95f : 0.58f, 1f))) {
                    c.drawPath(path, fill);
                }
            }
        }
        line(c, 0f, -0.02f, 0f, -0.92f, grey(1f, 0.85f), 0.035f);
        for (int n = 1; n <= 3; n++) {
            for (int half = -1; half <= 1; half += 2) line(c, 0f, -0.2f * n, half * 0.16f, -0.2f * n - 0.15f, grey(1f, 0.45f), 0.022f);
        }
    }

    private static void bell(Canvas c) {
        c.translate(0.5f, 0.02f);
        float s = 0.5f;
        try (PathBuilder b = new PathBuilder()) {
            b.moveTo(0f, 0f);
            b.cubicTo(-s * 0.95f, s * 0.05f, -s * 0.75f, s, -s * 0.95f, s * 1.5f);
            b.quadTo(-s * 0.45f, s * 1.15f, -s * 0.32f, s * 1.62f);
            b.quadTo(0f, s * 1.2f, s * 0.32f, s * 1.62f);
            b.quadTo(s * 0.45f, s * 1.15f, s * 0.95f, s * 1.5f);
            b.cubicTo(s * 0.75f, s, s * 0.95f, s * 0.05f, 0f, 0f);
            b.closePath();
            try (Path path = b.build();
                 Shader shade = Shader.makeLinearGradient(-s, 0f, s, s, new int[] {grey(1f, 1f), grey(0.95f, 1f), grey(0.74f, 1f)}, new float[] {0f, 0.5f, 1f});
                 Paint fill = new Paint().setAntiAlias(true).setShader(shade)) {
                c.drawPath(path, fill);
            }
        }
        dot(c, 0f, s * 1.78f, s * 0.14f, grey(0.9f, 1f));
    }

    /** The right wings of a butterfly whose body is the left side of the square. */
    private static void wing(Canvas c) {
        c.translate(0.03f, 0.5f);
        wing(c, 0f, -0.01f, 0.10f, -0.38f, 0.62f, -0.50f, 0.90f, -0.47f, 1.0f, -0.16f, 0.48f, 0.05f, 0.9f);
        wing(c, 0f, 0.01f, 0.40f, 0.02f, 0.82f, 0.08f, 0.68f, 0.28f, 0.50f, 0.52f, 0.14f, 0.36f, 1f);
        dot(c, 0.66f, -0.30f, 0.055f, grey(1f, 0.95f));
        dot(c, 0.46f, 0.23f, 0.045f, grey(1f, 0.9f));
    }

    private static void wing(Canvas c, float x, float y, float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, float x5, float y5, float lit) {
        try (PathBuilder b = new PathBuilder()) {
            b.moveTo(x, y);
            b.cubicTo(x1, y1, x2, y2, x3, y3);
            b.cubicTo(x4, y4, x5, y5, x, y);
            b.closePath();
            try (Path path = b.build();
                 Shader shade = Shader.makeRadialGradient(0f, 0f, 1.05f, new int[] {grey(lit, 1f), grey(lit * 0.78f, 0.92f)}, new float[] {0.15f, 1f});
                 Paint fill = new Paint().setAntiAlias(true).setShader(shade)) {
                c.drawPath(path, fill);
                stroke(c, path, grey(0.34f, 0.8f), 0.035f);
            }
        }
        for (int n = 1; n <= 3; n++) line(c, 0.03f, y, x3 * 0.28f * n, y + (y3 - y) * (0.95f - 0.24f * n), grey(1f, 0.4f), 0.018f);
    }

    private static void stroke(Canvas c, Path path, int argb, float width) {
        try (Paint p = new Paint().setAntiAlias(true).setColor(argb).setMode(PaintMode.STROKE).setStrokeWidth(width)) {
            c.drawPath(path, p);
        }
    }

    private static void line(Canvas c, float x1, float y1, float x2, float y2, int argb, float width) {
        try (Paint p = new Paint().setAntiAlias(true).setColor(argb).setMode(PaintMode.STROKE).setStrokeWidth(width).setStrokeCap(PaintStrokeCap.ROUND)) {
            c.drawLine(x1, y1, x2, y2, p);
        }
    }

    private static void dot(Canvas c, float x, float y, float r, int argb) {
        try (Paint p = new Paint().setAntiAlias(true).setColor(argb)) {
            c.drawCircle(x, y, r, p);
        }
    }

    private static int grey(float light, float alpha) {
        int v = Math.round(Math.max(0f, Math.min(1f, light)) * 255f);
        return Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f) << 24 | v << 16 | v << 8 | v;
    }
}
