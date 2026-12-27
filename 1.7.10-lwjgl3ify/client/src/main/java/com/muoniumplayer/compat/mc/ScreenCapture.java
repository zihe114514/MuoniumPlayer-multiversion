package com.muoniumplayer.compat.mc;

import com.muoniumplayer.compat.gl.RawGl;
import com.muoniumplayer.compat.lwjgl2.Display;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 1.7.10 抓帧保存为 PNG（供首启引导模糊背景使用）。
 * 直接读取当前主帧缓冲像素并在后台线程编码为 PNG。
 */
public final class ScreenCapture {

    private static final String TAG = "[MuoniumPlayer/ScreenCapture] ";
    private static final AtomicBoolean PENDING = new AtomicBoolean();

    private ScreenCapture() {
    }

    public static final class Frame {
        public final File png;
        public final int width;
        public final int height;

        Frame(File png, int width, int height) {
            this.png = png;
            this.width = width;
            this.height = height;
        }
    }

    public interface Callback {
        void onFrame(Frame frame);
    }

    public static void capture(File pngTarget, Callback callback) {
        if (pngTarget == null || callback == null) {
            return;
        }
        if (!PENDING.compareAndSet(false, true)) {
            return;
        }
        try {
            int width = Display.getWidth();
            int height = Display.getHeight();
            if (width <= 0 || height <= 0) {
                PENDING.set(false);
                callback.onFrame(null);
                return;
            }
            ByteBuffer buf = BufferUtils.createByteBuffer(width * height * 4);
            int prevAlign = RawGl.glGetInteger(GL11.GL_PACK_ALIGNMENT);
            int prevRowLen = RawGl.glGetInteger(GL11.GL_PACK_ROW_LENGTH);
            int prevRows = RawGl.glGetInteger(GL11.GL_PACK_SKIP_ROWS);
            int prevPixels = RawGl.glGetInteger(GL11.GL_PACK_SKIP_PIXELS);
            int prevBuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER_BINDING);
            try {
                RawGl.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, 0);
                RawGl.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
                RawGl.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
                RawGl.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
                RawGl.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
                RawGl.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
            } finally {
                RawGl.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, prevBuffer);
                RawGl.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, prevRows);
                RawGl.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, prevPixels);
                RawGl.glPixelStorei(GL11.GL_PACK_ALIGNMENT, prevAlign);
                RawGl.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, prevRowLen);
            }
            byte[] rgba = new byte[width * height * 4];
            buf.get(rgba);

            Thread worker = new Thread(() -> {
                try {
                    BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
                    int[] pixels = new int[width * height];
                    for (int y = 0; y < height; y++) {
                        int srcRow = (height - 1 - y) * width * 4;
                        int dstRow = y * width;
                        for (int x = 0; x < width; x++) {
                            int i = srcRow + x * 4;
                            int r = rgba[i] & 0xFF;
                            int g = rgba[i + 1] & 0xFF;
                            int b = rgba[i + 2] & 0xFF;
                            pixels[dstRow + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
                        }
                    }
                    img.setRGB(0, 0, width, height, pixels, 0, width);
                    File parent = pngTarget.getParentFile();
                    if (parent != null) {
                        parent.mkdirs();
                    }
                    ImageIO.write(img, "png", pngTarget);
                    callback.onFrame(new Frame(pngTarget, width, height));
                } catch (Throwable t) {
                    System.err.println(TAG + "保存抓帧 PNG 失败: " + t);
                    callback.onFrame(null);
                } finally {
                    PENDING.set(false);
                }
            }, "Muonium-ScreenCapture");
            worker.setDaemon(true);
            worker.start();
        } catch (Throwable t) {
            PENDING.set(false);
            System.err.println(TAG + "抓帧失败: " + t);
            callback.onFrame(null);
        }
    }

    public static void release(File png) {
        if (png != null && png.isFile()) {
            try {
                java.nio.file.Files.deleteIfExists(png.toPath());
            } catch (Throwable ignored) {
            }
        }
    }
}
