package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import com.muoniumplayer.compat.vulkan.SkijaVulkanLayer;
import com.muoniumplayer.compat.vulkan.VulkanLyricCanvas;
import com.muoniumplayer.render.skija.SkijaImages;
import com.muoniumplayer.render.skija.SkijaTrailRenderer;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/** 图集页由 LyricTexture 持有。上传单格时保留页内偏移和 RGBA 字节顺序。 */
final class LyricGlyphAtlasBridge implements LyricGlyphAtlas.Host {

    static final LyricGlyphAtlasBridge INSTANCE = new LyricGlyphAtlasBridge();

    private static final String RL_PREFIX = "worldlyrics_glyph_page_";
    private static int rlCounter;

    private LyricGlyphAtlasBridge() {
    }

    @Override
    public Object createPage(int width, int height) {
        com.muoniumplayer.render.skija.SkijaHost.markOffscreenStateDirty();
        PageTexture texture = new PageTexture(width, height);
        // 注册键在创建时分配；TextureManager 只当查找表，内容我们自管。
        Identifier rl = Identifier.fromNamespaceAndPath("muoniumplayer",
                "dynamic/" + RL_PREFIX + (rlCounter++));
        LyricTexture.register(rl, texture);
        return new PageHandle(rl, texture);
    }

    @Override
    public void uploadCell(Object page, int x, int y, int w, int h, int[] pixelsArgb) {
        if (page instanceof PageHandle) {
            com.muoniumplayer.render.skija.SkijaHost.markOffscreenStateDirty();
            ((PageHandle) page).texture.uploadSub(x, y, w, h, pixelsArgb);
        }
    }

    @Override
    public boolean supportsInkTint() { return true; }

    @Override
    public boolean supportsGpuGlow() {
        return GpuTextGlow.enabled() && RenderSystem.isOnRenderThread()
                && (SkijaImages.usesRasterTextures() ? SkijaVulkanLayer.lyricsReady() : SkijaTrailRenderer.available());
    }

    @Override
    public boolean drawGpuGlow(Object page, int x, int y, GpuTextGlow glow) {
        return page instanceof PageHandle handle && renderGlow(handle.texture, x, y, glow);
    }

    // GPU cells are regenerated on page eviction and font changes. The CPU page mirror
    // is used only for raster uploads; never upload it over a page containing GPU cells.
    static boolean renderGlow(LyricTexture target, int x, int y, GpuTextGlow glow) {
        try {
            var texture = target.getTexture();
            if (SkijaImages.usesRasterTextures()) return VulkanLyricCanvas.renderGlow(glow, texture, x, y);
            int glId = ((com.muoniumplayer.mixin.GlTextureAccessor) texture).muonium$glId();
            return SkijaTrailRenderer.renderGlow(glow, glId, x, y, texture.getWidth(0), texture.getHeight(0));
        } catch (RuntimeException | LinkageError failure) {
            GpuTextGlow.disable(failure);
            return false;
        }
    }

    @Override
    public void deletePage(Object page) {
        if (!(page instanceof PageHandle)) return;
        // 防线：invalidateAll 是共享层公共 API，若未来从非渲染线程调用，
        // CPU 侧 NativeImage 会被当场释放而渲染线程可能正握着它 upload ——
        // 分流到渲染线程执行。
        if (!RenderSystem.isOnRenderThread()) {
            // 26.x 无 recordRenderCall（javap 核对），渲染线程投递口是 queueFencedTask。
            RenderSystem.queueFencedTask(() ->
                    LyricTexture.release(((PageHandle) page).rl));
            return;
        }
        if (page instanceof PageHandle) {
            // 外部纹理由 LyricTexture.release 撤销注册并释放。
            com.muoniumplayer.render.skija.SkijaHost.markOffscreenStateDirty();
            LyricTexture.release(((PageHandle) page).rl);
        }
    }

    /**
     * 把一格 ARGB 像素写进一张 RGBA 页（整页 CPU 镜像，或格大小的暂存图）。
     *
     * <p>{@link NativeImage} 的内存序是每像素 R、G、B、A 四个字节，小端读成整型就是
     * {@code (a&lt;&lt;24)|(b&lt;&lt;16)|(g&lt;&lt;8)|r}（{@code setPixelABGR} 吃的那个字）。
     * 不能把 ARGB 整型原样写进它的内存 —— 那样红蓝互换。</p>
     */
    static void writePagePixels(NativeImage image, int x, int y, int w, int h, int[] pixelsArgb) {
        long pixelCount = (long) w * h;
        if (image == null || image.format() != NativeImage.Format.RGBA || pixelsArgb == null
                || x < 0 || y < 0 || w <= 0 || h <= 0
                || x > image.getWidth() - w || y > image.getHeight() - h
                || pixelCount > pixelsArgb.length) {
            throw new IllegalArgumentException("Invalid glyph atlas cell: " + w + "x" + h);
        }
        for (int row = 0; row < h; row++) {
            int src = row * w;
            int pageY = y + row;
            for (int col = 0; col < w; col++) {
                int argb = pixelsArgb[src + col];
                image.setPixelABGR(x + col, pageY,
                        (argb & 0xFF00FF00) | ((argb & 0xFF) << 16) | ((argb >>> 16) & 0xFF));
            }
        }
    }

    /** 图集侧拿到的页句柄：TextureManager 寻址路径 + 纹理对象。 */
    static final class PageHandle {
        final Identifier rl;
        final PageTexture texture;

        PageHandle(Identifier rl, PageTexture texture) {
            this.rl = rl;
            this.texture = texture;
        }

        Identifier resourceLocation() {
            return rl;
        }
    }

    /**
     * 一页 = RGBA8 动态纹理（构造器完成 GpuDevice.createTexture 整页分配）、
     * 强制 LINEAR 采样 + CLAMP_TO_EDGE、单级分配（无 mip 链）。
     *
     * <p><b>mip 跳过说明（2026-10-25 画质轮同步）</b>：1.21.1/1.20.1/1.21.11 树
     * 的字形页走安全三线性 mip（texImage2D 型可变存储，glGenerateMipmap 可扩级）；
     * 26.x 的 {@code GpuDevice.createTexture} 是 texStorage 型单级不可变存储
     * （{@code glGenerateMipmap} 不能扩级），只解 {@code GL_TEXTURE_MAX_LEVEL}
     * 会得到不完整采样链（主流驱动返回不透明黑，整页发黑）——所以 26.x
     * <b>不生成、不采样 mip</b>，字形平滑由 5× 超采样 + LINEAR 承担。曾试过三线性，
     * 与特效贴图同期出现发黑，正是这个根因。</p>
     */
    private static final class PageTexture extends LyricTexture {

        PageTexture(int width, int height) {
            super(() -> "muoniumplayer_worldlyrics_glyph_page", new NativeImage(width, height, true));
        }

        /**
         * 把一格 ARGB int 写进页镜像，并按格上传显存。
         *
         * 26.4 由 NativeImage 将 mip、层、目标坐标和自身尺寸转交命令编码器。
         */
        void uploadSub(int x, int y, int w, int h, int[] pixelsArgb) {
            RenderSystem.assertOnRenderThread();
            NativeImage pageImage = this.getPixels();
            if (pageImage == null || this.getTexture() == null) return;
            LyricGlyphAtlasBridge.writePagePixels(pageImage, x, y, w, h, pixelsArgb);
            try (NativeImage cell = new NativeImage(w, h, true)) {
                LyricGlyphAtlasBridge.writePagePixels(cell, 0, 0, w, h, pixelsArgb);
                cell.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), this.getTexture(), 0, 0, x, y);
            }
        }
    }
}
