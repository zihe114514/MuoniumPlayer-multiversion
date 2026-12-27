package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.muoniumplayer.core.lyrics3d.LyricBitmap;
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

    static com.mojang.renderpearl.api.textures.GpuTextureView view(Object page) {
        return ((PageHandle) page).texture.textureView;
    }

    static int glTexture(Object page) {
        var texture = ((PageHandle) page).texture.getTexture();
        return ((com.muoniumplayer.mixin.GlTextureAccessor) texture).muonium$glId();
    }

    @Override public boolean acceptsBorrowedPixels() { return true; }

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
            com.muoniumplayer.render.skija.SkijaHost.prepareGlyphUpload();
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

    /** 只借用本次写入期间的像素视图，不能跨图片关闭或换页缓存。 */
    static void writePagePixels(NativeImage image, NativeImage cell, int x, int y, int[] pixelsArgb) {
        if (image == null || cell == null || pixelsArgb == null || image.isClosed() || cell.isClosed()
                || image.format() != NativeImage.Format.RGBA || cell.format() != NativeImage.Format.RGBA) {
            throw new IllegalArgumentException("Missing or invalid RGBA glyph image");
        }
        LyricBitmap.writeCell(image.getPixelBytes(), image.getWidth(), x, y, cell.getWidth(), cell.getHeight(),
                cell.getPixelBytes(), pixelsArgb);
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
            try (NativeImage cell = new NativeImage(w, h, false)) {
                writePagePixels(pageImage, cell, x, y, pixelsArgb);
                cell.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), this.getTexture(), 0, 0, x, y);
            }
        }
    }
}
