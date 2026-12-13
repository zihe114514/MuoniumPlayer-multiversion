package com.muoniumplayer.automix.inference;

/**
 * Folia mel 前端的 Java 移植（对照资源 {@code muonium/automix/folia_beat_this.py}）。
 *
 * <p>这个前端的每一处常数都来自 Beat This! 检查点的训练契约：22050Hz、1024 点 FFT、
 * 441 点跳跃（恰好 50 帧/秒）、128 个 mel 带、30Hz～11kHz、amplitude 谱 × 1/√N、
 * {@code log1p(1000·x)}。mel 刻度是 Folia 自己的（1kHz 以下线性、以上对数），
 * 与 librosa/hutil 的 Hz→mel 都不同，不能混用。
 *
 * <p>精度对齐：滤波器组、窗、FFT 全程 double（numpy 的 rfft 是 double 实现），
 * 只在写 mel 帧时落 float32——Python 参考路径同样是「double 中间值、float32 存储」。
 */
final class FoliaMelFrontend {

    static final int SR = 22_050;
    static final int N_FFT = 1024;
    static final int HOP = 441;
    static final int N_MELS = 128;
    static final int FRAMES_PER_SECOND = SR / HOP;

    private static final double F_MIN = 30.0;
    private static final double F_MAX = 11_000.0;
    private static final double LOG_MULTIPLIER = 1000.0;
    private static final double AMIN = 1e-10;
    private static final int BINS = N_FFT / 2 + 1;

    /** JVM 类初始化只发布完整的窗、滤波器和旋转因子。工作缓冲区始终属于调用者。 */
    private static final class Tables {
        static final double[] WINDOW = window();
        static final int[] STARTS = new int[N_MELS];
        static final double[][] WEIGHTS = filterbank(STARTS);
        static final int[] REVERSE = new int[N_FFT];
        static final double[] COS = new double[N_FFT];
        static final double[] SIN = new double[N_FFT];

        static {
            for (int i = 0; i < N_FFT; i++) REVERSE[i] = Integer.reverse(i) >>> (32 - Integer.numberOfTrailingZeros(N_FFT));
            for (int half = 1; half < N_FFT; half <<= 1) {
                double angle = -Math.PI / half;
                double stepRe = Math.cos(angle), stepIm = Math.sin(angle);
                double re = 1.0, im = 0.0;
                for (int j = 0; j < half; j++) {
                    COS[half + j] = re;
                    SIN[half + j] = im;
                    double next = re * stepRe - im * stepIm;
                    im = re * stepIm + im * stepRe;
                    re = next;
                }
            }
        }
    }

    private FoliaMelFrontend() {}

    /** log-mel 谱：行 = 帧（50 帧/秒），列 = 128 个 mel 带。 */
    static float[][] spectrogram(float[] mono) {
        if (mono.length == 0) return new float[0][];
        int frames = mono.length / HOP + 1;
        double[] window = Tables.WINDOW;
        double[][] bank = Tables.WEIGHTS;
        float[][] out = new float[frames][];
        double[] re = new double[N_FFT];
        double[] im = new double[N_FFT];
        double[] magnitude = new double[BINS];
        double scale = 1.0 / Math.sqrt(N_FFT);
        for (int f = 0; f < frames; f++) {
            if ((f & 63) == 0) AutomixWork.checkCancelled();
            int base = f * HOP - N_FFT / 2;
            boolean inside = base >= 0 && base <= mono.length - N_FFT;
            for (int n = 0; n < N_FFT; n++) {
                int index = inside ? base + n : reflect(base + n, mono.length);
                re[Tables.REVERSE[n]] = mono[index] * window[n];
            }
            java.util.Arrays.fill(im, 0.0);
            butterflies(re, im);
            for (int bin = 0; bin < BINS; bin++) {
                magnitude[bin] = Math.sqrt(re[bin] * re[bin] + im[bin] * im[bin]) * scale;
            }
            float[] melFrame = new float[N_MELS];
            for (int band = 0; band < N_MELS; band++) {
                double energy = 0.0;
                int first = Tables.STARTS[band];
                double[] weights = bank[band];
                for (int j = 0; j < weights.length; j++) {
                    energy += weights[j] * magnitude[first + j];
                }
                melFrame[band] = (float) Math.log1p(LOG_MULTIPLIER * Math.max(energy, AMIN));
            }
            out[f] = melFrame;
        }
        return out;
    }

    /** numpy 'reflect'：以端点为镜、不重复端点样本。 */
    private static int reflect(int index, int length) {
        if (length <= 1) return 0;
        int period = 2 * (length - 1);
        int m = Math.floorMod(index, period);
        return m < length ? m : period - m;
    }

    /**
     * mel 三角滤波器组，double 精度（Python 参考实现同精度）。
     * 首个频点和紧凑权重数组 记录每个带的三角支撑区
     * （保留到最后一个非零 bin）——相邻三角滤波器在角点两侧重叠（band b 的右角
     * 正是 band b+1 的中心），区间必须各自独立取，不能拿上一个带的末端当本带起点，
     * 否则每个带都会漏掉一段重叠区的能量。内积只扫支撑区，每帧省约 40 倍乘法。
     */
    private static double[][] filterbank(int[] starts) {
        double melMin = hzToMel(F_MIN), melMax = hzToMel(F_MAX);
        double[] corners = new double[N_MELS + 2];
        for (int i = 0; i < corners.length; i++) {
            corners[i] = melToHz(melMin + (melMax - melMin) * i / (N_MELS + 1));
        }
        double[][] weights = new double[N_MELS][];
        double[] row = new double[BINS];
        for (int band = 0; band < N_MELS; band++) {
            double left = corners[band], centre = corners[band + 1], right = corners[band + 2];
            int first = -1, end = 0;
            for (int bin = 0; bin < BINS; bin++) {
                double freq = bin * (double) SR / N_FFT;
                double up = (freq - left) / (centre - left);
                double down = (right - freq) / (right - centre);
                row[bin] = Math.max(0.0, Math.min(up, down));
                if (row[bin] > 0) {
                    if (first < 0) first = bin;
                    end = bin + 1;
                }
            }
            starts[band] = Math.max(0, first);
            weights[band] = java.util.Arrays.copyOfRange(row, starts[band], end);
        }
        return weights;
    }

    private static double[] window() {
        double[] window = new double[N_FFT];
        for (int n = 0; n < N_FFT; n++) {
            window[n] = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * n / N_FFT);
        }
        return window;
    }

    /** Folia 的 Hz→mel：1kHz 以下线性（200/3 mel 每 Hz），以上按 ln(6.4)/27 的斜率对数。 */
    static double hzToMel(double hz) {
        double fSp = 200.0 / 3.0;
        if (hz < 1000.0) return hz / fSp;
        return 1000.0 / fSp + Math.log(hz / 1000.0) / (Math.log(6.4) / 27.0);
    }

    static double melToHz(double mel) {
        double fSp = 200.0 / 3.0;
        double minLogMel = 1000.0 / fSp;
        if (mel < minLogMel) return fSp * mel;
        return 1000.0 * Math.exp((Math.log(6.4) / 27.0) * (mel - minLogMel));
    }

    /** 固定 1024 点前向 FFT。测试可传入自然顺序的复数输入。 */
    static void fft(double[] re, double[] im) {
        if (re.length != N_FFT || im.length != N_FFT) throw new IllegalArgumentException("FFT size");
        for (int i = 0; i < N_FFT; i++) {
            int j = Tables.REVERSE[i];
            if (i >= j) continue;
            double t = re[i]; re[i] = re[j]; re[j] = t;
            t = im[i]; im[i] = im[j]; im[j] = t;
        }
        butterflies(re, im);
    }

    private static void butterflies(double[] re, double[] im) {
        for (int half = 1; half < N_FFT; half <<= 1) {
            for (int i = 0; i < N_FFT; i += 2 * half) {
                for (int j = 0; j < half; j++) {
                    int a = i + j, b = a + half;
                    double cos = Tables.COS[half + j], sin = Tables.SIN[half + j];
                    double tre = re[b] * cos - im[b] * sin;
                    double tim = re[b] * sin + im[b] * cos;
                    re[b] = re[a] - tre;
                    im[b] = im[a] - tim;
                    re[a] += tre;
                    im[a] += tim;
                }
            }
        }
    }
}
