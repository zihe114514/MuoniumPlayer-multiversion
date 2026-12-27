package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.ncm.music.AudioSpectrumAnalyzer;
import com.muoniumplayer.core.ncm.music.CloudMusic;

import java.util.Random;

/** 极光天幕。收集时固定播放和频谱快照，延迟提交只读取本帧数据。 */
public final class AuroraSky {
    private static final double TAU = 2 * Math.PI;
    private static final int SEGMENTS = 192;
    private static final float RADIUS = 32f, RING_SCALE = .91f;
    private static volatile boolean available;
    private static final Seed[] STARS = new Seed[680];

    // 球面位置、切平面和基础色与播放进度无关。保留原乘除顺序，避免星点随时间漂移。
    private static final class Seed {
        final float x, y, z, phase, length, phaseXZ, alpha, size, xy, zy;
        final double frequency;
        final int rgb;

        Seed(float x, float y, float z, float phase, float scale) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.phase = phase;
            length = (float) Math.hypot(x, z);
            frequency = 1.3 + scale;
            phaseXZ = 6 * x + 4 * z;
            alpha = .06f + .94f * unit((1 - y) * 17 / (RING_SCALE * RING_SCALE) - .61f);
            size = .006f + .023f * scale * scale;
            rgb = mix(0x32ceff, 0xffffff, .45f + .5f * scale);
            xy = x * y;
            zy = z * y;
        }
    }

    private static final double[] ANGLE = new double[SEGMENTS + 1];
    private static final float[] RING_X = new float[SEGMENTS + 1], RING_Z = new float[SEGMENTS + 1];

    static {
        for (int i = 0; i <= SEGMENTS; i++) {
            double a = ANGLE[i] = i * TAU / SEGMENTS;
            RING_X[i] = RADIUS * cos(a);
            RING_Z[i] = RADIUS * sin(a);
        }
        Random random = new Random(0x59_48_44L);
        for (int i = 0; i < STARS.length; i++) {
            double angle = random.nextDouble() * TAU;
            float y = .06f + random.nextFloat() * .94f;
            float radius = (float) Math.sqrt(1 - y * y);
            STARS[i] = new Seed(radius * cos(angle), y, radius * sin(angle),
                    (float) (random.nextDouble() * TAU), random.nextFloat());
        }
    }

    public interface Vertex {
        void put(float x, float y, float z, float u, float v, int color);
    }

    public static void install() { available = true; }
    public static boolean available() { return available; }

    private final float time, energy, pulse, light;
    private final AudioSpectrumAnalyzer.Frame spectrum;

    public static AuroraSky capture(long now) {
        var music = CloudMusic.getSnapshot();
        if (!music.playing) return null;
        var bands = AudioSpectrumAnalyzer.requestFrame(now);
        return new AuroraSky(music.positionMs, now - bands.capturedAt < 300_000_000L ? bands : null);
    }

    AuroraSky(long positionMs, AudioSpectrumAnalyzer.Frame bands) {
        spectrum = bands;
        time = Math.max(0L, positionMs) * .001f;
        light = unit(time * 2f);
        float sum = 0, bass = 0;
        for (int i = 0; i < AudioSpectrumAnalyzer.BANDS; i++) {
            float value = band(i);
            sum += value;
            if (i < 8) bass += value;
        }
        energy = unit(sum * 2f / AudioSpectrumAnalyzer.BANDS);
        pulse = unit(bass * .16f);
    }

    private float band(int i) { return spectrum == null ? 0 : spectrum.band(i); }

    public void sky(Vertex out) {
        int params = argb(63 << 16 | Math.round(energy * 255) << 8 | Math.round(RING_SCALE * 100), light);
        skyBox(out, params, pulse);
    }

    /** 在星点所在球面的切平面展开，转头时星空仍固定在世界坐标。 */
    public void stars(Vertex out) {
        for (Seed s : STARS) {
            float shimmer = .5f + .5f * sin(time * s.frequency + s.phase);
            float accent = pulse == 0 ? 0 : pulse * (.5f + .5f * sin(s.phaseXZ + 2 * time));
            float alpha = (.34f + .54f * shimmer + .46f * accent) * light * 1.426f * s.alpha;
            float size = s.size * (1 + .8f * accent);
            float length = s.length;
            if (length < 1e-5f) continue;
            int color = argb(s.rgb, alpha);
            float ax = size * (s.z - s.xy) / length, az = size * (s.x + s.zy) / length;
            float bx = size * (s.z + s.xy) / length, bz = size * (s.x - s.zy) / length;
            float dy = size * length;
            out.put(s.x - ax, s.y - dy, s.z + az, 2, -1, color);
            out.put(s.x - bx, s.y + dy, s.z + bz, 2, 1, color);
            out.put(s.x + ax, s.y + dy, s.z - az, 4, 1, color);
            out.put(s.x + bx, s.y - dy, s.z - bz, 4, -1, color);
        }
    }

    private void skyBox(Vertex out,int params,float control) {
        float r = RADIUS;
        for (int axis = 0; axis < 3; axis++) {
            for (int sign = -1; sign <= 1; sign += 2) {
                // 高空俯视时也需要底面。地形轮廓由深度测试或备用遮挡层判断。
                for (int i = 0; i < 4; i++) {
                    float a = (i == 0 || i == 3) ? -r : r;
                    float b = i < 2 ? -r : r;
                    out.put(axis == 0 ? r * sign : a, axis == 1 ? r * sign : b,
                            axis == 2 ? r * sign : axis == 0 ? a : b, time, control, params);
                }
            }
        }
    }

    public void aurora(Vertex out) {
        // 远近两道环形光幕。每一列共用相邻边，首尾的角度与着色器采样都以 2π 为周期。
        for (int layer = 0; layer < 2; layer++) {
            double t = time * (layer == 0 ? .13 : -.09) + layer * 3.2;
            float strength = .55f * light * (layer == 0 ? .86f : .54f)
                    * (.65f + .46f * energy + .16f * pulse);
            float prevX = 0, prevZ = 0, prevLow = 0, prevHigh = 0, prevU = 0;
            int prevBase = 0, prevTop = 0;
            boolean connected = false;
            float radius = RADIUS;
            for (int i = 0; i <= SEGMENTS; i++) {
                double a = ANGLE[i];
                float x = RING_X[i], z = RING_Z[i];

                float fold = sin(3 * a + t + .8 * sin(5 * a - t));
                float ripple = sin(7 * a - 1.4 * t + 1.2 * fold);
                float low = .084f + layer * .27f + .117f * fold + .033f * ripple + .06f * sin(2 * a - t);
                float high = low + .64f + .19f * sin(4 * a + t) + .28f * energy + .055f * pulse;
                float u = (float) (a + (t * .16) % TAU);
                float weight = strength * (.68f + .26f * sin(5 * a + 2 * t) + .06f * ripple);
                float shift = .5f + .5f * sin(3 * a + t + layer);
                int base = argb(layer == 0 ? mix(0x27ff9c, 0x32ceff, shift)
                        : mix(0x32ceff, 0xac4cff, .38f + .58f * shift), weight);
                int top = argb(mix(0x32ceff, 0xac4cff, .75f + .24f * fold), weight);
                if (connected) {
                    out.put(prevX, prevLow, prevZ, prevU, 0, prevBase);
                    out.put(x, low * radius, z, u, 0, base);
                    out.put(x, high * radius, z, u, 1, top);
                    out.put(prevX, prevHigh, prevZ, prevU, 1, prevTop);
                }
                connected = true;
                prevX = x;
                prevZ = z;
                prevLow = low * radius;
                prevHigh = high * radius;
                prevU = u;
                prevBase = base;
                prevTop = top;
            }
        }
    }

    public void spectrum(Vertex out) {
        int channel = AudioSpectrumAnalyzer.BANDS;
        float altitude = RADIUS;
        for (int i = 0; i < channel * 2; i++) {
            // 低音在两声道的交界处相遇，沿光环向两侧展开。
            int bin = i < channel ? channel - 1 - i : i - channel;
            float value = band(bin);
            double a = i * Math.PI / channel + time * .055;
            float x = cos(a), z = sin(a);
            float r = (.336f + .012f * pulse) * altitude * RING_SCALE;
            float height = Math.min(.126f, (.014f + .092f * value + .015f * energy));
            float end = r + height * altitude * RING_SCALE;
            float w = .0055f * altitude * RING_SCALE;
            int color = argb(mix(0x32ceff, 0xfffaff, .70f), light * (.56f + .32f * value));
            out.put(x * r - z * w, altitude, z * r + x * w, -1, 0, color);
            out.put(x * end - z * w, altitude, z * end + x * w, -1, 1, color);
            out.put(x * end + z * w, altitude, z * end - x * w, 1, 1, color);
            out.put(x * r + z * w, altitude, z * r - x * w, 1, 0, color);
        }
    }


    private static int mix(int from, int to, float amount) {
        return channel(from >> 16, to >> 16, amount) << 16
                | channel(from >> 8, to >> 8, amount) << 8 | channel(from, to, amount);
    }

    private static int channel(int from, int to, float amount) {
        return Math.round((from & 255) * (1 - amount) + (to & 255) * amount);
    }

    private static int argb(int rgb, float alpha) { return rgb | Math.round(255 * unit(alpha)) << 24; }
    private static float unit(float value) { return Math.min(1f, Math.max(0f, value)); }
    private static float sin(double value) { return (float) Math.sin(value); }
    private static float cos(double value) { return (float) Math.cos(value); }
}
