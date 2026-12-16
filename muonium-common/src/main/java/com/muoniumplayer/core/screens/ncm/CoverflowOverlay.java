package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.control.UniformRows;
import lombok.Getter;
import lombok.SneakyThrows;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.interfaces.SharedRenderingConstants;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.RGBA;
import com.muoniumplayer.core.rendering.Rect;
import com.muoniumplayer.core.rendering.StencilClipManager;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.Image;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.entities.impl.TextField;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaImages;
import com.muoniumplayer.core.rendering.texture.ITextureObject;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.core.utils.timing.Timer;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 七树共用的专辑封面流。输入和绘制由各树的宿主桥接入。 */
public class CoverflowOverlay extends ExtensionScreen implements SharedConstants, SharedRenderingConstants {

    @Getter
    private static final CoverflowOverlay instance = new CoverflowOverlay();

    public boolean closing = false;
    public float alpha = 0.0f;

    public void display() {
        closing = false;
    }

    private static final double FOCAL_LENGTH = 1.0 / Math.tan(Math.toRadians(45.0) * 0.5);
    private static final double PANE_HEIGHT = 2 * 200.0 / FOCAL_LENGTH;
    private static final int VISIBLE_NEIGHBORS = 7;
    private final Map<Album, AlbumRenderingData> albumRenderingData = new HashMap<>();
    private final Map<Music, MusicRenderingData> musicRenderingData = new HashMap<>();
    private CoverflowAlbums albums = new CoverflowAlbums();
    private List<Album> renderList = Collections.emptyList();
    private long loadGeneration;

    private boolean lmbPressed;

    private final TextField textBox = new TextField(0, 0, 0, 0, 0);

    private boolean reloadOnClosed;

    private final Timer clickResistTimer = new Timer();

    private static class AlbumRenderingData {
        public boolean flipped, coverLoaded;
        public float rotateDeg = 0f;
        public double scale = .75, scrollTarget = 0, scrollOffset = 0;
    }

    private static class MusicRenderingData {
        public float hoverAlpha = 0f;
    }

    @Override
    public void onGuiClosed() {
        resetAlbums();
        if (reloadOnClosed) {
            reloadOnClosed = false;
            api.displayScreen(NCMScreen.getInstance());
        }
    }

    private void resetAlbums() {
        loadGeneration++;
        albums = new CoverflowAlbums();
        renderList = Collections.emptyList();
        albumRenderingData.clear();
        musicRenderingData.clear();
        index = 0;
        scrollOffset = 0;
    }

    private void loadAlbumData(List<PlayList> playlists) {
        resetAlbums();
        if (playlists == null || playlists.isEmpty()) return;
        long request = loadGeneration;
        MultiThreadingUtil.runAsync(() -> {
            CoverflowAlbums loaded = new CoverflowAlbums();
            for (PlayList playlist : playlists) {
                if (playlist != null) loaded.addTracks(playlist.getMusics());
            }
            MultiThreadingUtil.runOnMainThread(() -> {
                if (request != loadGeneration) return;
                albums = loaded;
                applySearch(textBox.getText());
            });
        });
    }

    private void applySearch(String query) {
        renderList = albums.search(query);
        // 搜索结果可能比原列表短。按键和滚轮会在下一帧绘制前读取当前项。
        index = Math.max(0, Math.min(index, renderList.size() - 1));
        scrollOffset = index * COVER_STRIDE;
    }

    @Override
    public void initGui() {
        textBox.setCallback(this::applySearch);
        if (!reloadOnClosed && albums.isEmpty()) loadAlbumData(CloudMusic.playLists);
    }

    /**
     * 建立封面流的透视投影。
     *
     * <p>旧实现分别压投影矩阵与模型视图矩阵，投影用 {@code gluPerspective(45, aspect, 1, 3000)}，
     * 视图是「沿 z 推远 200 再把 y 翻过来」，然后靠 GL 的视口变换落到屏幕上。
     *
     * <p>Skia 的 canvas 变换本身是 4×4 的、支持透视除法，所以把
     * 「视口变换 × 投影 × 视图」乘成一个矩阵直接 concat 上去就行。
     * 三者的定义与旧实现逐项对应：
     * <ul>
     *   <li><b>视图</b>：{@code translate(0, 0, -200) · scale(1, -1, 1)}，与旧代码一致；</li>
     *   <li><b>投影</b>：标准 OpenGL 透视矩阵，{@code f = 1 / tan(fov/2)}，近远平面 1 / 3000；</li>
     *   <li><b>视口</b>：把裁剪空间的 [-1,1] 映射到画布的 [0,W]×[0,H]。
     *       y 分量取负是因为裁剪空间 y 朝上、画布 y 朝下。</li>
     * </ul>
     * 只压一层 save 而不是两层：Skia 只有一个 canvas 变换，没有「投影矩阵栈」这回事。
     */
    private void setupProjectionTransformation() {
        double width = RenderSystem.getWidth();
        double height = RenderSystem.getHeight();
        double aspectRatio = width / height;

        api.getGLStateManager().pushMatrix();

        float near = 1.0f;
        float far = 3000.0f;
        float f = (float) FOCAL_LENGTH;
        float a = (float) ((far + near) / (near - far));
        float b = (float) (2.0 * far * near / (near - far));

        float halfW = (float) (width * 0.5);
        float halfH = (float) (height * 0.5);

        // 视口 · 投影，一次乘好（行主序）。第四行是透视除法项。
        io.github.humbleui.skija.Matrix44 viewportTimesProjection = new io.github.humbleui.skija.Matrix44(
                halfW * (float) (f / aspectRatio), 0f, -halfW, 0f,
                0f, -halfH * f, -halfH, 0f,
                0f, 0f, a, b,
                0f, 0f, -1f, 0f);
        SkijaGfx.concat(viewportTimesProjection);

        // 视图：沿 z 推远，再把 y 翻过来（世界坐标 y 朝上）。
        SkijaGfx.concat(new io.github.humbleui.skija.Matrix44(
                1f, 0f, 0f, 0f,
                0f, -1f, 0f, 0f,
                0f, 0f, 1f, -200f,
                0f, 0f, 0f, 1f));
    }

    public void stopProjectionTransformation() {
        api.getGLStateManager().popMatrix();
    }

    private static final double COVER_SIZE = 96;
    private static final double COVER_STRIDE = COVER_SIZE * 0.5 + 24;
    private int index;
    private final UniformRows trackRows = new UniformRows();
    private double scrollOffset;


    @Override
    @SneakyThrows
    public void drawScreen(int mouseX, int mouseY) {

        // 响应式布局：与 NCMScreen 一致，GuiScreen 打开期间每帧刷新 ScaledResolution，
        // 避免窗口 resize / GUI Scale 变化后 getWidth()/getHeight() 停留在旧值。
        RenderSystem.refreshResolution();

        // 与 NCMScreen 一样，这层整屏淡入淡出的速度跟随用户配置；覆盖层内部的动画不受影响。
        alpha = Interpolations.interpolate(alpha, closing ? .0f : 1f,
                0.2f * HudConfig.playerFadeSpeed);

        if (alpha <= 0.05)
            return;

        if (lmbPressed && !Mouse.isButtonDown(0)) lmbPressed = false;

        Rect.draw(0, 0, RenderSystem.getWidth(), RenderSystem.getHeight(), RGBA.color(0, 0, 0, alpha * 0.5f));

        if (albums.isEmpty())
            return;

        textBox.setPosition(8, 8);
        // 搜索框按原 UI 比例缩小：字号 pf40bold(40px) → pf18bold(18px)，框高 34 → 24。
        // 原 40px 字号对 34px 高的搜索框严重偏大，占位文本向右溢出并遮挡封面。
        textBox.width = 220;
        textBox.height = 24;
        textBox.setFontRenderer(FontManager.pf18bold);
        textBox.setTextColor(-1);
        textBox.setDisabledTextColour(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
        textBox.setPlaceholder("Search (Ctrl + F)");
        textBox.drawTextBox(mouseX, mouseY);
        if (renderList.isEmpty() || RenderSystem.getWidth() <= 0 || RenderSystem.getHeight() <= 0) return;

        scrollOffset = Interpolations.interpolate(scrollOffset, index * COVER_STRIDE, 0.2f);
        int dWheel = Mouse.getDWheel();
        if (dWheel != 0 && !selectedAlbum().flipped) {
            int amount = Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) ? 5 : 1;
            index += dWheel > 0 ? -amount : amount;
            index = Math.max(0, Math.min(renderList.size() - 1, index));
        }

        // 只访问可见的两侧，保持由远到近、中心最后绘制的遮挡顺序。
        setupProjectionTransformation();
        try {
            int first = Math.max(0, index - VISIBLE_NEIGHBORS);
            int last = Math.min(renderList.size() - 1, index + VISIBLE_NEIGHBORS);
            for (int i = first; i < index; i++) drawCover(i, true, mouseX, mouseY, dWheel);
            for (int i = last; i >= index; i--) drawCover(i, false, mouseX, mouseY, dWheel);
        } finally {
            stopProjectionTransformation();
        }
        // 中心封面最后绘制，标题直接使用还原后的屏幕坐标。
        double titleY = (0.5 + (COVER_SIZE - PANE_HEIGHT * 0.225) / PANE_HEIGHT) * RenderSystem.getHeight();
        FontManager.pf50bold.drawCenteredStringWithShadow(renderList.get(index).getName(),
                RenderSystem.getWidth() * 0.5, titleY, -1);
    }

    private AlbumRenderingData selectedAlbum() {
        return albumRenderingData.computeIfAbsent(renderList.get(index), ignored -> new AlbumRenderingData());
    }

    private void drawCover(int i, boolean left, int mouseX, int mouseY, int dWheel) {
        double offsetX = -COVER_SIZE * 0.5 + i * COVER_STRIDE - scrollOffset;
        renderCoverImage(renderList.get(i), offsetX, COVER_SIZE, 45f, i, left, mouseX, mouseY, dWheel);
    }

    private void renderCoverImage(Album al, double offsetX, double coverSize, float rotDegTarget, int i, boolean left, double mouseX, double mouseY, int dWheel) {

        TextureManager textureManager = TextureManager.getInstance();

        ITextureObject texture = textureManager.getTexture(al.getCoverLocation());

        AlbumRenderingData renderingData = albumRenderingData.computeIfAbsent(al, k -> new AlbumRenderingData());

        if (texture == null && !renderingData.coverLoaded) {
            renderingData.coverLoaded = true;
            int cSize = 512;
            Textures.downloadTextureAndLoadAsync(al.getPicUrl() + "?param=" + cSize + "y" + cSize, al.getCoverLocation());
        }

        double aspectRatio = RenderSystem.getWidth() / RenderSystem.getHeight();
        double paneWidth = PANE_HEIGHT * aspectRatio;
        mouseX = mouseX / RenderSystem.getWidth() * paneWidth - paneWidth * 0.5;
        mouseY = mouseY / RenderSystem.getHeight() * PANE_HEIGHT - PANE_HEIGHT * 0.5;

        double fontScale = (1 / aspectRatio) * 0.618;

        api.getGLStateManager().pushMatrix();
        try {
            api.getGLStateManager().translate(offsetX + coverSize * 0.5, coverSize * 0.5, 0);
            if (index != i) {
                renderingData.rotateDeg = Interpolations.interpolate(renderingData.rotateDeg, rotDegTarget * (left ? 1 : -1), 0.2f);
                renderingData.scale = Interpolations.interpolate(renderingData.scale, 0.75, 0.2f);
                renderingData.flipped = false;
            } else {
                renderingData.rotateDeg = Interpolations.interpolate(renderingData.rotateDeg, renderingData.flipped ? -180 : 0, renderingData.flipped ? 0.1f : 0.2f);
                renderingData.scale = Interpolations.interpolate(renderingData.scale, 1.0, 0.2f);
            }

            // 旋转
            api.getGLStateManager().rotate(renderingData.rotateDeg, 0, 1, 0);
            api.getGLStateManager().translate(-(offsetX + coverSize * 0.5), -coverSize * 0.5, 0);

            // 缩放
            api.getGLStateManager().translate(offsetX + coverSize * 0.5, 0, 0);
            api.getGLStateManager().scale(renderingData.scale, renderingData.scale, 1);
            api.getGLStateManager().translate(-(offsetX + coverSize * 0.5), 0, 0);

            Rect.draw(offsetX, -coverSize * 0.5f, coverSize, coverSize, RGBA.color(128, 128, 128, 128));

            if (texture != null) {
                api.getGLStateManager().bindTexture(texture.getGlTextureId());
                texture.linearFilter();
                Image.draw(offsetX, -coverSize * 0.5, coverSize, coverSize, Image.Type.Normal);

                // reflection：上下翻转的封面副本，从上到下渐隐。
                // 旧实现是一个专门的着色器（vf_fadeout.frag），它的两个参数分别是
                // 渐隐长度占比与起始不透明度。Skia 下用「上下翻转的 uv + 竖向 alpha 渐变」表达，
                // 渐隐改成铺满整个高度（旧值 0.5 是渐隐到一半就全透明），
                // 观感上倒影的下缘同样看不见，差别在中段稍亮一点。
                SkijaImages.drawTexturedVerticalFade(offsetX, coverSize * 0.5, coverSize, coverSize,
                        0, 1, 1, 0, texture.getGlTextureId(), true, 0.85f, 0f);

                if (renderingData.flipped || (renderingData.rotateDeg < -5 && index == i)) {
                    drawAlbumBack(al, renderingData, offsetX, coverSize, fontScale, mouseX, mouseY, dWheel);
                }
            }
        } finally {
            api.getGLStateManager().popMatrix();
        }

        if (index == i && Mouse.isButtonDown(0) && !lmbPressed && clickResistTimer.isDelayed(250)) {
            renderingData.flipped = RenderSystem.isHovered(mouseX, mouseY, offsetX, -coverSize * 0.5,
                    coverSize, coverSize);
            lmbPressed = true;
        }
    }

    private void drawAlbumBack(Album album, AlbumRenderingData state, double x, double size,
                               double fontScale, double mouseX, double mouseY, int wheel) {
        double y = -size * 0.5;
        api.getGLStateManager().translate(x + size * 0.5, size * 0.5, 0);
        api.getGLStateManager().rotate(-180, 0, 1, 0);
        api.getGLStateManager().translate(-(x + size * 0.5), -size * 0.5, 0);

        Image.drawLinearFlippedX(album.getCoverLocation(), x, y, size, size, Image.Type.Normal);
        Rect.draw(x, y, size, size, RGBA.color(0, 0, 0, 200));
        double icon = 16;
        Image.draw(x + size - icon - 1, y + 1, icon, icon, Image.Type.Normal);
        CFontRenderer title = FontManager.pf28bold;
        title.drawString(title.trim(album.getName(), (size - icon - 4) / fontScale),
                x + 2, y + 2, fontScale, -1);

        double left = x + 2, top = y + icon + 4;
        double width = size - 4, height = size - icon - 6;
        boolean inside = RenderSystem.isHovered(mouseX, mouseY, left, top, width, height);
        StencilClipManager.beginClip(() -> Rect.draw(left, top, width, height, -1));
        try {
            Rect.draw(left, top, width, height, RGBA.color(255, 255, 255, 20));
            List<Music> tracks = albums.songs(album);
            double rowHeight = title.getHeight() * fontScale + 4;
            updateScroll(state, inside ? wheel : 0, Math.max(0, tracks.size() * rowHeight - height));
            // 只排版裁剪区内的曲目，保留上下两端可能露出的半行。
            trackRows.update(tracks.size(), state.scrollOffset, height, rowHeight, 0, 0);
            for (int row = trackRows.first(); row < trackRows.end(); row++) {
                double rowY = top + row * rowHeight - state.scrollOffset;
                boolean hovered = inside && RenderSystem.isHovered(mouseX, mouseY, left, rowY, width, rowHeight);
                drawTrackRow(tracks.get(row), row, left, rowY, width, rowHeight, fontScale, hovered);
                if (hovered && !lmbPressed && state.flipped && state.rotateDeg < -145 && Mouse.isButtonDown(0)) {
                    lmbPressed = true;
                    CloudMusic.play(tracks, row);
                }
            }
        } finally {
            StencilClipManager.endClip();
        }
    }

    private static void updateScroll(AlbumRenderingData state, int wheel, double limit) {
        if (wheel != 0) {
            double step = Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) ? 10 : 5;
            state.scrollTarget += wheel > 0 ? -step : step;
        }
        // 保持用户刚滚到的位置，只有实际偏移追随目标，目标本身不向首行回弹。
        state.scrollTarget = Math.max(0, Math.min(limit, state.scrollTarget));
        state.scrollOffset = Interpolations.interpolate(state.scrollOffset, state.scrollTarget, 1f);
    }

    private void drawTrackRow(Music music, int row, double x, double y, double width, double height,
                              double fontScale, boolean hovered) {
        if ((row & 1) != 0) Rect.draw(x, y, width, height, RGBA.color(0, 0, 0, 60));
        CFontRenderer font = FontManager.pf18;
        double baseline = y + (height - font.getHeight() * fontScale) * 0.5;
        font.drawString((row + 1) + ".", x + 2, baseline, fontScale, -1);
        font.drawString(font.trim(music.getName(), 58 / fontScale), x + 16, baseline, fontScale, -1);
        long seconds = music.getDuration() / 1000;
        long min = seconds / 60, sec = seconds % 60;
        String duration = (min < 10 ? "0" : "") + min + ":" + (sec < 10 ? "0" : "") + sec;
        font.drawString(duration, x + 78, baseline, fontScale, -1);

        MusicRenderingData state = musicRenderingData.computeIfAbsent(music, ignored -> new MusicRenderingData());
        if (state.hoverAlpha > 0.05f) Rect.draw(x, y, width, height, RGBA.color(1, 1, 1, state.hoverAlpha));
        state.hoverAlpha = Interpolations.interpolate(state.hoverAlpha, hovered ? 0.2f : 0.0f, 0.2f);
    }

    @Override
    public void mouseClicked(int mouseX, int mouseY, int button) {
        this.textBox.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void keyTyped(char typedChar, int keyCode) {

        if (keyCode == Keyboard.KEY_ESCAPE) {

            if (!renderList.isEmpty() && selectedAlbum().flipped) {
                selectedAlbum().flipped = false;
                return;
            }

            if (this.textBox.isFocused()) {
                this.textBox.setFocused(false);
                return;
            }

            api.displayScreen(NCMScreen.getInstance());
            return;
        }

        if (keyCode == Keyboard.KEY_LEFT && !textBox.isFocused()) {

            if (index > 0)
                index --;

            return;
        }

        if (keyCode == Keyboard.KEY_RIGHT && !textBox.isFocused()) {

            if (index < renderList.size() - 1)
                index ++;

            return;
        }

        if (textBox.isFocused()) {
            this.textBox.textboxKeyTyped(typedChar, keyCode);
            return;
        }

        if (KeyboardUtils.isKeyComboCtrl(keyCode, Keyboard.KEY_F)) {
            this.textBox.setFocused(true);
            this.textBox.setCursorPositionEnd();
            this.textBox.setSelectionPos(0);
        }

    }

    public static CoverflowOverlay byPlaylist(PlayList playList) {

        CoverflowOverlay screen = getInstance();

        screen.reloadOnClosed = true;
        screen.loadAlbumData(Collections.singletonList(playList));

        screen.clickResistTimer.reset();

        return screen;
    }

}
