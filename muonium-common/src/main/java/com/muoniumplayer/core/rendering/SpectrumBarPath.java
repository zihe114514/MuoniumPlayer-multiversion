package com.muoniumplayer.core.rendering;

import com.muoniumplayer.render.skija.HudFrameClock;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathDirection;
import io.github.humbleui.skija.PathFillMode;
import io.github.humbleui.skija.PathVerb;
import io.github.humbleui.types.RRect;

/**
 * CPU-side topology for one HUD band. A single native copy preserves the original
 * conics and gradient. No path or resource crosses a device or recording boundary.
 */
final class SpectrumBarPath implements AutoCloseable {
    private static final boolean ENABLED = Boolean.parseBoolean(
            System.getProperty("muonium.performance.spectrumBatch", "true"));
    private boolean unavailable;
    private final boolean rounded;
    private int[] verbs, shape, commands;
    private float[] weights, conics, points;
    private int capacity;
    private float[] origins, heights, edges;
    private int[] first, last;
    private int count, bands, offset;
    private float x, extent, bottom, size;
    private Path current;

    SpectrumBarPath(boolean rounded) {
        this.rounded = rounded;
    }

    boolean enabled() {
        return ENABLED && !unavailable && HudFrameClock.active();
    }

    /** Use Skia's own contour order, including its starting corner and winding. */
    private void template() {
        if (!rounded) {
            shape = new int[4];
            commands = new int[]{PathVerb.MOVE.ordinal(), PathVerb.LINE.ordinal()};
            conics = new float[0];
            return;
        }
        try (var unit = Path.makeRRect(RRect.makeXYWH(0, 0, 8, 8, 1), PathDirection.COUNTER_CLOCKWISE, 0)) {
            var coords = unit.getPoints();
            shape = new int[coords.length * 2];
            for (int i = 0; i < coords.length; i++) {
                shape[i * 2] = axis(coords[i].getX());
                shape[i * 2 + 1] = 4 + axis(coords[i].getY());
            }
            var contour = unit.getVerbs();
            commands = new int[contour.length];
            for (int i = 0; i < commands.length; i++) commands[i] = contour[i].ordinal();
            conics = unit.getConicWeights();
            if (conics.length != 4 || shape.length == 0 || commands.length == 0)
                throw new IllegalStateException("Unrecognized rounded spectrum contour");
        }
    }

    private static int axis(float coordinate) {
        if (coordinate == 0) return 0;
        if (coordinate == 1) return 1;
        if (coordinate == 7) return 2;
        if (coordinate == 8) return 3;
        throw new IllegalStateException("Unexpected spectrum contour coordinate");
    }

    /** A density change affects geometry only. Heights continue to use the same
     * temporal envelope, per-column interpolation and visibility thresholds. */
    Path update(float[] values, int start, int length, int columns, float left, float step,
                float width, float baseline, float high) {
        if (unavailable) return null;
        try {
            boolean moved = count != columns || x != left || extent != step || size != width
                    || bottom != baseline || offset != start || bands != length;
            if (moved) {
                if (commands == null) template();
                if (origins == null || columns > origins.length) {
                    origins = new float[columns];
                    heights = new float[columns];
                    edges = new float[columns];
                    first = new int[columns];
                    last = new int[columns];
                }
                x = left;
                extent = step;
                size = width;
                bottom = baseline;
                offset = start;
                bands = length;
                count = columns;
                for (int i = 0; i < columns; i++) {
                    origins[i] = rounded ? left + i * step : left + (i + .5f) * step;
                    if (rounded) {
                        float p = columns <= 1 ? 0 : i * (length - 1f) / (columns - 1f);
                        first[i] = Math.min(length - 1, Math.max(0, (int)p));
                        last[i] = Math.min(first[i] + 1, length - 1);
                        edges[i] = p - first[i];
                    } else {
                        first[i] = start + i * length / columns;
                        last[i] = start + (i + 1) * length / columns;
                        edges[i] = Math.min(1f, Math.min(i + 1, columns - i) / 3f);
                    }
                }
            }
            int visible = 0;
            boolean changed = moved || current == null;
            for (int i = 0; i < columns; i++) {
                float height;
                if (rounded) {
                    float v = SpectrumVisualMath.fullLevelAt(values, first[i], last[i], edges[i]);
                    height = v < .001f ? 0 : Math.max(1f, v * high);
                } else {
                    float v = 0;
                    for (int j = first[i]; j < last[i]; j++)
                        v = Math.max(v, SpectrumVisualMath.finite01(values[j]));
                    height = v < .008f ? 0 : Math.max(width, v * high * edges[i]);
                }
                if (height != heights[i]) changed = true;
                heights[i] = height;
                if (height > 0) visible++;
            }
            if (!changed) return current;
            if (visible == 0) {
                closePath();
                return null;
            }
            if (visible != capacity) resize(visible);
            int at = 0;
            for (int i = 0; i < columns; i++) {
                float h = heights[i];
                if (!(h > 0)) continue;
                float l = origins[i];
                if (rounded) {
                    float top = baseline - h;
                    float radius = Math.min(1.6f, Math.min(h, width) * .25f);
                    float right = l + width, floor = top + h;
                    axes[0] = l; axes[1] = l + radius; axes[2] = right - radius; axes[3] = right;
                    axes[4] = top; axes[5] = top + radius; axes[6] = floor - radius; axes[7] = floor;
                    for (int index : shape) points[at++] = axes[index];
                } else {
                    points[at++] = l;
                    points[at++] = baseline - width * .5f;
                    points[at++] = l;
                    points[at++] = baseline - h + width * .5f;
                }
            }
            long handle = Path._nMakeRaw(points, verbs, weights, PathFillMode.WINDING.ordinal(), false);
            if (handle == 0) throw new IllegalStateException("Skia rejected spectrum geometry");
            Path next = new Path(handle);
            closePath();
            return current = next;
        } catch (RuntimeException | LinkageError problem) {
            unavailable = true;
            closePath();
            System.err.println("[Muonium] Using spectrum path builder: " + problem);
            return null;
        }
    }

    private final float[] axes = new float[8];

    private void resize(int visible) {
        capacity = visible;
        points = new float[shape.length * visible];
        verbs = new int[commands.length * visible];
        weights = new float[conics.length * visible];
        for (int i = 0; i < visible; i++) {
            System.arraycopy(commands, 0, verbs, i * commands.length, commands.length);
            System.arraycopy(conics, 0, weights, i * conics.length, conics.length);
        }
    }

    private void closePath() {
        if (current != null) current.close();
        current = null;
    }

    @Override public void close() { closePath(); }
}
