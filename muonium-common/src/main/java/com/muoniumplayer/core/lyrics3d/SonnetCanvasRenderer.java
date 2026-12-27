package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaTrailRenderer;
import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ImageFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.TextBlob;
import io.github.humbleui.types.Rect;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 商籁的透明文字画布。排版、曲线、粒子和混合随播放位置录制，宿主负责回放。
 * 不采集游戏画面、封面或场景背景。改编自 chthollyphile/folia-major Sonnet，AGPL-3.0。
 */
final class SonnetCanvasRenderer implements AutoCloseable {
    static final float STAGE_WIDTH = 1280, STAGE_HEIGHT = 720;
    private static final float DESIGN_WIDTH = 200, DESIGN_HEIGHT = DESIGN_WIDTH * STAGE_HEIGHT / STAGE_WIDTH;
    private static final double PLACEMENT_X_RATIO = 0.24, PLACEMENT_Y_RATIO = 0.15;
    private static final double MAX_PLACEMENT_YAW = Math.toRadians(11), MAX_PLACEMENT_PITCH = Math.toRadians(4);
    private static final double STABLE_BLOB_PREWARM_LEAD_MS = 240.0;
    private static final int STABLE_BLOB_PREWARM_BUDGET = 2;
    private static final long SONNET_INTERVAL_NANOS =
            WorldLyricsRenderer.animationIntervalNanos("muonium.lyrics3d.sonnetFps");
    private static SonnetCanvasRenderer instance;
    private static String reportedRoute;
    private final SonnetFrameSurface surface = new SonnetFrameSurface();
    private final SonnetTextFonts fonts;
    private final SonnetTextTransitions filters = new SonnetTextTransitions();
    private final Paint fill = new Paint().setAntiAlias(true);
    private final Paint screen = new Paint().setAntiAlias(true).setBlendMode(BlendMode.SCREEN);
    private final Paint outline = new Paint().setAntiAlias(true).setMode(PaintMode.STROKE);
    private final Paint composite = new Paint().setAntiAlias(true);
    private final Paint readableEdge = new Paint().setAntiAlias(true).setMode(PaintMode.STROKE);
    private float readabilityStroke = 2f;
    boolean stableGlyphBatching = true;
    int stableGlyphCountLastFrame;
    int dispersionGlyphCountLastFrame;
    private long preparedGlowKey = Long.MIN_VALUE;
    private double prewarmTime = Double.NEGATIVE_INFINITY;
    private final SonnetTextMotion.Transition transition = new SonnetTextMotion.Transition();
    private final Map<Integer, SonnetTextScene> scenes = new LinkedHashMap<Integer, SonnetTextScene>(4, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, SonnetTextScene> entry) {
            if (size() <= 3) return false;
            entry.getValue().close();
            return true;
        }
    };
    private final SonnetCompiler compiler = new SonnetCompiler();
    private SonnetProgram program;
    private List<LyricLine> source;
    private long revision = Long.MIN_VALUE;
    private String trackKey;
    private Picture picture;
    private PictureOptions pictureOptions;
    private long pictureTime = Long.MIN_VALUE;
    private double pictureStillUntil = Double.NEGATIVE_INFINITY;
    private int pictureShot = -1, pictureWidth;
    private double anchorX, anchorY, anchorZ, lastCamX, lastCamY, lastCamZ;
    private int placementYawSign = 1, placementPitchSign = 1;
    private int anchorShot = -1;
    private float anchorYaw, anchorPitch;
    private long lastSongTime = Long.MIN_VALUE;
    private long lastRenderNanos;
    private long lastRecordNanos;
    private long lastAnchorNanos;
    private long rejectedAtNanos;
    private boolean submitRejected;
    private int introStep;
    private int warmShot, warmGlyph;
    private SonnetProgram.Shot measuredNext;
    private int measuredGlyph;
    private float warmStrength;

    SonnetCanvasRenderer(SonnetTextFonts fonts) { this.fonts = fonts; }

    static boolean render(WorldLyricsState.Frame frame, WorldLyricsState.CameraView camera,
                          WorldLyricsSettings settings, WorldLyricsRenderer.Host host,
                          CloudMusic.PlaybackSnapshot snap, long nowNanos) {
        if (!host.supportsSonnetCanvas()) {
            release();
            reportRoute("GPU 画布不可用，改用逐字商籁");
            return false;
        }
        if (!SkijaNatives.ensureLoaded()) {
            reportRoute("Skija 尚未就绪，暂用基础文字；就绪后自动恢复完整动画");
            return false;
        }
        if (instance != null && !instance.fonts.matchesCurrent()) release();
        if (instance == null) {
            SonnetTextFonts fonts = SonnetTextFonts.current();
            if (fonts == null) {
                reportRoute("字体尚未就绪，暂用基础文字；就绪后自动恢复完整动画");
                return false;
            }
            try { instance = new SonnetCanvasRenderer(fonts); }
            catch (Throwable failure) { fonts.close(); throw failure; }
        }
        instance.lastRenderNanos = System.nanoTime();
        return instance.draw(frame, camera, settings, host, snap, nowNanos);
    }

    static void releaseIfIdle(long nowNanos) {
        if (instance != null && nowNanos - instance.lastRenderNanos > 3_000_000_000L) release();
    }

    static void release() {
        SonnetCanvasRenderer retired = instance;
        instance = null;
        if (retired != null) retired.close();
        SonnetDecorations.close();
        SonnetStaff.close();
    }

    boolean draw(WorldLyricsState.Frame frame, WorldLyricsSettings settings,
                 WorldLyricsRenderer.Host host, CloudMusic.PlaybackSnapshot snap) {
        return draw(frame, null, settings, host, snap, System.nanoTime());
    }

    boolean draw(WorldLyricsState.Frame frame, WorldLyricsState.CameraView camera,
                 WorldLyricsSettings settings, WorldLyricsRenderer.Host host,
                 CloudMusic.PlaybackSnapshot snap, long nowNanos) {
        // 宿主暂时拒绝提交时，延迟一秒再试，避免逐帧重录。
        if (submitRejected && nowNanos - rejectedAtNanos < 1_000_000_000L) return false;
        List<LyricLine> lyrics = WorldLyricsState.effectiveLines(false);
        String key = snap.music == null ? "sonnet" : snap.music.getStableKey();
        long version = CloudMusic.lyricsRevision;
        if (lyrics == null || lyrics.isEmpty()) {
            compiler.close();
            return false;
        }
        if (source != lyrics || revision != version || !Objects.equals(trackKey, key)) {
            // 编译期间仍走逐字回退，旧歌画布绝不能借给新歌。
            if (SonnetCompiler.small(lyrics)) {
                compiler.close();
                updateProgram(lyrics, version, key);
            } else {
                SonnetProgram ready = compiler.poll(lyrics, version, key);
                if (ready == null || CloudMusic.lyricsRevision != version) return false;
                installProgram(lyrics, version, key, ready);
            }
        }
        if (program.shots.isEmpty()) return false;
        WorldLyricsState.Row row = null;
        if (frame != null) for (WorldLyricsState.Row candidate : frame.rows) {
            // 行只提供空间锚点参考，商籁按自己的时间轴决定显隐。
            if (candidate.active || row == null || !row.active && candidate.alpha > row.alpha) row = candidate;
        }
        if (camera == null && row == null) return true;
        double camX = camera != null ? camera.eyeX() : row.camX;
        double camY = camera != null ? camera.eyeY() : row.camY;
        double camZ = camera != null ? camera.eyeZ() : row.camZ;
        int shotIndex = program.shotAt(snap.positionMs);
        double lead = program.shots.get(0).startMs - snap.positionMs;
        if (lead > 380) {
            if (picture != null) clearPicture();
            if (lead <= 1800 && snap.playing) {
                int width = introStep < INTRO_STEPS ? surfaceWidth(camera, settings) : 0;
                prepareIntro(snap.positionMs, settings, width, Math.round(width * STAGE_HEIGHT / STAGE_WIDTH));
            }
            return true;
        }
        if (snap.positionMs >= program.finalRenderEndMs() + 1250) {
            clearPicture();
            return true;
        }
        int width = surfaceWidth(camera, settings);
        int height = Math.round(width * STAGE_HEIGHT / STAGE_WIDTH);
        float edge = minimumStageStroke(camera, settings);
        readabilityStroke = edge;
        // 静止区间和暂停帧都按完整渲染参数核对，颜色与质量档不能相加后充当缓存键。
        boolean sameOptions = pictureOptions != null && pictureOptions.matches(settings, edge);
        boolean sameScene = picture != null && sameOptions && pictureShot == shotIndex && pictureWidth == width;
        boolean reuse = sameScene && WorldLyricsRenderer.reuseAnimationTime(pictureTime, snap.positionMs,
                lastRecordNanos, nowNanos, SONNET_INTERVAL_NANOS);
        if (!reuse && sameScene && snap.positionMs > pictureTime && snap.positionMs < pictureStillUntil) {
            resolveTransition(shotIndex, snap.positionMs, settings.sonnetGlyphEffects);
            reuse = directDraw(transition);
            if (reuse) {
                beginMaskFrame(settings, snap.positionMs);
                prewarmGlyphs(shotIndex, snap.positionMs, settings);
            }
        }
        if (!reuse) {
            Picture next = record(shotIndex, snap.positionMs, settings, width, height);
            if (picture != null) picture.close();
            picture = next;
            if (!sameOptions) pictureOptions = new PictureOptions(settings, edge);
            pictureTime = snap.positionMs;
            pictureStillUntil = directDraw(transition)
                    ? scenes.get(shotIndex).stillUntil(pictureTime, settings, stableGlyphBatching) : pictureTime;
            pictureShot = shotIndex;
            pictureWidth = width;
            lastRecordNanos = nowNanos;
        }
        boolean seek = lastSongTime != Long.MIN_VALUE && snap.positionMs < lastSongTime - 300;
        double jump = Math.sqrt(Math.pow(camX - lastCamX, 2) + Math.pow(camY - lastCamY, 2)
                + Math.pow(camZ - lastCamZ, 2));
        boolean teleport = anchorShot >= 0 && jump > Math.max(64, settings.distance * 4);
        if (anchorShot != shotIndex || seek || teleport) {
            if (row != null && !teleport) {
                anchorX = row.x; anchorY = row.y; anchorZ = row.z;
                anchorYaw = (float) row.yawDeg; anchorPitch = (float) row.pitchDeg;
            } else {
                anchorX = camX + camera.lookX() * settings.distance;
                anchorY = camY + camera.lookY() * settings.distance;
                anchorZ = camZ + camera.lookZ() * settings.distance;
                anchorYaw = (float) camera.yawDeg(); anchorPitch = (float) camera.pitchDeg();
            }
            if (camera != null) offsetNewAnchorFromCenter(camX, camY, camZ, camera, settings);
            anchorShot = shotIndex;
        } else if (settings.keepDistance) {
            anchorX += camX - lastCamX;
            anchorY += camY - lastCamY;
            anchorZ += camZ - lastCamZ;
        }
        if (settings.keepDistance) {
            double rx = anchorX - camX, ry = anchorY - camY, rz = anchorZ - camZ;
            double length = Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (length > 0.001 && Math.abs(length - settings.distance) > 0.001) {
                double ratio = settings.distance / length;
                anchorX = camX + rx * ratio; anchorY = camY + ry * ratio; anchorZ = camZ + rz * ratio;
            }
        }
        double deltaSeconds = lastAnchorNanos == 0 ? 1.0 / 60
                : Math.max(0, Math.min(0.1, (nowNanos - lastAnchorNanos) / 1_000_000_000.0));
        if (camera != null && settings.stayOnScreen) followView(camera, settings, deltaSeconds);
        lastAnchorNanos = nowNanos;
        if (settings.aboveGround) anchorY = Math.max(anchorY, camY - 0.5);
        lastCamX = camX; lastCamY = camY; lastCamZ = camZ;
        lastSongTime = snap.positionMs;
        float yaw = camera != null && settings.facePlayer ? (float) camera.yawDeg() : anchorYaw;
        float pitch = camera != null && settings.facePlayer ? (float) camera.pitchDeg() : anchorPitch;
        double distance = Math.sqrt(Math.pow(anchorX - camX, 2) + Math.pow(anchorY - camY, 2)
                + Math.pow(anchorZ - camZ, 2));
        float scale = (float) (WorldLyricsState.PX_TO_WORLD * settings.scale * distance / WorldLyricsState.DISTANCE_NORM);
        host.pushBillboard(anchorX - camX, anchorY - camY, anchorZ - camZ, yaw, pitch, scale);
        try {
            // 场景进出、暂停和间奏的可见性由歌曲时间轴决定。
            // 再乘逐字路径的行透明度会抹去前导线并提前截断收尾。
            boolean presented = surface.present(host, picture, width, height, DESIGN_WIDTH, DESIGN_HEIGHT, 1);
            submitRejected = !presented;
            if (!presented) rejectedAtNanos = nowNanos;
            reportRoute(presented ? "完整文字 PV / GPU" : "GPU 画布未提交，改用逐字商籁");
            return presented;
        } finally {
            host.popBillboard();
        }
    }

    /** 暂停或间奏时所有行都可能消失，镜头仍需独立约束在视野内。 */
    private void followView(WorldLyricsState.CameraView camera, WorldLyricsSettings settings, double dt) {
        double rx = anchorX - camera.eyeX(), ry = anchorY - camera.eyeY(), rz = anchorZ - camera.eyeZ();
        double distance = Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (distance < 0.001) return;
        double yaw = Math.toDegrees(Math.atan2(-rx, rz));
        double pitch = Math.toDegrees(Math.atan2(-ry, Math.hypot(rx, rz)));
        double aspect = camera.windowWidth() > 0 && camera.windowHeight() > 0
                ? camera.windowWidth() / (double) camera.windowHeight() : 16.0 / 9;
        double vertical = Math.max(20, Math.min(150, camera.fovDeg())) * 0.5;
        double horizontal = Math.toDegrees(Math.atan(Math.tan(Math.toRadians(vertical)) * aspect));
        double ratio = WorldLyricsState.PX_TO_WORLD * settings.scale / WorldLyricsState.DISTANCE_NORM;
        double yawLimit = Math.max(0, horizontal - Math.toDegrees(Math.atan(DESIGN_WIDTH * 0.5 * ratio)) - 2);
        double pitchLimit = Math.max(0, vertical - Math.toDegrees(Math.atan(DESIGN_HEIGHT * 0.5 * ratio)) - 2);
        double yawOffset = wrapDegrees(yaw - camera.yawDeg());
        double pitchOffset = pitch - camera.pitchDeg();
        double targetYaw = yaw + Math.max(-yawLimit, Math.min(yawLimit, yawOffset)) - yawOffset;
        double targetPitch = Math.max(-89, Math.min(89, camera.pitchDeg()
                + Math.max(-pitchLimit, Math.min(pitchLimit, pitchOffset))));
        double ease = 1 - Math.exp(-dt * 10);
        double nextYaw = yaw + wrapDegrees(targetYaw - yaw) * ease;
        double nextPitch = pitch + (targetPitch - pitch) * ease;
        double yr = Math.toRadians(nextYaw), pr = Math.toRadians(nextPitch);
        anchorX = camera.eyeX() - Math.sin(yr) * Math.cos(pr) * distance;
        anchorY = camera.eyeY() - Math.sin(pr) * distance;
        anchorZ = camera.eyeZ() + Math.cos(yr) * Math.cos(pr) * distance;
        if (!settings.facePlayer) {
            anchorYaw += (float) wrapDegrees(nextYaw - yaw);
            anchorPitch += (float) (nextPitch - pitch);
        }
    }

    /**
     * Keeps the canvas at a stable, song-specific off-center position without animating the
     * camera. 出现位置选了角时改用那一角：余量按当前 FOV、宽高比和画布自身占的视角
     * 算（画布比一行字高得多，余量自然更小），每个镜头重算一次；中心档仍走每首歌
     * 固定的随机偏位，构图不变。
     */
    private void offsetNewAnchorFromCenter(double camX, double camY, double camZ,
                                           WorldLyricsState.CameraView camera,
                                           WorldLyricsSettings settings) {
        double rx = anchorX - camX, ry = anchorY - camY, rz = anchorZ - camZ;
        double distance = Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (distance < 0.001) return;
        double yaw = Math.atan2(-rx, rz);
        double pitch = Math.atan2(-ry, Math.hypot(rx, rz));
        double ratio = WorldLyricsState.PX_TO_WORLD * settings.scale / WorldLyricsState.DISTANCE_NORM;
        if (WorldLyricsState.isCornerAnchor(settings.screenAnchor)) {
            double vertical = Math.max(20, Math.min(150, camera.fovDeg())) * 0.5;
            double aspect = camera.windowWidth() > 0 && camera.windowHeight() > 0
                    ? camera.windowWidth() / (double) camera.windowHeight() : 16.0 / 9;
            double horizontal = Math.toDegrees(Math.atan(Math.tan(Math.toRadians(vertical)) * aspect));
            double[] bias = WorldLyricsState.anchorBiasDeg(settings.screenAnchor,
                    WorldLyricsState.anchorRoomDeg(horizontal,
                            Math.toDegrees(Math.atan(DESIGN_WIDTH * 0.5 * ratio)))
                            * WorldLyricsState.ANCHOR_CORNER_COMFORT,
                    WorldLyricsState.anchorRoomDeg(vertical,
                            Math.toDegrees(Math.atan(DESIGN_HEIGHT * 0.5 * ratio)))
                            * WorldLyricsState.ANCHOR_CORNER_COMFORT);
            yaw += Math.toRadians(bias[0]);
            pitch += Math.toRadians(bias[1]);
        } else {
            yaw += placementYawSign * Math.min(MAX_PLACEMENT_YAW,
                    Math.atan(DESIGN_WIDTH * ratio * PLACEMENT_X_RATIO));
            pitch += placementPitchSign * Math.min(MAX_PLACEMENT_PITCH,
                    Math.atan(DESIGN_HEIGHT * ratio * PLACEMENT_Y_RATIO));
        }
        double cosPitch = Math.cos(pitch);
        anchorX = camX - Math.sin(yaw) * cosPitch * distance;
        anchorY = camY - Math.sin(pitch) * distance;
        anchorZ = camZ + Math.cos(yaw) * cosPitch * distance;
    }

    private static double wrapDegrees(double angle) { return angle - Math.floor((angle + 180) / 360) * 360; }

    private static void reportRoute(String route) {
        if (!Objects.equals(route, reportedRoute)) {
            reportedRoute = route;
            System.out.println("[MuoniumPlayer/Sonnet] " + route);
        }
    }

    private static float projectedStagePixel(WorldLyricsState.CameraView camera, WorldLyricsSettings settings) {
        int height = camera != null && camera.windowHeight() > 0 ? camera.windowHeight() : 1080;
        double fov = camera != null ? Math.max(20, Math.min(150, camera.fovDeg())) : 70;
        return (float) (height * WorldLyricsState.PX_TO_WORLD * settings.scale * DESIGN_WIDTH
                / (2 * Math.tan(Math.toRadians(fov / 2)) * WorldLyricsState.DISTANCE_NORM * STAGE_WIDTH));
    }

    static int surfaceWidth(WorldLyricsState.CameraView camera, WorldLyricsSettings settings) {
        float projected = projectedStagePixel(camera, settings) * STAGE_WIDTH;
        return Math.max(1024, Math.min(1600, (int) Math.ceil(projected * 1.5 / 64) * 64));
    }

    static float minimumStageStroke(WorldLyricsState.CameraView camera, WorldLyricsSettings settings) {
        return Math.max(1.4f, Math.min(4f, 1.1f / Math.max(0.05f, projectedStagePixel(camera, settings))));
    }

    void updateProgram(List<LyricLine> lyrics, long revision, String key) {
        if (source == lyrics && this.revision == revision && Objects.equals(trackKey, key)) return;
        installProgram(lyrics, revision, key, SonnetProgram.compile(lyrics == null ? List.of() : lyrics, key));
    }

    private void installProgram(List<LyricLine> lyrics, long revision, String key, SonnetProgram ready) {
        fonts.cancelPrewarm();
        source = lyrics;
        this.revision = revision;
        trackKey = key;
        program = ready;
        introStep = 0;
        measuredNext = null;
        warmShot = warmGlyph = 0;
        int placementSeed = SonnetTypography.hash(key == null ? "sonnet" : key);
        placementYawSign = (placementSeed & 1) == 0 ? -1 : 1;
        placementPitchSign = (placementSeed & 2) == 0 ? -1 : 1;
        clearScenes();
        anchorShot = -1;
        lastSongTime = Long.MIN_VALUE;
        lastAnchorNanos = 0;
        clearPicture();
    }

    private SonnetTextScene sceneAt(int index) {
        SonnetTextScene scene = scenes.get(index);
        if (scene == null) {
            scene = new SonnetTextScene(program.shots.get(index), fonts, STAGE_WIDTH, STAGE_HEIGHT);
            scenes.put(index, scene);
        }
        return scene;
    }

    // 利用首段前奏，每帧至多推进一项。过了最早的前导线就直接走正式绘制，不追补、不等待。
    private static final int INTRO_STEPS = 10;

    void prepareIntro(long timeMs, WorldLyricsSettings settings, int width, int height) {
        SonnetProgram.Shot shot = program.shots.get(0);
        if (shot.glowOrder.length == 0) return;
        if (introStep >= INTRO_STEPS) {
            beginMaskFrame(settings, timeMs);
            prewarmGlyphs(0, timeMs, settings);
            return;
        }
        int step = introStep++;
        String text = shot.glowOrder[0].text;
        boolean glow = settings.glowEnabled && settings.glowStrength > .004f;
        try {
            switch (step) {
                case 0 -> fonts.geometry(text, SonnetTypography.Role.HERO);
                case 1 -> {
                    beginMaskFrame(settings, timeMs);
                    if (glow) fonts.prewarmGlyph(text, settings);
                }
                // 依次接管上下文、链接转换程序、准备画布。已就绪的阶段不会重新分配。
                case 2, 3, 4 -> SkijaTrailRenderer.prepareSonnet(width, height, null);
                case 5 -> sceneAt(0);
                case 6 -> {
                    beginMaskFrame(settings, timeMs);
                    if (glow) SkijaTrailRenderer.prepareSonnet(width, height, canvas -> {
                        canvas.rotate(2f);
                        fonts.uploadPreparedGlow(canvas, text, settings);
                    });
                }
                case 7, 8, 9 -> {
                    if (!settings.sonnetDecorations) return;
                    SkijaTrailRenderer.prepareSonnet(width, height, canvas -> {
                        if (step == 7) SonnetDecorations.circle(canvas, 0, 0, 4, 0xffffff, .7f);
                        else if (step == 8) SonnetDecorations.line(canvas, -12, -4, 10, 8, 0xffffff, .7f, 2);
                        else SonnetDecorations.drawGuide(canvas, 0, 0, 0xffffff, 64,
                                -48, -16, .25f, true, shot.id.hashCode());
                    });
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            introStep = INTRO_STEPS;
            System.err.println("[MuoniumPlayer] 商籁前奏预热失败，改用按需绘制 " + failure);
        }
    }

    Picture record(int index, double timeMs, WorldLyricsSettings settings, int width, int height) {
        SonnetTextScene scene = sceneAt(index);
        scene.update(timeMs);
        beginMaskFrame(settings, timeMs);
        if (stableGlyphBatching) prewarmStableBlobs(scene, timeMs, settings.sonnetGlyphEffects);
        resolveTransition(index, timeMs, settings.sonnetGlyphEffects);
        SonnetDecorations.setReadabilityStroke(readabilityStroke / Math.max(0.05f, scene.layoutScale));
        Canvas canvas = surface.begin(width, height);
        canvas.scale(width / STAGE_WIDTH, height / STAGE_HEIGHT);
        // begin 已清为透明。无淡化、模糊或故障滤镜时直接画到相同的透明目标，
        // 避免整张画布先建离屏层再原样混合回来。
        if (directDraw(transition)) {
            drawScene(canvas, scene, timeMs, settings);
            prewarmGlow(scene, timeMs, settings);
            prewarmGlyphs(index, timeMs, settings);
            return surface.finish();
        }
        canvas.save();
        try (ImageFilter filter = filters.filter(transition, STAGE_WIDTH, STAGE_HEIGHT)) {
            composite.setColor(0xFFFFFFFF).setAlphaf((float) transition.alpha).setImageFilter(filter);
            canvas.saveLayer(Rect.makeWH(STAGE_WIDTH, STAGE_HEIGHT), composite);
            try {
                drawScene(canvas, scene, timeMs, settings);
            } finally {
                canvas.restore();
                composite.setImageFilter(null);
            }
        } finally {
            canvas.restore();
        }
        // Filtered handoffs are often the last chance to prepare a whole group of incoming glyphs.
        prewarmGlow(scene, timeMs, settings);
        prewarmGlyphs(index, timeMs, settings);
        return surface.finish();
    }

    static boolean directDraw(SonnetTextMotion.Transition transition) {
        return transition.alpha == 1.0 && !SonnetTextTransitions.filtered(transition);
    }

    /** 稳定批次优先，单字与批次共用一个在途任务。 */
    private void prewarmGlow(SonnetTextScene scene, double timeMs, WorldLyricsSettings settings) {
        if (!stableGlyphBatching || !settings.glowEnabled || settings.glowStrength <= 0.004f
                || !fonts.canPrewarm()) return;
        double ghost = SonnetTextMotion.ghostDuration(scene.shot.endMs - scene.shot.startMs);
        for (int i = 0; i < scene.segments.size(); i++) {
            SonnetTextScene.Segment segment = scene.segments.get(i);
            if (segment.staff || segment.box.role == SonnetTypography.Role.DECORATION) continue;
            TextBlob blob = segment.upcomingBlob(timeMs, ghost, STABLE_BLOB_PREWARM_LEAD_MS);
            if (blob != null && fonts.prewarm(segment.box.role, blob, settings)) return;
        }
    }

    // 单字先于稳定批次出现。帧内有正式烘焙或已预热批次时不再分配遮罩。
    // 跨镜头只借用纯文本，不提前构造下一整幕，避免一次性量宽和建立原生字形。
    private void prewarmGlyphs(int index, double timeMs, WorldLyricsSettings settings) {
        // 不构建下一幕或借用它的动画状态。每个稳定帧至多准备两个字，关闭辉光也生效。
        if (index + 1 < program.shots.size()) {
            SonnetProgram.Shot next = program.shots.get(index + 1);
            if (next != measuredNext) {
                measuredNext = next;
                measuredGlyph = 0;
            }
            if (next.startMs - timeMs <= 1400 && timeMs < next.startMs) {
                int end = Math.min(next.glowOrder.length, measuredGlyph + 2);
                while (measuredGlyph < end) {
                    fonts.geometry(next.glowOrder[measuredGlyph++].text, SonnetTypography.Role.SUPPORT);
                }
            }
        }
        if (!settings.glowEnabled || settings.glowStrength <= 0.004f || !fonts.canPrewarm()) return;
        // 同一时刻可能出现十几个新字。跨帧接着上次的位置查，避免前十二个命中挡住后面的字。
        if (warmShot < index) {
            warmShot = index;
            warmGlyph = 0;
        }
        int remaining = 12;
        while (warmShot <= index + 1 && warmShot < program.shots.size()) {
            SonnetProgram.Shot shot = program.shots.get(warmShot);
            warmGlyph = Math.max(warmGlyph, shot.firstFutureGlyph(timeMs));
            while (warmGlyph < shot.glowOrder.length) {
                SonnetTypography.Glyph glyph = shot.glowOrder[warmGlyph];
                if (glyph.startMs - timeMs > 1100 || remaining-- == 0) return;
                warmGlyph++;
                if (fonts.prewarmGlyph(glyph.text, settings)) return;
            }
            warmShot++;
            warmGlyph = 0;
        }
    }

    private void beginMaskFrame(WorldLyricsSettings settings, double timeMs) {
        long key = (long) Float.floatToIntBits(settings.glowSpread) << 32
                | (settings.glowTier & 0xFFFFFFFFL);
        boolean enabled = settings.glowEnabled && settings.glowStrength > 0.004f;
        if (!enabled || preparedGlowKey != key || warmStrength != settings.glowStrength
                || timeMs < prewarmTime || timeMs - prewarmTime > 500) {
            fonts.cancelPrewarm();
            warmShot = warmGlyph = 0;
            warmStrength = settings.glowStrength;
        }
        prewarmTime = timeMs;
        fonts.beginFrame();
        if (!enabled || preparedGlowKey == key) return;
        TextGlow.prepareGlowMasks(settings.glowSpread, settings.glowTier);
        preparedGlowKey = key;
    }

    /**
     * Construct the next settled prefix while its entry animation is still running.
     * TextBlob creation is small on average but can otherwise land on the exact frame
     * where a new glyph becomes opaque. The bounded budget keeps a multi-line shot from
     * trading that spike for a different one during a scene transition.
     */
    private void prewarmStableBlobs(SonnetTextScene scene, double timeMs, boolean glyphEffects) {
        int budget = STABLE_BLOB_PREWARM_BUDGET;
        double ghostDuration = SonnetTextMotion.ghostDuration(scene.shot.endMs - scene.shot.startMs);
        for (int segmentIndex = 0; segmentIndex < scene.segments.size(); segmentIndex++) {
            SonnetTextScene.Segment segment = scene.segments.get(segmentIndex);
            if (budget == 0) break;
            if (segment.staff || (segment.box.role == SonnetTypography.Role.DECORATION && !glyphEffects)) continue;
            int settled = segment.settledPrefix;
            int target = Math.max(2, settled + 1);
            if (target > segment.glyphs.size()) continue;
            double ready = segment.stableReadyMs(target, ghostDuration);
            if (timeMs < ready - STABLE_BLOB_PREWARM_LEAD_MS || timeMs > ready + 40) continue;
            if (segment.prewarmStableBlob(fonts, target) != null) budget--;
        }
    }

    private void resolveTransition(int index, double timeMs, boolean glyphEffects) {
        program.transitionAt(index, timeMs, transition);
        double retract = transition.exitProgress;
        if (!glyphEffects) transition.reset();
        transition.exitProgress = retract;
        // Preserve Folia's lyric half of the credits handoff, without adding the credits poster.
        double end = SonnetTextMotion.clamp((timeMs - program.finalRenderEndMs()) / 1250);
        if (end > 0) {
            double eased = SonnetTextMotion.inOut(end);
            transition.alpha *= 1 - eased;
            transition.exitProgress = Math.max(transition.exitProgress, end);
            if (glyphEffects) transition.blur = Math.max(transition.blur, eased * 18);
        }
    }

    private void drawScene(Canvas canvas, SonnetTextScene scene, double timeMs, WorldLyricsSettings settings) {
        SonnetProgram.Shot shot = scene.shot;
        float edgeWidth = readabilityStroke / Math.max(0.05f, scene.layoutScale) * 64;
        stableGlyphCountLastFrame = 0;
        dispersionGlyphCountLastFrame = 0;
        scene.updateColors(settings.colorCustom ? settings.colorRgb & 0xFFFFFF : 0xFFFFFF,
                settings.glowColorMode == 1 ? settings.glowColorRgb & 0xFFFFFF : -1,
                settings.coverColorGradient, settings.coverPalette(), settings.keywordColors);
        canvas.save();
        try {
            // World distance, scale and facing belong exclusively to the configured 3D billboard.
            // Inside it, words appear at their measured layout positions without a second camera.
            canvas.translate(STAGE_WIDTH * 0.5f, STAGE_HEIGHT * 0.5f);
            canvas.scale(scene.layoutScale, scene.layoutScale);
            canvas.translate(-scene.layoutCenterX, -scene.layoutCenterY);
            // 前导线先于对应的词出现，不能跟随字形一起隐藏。
            if (settings.sonnetDecorations) {
                for (int segmentIndex = 0; segmentIndex < scene.segments.size(); segmentIndex++) {
                    SonnetTextScene.Segment segment = scene.segments.get(segmentIndex);
                    if (segment.box.role == SonnetTypography.Role.DECORATION) continue;
                    if (timeMs >= segment.guideStartMs && timeMs <= segment.guideEndMs) {
                        boolean emphasis = segment.box.role == SonnetTypography.Role.HERO
                                || segment.box.role == SonnetTypography.Role.SEMI_HERO;
                        float p = (float) ((timeMs - segment.guideStartMs) / (segment.guideEndMs - segment.guideStartMs));
                        SonnetDecorations.drawGuide(canvas, segment.x, segment.y, segment.accentRgb,
                                segment.box.fontSize, segment.box.enterX, segment.box.enterY, p, emphasis, segment.seed);
                    }
                }
            }
            // 共用一层滤色混合，再画所有普通字形，避免逐字切换宿主混合状态。
            if (settings.sonnetGlyphEffects) {
                for (int i = 0; i < scene.segments.size(); i++) {
                    SonnetTextScene.Segment segment = scene.segments.get(i);
                    if (segment.box.role == SonnetTypography.Role.DECORATION || segment.staff) continue;
                    boolean emphasis = segment.box.role == SonnetTypography.Role.HERO
                            || segment.box.role == SonnetTypography.Role.SEMI_HERO;
                    float distance = segment.box.fontSize * (emphasis ? 0.025f : 0.01f);
                    float strength = emphasis ? 0.8f : 0.5f;
                    int cyan = segment.bodyRgb & 0x00FFFF;
                    int red = (segment.bodyRgb & 0xFF0000) | ((segment.bodyRgb & 255) * 68 / 255);
                    TextBlob blob = stableGlyphBatching ? segment.stableBlob(fonts, segment.settledPrefix) : null;
                    int stable = 0;
                    if (blob != null) {
                        // The blob already includes the final rotation of each glyph. Rotate the
                        // local red/cyan offset once, leaving all in-flight glyphs on their own CTM.
                        float offset = distance * 0.2f;
                        float cos = (float) Math.cos(segment.box.rotationRad);
                        float sin = (float) Math.sin(segment.box.rotationRad);
                        float dx = offset * (cos + sin * 0.5f);
                        float dy = offset * (sin - cos * 0.5f);
                        drawDispersion(canvas, segment, null, blob, -dx, -dy, cyan, strength);
                        drawDispersion(canvas, segment, null, blob, dx, dy, red, strength);
                        stable = segment.stableBlobCount();
                        dispersionGlyphCountLastFrame += stable;
                    }
                    for (int glyphIndex = stable; glyphIndex < segment.glyphs.size(); glyphIndex++) {
                        SonnetTextScene.Glyph glyph = segment.glyphs.get(glyphIndex);
                        if (glyph.alpha <= 0) continue;
                        canvas.save();
                        try {
                            glyphTransform(canvas, glyph);
                            float offset = distance * (float) (1 - SonnetTextMotion.inOut(glyph.progress) * 0.8);
                            float alpha = glyph.alpha * strength;
                            drawDispersion(canvas, segment, glyph, null, -offset, offset * 0.5f, cyan, alpha);
                            drawDispersion(canvas, segment, glyph, null, offset, -offset * 0.5f, red, alpha);
                        } finally { canvas.restore(); }
                    }
                }
            }
            for (int segmentIndex = 0; segmentIndex < scene.segments.size(); segmentIndex++) {
                SonnetTextScene.Segment segment = scene.segments.get(segmentIndex);
                SonnetTypography.Role role = segment.box.role;
                boolean decor = role == SonnetTypography.Role.DECORATION;
                if (decor && !settings.sonnetGlyphEffects) continue;
                int stableCount = 0;
                TextBlob blob = null;
                if (stableGlyphBatching && !segment.staff) {
                    blob = settings.sonnetGlyphEffects && !decor ? segment.settledBlob()
                            : segment.stableBlob(fonts, segment.settledPrefix);
                }
                if (blob != null) {
                    stableCount = segment.stableBlobCount();
                    stableGlyphCountLastFrame += stableCount;
                    canvas.save();
                    try {
                        SonnetTextFonts.toVectorSpace(canvas, segment.box.fontSize);
                        if (decor) {
                            outline.setColor(argb(segment.accentRgb, 0.2f));
                            outline.setStrokeWidth(segment.outlineWidth);
                            canvas.drawTextBlob(blob, 0, 0, outline);
                        } else {
                            if (settings.glowEnabled) fonts.glowVector(canvas, segment, null, blob, settings);
                            readableEdge.setColor(argb(segment.edgeRgb, 0.86f));
                            readableEdge.setStrokeWidth(edgeWidth / segment.box.fontSize);
                            canvas.drawTextBlob(blob, 0, 0, readableEdge);
                            fill.setColor(argb(segment.bodyRgb, 1f));
                            canvas.drawTextBlob(blob, 0, 0, fill);
                        }
                    } finally { canvas.restore(); }
                }
                for (int glyphIndex = stableCount;
                     glyphIndex < segment.glyphs.size(); glyphIndex++) {
                    SonnetTextScene.Glyph glyph = segment.glyphs.get(glyphIndex);
                    if (glyph.alpha <= 0) continue;
                    canvas.save();
                    try {
                        glyphTransform(canvas, glyph);
                        if (segment.staff) {
                            canvas.saveLayerAlpha(Rect.makeXYWH(-STAGE_WIDTH / 2, -STAGE_HEIGHT / 2,
                                    STAGE_WIDTH, STAGE_HEIGHT), Math.round(glyph.alpha * 255));
                            try {
                                SonnetStaff.draw(canvas, STAGE_WIDTH, scene.baseFont,
                                        segment.bodyRgb, segment.glowRgb, timeMs - shot.startMs);
                            } finally { canvas.restore(); }
                            continue;
                        }
                        if (decor) {
                            outline.setColor(argb(segment.accentRgb, glyph.alpha * 0.2f));
                            outline.setStrokeWidth(segment.outlineWidth);
                            SonnetTextFonts.toVectorSpace(canvas, segment.box.fontSize);
                            fonts.drawStroke(canvas, glyph, role, outline);
                            continue;
                        }
                        if (settings.sonnetGlyphEffects && role == SonnetTypography.Role.SEMI_HERO) {
                            drawGhosts(canvas, scene, segment, glyph, timeMs);
                        }
                        SonnetTextFonts.toVectorSpace(canvas, segment.box.fontSize);
                        if (settings.glowEnabled) fonts.glowVector(canvas, segment, glyph, null, settings);
                        // Tight opposite-luminance ink contour: keeps the real glyph edge sharp over
                        // sky, snow and dark terrain, without a background panel or permanent blur.
                        readableEdge.setColor(argb(segment.edgeRgb, glyph.alpha * 0.86f));
                        readableEdge.setStrokeWidth(edgeWidth / segment.box.fontSize);
                        fonts.drawStroke(canvas, glyph, role, readableEdge);
                        fill.setColor(argb(segment.bodyRgb, glyph.alpha));
                        fonts.drawVector(canvas, glyph, role, fill);
                    } finally { canvas.restore(); }
                }
            }
        } finally {
            canvas.restore();
        }
    }

    static void applySegmentColors(SonnetTextScene scene, int body, int fixedGlowRgb,
                                   boolean gradient, int[] palette, String keywords) {
        if (palette != null && palette.length > 0) body = palette[0] & 0xFFFFFF;
        int total = Math.max(1, scene.segments.size() - 1);
        for (int i = 0; i < scene.segments.size(); i++) {
            SonnetTextScene.Segment segment = scene.segments.get(i);
            int rgb = body;
            if (gradient && palette != null && palette.length > 1) {
                float at = Math.min(palette.length - 1, i / (float) total * (palette.length - 1));
                int left = Math.min(palette.length - 2, (int) at);
                rgb = mix(palette[left], palette[left + 1], at - left);
            }
            segment.bodyRgb = rgb;
            segment.edgeRgb = contrastInk(rgb);
            segment.glowRgb = keywordColor(keywords, segment.box.segment.text, fixedGlowRgb < 0 ? rgb : fixedGlowRgb);
            segment.accentRgb = segment.box.role == SonnetTypography.Role.HERO
                    || segment.box.role == SonnetTypography.Role.SEMI_HERO
                    ? segment.glowRgb : mix(rgb, segment.glowRgb, 0.55f);
        }
    }

    private void clearScenes() {
        for (SonnetTextScene scene : scenes.values()) scene.close();
        scenes.clear();
    }

    static int contrastInk(int rgb) {
        double luminance = ((rgb >> 16 & 255) * 0.2126 + (rgb >> 8 & 255) * 0.7152 + (rgb & 255) * 0.0722) / 255;
        return luminance >= 0.45 ? 0x10141C : 0xF4F6FA;
    }

    private void drawDispersion(Canvas canvas, SonnetTextScene.Segment segment,
                                SonnetTextScene.Glyph glyph, TextBlob blob, float x, float y, int rgb, float alpha) {
        canvas.save();
        try {
            canvas.translate(x, y);
            screen.setColor(argb(rgb, alpha));
            SonnetTextFonts.toVectorSpace(canvas, segment.box.fontSize);
            if (blob != null) canvas.drawTextBlob(blob, 0, 0, screen);
            else fonts.drawVector(canvas, glyph, segment.box.role, screen);
        } finally { canvas.restore(); }
    }

    private void drawGhosts(Canvas canvas, SonnetTextScene scene, SonnetTextScene.Segment segment,
                            SonnetTextScene.Glyph glyph, double timeMs) {
        double progress = (timeMs - glyph.startMs)
                / SonnetTextMotion.ghostDuration(scene.shot.endMs - scene.shot.startMs);
        if (progress <= 0 || progress >= 1) return;
        float envelope = (float) SonnetTextMotion.ghostEnvelope(progress);
        float spread = (float) SonnetTextMotion.ghostSpread(progress);
        float side = (segment.normalSeed & 1) == 0 ? 1 : -1;
        double angle = -segment.box.rotationRad;
        float nx = segment.box.flowVertical ? (float) Math.cos(angle) : -(float) Math.sin(angle);
        float ny = segment.box.flowVertical ? (float) Math.sin(angle) : (float) Math.cos(angle);
        for (int layer = 0; layer < 2; layer++) {
            float distance = segment.box.fontSize * 0.85f * (layer == 0 ? 1 : 1.7f) * side * spread;
            canvas.save();
            try {
                canvas.translate(nx * distance, ny * distance);
                outline.setColor(argb(segment.glowRgb, glyph.alpha * envelope * (layer == 0 ? 0.3f : 0.16f)));
                outline.setStrokeWidth(segment.outlineWidth);
                SonnetTextFonts.toVectorSpace(canvas, segment.box.fontSize);
                fonts.drawStroke(canvas, glyph, segment.box.role, outline);
            } finally { canvas.restore(); }
        }
    }

    private static void glyphTransform(Canvas canvas, SonnetTextScene.Glyph glyph) {
        canvas.translate(glyph.x, glyph.y);
        canvas.rotate((float) Math.toDegrees(glyph.rotation));
        canvas.scale(glyph.scale, glyph.scale);
    }

    private static int argb(int rgb, float alpha) {
        return Math.round(Math.max(0, Math.min(1, alpha)) * 255) << 24 | rgb & 0xFFFFFF;
    }

    private static int mix(int a, int b, float t) {
        float p = Math.max(0, Math.min(1, t));
        int r = Math.round((a >> 16 & 255) * (1 - p) + (b >> 16 & 255) * p);
        int g = Math.round((a >> 8 & 255) * (1 - p) + (b >> 8 & 255) * p);
        int blue = Math.round((a & 255) * (1 - p) + (b & 255) * p);
        return r << 16 | g << 8 | blue;
    }

    private static int keywordColor(String specification, String segmentText, int fallback) {
        if (specification == null || specification.isEmpty()) return fallback & 0xFFFFFF;
        String needle = segmentText.trim();
        for (String entry : specification.split(",")) {
            int colon = entry.lastIndexOf(':');
            if (colon <= 0 || !entry.substring(0, colon).trim().equalsIgnoreCase(needle)) continue;
            String hex = entry.substring(colon + 1).trim();
            if (hex.startsWith("#")) hex = hex.substring(1);
            if (hex.startsWith("0x") || hex.startsWith("0X")) hex = hex.substring(2);
            try { return Integer.parseInt(hex, 16) & 0xFFFFFF; }
            catch (NumberFormatException invalid) { return fallback & 0xFFFFFF; }
        }
        return fallback & 0xFFFFFF;
    }

    private record PictureOptions(boolean decorations, boolean effects, int ink, boolean glow,
                                  float strength, float spread, int glowRgb, int glowMode, int tier,
                                  String keywords, int[] palette, boolean gradient, float stroke) {
        PictureOptions(WorldLyricsSettings s, float edge) {
            this(s.sonnetDecorations, s.sonnetGlyphEffects, s.colorCustom ? s.colorRgb : 0xFFFFFF,
                    s.glowEnabled, s.glowStrength, s.glowSpread, s.glowColorRgb, s.glowColorMode,
                    s.glowTier, s.keywordColors, s.coverPalette(), s.coverColorGradient, edge);
        }

        boolean matches(WorldLyricsSettings s, float edge) {
            return stroke == edge && decorations == s.sonnetDecorations && effects == s.sonnetGlyphEffects
                    && ink == (s.colorCustom ? s.colorRgb : 0xFFFFFF) && glow == s.glowEnabled
                    && strength == s.glowStrength && spread == s.glowSpread && glowRgb == s.glowColorRgb
                    && glowMode == s.glowColorMode && tier == s.glowTier && palette == s.coverPalette()
                    && gradient == s.coverColorGradient && Objects.equals(keywords, s.keywordColors);
        }
    }

    private void clearPicture() {
        fonts.cancelPrewarm();
        if (picture != null) picture.close();
        picture = null;
        pictureOptions = null;
        pictureTime = Long.MIN_VALUE;
        pictureStillUntil = Double.NEGATIVE_INFINITY;
    }

    @Override public void close() {
        clearPicture();
        compiler.close();
        clearScenes();
        source = null; program = null;
        surface.close();
        fonts.close();
        filters.close();
        fill.close(); screen.close(); outline.close(); composite.close(); readableEdge.close();
    }
}
