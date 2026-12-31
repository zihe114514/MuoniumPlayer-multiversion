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
import com.muoniumplayer.compat.d3d12.DxGpu;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * {@link LyricGlyphAtlas.Host} 的 26.3 实现 —— 字形图集页 = 一个注册进
 * TextureManager 的 {@link DynamicTexture}。
 *
 * <h2>与 1.21.1 的 API 差异（javap 核对 minecraft-merged-deobf-26.3.jar）</h2>
 * <ul>
 *   <li>{@code ResourceLocation} 改名 {@code Identifier}（{@code fromNamespaceAndPath} 仍在）；</li>
 *   <li>{@code AbstractTexture} 不再有 {@code setFilter/load}：过滤改由
 *       {@code GpuSampler} 承载（GpuTexture/View/Sampler 换到了
 *       {@code com.mojang.renderpearl.api.textures}，字段语义不变）。{@code DynamicTexture(
 *       String,int,int,boolean)} 构造时 {@code createTexture} 落
 *       {@code GpuDevice.createTexture}（USAGE 含 COPY_DST，完整整页分配）+
 *       {@code createTextureView} + sampler = {@code SamplerCache.getRepeat(NEAREST)}；</li>
 *   <li>{@code NativeImage} 的 9 参 {@code upload}（1.21.1 的子矩形上传口）已删除；
 *       26.x 的上传统一走 {@code CommandEncoder.writeToTexture(GpuTexture, NativeImage,
 *       mip, depthLayer, x, y)} 子矩形重载 —— 显存拷贝由驱动层完成，
 *       <b>不经过 glTexSubImage2D、不读当前纹理绑定</b>，也就不需要 1.21.1
 *       那句「上传前 bind 回自己」。</li>
 * </ul>
 *
 * <h2>注册与寻址</h2>
 * <p>绘制走 {@code RenderTypes.textSeeThrough(rl)}。javap 其 RenderSetup：2 参
 * {@code withTexture("Sampler0", rl)} 的 sampler supplier 恒为 null，
 * {@code RenderSetup.prepareTextures} 对 null 回退 {@code AbstractTexture.getSampler()}
 * —— 所以<b>过滤完全由纹理对象自己的 sampler 决定</b>：重写
 * {@link PageTexture#getSampler()} 返回 LINEAR（CLAMP_TO_EDGE）的缓存采样器，
 * 绑定路径既不会重设也无处可设 NEAREST（1.21.1 的 setFilter 拦截在 26.x 没有对应物，
 * 这是唯一也足够的强制 LINEAR 点。曾试过三线性 mip，与特效贴图同期出现渲染发黑，
 * 已回退）。纹理查找经
 * {@code TextureManager.getTexture(rl)}（prepareTextures 字节码直调）——
 * 不注册就回退缺失纹理（品红）。页创建时 {@code register(rl, texture)}、
 * 删除时 {@code release(rl)}（内部 safeClose → close：关 NativeImage +
 * {@code GpuTexture.close} + view.close，不要再手动 close 一次）。</p>
 *
 * <h2>像素写入</h2>
 * <p>ARGB 只在格大小的 NativeImage 中转成 RGBA 一次，CPU 页镜像按行复制。
 * 上传仍使用 NativeImage 重载，目标位置为格子的 (x,y)。
 * 全部方法只在世界渲染事件（渲染线程）里被图集调用。</p>
 */
final class LyricGlyphAtlasBridge implements LyricGlyphAtlas.Host {

    static final LyricGlyphAtlasBridge INSTANCE = new LyricGlyphAtlasBridge();

    static com.mojang.renderpearl.api.textures.GpuTextureView view(Object page) {
        return ((PageHandle) page).texture.getTextureView();
    }

    static int glTexture(Object page) {
        var texture = ((PageHandle) page).texture.getTexture();
        return ((com.mojang.renderpearl.backend.opengl.GlTexture) texture).glId();
    }

    private static final String RL_PREFIX = "worldlyrics_glyph_page_";
    private static int rlCounter;

    private LyricGlyphAtlasBridge() {
    }

    @Override
    public Object createPage(int width, int height) {
        com.muoniumplayer.render.skija.SkijaHost.markOffscreenStateDirty();
        PageTexture texture = new PageTexture(width, height);
        // 注册键在创建时分配；TextureManager 只当查找表，内容我们自管。
        // register(String, DynamicTexture) 的自增前缀路径不收外部 Identifier，用 (Identifier, AbstractTexture) 重载。
        Identifier rl = Identifier.fromNamespaceAndPath("muoniumplayer",
                "dynamic/" + RL_PREFIX + (rlCounter++));
        Minecraft.getInstance().getTextureManager().register(rl, texture);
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

    // writePagePixels 在返回前已写完独立的 NativeImage 和页镜像。
    @Override
    public boolean acceptsBorrowedPixels() { return true; }

    @Override
    public boolean supportsGpuGlow() {
        return GpuTextGlow.enabled() && RenderSystem.isOnRenderThread()
                && (SkijaImages.usesRasterTextures() ? SkijaVulkanLayer.lyricsReady() : SkijaTrailRenderer.available());
    }

    @Override
    public boolean drawGpuGlow(Object page, int x, int y, GpuTextGlow glow) {
        if (!(page instanceof PageHandle handle)) return false;
        handle.texture.changing();
        return renderGlow(handle.texture, x, y, glow);
    }

    // GPU cells are regenerated on page eviction and font changes. The CPU page mirror
    // is used only for raster uploads; never upload it over a page containing GPU cells.
    static boolean renderGlow(AbstractTexture target, int x, int y, GpuTextGlow glow) {
        try {
            var texture = target.getTexture();
            if (SkijaImages.usesRasterTextures()) return VulkanLyricCanvas.renderGlow(glow, texture, x, y);
            int glId = ((com.mojang.renderpearl.backend.opengl.GlTexture) texture).glId();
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
                    Minecraft.getInstance().getTextureManager().release(((PageHandle) page).rl));
            return;
        }
        if (page instanceof PageHandle) {
            // release 内部 safeClose → DynamicTexture.close()（关 NativeImage + 释放
            // GpuTexture/View），这里不要再 close 一次——NativeImage 的释放不是幂等的。
            com.muoniumplayer.render.skija.SkijaHost.markOffscreenStateDirty();
            Minecraft.getInstance().getTextureManager().release(((PageHandle) page).rl);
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

    static DxGpu.PageVersion dxVersion(AbstractTexture texture) {
        if (!(texture instanceof PageTexture page)) return null;
        if (page.version == null) page.version = new DxGpu.PageVersion();
        return page.version;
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
    private static final class PageTexture extends DynamicTexture {
        private DxGpu.PageVersion version;

        void changing() {
            if (version != null) version.changed();
        }

        @Override public void upload() {
            changing();
            super.upload();
        }

        @Override public void close() {
            changing();
            super.close();
        }

        PageTexture(int width, int height) {
            // (String, int, int, boolean) 构造：内部 NativeImage(w,h,true) +
            // createTexture(label)（GpuDevice.createTexture 整页分配）+ NEAREST repeat 采样器。
            // 采样器马上被 getSampler() 覆盖成 LINEAR（见下）。
            super("muoniumplayer_worldlyrics_glyph_page", width, height, true);
        }

        /**
         * textSeeThrough 的绑定路径（RenderSetup.prepareTextures）对 2 参 withTexture
         * 的 null sampler 回退到本方法 —— 1.21.1 时代「shard 每次 bind 都经 setFilter」
         * 的强制点在 26.x 换成这一处：无论谁取这个纹理，拿到的都是 LINEAR。
         * 曾试过三线性 mip（两参 getClampToEdge + 放开 MAX_LEVEL/MAX_LOD +
         * glGenerateMipmap），与特效贴图同期出现渲染发黑，一并回退已验证的纯 LINEAR。
         */
        @Override
        public com.mojang.renderpearl.api.textures.GpuSampler getSampler() {
            return RenderSystem.getSamplerCache().getClampToEdge(
                    com.mojang.renderpearl.api.textures.FilterMode.LINEAR);
        }

        /**
         * 把一格 ARGB int 写进页镜像，并按格上传显存。
         *
         * <p>上传走 26.x 的子矩形重载 {@code writeToTexture(GpuTexture, NativeImage,
         * mip, depthLayer, x, y)}：越界校验用的是 image 自己的宽高，所以每格切一张恰好
         * w×h 的暂存图（javap 核对 26.3：{@code FrontendCommandEncoder} 最后把
         * {@code image.getPixelBytes()} 原样交给字节缓冲重载，行距 = image 宽）。</p>
         *
         * <p><b>不要为了省掉这张暂存图改成直接上传字节缓冲</b>（2026-12-11 的回归）：
         * 字节缓冲重载的参数是 {@code (mip, depthOrLayer, destX, destY, width, height)}，
         * 当时把目标坐标写成了 (0,0)，所有字被写进图集左上角；像素又按 ARGB 小端整型写入，
         * 内存成了 B,G,R,A —— 26.3 上 3D 歌词文字整体消失、只剩拖尾。暂存图完全覆盖后才交给编码器。</p>
         */
        void uploadSub(int x, int y, int w, int h, int[] pixelsArgb) {
            RenderSystem.assertOnRenderThread();
            NativeImage pageImage = this.getPixels();
            if (pageImage == null || this.getTexture() == null) return;
            changing();
            try (NativeImage cell = new NativeImage(w, h, false)) {
                writePagePixels(pageImage, cell, x, y, pixelsArgb);
                RenderSystem.getDevice().createCommandEncoder()
                        .writeToTexture(this.getTexture(), cell, 0, 0, x, y);
            }
        }
    }
}
