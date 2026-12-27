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
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * {@link LyricGlyphAtlas.Host} 的 26.2 实现 —— 字形图集页 = 一个注册进
 * TextureManager 的 {@link DynamicTexture}。
 *
 * <h2>与 1.21.1 的 API 差异（javap 核对 minecraft-merged-deobf-26.2.jar）</h2>
 * <ul>
 *   <li>{@code ResourceLocation} 改名 {@code Identifier}（{@code fromNamespaceAndPath} 仍在）；</li>
 *   <li>{@code AbstractTexture} 不再有 {@code setFilter/load}：过滤改由
 *       {@code GpuSampler} 承载。{@code DynamicTexture(String,int,int,boolean)} 构造时
 *       {@code createTexture} 落 {@code GpuDevice.createTexture}（USAGE 含 COPY_DST，
 *       完整整页分配，mipLevels 硬编码 1）+ {@code createTextureView} + sampler =
 *       {@code SamplerCache.getRepeat(NEAREST)}；页纹理由
 *       {@link WorldBillboard.MipDynamicTexture}
 *       基座换成 LINEAR + CLAMP_TO_EDGE 采样器（1.21.1 的 setFilter(true,false)
 *       等价物，见该类 javadoc；曾做过带 mip 链的三线性版，与特效贴图同期出现
 *       渲染发黑，已随基座一并退化回单级 LINEAR）；</li>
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
 * 这是唯一也足够的强制 LINEAR 点）。纹理查找经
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

    static com.mojang.blaze3d.textures.GpuTextureView view(Object page) {
        return ((PageHandle) page).texture.getTextureView();
    }

    static int glTexture(Object page) {
        var texture = ((PageHandle) page).texture.getTexture();
        return ((com.mojang.blaze3d.opengl.GlTexture) texture).glId();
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
    static boolean renderGlow(AbstractTexture target, int x, int y, GpuTextGlow glow) {
        try {
            var texture = target.getTexture();
            if (SkijaImages.usesRasterTextures()) return VulkanLyricCanvas.renderGlow(glow, texture, x, y);
            int glId = ((com.mojang.blaze3d.opengl.GlTexture) texture).glId();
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

    /**
     * 一页 = RGBA8 动态纹理（构造器完成 GpuDevice.createTexture 整页分配）、
     * 采样器强制 LINEAR + CLAMP_TO_EDGE。继承 {@link WorldBillboard.MipDynamicTexture}：
     * 单级分配 + 强制 LINEAR 采样器 —— 5× 超采样的字形靠纹理放大 5× 后的
     * LINEAR 采样保平滑。
     *
     * <p><b>mip 跳过说明（2026-10-25 画质轮同步）</b>：1.21.1/1.20.1/1.21.11 树
     * 的字形页走安全三线性 mip（texImage2D 型可变存储，glGenerateMipmap 可扩级）；
     * 26.x 的 {@code GpuDevice.createTexture} 是 texStorage 型单级不可变存储
     * （{@code glGenerateMipmap} 不能扩级），只解 {@code GL_TEXTURE_MAX_LEVEL}
     * 会得到不完整采样链（主流驱动返回不透明黑，整页发黑）——所以 26.x
     * <b>不生成、不采样 mip</b>，字形平滑由 5× 超采样 + LINEAR 承担。曾试过
     * 三线性，与特效贴图同期整块发黑，正是这个根因。</p>
     */
    private static final class PageTexture extends WorldBillboard.MipDynamicTexture {

        PageTexture(int width, int height) {
            // (String, int, int, boolean) 构造：内部 NativeImage(w,h,true) +
            // createTexture(label)（GpuDevice.createTexture 整页分配，mipLevels=1
            // 单级）+ NEAREST repeat 采样器；基类把采样器换成 LINEAR + CLAMP_TO_EDGE
            // （见 MipDynamicTexture）。
            super("muoniumplayer_worldlyrics_glyph_page", width, height, true);
        }

        /** 把一格 ARGB int 写进暂存 NativeImage（恰好 w×h）并按格上传显存。 */
        void uploadSub(int x, int y, int w, int h, int[] pixelsArgb) {
            RenderSystem.assertOnRenderThread();
            NativeImage pageImage = this.getPixels();
            if (pageImage == null || this.getTexture() == null) return;
            // 该重载按整张暂存图上传。每个像素都由 writePagePixels 覆盖。
            try (NativeImage cell = new NativeImage(w, h, false)) {
                writePagePixels(pageImage, cell, x, y, pixelsArgb);
                RenderSystem.getDevice().createCommandEncoder()
                        .writeToTexture(this.getTexture(), cell, 0, 0, x, y);
            }
        }
    }
}
