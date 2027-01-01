package com.muoniumplayer.core.lyrics3d;

/**
 * 「绘光」动效数学 —— 换句时整行字从上一句的位置沿各自的三次贝塞尔曲线飞来
 * 重新排列组合，飞行途中拖出云室粒子式的径迹（回溯重算，非历史缓冲），
 * 唱到的字按卡拉OK式连续渐变点亮（未唱时冷色半亮）。
 *
 * <p>动效分解：</p>
 * <ul>
 *   <li>逐字飞行曲线 —— 每字独立的三次贝塞尔（控制点甩出 1.6~4.8 / 回卷 1.0~3.6 字号，
 *       第二控制点相对第一方向偏转正负四分之一圈，再抖动 ±0.4 rad；延迟与时长之和不超过窗口）；</li>
 *   <li>径迹 —— 过去 TRACK_TIME 秒均匀 21 个采样时刻
 *       重算字的位置连成折线；路径 3 个字号长饱和亮度；位移不足不留痕；
 *       确定性正弦抖动，横向幅度为字号的 2%，纵向反向取横向的 0.6 倍；</li>
 *   <li>点亮 —— 卡拉OK渐变最短 LIGHT_UP 毫秒，
 *       未唱字半亮冷色、飞行加亮；</li>
 *   <li>坐标系换算 —— 世界点投回公告牌平面
 *       （本仓库的公告牌 = 一句歌词，换句交接的「上一句位置」用它求得）。</li>
 * </ul>
 *
 * <p>按句内时间求姿态，不依赖前帧位置。主行缓存飞行参数，译文可覆写复用的飞行对象。
 * 采样期间参数必须保持不变。
 * 本类只在渲染线程调用，内部暂存数组不支持并发。</p>
 */
public final class HuiguangMotion {

    private HuiguangMotion() {
    }

    // ==================== 时间常量（上游换算到本仓库口径） ====================

    /** 逐字飞行窗口，单位毫秒；窗口结束后仍需回看一段轨迹。 */
    public static final float ENTRY_WINDOW_MS = 700f;
    /** 径迹回看窗口（上游 TRACK_TIME=0.45s）：也是飞行结束后径迹收拢的等待期。 */
    public static final float TRACK_TIME_S = 0.45f;
    /** 径迹采样数（上游 TRACK_SAMPLES=20 → 21 个点）。 */
    public static final int TRACK_SAMPLES = 20;
    private static final float[] TRACK_OFFSETS = new float[TRACK_SAMPLES + 1];

    static {
        // 采样间距恒定，保留原乘除次序，不能改为从前一点的时刻递推。
        for (int j = 0; j <= TRACK_SAMPLES; j++) {
            TRACK_OFFSETS[j] = TRACK_TIME_S * 1000f * (1f - (float) j / TRACK_SAMPLES);
        }
    }
    /** 卡拉OK点亮的最短渐变（上游 LIGHT_UP=0.3s）：字再短也不跳变。 */
    public static final float LIGHT_UP_MS = 300f;
    /** 点亮逐字渐变兜底窗口：无下一字时刻可取时的点亮时长。 */
    private static final float LIT_FALLBACK_MS = 400f;

    // ==================== 观感常量（上游 lyricWindow 的数值） ====================

    /** 径迹基础不透明度，渲染层再乘路径强度与整行透明度。 */
    public static final float TRAIL_ALPHA = 0.8f;
    /** 径迹亮度饱和：路径长达到几个字号后不再变亮（上游 heroPx×3）。 */
    public static final float TRAIL_SATURATION_FONTS = 3f;
    /** 径迹最小强度：路径位移不足（≈0.15 字号）不留痕（上游 strength>0.05）。 */
    public static final float TRAIL_MIN_STRENGTH = 0.05f;
    /** 径迹垂直抖动幅度（字号比例，上游 0.02；y 折减 0.6 —— 云室粒子的斜向雾感）。 */
    public static final float TRAIL_WOBBLE = 0.02f;
    /** 飞行中字的缩小量（上游 pulse = 1 − 0.28×flying）。 */
    public static final float FLIGHT_SHRINK = 0.28f;
    /** 飞行自旋上限（上游 ±1.2 rad）。 */
    public static final float SPIN_MAX_RAD = 1.2f;
    /** 未唱字的不透明度（上游 unlitOpacity 0.22；本仓库背景是世界不是暗场，略提）。 */
    public static final float UNLIT_ALPHA = 0.3f;
    /** 未唱字的亮度乘数（渲染层据此选烘焙色档；暗档发光同样压到 0.35 档）。 */
    public static final float UNLIT_DIM = 0.45f;

    // ==================== 飞行定义与求值 ====================

    /**
     * 单字的飞行定义：起止点 + 三次贝塞尔控制点 + 归一化时序。
     * 构建期一次算定，之后每帧对任意时刻求值（纯函数）。
     */
    public static final class Flight {
        public float fromX, fromY;
        public float toX, toY;
        public float c1x, c1y, c2x, c2y;
        /** 归一化到飞行窗口的起播延迟与时长（delay+duration ≤ 1，上游同约束）。 */
        public float delay, duration;
        /** 飞行途中自旋（rad，乘 flying 包络）。 */
        public float spin;
        /** 径迹垂直抖动的每字固定相位。 */
        public float wobblePhase;
        /** 出场飞行用 easeIn（加速离场）；入场用 easeInOutCubic（上游口径）。 */
        public boolean exitEase;
        public boolean valid;

        float decayDelayMs, decaySpeed, decayX, decayY, decaySpin;

        /** 飞行按可见字编号，落位后崩解的种子沿用含空白的原文下标。 */
        void prepareDecay(int index, int seed) {
            decayDelayMs = WorldLyricsState.seededJitter(index, 0L, 65, seed) * DECAY_DELAY_MAX_S * 1000f;
            decaySpeed = 0.6f + (WorldLyricsState.seededJitter(index, 0L, 69, seed) * 0.5f + 0.5f) * 0.9f;
            float angle = -(float) Math.PI / 2f + WorldLyricsState.seededJitter(index, 0L, 63, seed) * 1.1f;
            decayX = (float) Math.cos(angle);
            decayY = (float) Math.sin(angle);
            decaySpin = WorldLyricsState.seededJitter(index, 0L, 67, seed);
        }
    }

    /**
     * 构建一次飞行的定义（控制点抽取口径与上游一致，确定性随机来自
     * {@link WorldLyricsState#seededJitter}）：同一 (k, seed) 永远同一曲线。
     *
     * @param k       飞行种子中的字形序号，主行按非空白字符从零计数
     * @param seed    句种子，主行取排版后的行列表哈希
     * @param fontPx  字号（控制点模长的单位）
     * @param exitEase true = 出场飞行（easeIn 加速离场）
     */
    public static Flight flight(int k, int seed,
                                float fromX, float fromY, float toX, float toY,
                                float fontPx, boolean exitEase) {
        return flightInto(new Flight(), k, seed, fromX, fromY, toX, toY, fontPx, exitEase);
    }

    /** 覆写调用方复用的飞行参数，避免翻译逐帧创建对象。 */
    static Flight flightInto(Flight f, int k, int seed,
                             float fromX, float fromY, float toX, float toY,
                             float fontPx, boolean exitEase) {
        f.fromX = fromX; f.fromY = fromY;
        f.toX = toX; f.toY = toY;
        // 控制点抽取：a1 随机方向甩出，模长 1.6~4.8 字号；
        // 第二控制点相对终点，方向偏转正负四分之一圈再叠加抖动，模长 1.0~3.6 字号。
        float a1 = WorldLyricsState.seededJitter(k, 0L, 11, seed) * (float) Math.PI;
        float n1 = WorldLyricsState.seededJitter(k, 0L, 13, seed) * 0.5f + 0.5f;
        float m1 = fontPx * (1.6f + n1 * 3.2f);
        float half = WorldLyricsState.seededJitter(k, 0L, 17, seed) < 0f ? 0.5f : 1.5f;
        float a2 = a1 + (float) Math.PI * half + WorldLyricsState.seededJitter(k, 0L, 19, seed) * 0.4f;
        float n2 = WorldLyricsState.seededJitter(k, 0L, 23, seed) * 0.5f + 0.5f;
        float m2 = fontPx * (1.0f + n2 * 2.6f);
        f.c1x = fromX + (float) Math.cos(a1) * m1;
        f.c1y = fromY + (float) Math.sin(a1) * m1;
        f.c2x = toX + (float) Math.cos(a2) * m2;
        f.c2y = toY + (float) Math.sin(a2) * m2;
        // 时序：duration 0.45~0.85（归一化），delay 吃掉剩余量 —— 窗口结束前全部到位。
        f.duration = duration(k, seed);
        // delay 分布偏前（×0.6）：本仓库换句从行起点起飞（无上游的 −1.2s 预摆），
        // 让大部分字在首个点亮时刻前落位，削弱「边飞边亮」的持续闹感（差距分析 D7）
        f.delay = delay(k, seed, f.duration);
        f.spin = WorldLyricsState.seededJitter(k, 0L, 37, seed) * SPIN_MAX_RAD;
        f.wobblePhase = WorldLyricsState.seededJitter(k, 0L, 41, seed) * (float) Math.PI;
        f.exitEase = exitEase;
        f.valid = true;
        return f;
    }

    private static float duration(int index, int seed) {
        return 0.45f + (WorldLyricsState.seededJitter(index, 0L, 29, seed) * 0.5f + 0.5f) * 0.4f;
    }

    private static float delay(int index, int seed, float duration) {
        return (WorldLyricsState.seededJitter(index, 0L, 31, seed) * 0.5f + 0.5f) * (1f - duration) * 0.6f;
    }

    static boolean flyingWhite(float flyingGlow) {
        return flyingGlow > 0.15f;
    }

    /** 点亮前不画亮格。点亮时若已过峰值且低于阈值，之后正弦包络只会更暗。 */
    static boolean mayUseFlyingGlow(int index, int seed, long[] times) {
        if (times == null || times.length == 0) return true;
        float start = times[Math.min(index, times.length - 1)];
        if (start >= ENTRY_WINDOW_MS) return false;
        float d = duration(index, seed);
        float phase = progress(start, ENTRY_WINDOW_MS, delay(index, seed, d), d);
        return phase <= .5f || flyingWhite((float) Math.sin(Math.PI * phase) * .45f);
    }

    /**
     * 对任意时刻求飞行姿态。out[0]=x, out[1]=y, out[2]=rot(rad), out[3]=flying(0..1)。
     * elapsed 超过窗口后钉在终点、flying=0（上游的换位进度 clamp 语义）。
     */
    public static void poseAt(Flight f, float elapsedMs, float windowMs, float[] out) {
        float s = progress(f, elapsedMs, windowMs);
        positionAt(f, s, out);
        float flying = (float) Math.sin(Math.PI * s);
        out[2] = f.spin * flying;
        out[3] = flying;
    }

    private static float progress(Flight f, float elapsedMs, float windowMs) {
        return progress(elapsedMs, windowMs, f.delay, f.duration);
    }

    private static float progress(float elapsedMs, float windowMs, float delay, float duration) {
        float phase = clamp01(elapsedMs / Math.max(1f, windowMs));
        return clamp01((phase - delay) / Math.max(1e-4f, duration));
    }

    /** 轨迹只需要坐标，不计算字形自旋和飞行亮度的正弦包络。 */
    private static void positionAt(Flight f, float s, float[] out) {
        if (s == 0f || s == 1f) {
            out[0] = s == 0f ? f.fromX : f.toX;
            out[1] = s == 0f ? f.fromY : f.toY;
            return;
        }
        float p = f.exitEase ? s * s * s : easeInOutCubic(s);
        float u = 1f - p;
        // 标准三次贝塞尔 B(s) = (1−s)³P0 + 3(1−s)²s·P1 + 3(1−s)s²·P2 + s³P3
        float bx = u * u * u * f.fromX + 3f * u * u * p * f.c1x + 3f * u * p * p * f.c2x + p * p * p * f.toX;
        float by = u * u * u * f.fromY + 3f * u * u * p * f.c1y + 3f * u * p * p * f.c2y + p * p * p * f.toY;
        out[0] = bx;
        out[1] = by;
    }

    /**
     * 径迹采样（上游 drawTracks 的回溯重算）：对过去 {@link #TRACK_TIME_S} 秒内
     * 均匀 {@link #TRACK_SAMPLES}+1 个时刻重算飞行位置，连成折线并叠加云室抖动。
     * 点数恒为 {@link #TRACK_SAMPLES}+1；xs/ys 需至少该容量。
     */
    public static int trailPoints(Flight f, float elapsedMs, float windowMs,
                                  float fontPx, float[] xs, float[] ys) {
        if (f == null || !f.valid) return 0;
        int n = TRACK_SAMPLES;
        for (int j = 0; j <= n; j++) {
            float te = elapsedMs - TRACK_TIME_S * 1000f * (1f - (float) j / n);
            if (te < 0f) te = 0f;
            poseAt(f, te, windowMs, POSE);
            // 上游：sin(i·0.9 + 每字相位 + s·6)，幅度 2% 字号，x/y 按 +1/−0.6 斜向分配
            float w = (float) Math.sin(j * 0.9f + f.wobblePhase + te * 0.006f) * fontPx * TRAIL_WOBBLE;
            xs[j] = POSE[0] + w;
            ys[j] = POSE[1] - 0.6f * w;
        }
        return n + 1;
    }

    /** 径迹强度：按无 wobble 的 pose 折线累计长度归一（上游 strength = min(1, len/heroPx×3)）。
     *  静止字恒 0（wobble 只用于绘制顶点、不计入强度 —— 否则抖动底噪让已停的字永远过 0.05 门限，
     *  违反上游「位移不足不留痕」）；飞行结束后回溯窗口滑出飞行段，强度自然衰减归零。 */
    public static float trailPoseStrength(Flight f, float elapsedMs, float windowMs, float fontPx) {
        if (f == null || !f.valid) return 0f;
        float len = 0f;
        float px = 0f, py = 0f;
        for (int j = 0; j <= TRACK_SAMPLES; j++) {
            float te = elapsedMs - TRACK_TIME_S * 1000f * (1f - (float) j / TRACK_SAMPLES);
            if (te < 0f) te = 0f;
            poseAt(f, te, windowMs, POSE);
            if (j > 0) {
                float dx = POSE[0] - px;
                float dy = POSE[1] - py;
                len += (float) Math.sqrt(dx * dx + dy * dy);
            }
            px = POSE[0];
            py = POSE[1];
        }
        return Math.min(1f, len / (fontPx * TRAIL_SATURATION_FONTS));
    }

    /** 头尾进度相同时，整个回看窗口都静止；不能用坐标相等判断，曲线可能绕回原点。 */
    static boolean hasTrailMotion(Flight f, float elapsedMs) {
        return f != null && f.valid && elapsedMs > 0f
                && progress(f, elapsedMs, ENTRY_WINDOW_MS)
                > progress(f, elapsedMs - TRACK_TIME_S * 1000f, ENTRY_WINDOW_MS);
    }

    /** 渲染线程顺序使用。回看时刻只和行时间有关，每行只做一次除法和时间缩放。 */
    static final class TrailSamples {
        private final float[] phases = new float[TRACK_SAMPLES + 1];
        private final float[] wobbleTimes = new float[TRACK_SAMPLES + 1];

        void prepare(float elapsedMs, float windowMs) {
            float duration = Math.max(1f, windowMs);
            for (int j = 0; j <= TRACK_SAMPLES; j++) {
                float te = Math.max(0f, elapsedMs - TRACK_OFFSETS[j]);
                phases[j] = clamp01(te / duration);
                wobbleTimes[j] = te * .006f;
            }
        }

        boolean moving(Flight f) {
            if (f == null || !f.valid) return false;
            float d = Math.max(1e-4f, f.duration);
            return clamp01((phases[TRACK_SAMPLES] - f.delay) / d) > clamp01((phases[0] - f.delay) / d);
        }

        float sample(Flight f, float fontPx, float[] xs, float[] ys) {
            float d = Math.max(1e-4f, f.duration);
            float saturation = fontPx * TRAIL_SATURATION_FONTS;
            float len = 0f, px = 0f, py = 0f;
            for (int j = 0; j <= TRACK_SAMPLES; j++) {
                positionAt(f, clamp01((phases[j] - f.delay) / d), POSE);
                float poseX = POSE[0], poseY = POSE[1];
                // 亮度饱和后仍保留全部顶点及抖动，只有累积弧长不再影响结果。
                if (j > 0 && len < saturation) {
                    float dx = poseX - px, dy = poseY - py;
                    len += (float) Math.sqrt(dx * dx + dy * dy);
                }
                px = poseX;
                py = poseY;
                float w = (float) Math.sin(j * .9f + f.wobblePhase + wobbleTimes[j]) * fontPx * TRAIL_WOBBLE;
                xs[j] = poseX + w;
                ys[j] = poseY - .6f * w;
            }
            return Math.min(1f, len / saturation);
        }
    }

    private static final TrailSamples SINGLE_TRAIL = new TrailSamples();

    /**
     * 同时采样绘制用径迹与未抖动强度，避免热路径对每个字重复求值 21 点贝塞尔。
     * 输出点与 {@link #trailPoints} 完全同口径，强度与 {@link #trailPoseStrength} 同序计算。
     */
    public static float trailPointsAndStrength(Flight f, float elapsedMs, float windowMs,
                                               float fontPx, float[] xs, float[] ys) {
        if (f == null || !f.valid) return 0f;
        SINGLE_TRAIL.prepare(elapsedMs, windowMs);
        return SINGLE_TRAIL.sample(f, fontPx, xs, ys);
    }

    /** 径迹强度：路径累计长度归一（含 wobble 的折线版本；强度判定请用 {@link #trailPoseStrength}）。 */
    public static float trailStrength(float[] xs, float[] ys, int count, float fontPx) {
        float len = 0f;
        for (int i = 1; i < count; i++) {
            float dx = xs[i] - xs[i - 1];
            float dy = ys[i] - ys[i - 1];
            len += (float) Math.sqrt(dx * dx + dy * dy);
        }
        return Math.min(1f, len / (fontPx * TRAIL_SATURATION_FONTS));
    }

    // ==================== 卡拉OK点亮 ====================

    /**
     * 字的点亮进度 0..1（上游 lit = smooth((t−start)/max(end−start, LIGHT_UP))）：
     * 卡拉OK式连续渐变、最短 {@link #LIGHT_UP_MS}，绝不跳变。
     * 无逐字轴时按均分出现时刻 + 兜底窗口渐变。
     */
    public static float litAt(long[] charTimes, int n, boolean flashMode,
                              float elapsedMs, float appearAt) {
        float window;
        float start;
        if (flashMode && charTimes != null && charTimes.length > 0) {
            int idx = Math.min(n, charTimes.length - 1);
            start = charTimes[idx];
            window = lightWindow(charTimes, n, start);
        } else {
            start = appearAt;
            window = LIGHT_UP_MS;
        }
        return smooth01((elapsedMs - start) / window);
    }

    static float lightWindow(long[] times, int index, float start) {
        long end = index + 1 < times.length ? times[index + 1] : (long)(start + LIT_FALLBACK_MS);
        return Math.max(LIGHT_UP_MS, end - start);
    }

    // ==================== 换句交接：世界点 → 公告牌平面 ====================

    /**
     * 把一个世界坐标点投到公告牌平面上（pushBillboard 正变换的逆）：
     * translate → rotateY(−yaw) → rotateX(pitch) → scale(−s,−s,s) 的求逆。
     * 返回 [lx, ly]（文字像素坐标，平面中心为原点）；scale 退化时返回 null。
     *
     * <p>换句交接用：上一句的公告牌中心投到新句平面 → 新句各字的起飞点；
     * 新句中心投到旧句平面 → 旧句各字的离场汇聚点。</p>
     */
    public static float[] projectToPlane(double wx, double wy, double wz,
                                         double bx, double by, double bz,
                                         double yawDeg, double pitchDeg, float scale) {
        if (Math.abs(scale) < 1e-5f) return null;
        double qx = wx - bx;
        double qy = wy - by;
        double qz = wz - bz;
        double yaw = Math.toRadians(yawDeg);
        double cy = Math.cos(yaw), sy = Math.sin(yaw);
        double p = Math.toRadians(pitchDeg);
        float[] local = new float[2];
        projectRelative(qx, qy, qz, cy, sy, Math.cos(p), Math.sin(p), scale, local);
        return local;
    }

    static void projectRelative(double qx, double qy, double qz, double cy, double sy,
                                double cp, double sp, float scale, float[] local) {
        // 逆 rotateY(−yaw) = rotateY(+yaw)：x' = x·cos + z·sin, z' = −x·sin + z·cos
        double x1 = qx * cy + qz * sy;
        double z1 = -qx * sy + qz * cy;
        // 逆 rotateX(pitch) = rotateX(−pitch)：y' = y·cos + z·sin
        double y1 = qy * cp + z1 * sp;
        local[0] = (float) (-x1 / scale);
        local[1] = (float) (-y1 / scale);
    }

    /** 按通道缩放/提亮颜色（提亮 >1 时钳到 255，防通道溢出污染相邻字节）。 */
    public static int dimRgb(int rgb, float factor) {
        int r = Math.min(255, Math.max(0, (int) (((rgb >> 16) & 0xFF) * factor)));
        int g = Math.min(255, Math.max(0, (int) (((rgb >> 8) & 0xFF) * factor)));
        int b = Math.min(255, Math.max(0, (int) ((rgb & 0xFF) * factor)));
        return (r << 16) | (g << 8) | b;
    }

    // ==================== 四芒闪点 / 崩解 / 恒定微动 ====================

    /** 四芒闪点的攻击时长（上游 flashEnvelope attack 0.15s smoothstep）。 */
    public static final float FLASH_ATTACK_MS = 150f;
    /** 四芒闪点的指数衰减时长（上游 decay 0.45s）。 */
    public static final float FLASH_DECAY_MS = 450f;
    /** 崩解漂离的封顶（字号数）：3D 长句防文字散到不可读（上游无封顶，靠行尾淘汰）。 */
    public static final float DECAY_CAP_FONTS = 1.1f;
    /** 崩解起漂的逐字延迟（秒，上游 decay.delay 按设置；此处确定性随机 0~0.8s）。 */
    public static final float DECAY_DELAY_MIN_S = 0.8f;
    public static final float DECAY_DELAY_MAX_S = 1.4f;
    /** 恒定绕行幅度（字号比；上游 ORBIT=0.03 窗口高 ≈ 0.25 字号）。 */
    public static final float ORBIT_FONTS = 0.35f;
    /** 落位字的呼吸幅度（字号比，上游 0.022）。 */
    public static final float BREATH_FONTS = 0.02f;

    /**
     * 四芒闪点包络（上游 reveal 的 flashEnvelope 口径）：
     * attack 0.15s smoothstep 升起 → 指数衰减（tau 0.45s）。age&lt;0 恒 0。
     */
    public static float flashEnvelope(float ageMs) {
        if (ageMs <= 0f) return 0f;
        float attack = smooth01(ageMs / FLASH_ATTACK_MS);
        float over = Math.max(0f, ageMs - FLASH_ATTACK_MS);
        return attack * (float) Math.exp(-over / FLASH_DECAY_MS);
    }

    /**
     * 崩解漂离量（字号数，上游 decay: amount = 0.08 × age^1.5，本仓库封顶
     * {@link #DECAY_CAP_FONTS} 防长句散到不可读）。age 秒 = 点亮后经过的秒数。
     */
    public static float decayAmount(float ageSec) {
        if (ageSec <= 0f) return 0f;
        return Math.min(DECAY_CAP_FONTS, 0.08f * (float) Math.pow(ageSec, 1.5));
    }

    /**
     * 换句整体的恒定绕行（上游 lineTransform 的 orbit：永不停的小圆漂移）。
     * 幅度 {@link #ORBIT_FONTS}×fontPx，xy 相位差半圈 —— 返回 [x, y] 偏移。
     */
    public static float[] lineOrbit(float elapsedSec, float fontPx, float phase) {
        float[] out = new float[2];
        lineOrbitInto(elapsedSec, fontPx, phase, out);
        return out;
    }

    static void lineOrbitInto(float elapsedSec, float fontPx, float phase, float[] out) {
        float ax = ORBIT_FONTS * fontPx;
        out[0] = (float) Math.sin(elapsedSec * 0.52f + phase) * ax;
        out[1] = (float) Math.cos(elapsedSec * 0.41f + phase * 1.3f) * ax * 0.7f;
    }

    /**
     * 落位字的呼吸晃动（上游 glyph breath：sin/cos 双频，幅度
     * {@link #BREATH_FONTS}×fontPx）—— 返回 [x, y] 偏移。
     */
    public static float[] glyphBreath(float elapsedSec, float fontPx, float phase) {
        float[] out = new float[2];
        glyphBreathInto(elapsedSec, fontPx, phase, out);
        return out;
    }

    /**
     * {@link #glyphBreath} 的无分配版：写进 out[0..1]（渲染线程单线程 scratch）。
     * 逐字循环里每帧每字调一次，new float[2] 的分配率在长句下每帧数百次 ——
     * 全是朝生夕死对象，虽不构成 GC 压力主项，但分配+初始化本身在热点路径上。
     */
    public static void glyphBreathInto(float elapsedSec, float fontPx, float phase,
                                       float[] out) {
        float b = BREATH_FONTS * fontPx;
        out[0] = (float) Math.sin(elapsedSec * 0.9f + phase) * b;
        out[1] = (float) Math.cos(elapsedSec * 1.13f + phase * 1.7f) * b;
    }

    // ==================== 十字爆闪（上游 crossBurst 完整版） ====================

    /** 同时存在的小十字上限（上游 MAX_BURSTS=14）。 */
    public static final int MAX_BURSTS = 14;
    /** 一个小十字持续多久（秒，上游 BURST_DURATION）。 */
    public static final float BURST_DURATION_S = 0.6f;
    /** 「扫过」方式里相邻两个十字的间隔（秒，上游 SWEEP_STEP）。 */
    public static final float SWEEP_STEP_S = 0.07f;

    /**
     * 一个引爆点的包络求值（上游 crossBurst update 的参数逐一对齐）。
     * out = [envelope, verticalLen, horizontalLen, flashSize, ringSize, ringAlpha, spread]：
     * 竖柱从字脚下拉到上方（拉丁十字比例）、80ms easeOutExpo 拉满；横条晚 20ms、
     * 交点在 0.42L 上段、100ms 展开 0.62L；白闪 exp(−age/0.07) 急灭；
     * 冲击环 0.4s easeOutCubic 扩散、alpha 反比消失。
     */
    public static void burstPose(float ageSec, float lengthPx, float[] out) {
        if (ageSec < 0f || ageSec > BURST_DURATION_S) {
            for (int i = 0; i < 7; i++) out[i] = 0f;
            return;
        }
        float envelope = Math.min(1f, ageSec / 0.03f)
                * (float) Math.exp(-Math.max(0f, ageSec - 0.03f) / 0.16f);
        float spread = 1f + ageSec * 2f;
        // 竖柱：easeOutExpo(age/0.08)
        float e80 = ageSec / 0.08f;
        float vertEase = e80 >= 1f ? 1f : 1f - (float) Math.pow(2, -10 * e80);
        float verticalLen = lengthPx * vertEase;
        // 横条：easeOutExpo((age−0.02)/0.1)，长度 0.62L
        float eH = (ageSec - 0.02f) / 0.1f;
        float horizEase = eH <= 0f ? 0f : (eH >= 1f ? 1f : 1f - (float) Math.pow(2, -10 * eH));
        float horizontalLen = lengthPx * 0.62f * horizEase;
        float flashSize = lengthPx * (0.35f + ageSec * 0.8f);
        // 冲击环：easeOutCubic(age/0.4)
        float rT = Math.min(1f, ageSec / 0.4f);
        float ring = 1f - (float) Math.pow(1f - rT, 3f);
        out[0] = envelope;
        out[1] = verticalLen;
        out[2] = horizontalLen;
        out[3] = flashSize;
        out[4] = lengthPx * 0.9f * ring;
        out[5] = 0.35f * (1f - ring) * Math.min(1f, ageSec / 0.03f);
        out[6] = spread;
    }

    /** 一个爆闪给整句光晕层的一下提亮（上游 burstLightBoost；叠加封顶 0.45 由调用方做）。 */
    public static float burstLightBoost(float ageSec) {
        if (ageSec < 0f) return 0f;
        return 0.18f * (float) Math.exp(-ageSec / 0.1f);
    }

    /**
     * 按句选爆闪字与时刻（上游 planBursts 的 3D 版，sung 模式）：密度按种子挑字、
     * 至少一个，返回触发表 {charIdx, timeMs, sizeMul, dy}（4 浮点步长；charIdx 为
     * 非空白字符序，timeMs 为本句 elapsed 上的引爆时刻）。
     *
     * @param charStarts 每非空白字符的点亮时刻（本句 elapsed ms，charTimes 同轴）
     * @param every      每隔几句一批（1 = 每句）
     */
    public static float[] planBursts(int lineIndex, long[] charStarts, int charCount,
                                     int seed, float density, int every) {
        return planBursts(lineIndex, charStarts, charCount, seed, density, every, false);
    }

    /**
     * 带 sweep 模式的爆闪规划（上游 spec.mode：sung=挑中的字被唱到时各自引爆、
     * sweep=行首 0.07s 间隔沿整行连续炸开）。
     */
    public static float[] planBursts(int lineIndex, long[] charStarts, int charCount,
                                     int seed, float density, int every, boolean sweep) {
        if (charCount <= 0 || density <= 0f) return new float[0];
        if (lineIndex < 0 || (lineIndex % Math.max(1, every)) != 0) return new float[0];
        java.util.ArrayList<Integer> chosen = new java.util.ArrayList<>();
        for (int i = 0; i < charCount; i++) {
            if (WorldLyricsState.seededJitter(i, 0L, 87, seed) * 0.5f + 0.5f < density) chosen.add(i);
        }
        if (chosen.isEmpty()) {
            chosen.add((int) ((WorldLyricsState.seededJitter(0, 0L, 89, seed) * 0.5f + 0.5f) * charCount) % charCount);
        }
        // 不做单句封顶（上游并发由渲染端 MAX_BURSTS 控制）：砍尾会让长句爆闪
        // 全挤在句首（R5 审查 P1-4）。渲染层按 age 窗口独立求值，无并发问题。
        float[] out = new float[chosen.size() * 4];
        int o = 0;
        // sweep：引爆时刻 = 首个点亮时刻 + 挑中序号 × 0.07s（上游 SWEEP_STEP）
        int order = 0;
        for (int idx : chosen) {
            float time;
            if (sweep) {
                time = (charStarts != null && charStarts.length > 0 ? charStarts[0] : 0f)
                        + order * SWEEP_STEP_S * 1000f;
                order++;
            } else {
                time = charStarts != null && idx < charStarts.length ? charStarts[idx] : 0f;
            }
            out[o++] = idx;
            out[o++] = time;
            out[o++] = 0.7f + (WorldLyricsState.seededJitter(idx, 0L, 91, seed) * 0.5f + 0.5f) * 0.6f;
            out[o++] = WorldLyricsState.seededJitter(idx, 0L, 93, seed) * 0.45f;
        }
        return out;
    }

    // ==================== 缓动与工具 ====================

    /** easeInOutCubic（上游 flightProgress 同款）。 */
    public static float easeInOutCubic(float t) {
        if (t < 0.5f) return 4f * t * t * t;
        // 底数先按 float 舍入，再以 double 求立方。用 float 连乘会让部分轨迹偏移一个 ULP。
        double u = -2f * t + 2f;
        return 1f - (float) (u * u * u) / 2f;
    }

    /** smoothstep 0..1（上游 smooth 同款）。 */
    public static float smooth01(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        return t * t * (3f - 2f * t);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    /** 姿态/采样的线程内 scratch（渲染线程单线程使用）。 */
    private static final float[] POSE = new float[4];
}
