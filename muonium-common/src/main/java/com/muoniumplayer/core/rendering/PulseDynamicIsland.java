package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.AudioSpectrumAnalyzer;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.core.ncm.music.LiveStreamSession;
import com.muoniumplayer.core.ncm.spotify.SpotifyConnectMirror;
import com.muoniumplayer.party.MpPartyClient;
import com.muoniumplayer.core.screens.ncm.ConfirmationOverlay;
import com.muoniumplayer.core.screens.ncm.PlayerIslandTransition;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.screens.ncm.panels.LikeButton;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.texture.ITextureObject;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaImages;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ColorFilter;
import io.github.humbleui.skija.FilterTileMode;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageFilter;
import io.github.humbleui.skija.Matrix33;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.RuntimeEffect;
import io.github.humbleui.skija.RuntimeEffectBuilder;
import io.github.humbleui.types.Rect;
import io.github.humbleui.types.RRect;

public final class PulseDynamicIsland {
    private ConfirmationOverlay confirmation;
    private long lastLikePressNanos;

    void resetExpansion() {
        long now = System.currentTimeMillis();
        snapExpansion(now);
        secondary.snap(0, now);
        secondaryFrom = 0;
        open = captured = seeking = false;
        pressedControl = 0;
        for (Motion press : presses) press.snap(0, now);
        java.util.Arrays.fill(tappedAt, Long.MIN_VALUE);
        cancelConfirmation();
    }

    void cancelConfirmation() {
        if (confirmation != null) confirmation.cancel();
        confirmation = null;
    }

    void drawConfirmation(double x, double y) {
        if (confirmation == null) return;
        confirmation.setBounds(0, 0, RenderSystem.getLayoutWidth(), RenderSystem.getLayoutHeight());
        confirmation.setAlpha(1f);
        confirmation.renderWidget(x, y, 0);
        if (confirmation.shouldClose()) confirmation = null;
    }

    private void favourite(CloudMusic.PlaybackSnapshot snapshot) {
        long now = System.nanoTime();
        if (now - lastLikePressNanos < 600_000_000L) return;
        lastLikePressNanos = now;
        LikeButton.toggleLiked(snapshot.music, () -> {}, (title, message, confirmText, onConfirm) -> {
            confirmation = new ConfirmationOverlay(title, message, confirmText, () -> {
                CloudMusic.PlaybackSnapshot current = CloudMusic.getIslandSnapshot();
                if (current.sessionId == snapshot.sessionId && current.music != null
                        && current.music.getStableKey().equals(snapshot.music.getStableKey())) onConfirm.run();
            });
            confirmation.onInit();
        });
    }

    private static void skip(boolean previous) {
        if (LiveStreamSession.isActive()) return;
        if (previous && CloudMusic.isPersonalFmActive() && MpPartyClient.room() == null
                && !ExternalPlayback.isMirroring() && !SpotifyConnectMirror.isMirroring()) return;
        if (previous) CloudMusic.prev(); else CloudMusic.next();
    }

    static String formatTime(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        return seconds / 60 + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
    }

    static boolean contains(double x, double y, double[] bounds) {
        double radius = Math.min(bounds[4], Math.min(bounds[2], bounds[3]) * .5);
        double dx = Math.max(Math.abs(x - bounds[0] - bounds[2] * .5) - bounds[2] * .5 + radius, 0);
        double dy = Math.max(Math.abs(y - bounds[1] - bounds[3] * .5) - bounds[3] * .5 + radius, 0);
        return dx * dx + dy * dy <= radius * radius;
    }
    static final PulseDynamicIsland INSTANCE = new PulseDynamicIsland();
    static final long COVER_DURATION = 780;
    static final int EXPANDED_HEIGHT = 175;
    private DownloadDynamicIsland.DynamicIslandStyle activeStyle = DownloadDynamicIsland.DynamicIslandStyle.PULSE;

    static boolean classicStyle() { return DownloadDynamicIsland.getStyle() == DownloadDynamicIsland.DynamicIslandStyle.CLASSIC_CARD; }
    static double designWidth() { return classicStyle() ? ClassicMusicIsland.WIDTH : 352; }
    static double designHeight() { return classicStyle() ? ClassicMusicIsland.HEIGHT : EXPANDED_HEIGHT; }

    void syncStyle() {
        DownloadDynamicIsland.DynamicIslandStyle selected = DownloadDynamicIsland.getStyle();
        if (selected != activeStyle) {
            reset();
            activeStyle = selected;
        }
    }

    static double selectedSeekFraction(double x) { return classicStyle() ? ClassicMusicIsland.seekFraction(x) : seekFraction(x); }
    static int selectedTargetAt(double x, double y) { return classicStyle() ? ClassicMusicIsland.targetAt(x, y) : targetAt(x, y); }

    private static final long COVER_SWAP = 170;
    private static final double[] CURVE = buildCurve(.22, .80, .25, 1.0);
    private static final double[][] COVER_FRAMES = {
            {0, 0, 0, 0}, {19, 5.761, .239, 0}, {38, 11.536, .290, 0},
            {57, 18.287, .338, 0}, {76, 26.627, .390, 0}, {95, 36.091, .412, 0},
            {114, 46.617, .473, 0}, {133, 57.632, .532, 0}, {152, 79.818, .580, 0},
            {169, 89, .620, 0}, {170, 90, 0, .34}, {171, 90.868, 0, .34},
            {190, 101.065, 0, .33}, {208, 111.635, 1.82, .31},
            {227, 121.346, 1.707, .290}, {246, 130.656, 1.525, .278},
            {265, 138.372, 1.450, .260}, {284, 154.026, 1.322, .232},
            {303, 159.950, 1.285, .221}, {322, 165.859, 1.305, .205},
            {341, 171.849, 1.261, .190}, {360, 174.239, 1.189, .169},
            {379, 180, 1.083, .154}, {398, 180, 1.025, .140},
            {417, 185.761, .966, .128}, {436, 189.987, .844, .095},
            {455, 189.987, .786, .078}, {474, 191.536, .739, .062},
            {493, 192.904, .746, .045}, {512, 192.904, .627, .033},
            {531, 192.904, .585, .015}, {550, 192.904, .514, 0},
            {569, 192.904, .403, 0}, {588, 191.536, .382, 0},
            {606, 189.987, .324, 0}, {625, 189.987, .269, 0},
            {644, 189.987, .229, 0}, {663, 188.151, .170, 0},
            {682, 188.151, .118, 0}, {701, 185.761, .073, 0},
            {739, 185.761, .073, 0}, {758, 180, 0, 0}, {780, 180, 0, 0}
    };
    static {
        for (double[] frame : COVER_FRAMES) frame[0] = curve(frame[0] / COVER_DURATION);
    }
    private static final double[] CONTROL_X = {39, 107, 176, 245, 313};
    private static final int[] BANDS = {2, 10, 16, 25, 34, 39};
    private static final double[] FLOORS = {.009, 0, 0, .325, .331, .175};
    private static final double[] POWERS = {3.40, 4.58, 1.65, .50, .26, .67};
    private static final double[][] SPLIT_FRAMES = {
            {0, 0}, {17, .035}, {33, .10}, {50, .19}, {67, .29}, {83, .40},
            {100, .51}, {117, .63}, {133, .74}, {150, .85}, {167, .94},
            {183, 1.04}, {200, 1.075}, {217, 1.09}, {233, 1.085}, {250, 1.06},
            {267, 1.035}, {283, 1.01}, {300, .99}, {317, .98}, {333, .985},
            {350, .99}, {383, 1}, {417, 1.008}, {450, 1.004}, {483, 1}, {520, 1}
    };
    static {
        for (double[][] frames : new double[][][]{SPLIT_FRAMES}) {
            double duration = frames[frames.length - 1][0];
            for (double[] frame : frames) frame[0] = curve(frame[0] / duration);
        }
    }
    private final Motion secondary = new Motion();
    private final Expansion playState = new Expansion(), transport = new Expansion(), scrub = new Expansion();
    private final Motion[] presses = {new Motion(), new Motion(), new Motion(), new Motion(), new Motion()};
    private final long[] tappedAt = {Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE};
    private final Motion[] skips = {new Motion(), new Motion()};
    private DownloadDynamicIsland.SecondaryActivity secondaryActivity;
    private final double[] secondaryBounds = new double[5];
    private double secondaryFrom;
    private double secondaryDownloadProgress = Double.NaN;
    private DownloadDynamicIsland.SecondaryActivity previousSecondaryActivity;
    private double previousSecondaryProgress = Double.NaN;
    private long secondaryGlyphChanged, secondaryProgressAt;
    private int pressedControl;

    private static double sample(double[][] frames, long elapsed, long duration, int channel) {
        double phase = curve(elapsed / (double) duration);
        for (int i = 1; i < frames.length; i++) {
            double[] a = frames[i - 1], b = frames[i];
            if (phase <= b[0]) return a[channel] + (b[channel] - a[channel]) * (phase - a[0]) / (b[0] - a[0]);
        }
        return frames[frames.length - 1][channel];
    }

    double secondaryProgress(long now) {
        if (!secondary.initialized) return 0;
        if (secondary.target == 0) return secondary.at(now);
        return secondaryFrom + (1 - secondaryFrom) * sample(SPLIT_FRAMES, now - secondary.started, 600, 1);
    }

    double tickSecondary(long now) {
        DownloadDynamicIsland.SecondaryActivity requested = DownloadDynamicIsland.secondaryActivity(now);
        if (requested != null) {
            double next = DownloadDynamicIsland.musicDownloadProgress(requested.key(), now);
            boolean changed = secondaryActivity == null || !secondaryActivity.key().equals(requested.key())
                    || !secondaryActivity.icon().equals(requested.icon());
            if (changed) {
                previousSecondaryActivity = secondaryActivity;
                previousSecondaryProgress = secondaryDownloadProgress;
                secondaryGlyphChanged = now;
                secondaryDownloadProgress = next;
            } else if (next >= 0 && secondaryDownloadProgress >= 0) {
                secondaryDownloadProgress += (next - secondaryDownloadProgress)
                        * (1 - Math.exp(-Math.max(0, now - secondaryProgressAt) / 135.0));
            } else secondaryDownloadProgress = next;
            secondaryProgressAt = now;
            secondaryActivity = requested;
        }
        if (!secondary.initialized) secondary.snap(0, now);
        boolean compact = !open && sizeProgress(now, false) < .52;
        double target = requested != null && compact ? 1 : 0;
        if (secondary.target != target) {
            secondaryFrom = secondaryProgress(now);
            secondary.snap(secondaryFrom, now);
            secondary.to(target, now, target == 1 ? 600 : 420);
        }
        double value = secondaryProgress(now);
        if (requested == null && value < .001) secondaryActivity = null;
        return value;
    }

    static double compactWidth(double width, double split) { return width - Math.min(24, width * .18) * split; }
    static double compactOffset(double split) { return -20 * split; }

    private final Motion width = new Motion(), height = new Motion(), content = new Motion();
    private final Motion progress = new Motion();
    private final Motion[] bars = {new Motion(), new Motion(), new Motion(), new Motion(), new Motion(), new Motion()};
    private String textKey = "", previousTitle = "", previousDetail = "", title = "", detail = "";
    private long spectrumStamp;
    private RuntimeEffect spectrumEffect;
    private RuntimeEffect coverEffect;
    private Shader titleFade, detailFade;
    private Path automixIcon;
    private String coverKey = "";
    private Location coverLocation, previousCoverLocation;
    private long coverChangedAt = Long.MIN_VALUE;
    private final Expansion expansion = new Expansion(), expansionWidth = new Expansion(), corner = new Expansion();
    private final Expansion expandedContent = new Expansion(), expandedTitle = new Expansion();
    private final Motion automix = new Motion();
    private boolean chatSession, dismissed, open, captured, seeking;
    private double seekFraction;
    private CloudMusic.PlaybackSnapshot drawnSnapshot;
    private CloudMusic.PlaybackSnapshot seekSnapshot;
    private boolean playerFromExpanded;

    static final class Expansion {
        private Segment segment;
        private boolean initialized;

        private record Segment(double from, double target, double velocity, double response, double damping,
                               long started, Segment previous) {
            double sample(long now, boolean speed) {
                if (now < started) return previous == null ? (speed ? velocity : from) : previous.sample(now, speed);
                if (response == 0) return speed ? 0 : target;
                double t = (now - started) / 1000.0, omega = 2 * Math.PI / response;
                double offset = from - target, decay = Math.exp(-damping * omega * t);
                double x, v;
                if (damping < 1) {
                    double wd = omega * Math.sqrt(1 - damping * damping);
                    double b = (velocity + damping * omega * offset) / wd;
                    double cos = Math.cos(wd * t), sin = Math.sin(wd * t);
                    x = decay * (offset * cos + b * sin);
                    v = decay * (-damping * omega * (offset * cos + b * sin) - offset * wd * sin + b * wd * cos);
                } else {
                    double b = velocity + omega * offset;
                    x = decay * (offset + b * t);
                    v = decay * (b - omega * (offset + b * t));
                }
                if (Math.abs(x) < .0001 && Math.abs(v) < .001) return speed ? 0 : target;
                return speed ? v : target + x;
            }
        }

        double at(long now) { return initialized ? segment.sample(now, false) : 0; }
        double velocityAt(long now) { return initialized ? segment.sample(now, true) : 0; }

        void to(double next, long now, double response, double damping, long delay) {
            if (!initialized) snap(next, now);
            if (next == segment.target) return;
            Segment before = segment;
            while (before.started > now && before.previous != null) before = before.previous;
            long start = now + delay;
            double position = before.sample(start, false), speed = before.sample(start, true);
            Segment previous = delay == 0 ? null : new Segment(before.from, before.target, before.velocity,
                    before.response, before.damping, before.started, null);
            segment = new Segment(position, next, speed, response, damping, start, previous);
        }

        void snap(double next, long now) {
            initialized = true;
            segment = new Segment(next, next, 0, 0, 1, now, null);
        }
    }

    private void snapExpansion(long now) {
        expansion.snap(0, now);
        expansionWidth.snap(0, now);
        corner.snap(0, now);
        expandedContent.snap(0, now);
        expandedTitle.snap(0, now);
    }

    double sizeProgress(long now, boolean horizontal) {
        return horizontal ? expansionWidth.at(now) : expansion.at(now);
    }

    double cornerProgress(long now) { return corner.at(now); }
    double expandedVisibility(long now) { return Math.max(0, Math.min(1, expandedContent.at(now))); }
    double titleVisibility(long now) { return Math.max(0, Math.min(1, expandedTitle.at(now))); }

    double surfaceRadius(double w, double h, double scale, long now) {
        return Math.min(Math.min(w, h) * .5, 17 + ((classicStyle() ? ClassicMusicIsland.RADIUS : 37) * scale - 17) * cornerProgress(now));
    }

    private static double contentBlur(double presence, double peak) {
        return peak * Math.pow(Math.max(0, 1 - presence - .03) / .97, .85);
    }

    void tickExpansion(boolean chat, boolean blocked, boolean hasMusic, long now, double[] mouse, double[] bounds) {
        syncStyle();
        if (chat && !chatSession) dismissed = false;
        if (!chat || blocked || !HudConfig.islandHoverExpand || !HudConfig.dynamicIslandEnabled
                || !hasMusic) {
            open = false;
            seeking = false;
            cancelConfirmation();
        } else if (!dismissed && HudConfig.islandExpandTrigger == 0) open = true;
        chatSession = chat;
        if (!expansion.initialized) snapExpansion(now);
        expansionWidth.to(open ? 1 : 0, now, open ? .387 : .479, open ? .792 : .894, 0);
        expansion.to(open ? 1 : 0, now, open ? .388 : .453, open ? .791 : .928, 0);
        corner.to(open ? 1 : 0, now, open ? .320 : .449, open ? .831 : .940, open ? 19 : 10);
        expandedContent.to(open ? 1 : 0, now, open ? .360 : .220, 1, open ? 56 : 17);
        expandedTitle.to(open ? 1 : 0, now, open ? .360 : .220, 1, open ? 121 : 17);
        if (seeking && mouse != null && bounds != null) {
            if (com.muoniumplayer.compat.lwjgl2.Mouse.isButtonDown(0)) {
                seekFraction = selectedSeekFraction((mouse[0] - bounds[0]) * designWidth() / bounds[2]);
            } else seeking = false;
        }
    }

    double openness(long now) { return expansion.initialized ? Math.max(0, Math.min(1, expansion.at(now))) : 0; }
    boolean isExpanded(long now) { return open && chatSession && openness(now) > .98; }
    boolean hasCapture() { return captured; }

    void collapse() {
        dismissed = true;
        open = seeking = false;
        cancelConfirmation();
    }

    static double seekFraction(double x) { return Math.max(0, Math.min(1, (x - 49) / 248)); }

    static int targetAt(double x, double y) {
        if (y >= 87 && y <= 113 && x >= 43 && x <= 303) return 1;
        if (y >= 116 && y <= 161) {
            if (x < 68) return 2;
            if (x < 139) return 3;
            if (x < 210) return 4;
            if (x < 273) return 5;
            return 6;
        }
        return 0;
    }

    boolean mouseButton(int action, double[] mouse, double[] bounds, long now) {
        syncStyle();
        if (action == 0) {
            pressedControl = 0;
            if (seeking) {
                if (mouse != null && bounds != null) seekFraction = selectedSeekFraction((mouse[0] - bounds[0]) * designWidth() / bounds[2]);
                CloudMusic.seekToMillis((float) (seekFraction * seekSnapshot.durationMs), seekSnapshot);
            }
            seeking = false;
            boolean consumed = captured;
            captured = false;
            return consumed;
        }
        if (action != 1 || mouse == null || bounds == null) return false;
        if (CloudMusic.getIslandSnapshot().music == null) return false;
        if (confirmation != null) { confirmation.onMouseClickReceived(mouse[0], mouse[1], 0); return captured = true; }
        if (secondaryActivity != null && secondaryProgress(now) > .95
                && DownloadDynamicIsland.secondaryActivity() == secondaryActivity
                && contains(mouse[0], mouse[1], secondaryBounds)) {
            captured = true;
            if (secondaryActivity.onActivate() != null) secondaryActivity.onActivate().run();
            return true;
        }
        if (!contains(mouse[0], mouse[1], bounds)) {
            collapse();
            return false;
        }
        captured = true;
        if (!open) { open = true; dismissed = false; return true; }
        if (openness(now) < .98) return true;
        CloudMusic.PlaybackSnapshot snapshot = CloudMusic.getIslandSnapshot();
        if (snapshot.music == null || snapshot.preparing || drawnSnapshot == null
                || drawnSnapshot.sessionId != snapshot.sessionId || drawnSnapshot.music == null
                || !drawnSnapshot.music.getStableKey().equals(snapshot.music.getStableKey())) return true;
        double x = (mouse[0] - bounds[0]) * designWidth() / bounds[2];
        double y = (mouse[1] - bounds[1]) * designHeight() / bounds[3];
        int target = selectedTargetAt(x, y);
        pressedControl = target >= 2 ? target - 1 : 0;
        if (pressedControl != 0) tapControl(pressedControl - 1, now);
        switch (target) {
            case 1 -> {
                if (snapshot.durationMs > 0) { seeking = true; seekSnapshot = snapshot; seekFraction = selectedSeekFraction(x); }
            }
            case 2 -> favourite(snapshot);
            case 3 -> skip(true);
            case 4 -> CloudMusic.togglePlayPause(snapshot);
            case 5 -> skip(false);
            case 6 -> {
                if (classicStyle()) {
                    if (ClassicMusicIsland.modeAvailable(snapshot)) CloudMusic.cyclePlayMode();
                } else AutomixSettings.setEnabled(!AutomixSettings.isEnabled());
            }
            default -> {
                playerFromExpanded = true;
                PlayerIslandTransition.openFromIslandCard();
                collapse();
                snapExpansion(now);
            }
        }
        return true;
    }

    void tapControl(int index, long now) {
        if (!presses[index].initialized) presses[index].snap(0, now);
        presses[index].to(1, now, 55);
        tappedAt[index] = now;
        if (index == 1 || index == 3) {
            Motion skip = skips[index == 1 ? 0 : 1];
            if (!skip.initialized) skip.snap(0, now);
            skip.to(skip.target + 1, now, 430);
        }
    }

    double controlPress(int index, long now) {
        boolean down = pressedControl == index + 1 || tappedAt[index] != Long.MIN_VALUE && now - tappedAt[index] < 90;
        return presses[index].to(down ? 1 : 0, now, down ? 55 : 390);
    }

    double playback(boolean playing, long now) {
        playState.to(playing ? 1 : 0, now, .24, 1, 0);
        transport.to(playing ? 1 : 0, now, .48, 1, 0);
        return Math.max(0, Math.min(1, playState.at(now)));
    }

    double scrubbing(boolean active, long now) {
        scrub.to(active ? 1 : 0, now, active ? .22 : .32, 1, 0);
        return Math.max(0, Math.min(1, scrub.at(now)));
    }

    public static double curve(double time) {
        double position = Math.max(0.0, Math.min(1.0, time)) * (CURVE.length - 1);
        int index = Math.min(CURVE.length - 2, (int) position);
        return CURVE[index] + (CURVE[index + 1] - CURVE[index]) * (position - index);
    }

    private static double[] buildCurve(double x1, double y1, double x2, double y2) {
        double[] values = new double[513];
        for (int i = 1; i < values.length - 1; i++) {
            double x = i / (double) (values.length - 1), lo = 0, hi = 1;
            for (int j = 0; j < 22; j++) {
                double t = (lo + hi) * .5, s = 1 - t;
                if (3 * s * s * t * x1 + 3 * s * t * t * x2 + t * t * t < x) lo = t;
                else hi = t;
            }
            double t = (lo + hi) * .5, s = 1 - t;
            values[i] = 3 * s * s * t * y1 + 3 * s * t * t * y2 + t * t * t;
        }
        values[values.length - 1] = 1;
        return values;
    }

    static final class Motion {
        private double from, target;
        private long started;
        private double duration;
        private boolean initialized;

        double at(long now) {
            return from + (target - from) * curve((now - started) / Math.max(1.0, duration));
        }

        double to(double next, long now, double millis) {
            if (!initialized) {
                initialized = true;
                from = target = next;
            } else if (next != target) {
                from = at(now);
                target = next;
                started = now;
                duration = millis;
            }
            return at(now);
        }

        void snap(double next, long now) {
            initialized = true;
            from = target = next;
            started = now;
        }
    }

    double width(double target, long now) { return width.to(target, now, 250); }
    double height(double target, long now) { return height.to(target, now, 250); }

    void reset() {
        width.initialized = height.initialized = false;
        secondary.snap(0, 0);
        secondaryActivity = null;
        secondaryFrom = 0;
        java.util.Arrays.fill(secondaryBounds, 0);
        playState.initialized = false;
        transport.initialized = scrub.initialized = false;
        for (Motion press : presses) press.snap(0, 0);
        for (Motion skip : skips) skip.snap(0, 0);
        java.util.Arrays.fill(tappedAt, Long.MIN_VALUE);
        previousSecondaryActivity = secondaryActivity = null;
        secondaryDownloadProgress = previousSecondaryProgress = Double.NaN;
        secondaryGlyphChanged = secondaryProgressAt = 0;
        pressedControl = 0;
        textKey = title = detail = previousTitle = previousDetail = "";
        spectrumStamp = 0;
        if (spectrumEffect != null) spectrumEffect.close();
        spectrumEffect = null;
        if (automixIcon != null) automixIcon.close();
        automixIcon = null;
        if (coverEffect != null) coverEffect.close();
        coverEffect = null;
        if (titleFade != null) titleFade.close();
        if (detailFade != null) detailFade.close();
        titleFade = detailFade = null;
        coverKey = "";
        coverLocation = previousCoverLocation = null;
        coverChangedAt = Long.MIN_VALUE;
        snapExpansion(0);
        chatSession = dismissed = open = captured = seeking = false;
        pressedControl = 0;
        drawnSnapshot = seekSnapshot = null;
        playerFromExpanded = false;
        for (Motion bar : bars) bar.snap(0, 0);
    }

    static double level(double amplitude, int band) {
        return Math.pow(Math.max(0, Math.min(1, (amplitude - FLOORS[band]) / (1 - FLOORS[band]))), POWERS[band]);
    }

    void draw(double x, double y, double w, double h, float alpha, boolean music,
              String kind, String nextTitle, String nextDetail, double rawProgress,
              boolean hasProgress, boolean preview, long now) {
        draw(x, y, w, h, alpha, music, kind, nextTitle, nextDetail, rawProgress, hasProgress, preview, now, null);
    }

    void draw(double x, double y, double w, double h, float alpha, boolean music,
              String kind, String nextTitle, String nextDetail, double rawProgress,
              boolean hasProgress, boolean preview, long now, Image rasterCover) {
        draw(x, y, w, h, alpha, music, kind, nextTitle, nextDetail, rawProgress, hasProgress, preview, now, rasterCover, 1);
    }

    void draw(double x, double y, double w, double h, float alpha, boolean music,
              String kind, String nextTitle, String nextDetail, double rawProgress,
              boolean hasProgress, boolean preview, long now, Image rasterCover, double restScale) {
        syncStyle();
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null || alpha <= .001f) return;
        CloudMusic.PlaybackSnapshot snapshot = CloudMusic.getIslandSnapshot();
        if (!preview) playerFromExpanded = false;
        if (seeking && (snapshot.sessionId != seekSnapshot.sessionId || snapshot.music == null
                || !snapshot.music.getStableKey().equals(seekSnapshot.music.getStableKey()))) seeking = false;
        Music track = snapshot.music;
        if (music && track != null) {
            nextTitle = track.getName();
            nextDetail = track.getArtistsName();
        }
        String key = kind + '\n' + nextTitle + '\n' + nextDetail;
        if (!key.equals(textKey)) {
            previousTitle = title;
            previousDetail = detail;
            title = nextTitle;
            detail = nextDetail;
            content.snap(0, now);
            textKey = key;
        }
        double reveal = preview ? 1 : content.to(1, now, 220);
        Image cover = rasterCover;
        Image previousCover = null;
        long coverElapsed = COVER_DURATION;
        if (music && track != null && cover == null) {
            Location location = CloudMusic.preferredCoverLocation(track, track.getSmallCoverLocation());
            cover = coverImage(location);
            if (cover == null) {
                location = track.getCoverLocation();
                cover = coverImage(location);
            }
            acceptCover(track.getStableKey(), location, cover != null, now);
            cover = coverImage(coverLocation);
            if (coverChangedAt != Long.MIN_VALUE) coverElapsed = now - coverChangedAt;
            if (coverElapsed < COVER_DURATION) previousCover = coverImage(previousCoverLocation);
            else previousCoverLocation = null;
        }
        double expanded = preview ? 0 : Math.max(0, Math.min(1, sizeProgress(now, false)));
        double radius = preview ? h * .5 : surfaceRadius(w, h, restScale, now);
        double split = preview ? (DownloadDynamicIsland.secondaryActivity(now) == null ? 0 : 1) : secondaryProgress(now);
        if (preview) {
            secondaryActivity = DownloadDynamicIsland.secondaryActivity(now);
            secondaryDownloadProgress = secondaryActivity == null ? Double.NaN
                    : DownloadDynamicIsland.musicDownloadProgress(secondaryActivity.key(), now);
        }
        try (Path outline = compoundSurface(x, y, w, h, radius, expanded, split)) {
            canvas.drawPath(outline, SkijaGfx.fill(color(0x000000, alpha)));
        }
        if (classicStyle() && expanded > .001) {
            try (Path outline = surfacePath(x, y, w, h, radius, expanded)) {
                ClassicMusicIsland.paintSurface(canvas, outline, x, y, w, h, alpha * (float) expanded, snapshot);
            }
        }
        int save = canvas.save();
        try {
            try (Path outline = surfacePath(x, y, w, h, radius, expanded)) {
                canvas.clipPath(outline, true);
            }
            double cy = y + h * .5, size = Math.min(22, h - 10), left = x + 9;
            if (music && classicStyle()) {
                updateBars(snapshot, preview, now);
                double sx = w / ClassicMusicIsland.WIDTH, sy = h / ClassicMusicIsland.HEIGHT;
                double coverSize = size + (48 * Math.min(sx, sy) - size) * expanded;
                double coverX = left + (x + 16 * sx - left) * expanded;
                double coverY = cy - size * .5 + (y + 40 * sy - coverSize * .5 - cy + size * .5) * expanded;
                drawArtwork(canvas, previousCover, cover, coverX, coverY, coverSize, alpha, coverElapsed);
                if (expanded < .999) {
                    drawBars(canvas, cover, x + w - 29, cy, alpha * (float) (1 - expanded), now);
                    drawText(canvas, title, detail, left + size + 10, cy, x + w - 41,
                            alpha * (float) (1 - expanded), false);
                }
                if (expanded > .001) drawExpanded(canvas, previousCover, cover, snapshot, x, y, restScale,
                        alpha * (float) expandedVisibility(now), 0, coverElapsed, now, false, w, h);
                if (!preview) drawnSnapshot = snapshot;
            } else if (music) {
                updateBars(snapshot, preview, now);
                double playing = playback(snapshot.playing, now);
                double scale = restScale, sx = w / (352 * scale), sy = h / (EXPANDED_HEIGHT * scale);
                double follow = Math.sqrt(sx * sy), presence = expandedVisibility(now);
                double targetSize = 56 * (.80 + .20 * playing) * follow * scale;
                double coverSize = size + (targetSize - size) * expanded;
                double coverX = left + (x + 47 * sx * scale - targetSize * .5 - left) * expanded;
                double coverCenterY = (48 * sy + .2 * (EXPANDED_HEIGHT - 48) * (sy - 1)) * scale;
                double coverY = cy - size * .5 + (y + coverCenterY - targetSize * .5 - cy + size * .5) * expanded;
                float artworkBlur = (float) (contentBlur(presence, 12) * 4 * expanded * (1 - expanded) * coverSize / 56);
                int art = canvas.save();
                try (ImageFilter filter = artworkBlur > .01f ? ImageFilter.makeBlur(artworkBlur, artworkBlur, FilterTileMode.DECAL) : null;
                     Paint layer = new Paint().setImageFilter(filter)) {
                    if (filter != null) canvas.saveLayer(Rect.makeXYWH((float) x, (float) y, (float) w, (float) h), layer);
                    drawArtwork(canvas, previousCover, cover, coverX, coverY, coverSize, alpha, coverElapsed);
                    shadePausedCover(canvas, coverX, coverY, coverSize, alpha * expanded * (1 - playing));
                } finally { canvas.restoreToCount(art); }
                double barsX = x + w - 29 + (306 * sx * scale - w + 29) * expanded;
                double barCenterY = (42 * sy + .25 * (EXPANDED_HEIGHT - 42) * (sy - 1)) * scale;
                double barsY = cy + (y + barCenterY - cy) * expanded;
                int spectrum = canvas.save();
                canvas.translate((float) barsX, (float) barsY);
                float barScale = (float) (1 + (.94 * follow * scale - 1) * expanded);
                canvas.scale(barScale, barScale);
                double mix = coverMix(coverElapsed);
                drawBars(canvas, previousCover != null && mix < 1 ? previousCover : cover, 0, 0, alpha, now);
                if (previousCover != null && mix > 0 && mix < 1) drawBars(canvas, cover, 0, 0, alpha * (float) mix, now);
                canvas.restoreToCount(spectrum);
                if (expanded > .001) {
                    drawExpanded(canvas, previousCover, cover, snapshot, x, y, scale,
                            alpha, 0, coverElapsed, now, false, w, h);
                }
                if (!preview) drawnSnapshot = snapshot;
            } else {
                SPlayerIcons.draw(icon(kind), left + size * .5, cy, Math.min(17, size), color(0xF4F4F6, alpha));
            }
            double textLeft = left + size + 10, textRight = x + w - (music ? 41 : 13);
            if (!music && reveal < 1 && !previousTitle.isEmpty()) {
                drawText(canvas, previousTitle, previousDetail, textLeft, cy - reveal * 5,
                        textRight, alpha * (float) (1 - reveal), hasProgress);
            }
            if (!music) drawText(canvas, title, detail, textLeft, cy + (1 - reveal) * 5,
                    textRight, alpha * (float) reveal, hasProgress);
            if (hasProgress && !music) {
                double p = preview ? rawProgress : progress.to(Math.max(0, Math.min(1, rawProgress)), now, 180);
                double rail = Math.max(0, textRight - textLeft);
                canvas.drawRRect(RRect.makeXYWH((float) textLeft, (float) (y + h - 7), (float) rail, 1.5f, .75f),
                        SkijaGfx.fill(color(0xFFFFFF, alpha * .14)));
                canvas.drawRRect(RRect.makeXYWH((float) textLeft, (float) (y + h - 7), (float) (rail * p), 1.5f, .75f),
                        SkijaGfx.fill(color(0xFFFFFF, alpha * .85)));
            }
        } finally {
            canvas.restoreToCount(save);
        }
        drawSecondary(canvas, x, y, w, h, split, alpha, now);
        drawBorder(canvas, x, y, w, h, alpha, now, restScale);
    }

    void drawBorder(Canvas canvas, double x, double y, double w, double h, float alpha, long now) {
        drawBorder(canvas, x, y, w, h, alpha, now, 1);
    }

    private void drawBorder(Canvas canvas, double x, double y, double w, double h, float alpha, long now, double scale) {
        double expanded = openness(now);
        double radius = surfaceRadius(w, h, scale, now);
        try (Path outline = compoundSurface(x, y, w, h, radius, expanded, secondaryProgress(now));
             Paint stroke = new Paint().setAntiAlias(true).setMode(PaintMode.STROKE)
                     .setStrokeWidth(1.2f).setColor(color(0xFFFFFF, alpha * .18))) {
            canvas.drawPath(outline, stroke);
        }
    }

    static void drawSurface(Canvas canvas, double x, double y, double w, double h, float alpha) {
        try (Path outline = surfacePath(x, y, w, h)) {
            canvas.drawPath(outline, SkijaGfx.fill(color(0x000000, alpha)));
        }
    }

    void drawExpanded(Canvas canvas, Image previous, Image cover, CloudMusic.PlaybackSnapshot snapshot,
                      double x, double y, double scale, float alpha, float blur, long elapsed, long now) {
        drawExpanded(canvas, previous, cover, snapshot, x, y, scale, alpha, blur, elapsed, now, true, designWidth() * scale, designHeight() * scale);
    }

    private void drawExpanded(Canvas canvas, Image previous, Image cover, CloudMusic.PlaybackSnapshot snapshot,
                              double x, double y, double scale, float alpha, float blur, long elapsed, long now,
                              boolean artwork, double liveWidth, double liveHeight) {
        if (alpha <= .001f) return;
        if (classicStyle()) {
            double fraction = seeking ? seekFraction : snapshot.durationMs > 0
                    ? Math.max(0, Math.min(1, snapshot.positionMs / (double) snapshot.durationMs)) : 0;
            ClassicMusicIsland.drawContent(canvas, this, previous, cover, snapshot, x, y, liveWidth, liveHeight,
                    alpha, artwork, fraction, seeking, elapsed, now);
            return;
        }
        int save = canvas.save();
        try (ImageFilter filter = blur > .01f ? ImageFilter.makeBlur(blur, blur, FilterTileMode.DECAL) : null;
             Paint layer = new Paint().setImageFilter(filter).setAlphaf(alpha)) {
            canvas.translate((float) x, (float) y);
            canvas.scale((float) scale, (float) scale);
            canvas.saveLayer(Rect.makeXYWH(0, 0, 352, EXPANDED_HEIGHT), layer);
            double playing = playback(snapshot.playing, now);
            double coverSize = 56 * (.80 + .20 * playing);
            if (artwork) {
                drawArtwork(canvas, previous, cover, 47 - coverSize * .5, 48 - coverSize * .5, coverSize, 1, elapsed);
                shadePausedCover(canvas, 47 - coverSize * .5, 48 - coverSize * .5, coverSize, 1 - playing);
            }
            double sx = liveWidth / (352 * scale), sy = liveHeight / (EXPANDED_HEIGHT * scale);
            double presence = artwork ? 1 : expandedVisibility(now), heading = artwork ? 1 : Math.max(titleVisibility(now), .3 * presence);
            int header = beginRegion(canvas, 195, 48, sx, sy, .25, heading, presence, 10);
            double reveal = content.initialized ? content.at(now) : 1;
            drawTrackText(canvas, previousTitle, previousDetail, 1 - reveal, -(reveal * 4));
            drawTrackText(canvas, snapshot.music == null ? title : snapshot.music.getName(),
                    snapshot.music == null ? detail : snapshot.music.getArtistsName(), reveal, (1 - reveal) * 4);
            canvas.restoreToCount(header);
            if (artwork) {
                int spectrum = canvas.save();
                canvas.translate(306, 42);
                canvas.scale(.94f, .94f);
                double mix = coverMix(elapsed);
                drawBars(canvas, previous != null && mix < 1 ? previous : cover, 0, 0, 1, now);
                if (previous != null && mix > 0 && mix < 1) drawBars(canvas, cover, 0, 0, (float) mix, now);
                canvas.restoreToCount(spectrum);
            }
            int bottom = beginRegion(canvas, 176, 124, sx, sy, 1, presence, presence, 10.5);
            double fraction = seeking ? seekFraction : snapshot.durationMs > 0
                    ? Math.max(0, Math.min(1, snapshot.positionMs / (double) snapshot.durationMs)) : 0;
            String position = formatTime(seeking ? (long) (fraction * snapshot.durationMs) : snapshot.positionMs);
            String remaining = "−" + formatTime(Math.max(0, snapshot.durationMs - (seeking
                    ? (long) (fraction * snapshot.durationMs) : snapshot.positionMs)));
            double active = scrubbing(seeking, now);
            int timeColor = io.github.humbleui.skija.Color.makeLerp(0xFF8E8E93, 0xFFF5F5F7, (float) active);
            FontManager.pf18.drawString(position, 20, FontManager.pf18.centeredY(99), timeColor);
            FontManager.pf18.drawString(remaining, 332 - FontManager.pf18.getStringWidth(remaining),
                    FontManager.pf18.centeredY(99), timeColor);
            float railHeight = (float) (5.5 + 4.5 * active), railY = 98.75f - railHeight * .5f;
            canvas.drawRRect(RRect.makeXYWH(49, railY, 248, railHeight, railHeight * .5f), SkijaGfx.fill(0xFF232326));
            canvas.drawRRect(RRect.makeXYWH(49, railY, (float) (248 * fraction), railHeight, railHeight * .5f),
                    SkijaGfx.fill(io.github.humbleui.skija.Color.makeLerp(0xFF99999F, 0xFFF5F5F7, (float) active)));
            double enabled = automix.to(AutomixSettings.isEnabled() ? 1 : 0, now, 220);
            for (int i = 0; i < CONTROL_X.length; i++) {
                double press = controlPress(i, now);
                int control = canvas.save();
                canvas.translate((float) CONTROL_X[i], 137);
                canvas.drawCircle(0, 0, (float) (24 + 2 * press), SkijaGfx.fill(color(0xFFFFFF, .14 * press)));
                float pressScale = (float) (1 - press * (i == 0 ? .25 : i == 2 ? 0 : .13));
                if (i == 0 && tappedAt[0] != Long.MIN_VALUE) {
                    double age = now - tappedAt[0];
                    double bloom = curve(age / 210) * (1 - curve((age - 300) / 340));
                    pressScale += (float) (.70 * bloom);
                }
                canvas.scale(pressScale, pressScale);
                if (i == 0) SPlayerIcons.draw(SPlayerIcons.STAR, 0, 0, 22,
                        snapshot.music != null && LikeButton.isLiked(snapshot.music) ? 0xFFF5F5F7 : 0xFF8E8E93,
                        snapshot.music != null && LikeButton.isLiked(snapshot.music));
                else if (i == 1 || i == 3) drawSkip(canvas, i == 1, now);
                else if (i == 2) {
                    double pause = Math.max(0, Math.min(1, transport.at(now)));
                    double size = Math.max(.08, Math.abs(2 * pause - 1));
                    SPlayerIcons.draw(pause < .5 ? "island-play" : "island-pause", pause < .5 ? 1 : 0,
                            0, 28 * size, color(0xFFFFFF, .38 + .62 * size));
                } else {
                    drawAutomix(canvas, enabled);
                }
                canvas.restoreToCount(control);
            }
            canvas.restoreToCount(bottom);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    private void drawSkip(Canvas canvas, boolean previous, long now) {
        Motion skip = skips[previous ? 0 : 1];
        double phase = skip.initialized ? skip.at(now) % 1 : 0;
        if (phase < .0001 || phase > .9999) {
            SPlayerIcons.draw(previous ? "island-backward" : "island-forward", 0, 0, 30, 0xFFF5F5F7);
            return;
        }
        int save = canvas.save();
        if (previous) canvas.scale(-1, 1);
        drawSkipTriangle(canvas, -7.5 + 15 * phase, 1);
        drawSkipTriangle(canvas, 7.5 + 7.5 * phase, 1 - phase);
        drawSkipTriangle(canvas, -22.5 + 15 * phase, phase);
        canvas.restoreToCount(save);
    }

    private static void drawSkipTriangle(Canvas canvas, double x, double scale) {
        if (scale < .001) return;
        int save = canvas.save();
        canvas.translate((float) x, 0);
        canvas.scale((float) scale, (float) scale);
        canvas.translate(-7.5f, 0);
        canvas.clipRect(Rect.makeXYWH(0, -16, 16, 32));
        SPlayerIcons.draw("island-forward", 0, 0, 30, 0xFFF5F5F7);
        canvas.restoreToCount(save);
    }

    private static void shadePausedCover(Canvas canvas, double x, double y, double size, double amount) {
        if (amount <= .001) return;
        canvas.drawRRect(RRect.makeXYWH((float) x, (float) y, (float) size, (float) size, (float) size * .20f),
                SkijaGfx.fill(color(0x000000, .28 * amount)));
    }

    private static int beginRegion(Canvas canvas, double cx, double cy, double sx, double sy,
                                   double anchor, double opacity, double presence, double peak) {
        int save = canvas.save();
        double follow = Math.sqrt(sx * sy) * (.9 + .1 * presence);
        canvas.translate((float) (cx * sx), (float) (cy * sy + anchor * (EXPANDED_HEIGHT - cy) * (sy - 1)));
        canvas.scale((float) follow, (float) follow);
        canvas.translate((float) -cx, (float) -cy);
        float blur = (float) contentBlur(presence, peak);
        try (ImageFilter filter = blur > .01f ? ImageFilter.makeBlur(blur, blur, FilterTileMode.DECAL) : null;
             Paint layer = new Paint().setImageFilter(filter).setAlphaf((float) opacity)) {
            if (filter != null || opacity < 1) canvas.saveLayer(Rect.makeXYWH(0, 0, 352, EXPANDED_HEIGHT), layer);
        }
        return save;
    }

    void drawAutomix(Canvas canvas, double enabled) {
        if (automixIcon == null) {
            try (PathBuilder path = new PathBuilder()) {
                path.moveTo(-11, -7).cubicTo(-3, -7, -2, 5, 8, 5).cubicTo(9.3f, 5, 9.3f, 7, 8, 7)
                        .cubicTo(-3, 7, -4, -5, -11, -5).cubicTo(-12.3f, -5, -12.3f, -7, -11, -7).closePath();
                path.moveTo(-11, 5).cubicTo(-3, 5, -2, -7, 8, -7).cubicTo(9.3f, -7, 9.3f, -5, 8, -5)
                        .cubicTo(-3, -5, -4, 7, -11, 7).cubicTo(-12.3f, 7, -12.3f, 5, -11, 5).closePath();
                path.moveTo(9, -13).cubicTo(9.8f, -10, 10, -9.8f, 13, -9)
                        .cubicTo(10, -8.2f, 9.8f, -8, 9, -5).cubicTo(8.2f, -8, 8, -8.2f, 5, -9)
                        .cubicTo(8, -9.8f, 8.2f, -10, 9, -13).closePath();
                automixIcon = path.detach();
            }
        }
        canvas.drawPath(automixIcon, SkijaGfx.fill(color(0xFFFFFF, .38 + .57 * enabled)));
    }

    private void drawTrackText(Canvas canvas, String name, String artist, double opacity, double offset) {
        if (opacity <= .001) return;
        if (titleFade == null) {
            titleFade = Shader.makeLinearGradient(279, 0, 299, 0, new int[]{0xFFF5F5F7, 0x00F5F5F7});
            detailFade = Shader.makeLinearGradient(279, 0, 299, 0, new int[]{0xFF8E8E93, 0x008E8E93});
        }
        int save = canvas.save();
        try (Paint layer = new Paint().setAlphaf((float) opacity)) {
            canvas.clipRect(Rect.makeXYWH(92, 24, 207, 50));
            if (opacity < 1) canvas.saveLayer(Rect.makeXYWH(92, 24, 207, 50), layer);
            FontManager.pf28bold.drawStringShaded(name, 92, FontManager.pf28bold.centeredY(39 + offset), titleFade);
            FontManager.pf25.drawStringShaded(artist, 92, FontManager.pf25.centeredY(58 + offset), detailFade);
        } finally { canvas.restoreToCount(save); }
    }

    static Path compoundSurface(double x, double y, double w, double h, double radius, double expanded, double split) {
        Path main = surfacePath(x, y, w, h, radius, expanded);
        if (split <= .001) return main;
        double d = Math.min(34, h), cy = y + d * .5, cx = x + w - d * .5 + (d + 6) * split;
        try (PathBuilder path = new PathBuilder(); main) {
            path.addRRect(RRect.makeXYWH((float) (cx - d * .5), (float) y, (float) d, (float) d, (float) (d * .5)), io.github.humbleui.skija.PathDirection.CLOCKWISE);
            if (split > .45 && split < .96) {
                float neck = (float) (d * .29 * Math.min(1, (.96 - split) / .36));
                float ax = (float) (x + w - d * .22), bx = (float) (cx - d * .22), mid = (ax + bx) * .5f;
                path.moveTo(ax, (float) cy - neck * 1.5f);
                path.cubicTo(mid, (float) cy - neck * .45f, mid, (float) cy - neck * .45f, bx, (float) cy - neck * 1.5f);
                path.lineTo(bx, (float) cy + neck * 1.5f);
                path.cubicTo(mid, (float) cy + neck * .45f, mid, (float) cy + neck * .45f, ax, (float) cy + neck * 1.5f);
                path.closePath();
            }
            try (Path auxiliary = path.detach()) {
                return Path.makeCombining(main, auxiliary, io.github.humbleui.skija.PathOp.UNION);
            }
        }
    }

    void updateSecondaryBounds(double x, double y, double w, double h, double split) {
        double scale = DynamicIslandMath.clamp(HudConfig.dynamicIslandScale, .60, 1.35);
        h = Math.min(34 * scale, h);
        secondaryBounds[0] = x + w - h + (h + 6 * scale) * split;
        secondaryBounds[1] = y;
        secondaryBounds[2] = secondaryBounds[3] = h;
        secondaryBounds[4] = h * .5;
    }

    private void drawSecondary(Canvas canvas, double x, double y, double w, double h, double split, float alpha, long now) {
        if (secondaryActivity == null || split <= .001) {
            java.util.Arrays.fill(secondaryBounds, 0);
            return;
        }
        h = Math.min(34, h);
        double cx = x + w - h * .5 + (h + 6) * split;
        float opacity = alpha * (float) curve(Math.max(0, (split - .04) / .74));
        double blend = curve((now - secondaryGlyphChanged) / 240.0);
        if (previousSecondaryActivity != null && blend < 1) {
            drawSecondaryGlyph(canvas, previousSecondaryActivity, previousSecondaryProgress, cx, y + h * .5,
                    h, opacity * (float) (1 - blend), 1 - .12 * blend, now);
        }
        drawSecondaryGlyph(canvas, secondaryActivity, secondaryDownloadProgress, cx, y + h * .5,
                h, opacity * (float) blend, .84 + .16 * blend, now);
    }

    private static void drawSecondaryGlyph(Canvas canvas, DownloadDynamicIsland.SecondaryActivity activity,
                                           double progress, double cx, double cy, double h,
                                           float opacity, double scale, long now) {
        if (opacity <= .001f) return;
        int tint = (activity.color() & 0xFFFFFF) | (Math.round(opacity * (activity.color() >>> 24)) << 24);
        int save = canvas.save();
        canvas.translate((float) cx, (float) cy);
        canvas.scale((float) scale, (float) scale);
        if (activity.icon().isEmpty()) canvas.drawCircle(0, 0, (float) (h * .16), SkijaGfx.fill(tint));
        else {
            if (!Double.isNaN(progress)) {
                float radius = (float) (h * .30);
                canvas.drawCircle(0, 0, radius,
                        SkijaGfx.stroke((tint & 0xFFFFFF) | (Math.round(opacity * 38) << 24), 1.9));
                Paint arc = SkijaGfx.stroke(tint, 1.9);
                arc.setStrokeCap(io.github.humbleui.skija.PaintStrokeCap.ROUND);
                canvas.drawArc(-radius, -radius, radius, radius,
                        progress < 0 ? (now % 1700) * (360f / 1700) - 90 : -90,
                        progress < 0 ? 82 : (float) (360 * progress), false, arc);
            }
            SPlayerIcons.draw(activity.icon(), 0, 0, h * (Double.isNaN(progress) ? .46 : .38), tint);
        }
        canvas.restoreToCount(save);
    }

    public static Path surfacePath(double x, double y, double w, double h) {
        return surfacePath(x, y, w, h, h * .5, 0);
    }

    public static void drawTransition(double x, double y, double w, double h, double radius, double mix, int color) {
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null) return;
        boolean expanded = INSTANCE.playerFromExpanded
                && !com.muoniumplayer.core.screens.ncm.PlayerIslandTransition.isClosing();
        int save = canvas.save();
        try (Path shape = surfacePath(x, y, w, h, radius, expanded ? 1 : mix)) {
            canvas.drawPath(shape, SkijaGfx.fill(color));
            if (classicStyle() && expanded && INSTANCE.drawnSnapshot != null) {
                ClassicMusicIsland.paintSurface(canvas, shape, x, y, w, h,
                        (float) (1 - Math.max(0, Math.min(1, mix))), INSTANCE.drawnSnapshot);
            }
            canvas.clipPath(shape, true);
            float opacity = (float) (1 - curve(Math.min(1, mix / .22)));
            if (opacity > .001f) {
                if (expanded && INSTANCE.drawnSnapshot != null) {
                    INSTANCE.drawExpanded(canvas, null, coverImage(INSTANCE.coverLocation), INSTANCE.drawnSnapshot,
                            x, y, w / designWidth(), opacity, (float) (mix * 12), COVER_DURATION, System.currentTimeMillis());
                    return;
                }
                double size = Math.min(22, h - 10);
                drawCover(canvas, coverImage(INSTANCE.coverLocation), x + 9, y + (h - size) * .5, size, opacity);
                INSTANCE.drawBars(canvas, coverImage(INSTANCE.coverLocation), x + w - 29, y + h * .5,
                        opacity, System.currentTimeMillis());
            }
        } finally {
            canvas.restoreToCount(save);
        }
    }

    private static Path surfacePath(double x, double y, double w, double h, double radius, double mix) {
        float l = (float) x, t = (float) y, r = (float) (x + w), b = (float) (y + h);
        float rx = (float) Math.min(w * .5, h * .5488323), ry = (float) h * .5f;
        float cx = rx * .8f, cy = ry * .34235104f;
        rx += (radius - rx) * mix;
        ry += (radius - ry) * mix;
        cx += (radius * .55228475 - cx) * mix;
        cy += (radius * .55228475 - cy) * mix;
        try (PathBuilder path = new PathBuilder()) {
            path.moveTo(l + rx, t).lineTo(r - rx, t);
            path.cubicTo(r - rx + cx, t, r, t + ry - cy, r, t + ry);
            path.lineTo(r, b - ry);
            path.cubicTo(r, b - ry + cy, r - rx + cx, b, r - rx, b);
            path.lineTo(l + rx, b);
            path.cubicTo(l + rx - cx, b, l, b - ry + cy, l, b - ry);
            path.lineTo(l, t + ry);
            path.cubicTo(l, t + ry - cy, l + rx - cx, t, l + rx, t).closePath();
            return path.detach();
        }
    }

    void acceptCover(String key, Location location, boolean ready, long now) {
        if (!ready) return;
        if (!key.equals(coverKey)) {
            long elapsed = coverChangedAt == Long.MIN_VALUE ? COVER_DURATION : now - coverChangedAt;
            if (elapsed >= COVER_SWAP && elapsed < COVER_DURATION) return;
            if (elapsed >= COVER_DURATION) {
                previousCoverLocation = coverLocation;
                coverChangedAt = coverLocation == null ? Long.MIN_VALUE : now;
            }
            coverKey = key;
        }
        coverLocation = location;
    }

    private static Image coverImage(Location location) {
        ITextureObject texture = location == null ? null : TextureManager.getInstance().getTexture(location);
        return texture == null ? null : SkijaImages.wrap(texture.getGlTextureId());
    }

    static double coverMix(long elapsed) { return elapsed < COVER_SWAP ? 0 : curve((elapsed - COVER_SWAP) / 209.0); }
    static double coverBlur(long elapsed) { return coverSample(elapsed, 2); }
    static double coverFlash(long elapsed) { return coverSample(elapsed, 3); }
    static double coverAngle(long elapsed) {
        return coverSample(elapsed, 1) - (elapsed < COVER_SWAP ? 0 : 180);
    }
    private static double coverSample(long elapsed, int channel) {
        double phase = curve(elapsed / (double) COVER_DURATION);
        for (int i = 1; i < COVER_FRAMES.length; i++) {
            double[] from = COVER_FRAMES[i - 1], to = COVER_FRAMES[i];
            if (phase <= to[0]) return from[channel] + (to[channel] - from[channel])
                    * (phase - from[0]) / (to[0] - from[0]);
        }
        return COVER_FRAMES[COVER_FRAMES.length - 1][channel];
    }

    static void drawArtwork(Canvas canvas, Image previous, Image current, double x, double y,
                            double size, float alpha, long elapsed) {
        if (previous == null || elapsed >= COVER_DURATION) {
            drawCover(canvas, current, x, y, size, alpha);
            return;
        }
        int save = canvas.save();
        try {
            double angle = Math.toRadians(coverAngle(elapsed));
            canvas.translate((float) (x + size * .5), (float) (y + size * .5));
            canvas.concat(new Matrix33((float) Math.cos(angle), 0, 0,
                    0, 1, 0, (float) (Math.sin(angle) / (size * 50)), 0, 1));
            canvas.translate((float) (-x - size * .5), (float) (-y - size * .5));
            canvas.clipRRect(RRect.makeXYWH((float) x, (float) y, (float) size, (float) size, (float) size * .20f), true);
            float sigma = (float) (coverBlur(elapsed) * size / 22), flash = (float) coverFlash(elapsed);
            try (ImageFilter blur = ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP);
                 ColorFilter adjusted = coverFilter(flash);
                 Paint paint = new Paint().setImageFilter(blur).setColorFilter(adjusted).setAlphaf(alpha)) {
                Image artwork = elapsed < COVER_SWAP ? previous : current;
                if (artwork == null) drawCover(canvas, null, x, y, size, alpha);
                else {
                    float side = Math.min(artwork.getWidth(), artwork.getHeight());
                    float scale = (float) size / side, padding = sigma * 3 + 1;
                    try (Shader image = artwork.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP,
                            SamplingMode.LINEAR, new Matrix33(scale, 0, (float) x - (artwork.getWidth() - side) * .5f * scale,
                            0, scale, (float) y - (artwork.getHeight() - side) * .5f * scale, 0, 0, 1))) {
                        canvas.drawRect(Rect.makeXYWH((float) x - padding, (float) y - padding,
                                (float) size + padding * 2, (float) size + padding * 2), paint.setShader(image));
                    }
                }
            }
        } finally {
            canvas.restoreToCount(save);
        }
    }

    static void drawCover(Canvas canvas, Image image, double x, double y, double size, float alpha) {
        int save = canvas.save();
        try {
            canvas.clipRRect(RRect.makeXYWH((float) x, (float) y, (float) size, (float) size, (float) size * .20f), true);
            canvas.drawRect(Rect.makeXYWH((float) x, (float) y, (float) size, (float) size), SkijaGfx.fill(color(0x26262B, alpha)));
            if (image != null) {
                float side = Math.min(image.getWidth(), image.getHeight());
                Rect src = Rect.makeXYWH((image.getWidth() - side) * .5f, (image.getHeight() - side) * .5f, side, side);
                try (ColorFilter shadows = coverFilter(0);
                     Paint paint = new Paint().setColorFilter(shadows).setAlphaf(alpha)) {
                    canvas.drawImageRect(image, src, Rect.makeXYWH((float) x, (float) y, (float) size, (float) size), paint);
                }
            }
        } finally {
            canvas.restoreToCount(save);
        }
    }

    private static ColorFilter coverFilter(float flash) {
        if (INSTANCE.coverEffect == null) INSTANCE.coverEffect = RuntimeEffect.makeForColorFilter("""
                uniform float flash;
                half4 main(half4 c) {
                    half peak = max(c.r, max(c.g, c.b));
                    half shadow = 1 - smoothstep(half(0), half(.5), peak);
                    half3 rgb = c.rgb + half(10.0 / 255.0) * shadow;
                    rgb *= 1 + half(flash * .35) * (1 - max(rgb.r, max(rgb.g, rgb.b)));
                    return half4(rgb, c.a);
                }
                """);
        try (RuntimeEffectBuilder effect = new RuntimeEffectBuilder(INSTANCE.coverEffect)) {
            return effect.setUniform("flash", flash).makeColorFilter();
        }
    }

    private void updateBars(CloudMusic.PlaybackSnapshot snapshot, boolean preview, long now) {
        long nanos = System.nanoTime();
        AudioSpectrumAnalyzer.Frame frame = !preview && snapshot.playing && snapshot.player != null
                && snapshot.player.isPlaying() ? AudioSpectrumAnalyzer.requestUnscaledFrame(nanos, snapshot.player) : null;
        boolean fresh = frame != null && nanos - frame.capturedAt < 250_000_000L;
        if (fresh && frame.capturedAt == spectrumStamp) return;
        spectrumStamp = fresh ? frame.capturedAt : 0;
        for (int i = 0; i < bars.length; i++) {
            double amplitude = fresh ? frame.band(BANDS[i]) * .6
                    + frame.band(BANDS[i] - 1) * .2 + frame.band(BANDS[i] + 1) * .2 : 0;
            double target = preview ? .2 + .7 * (.5 + .5 * Math.sin(now / 180.0 + i * 1.3)) : level(amplitude, i);
            bars[i].to(target, now, target > bars[i].at(now) ? 139 : 185);
        }
    }

    void drawBars(Canvas canvas, Image cover, double x, double cy, float alpha, long now) {
        try (PathBuilder builder = new PathBuilder()) {
            for (int i = 0; i < bars.length; i++) {
                double height = 2 + bars[i].at(now) * 19;
                builder.addRRect(RRect.makeXYWH((float) (x + i * 3.5), (float) (cy - height * .5), 2, (float) height, 1));
            }
            try (Path shape = builder.detach()) {
                int save = canvas.save();
                try {
                    canvas.clipPath(shape, true);
                    if (cover == null) canvas.drawPath(shape, SkijaGfx.fill(color(0x8F8F97, alpha)));
                    else {
                        if (spectrumEffect == null) spectrumEffect = RuntimeEffect.makeForShader("""
                                uniform shader artwork;
                                half4 main(float2 p) {
                                    half3 average = half3(0);
                                    half3 color = half3(0);
                                    float total = 0;
                                    float area = 0;
                                    for (int y = -3; y <= 3; y++) {
                                        for (int x = -3; x <= 3; x++) {
                                            float2 d = float2(float(x), float(y)) * .6;
                                            half3 sample = artwork.eval(p + d * float2(5.15, 4.82)).rgb;
                                            float spatial = exp(-dot(d, d) * .5);
                                            half light = dot(sample, half3(.2126, .7152, .0722));
                                            half chroma = max(sample.r, max(sample.g, sample.b))
                                                    - min(sample.r, min(sample.g, sample.b));
                                            float weight = spatial * (1 + 10 * light * light * light
                                                    * (1 - smoothstep(half(.08), half(.35), chroma)));
                                            average += sample * spatial;
                                            color += sample * weight;
                                            area += spatial;
                                            total += weight;
                                        }
                                    }
                                    half brightness = dot(average / area, half3(.2126, .7152, .0722));
                                    half lift = max(half(0), half(.36) - brightness * half(1.6));
                                    half3 c = color / total;
                                    half peak = max(c.r, max(c.g, c.b));
                                    half shadow = 1 - smoothstep(half(.15), half(.65), peak);
                                    return half4(c * .898 + lift * shadow, 1);
                                }
                                """);
                        try (Surface parent = canvas.getSurface();
                             Surface sampled = parent.makeSurface(32, 32);
                             ImageFilter blur = ImageFilter.makeBlur(1.25f, 1.25f, FilterTileMode.CLAMP);
                             Shader source = cover.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP,
                                     SamplingMode.LINEAR, new Matrix33(32f / cover.getWidth(), 0, 0,
                                     0, 32f / cover.getHeight(), 0, 0, 0, 1));
                             Paint smoothing = new Paint().setShader(source).setImageFilter(blur)) {
                            sampled.getCanvas().drawRect(Rect.makeXYWH(-6, -6, 44, 44), smoothing);
                            try (Image softened = sampled.makeImageSnapshot();
                                 Shader artwork = softened.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP,
                                         SamplingMode.LINEAR, new Matrix33(31.48f / 32, 0, (float) x - 5.47f,
                                         0, 29.39f / 32, (float) cy - 15.34f, 0, 0, 1));
                                 RuntimeEffectBuilder effect = new RuntimeEffectBuilder(spectrumEffect)) {
                                effect.setChild("artwork", artwork);
                                try (Shader adjusted = effect.makeShader();
                                     Paint paint = new Paint().setShader(adjusted).setAlphaf(alpha)) {
                                    canvas.drawRect(Rect.makeXYWH((float) x - 24, (float) cy - 25, 68, 50), paint);
                                }
                            }
                        }
                    }
                } finally {
                    canvas.restoreToCount(save);
                }
            }
        }
    }

    private static void drawText(Canvas canvas, String title, String detail, double x, double cy,
                                 double right, float alpha, boolean rail) {
        if (right <= x || alpha < .001f) return;
        int save = canvas.save();
        try {
            canvas.clipRect(Rect.makeLTRB((float) x, (float) cy - 15, (float) right, (float) cy + 15));
            CFontRenderer primary = FontManager.pf14bold, secondary = FontManager.pf12;
            double shift = rail ? -2 : 0;
            secondary.drawString(title, x, cy - 9 + shift, color(0x91919D, alpha));
            primary.drawString(detail, x, cy + 1 + shift, color(0xF4F4F6, alpha));
        } finally {
            canvas.restoreToCount(save);
        }
    }

    private static String icon(String kind) {
        if (kind.contains("ERROR") || kind.contains("FAILURE")) return SPlayerIcons.CLOSE;
        if (kind.contains("SUCCESS") || kind.contains("COMPLETE")) return SPlayerIcons.CHECK;
        if (kind.equals("VOLUME")) return SPlayerIcons.VOLUME_2;
        if (kind.contains("THEME") || kind.contains("STYLE")) return SPlayerIcons.PALETTE;
        if (kind.contains("NETWORK")) return SPlayerIcons.GLOBE;
        if (kind.contains("PLAY")) return SPlayerIcons.MUSIC;
        if (kind.equals("STATUS")) return SPlayerIcons.AUDIO_LINES;
        return SPlayerIcons.DOWNLOAD;
    }

    private static int color(int rgb, double alpha) {
        return ((int) Math.round(Math.max(0, Math.min(1, alpha)) * 255) << 24) | rgb;
    }
}
