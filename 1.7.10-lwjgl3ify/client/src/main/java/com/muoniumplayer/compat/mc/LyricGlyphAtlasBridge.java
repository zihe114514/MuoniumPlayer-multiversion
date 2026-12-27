package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 1.7.10 {@link LyricGlyphAtlas.Host} 实现：
 * 使用标准 OpenGL 2D RGBA8 纹理承载 Skija 超采样字形与发光图集，
 * 所有 GL 调用走常规 {@code org.lwjgl.opengl.GL11}，与 Angelica {@code GLStateManager} 完全同步。
 */
final class LyricGlyphAtlasBridge implements com.muoniumplayer.render.skija.GlLyricBatch.Atlas {

    static final LyricGlyphAtlasBridge INSTANCE = new LyricGlyphAtlasBridge();

    @Override public int texture(Object page) { return ((PageHandle) page).texId; }

    private static final Queue<Integer> PENDING_DELETES = new ConcurrentLinkedQueue<>();
    private static ByteBuffer uploadScratch;

    private LyricGlyphAtlasBridge() {
    }

    static void drainPendingDeletes() {
        Integer texId;
        while ((texId = PENDING_DELETES.poll()) != null) {
            if (texId > 0) {
                try {
                    GL11.glDeleteTextures(texId);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public Object createPage(int width, int height) {
        drainPendingDeletes();
        int texId = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
        resetUnpack();
        ByteBuffer empty = BufferUtils.createByteBuffer(width * height * 4);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, empty);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        int mipTop = setupMipChain(width, height);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER,
                mipTop > 0 ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        return new PageHandle(texId, width, height, mipTop);
    }

    @Override
    public void uploadCell(Object page, int x, int y, int w, int h, int[] pixelsArgb) {
        if (!(page instanceof PageHandle) || pixelsArgb == null || w <= 0 || h <= 0) {
            return;
        }
        PageHandle handle = (PageHandle) page;
        int needed = w * h * 4;
        ByteBuffer buf = ensureScratch(needed);
        buf.clear();
        int count = w * h;
        for (int i = 0; i < count; i++) {
            int argb = pixelsArgb[i];
            buf.put((byte) ((argb >>> 16) & 0xFF));
            buf.put((byte) ((argb >>> 8) & 0xFF));
            buf.put((byte) (argb & 0xFF));
            buf.put((byte) ((argb >>> 24) & 0xFF));
        }
        buf.flip();

        GL11.glBindTexture(GL11.GL_TEXTURE_2D, handle.texId);
        resetUnpack();
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x, y, w, h,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
        if (handle.mipTop > 0) {
            try {
                GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void deletePage(Object page) {
        if (!(page instanceof PageHandle)) {
            return;
        }
        int texId = ((PageHandle) page).texId;
        if (texId <= 0) {
            return;
        }
        if (MuoniumPlayerExtension.isCallingFromMainThread()) {
            try {
                GL11.glDeleteTextures(texId);
            } catch (Throwable ignored) {
            }
        } else {
            PENDING_DELETES.add(texId);
        }
    }

    static void resetUnpack() {
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
    }

    static ByteBuffer ensureScratch(int bytes) {
        if (uploadScratch == null || uploadScratch.capacity() < bytes) {
            uploadScratch = BufferUtils.createByteBuffer(Math.max(bytes, 64 * 1024));
        }
        return uploadScratch;
    }

    static int setupMipChain(int width, int height) {
        try {
            int top = 31 - Integer.numberOfLeadingZeros(Math.min(width, height));
            if (top < 1) return -1;
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, top);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MIN_LOD, 0);
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD, (float) top);
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            int tailW = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, top, GL11.GL_TEXTURE_WIDTH);
            int err = GL11.glGetError();
            if (err != 0 || tailW != Math.max(1, width >> top)) {
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
                GL11.glTexParameterf(GL11.GL_TEXTURE_2D, GL13.GL_TEXTURE_MAX_LOD, 0f);
                return -1;
            }
            return top;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    static final class PageHandle {
        final int texId;
        final int width;
        final int height;
        final int mipTop;

        PageHandle(int texId, int width, int height, int mipTop) {
            this.texId = texId;
            this.width = width;
            this.height = height;
            this.mipTop = mipTop;
        }
    }
}
