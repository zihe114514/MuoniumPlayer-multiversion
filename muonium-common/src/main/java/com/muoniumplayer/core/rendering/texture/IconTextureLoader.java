package com.muoniumplayer.core.rendering.texture;

import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.awt.image.BufferedImage;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

/** One pending upload and retry window per location. TextureManager owns the uploaded texture. */
public final class IconTextureLoader {
    private IconTextureLoader() {}

    /** 正在后台解码/上传的图标，防止重复排队。 */
    private static final Set<Location> PENDING_PREWARM = ConcurrentHashMap.newKeySet();
    private static final Map<Location, Long> RETRY_AFTER = new ConcurrentHashMap<>();

    public static void requestLoad(Location icon) {
        if (icon == null) return;
        Long retryAfter = RETRY_AFTER.get(icon);
        if (retryAfter != null && System.nanoTime() < retryAfter) return;
        TextureManager textureManager = TextureManager.getInstance();
        if (textureManager.getTexture(icon) != null || !PENDING_PREWARM.add(icon)) {
            return;
        }
        MultiThreadingUtil.runAsync(() -> {
            boolean queuedUpload = false;
            try {
                BufferedImage img = DynamicTexture.readImage(icon.getResourceStream());
                if (img != null) {
                    queuedUpload = true;
                    // 与 downloadTextureAndLoadAsync 同一收尾口径：上传真正完成后才释放图片。
                    Textures.loadTextureAsyncly(icon, img, true, true, false,
                            () -> {
                                RETRY_AFTER.remove(icon);
                                PENDING_PREWARM.remove(icon);
                            });
                }
            } catch (Throwable t) {
                System.err.println("[MuoniumPlayer] 播放器图标预热失败(" + icon + "): " + t);
            } finally {
                // 失败（缺资源/解码不出）时允许将来重试；成功排队时由 after 回调释放。
                if (!queuedUpload) {
                    RETRY_AFTER.put(icon, System.nanoTime() + 5_000_000_000L);
                    PENDING_PREWARM.remove(icon);
                }
            }
        });
    }
}
