package com.muoniumplayer.core.thirdparty;

import com.muoniumplayer.core.utils.logging.LogManager;
import com.muoniumplayer.core.utils.logging.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Skija 在原版 HUD 之外合成。只在播放器回调内请 Gnetum 停止缓存当前元素。 */
public final class GnetumCompat {
    private static final Logger LOGGER = LogManager.getLogger("MuoniumPlayer/GnetumCompat");
    private static Hook hook = findHook();

    private GnetumCompat() {
    }

    private static Hook findHook() {
        try {
            return new Hook(Class.forName("me.decce.gnetum.Gnetum", false, GnetumCompat.class.getClassLoader()));
        } catch (ClassNotFoundException absent) {
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOGGER.warn("无法接入 Gnetum HUD 缓存: " + e);
            return null;
        }
    }

    /** 客户端渲染线程调用。配置重载后元素可能被替换，不能按启动次数或元素名记忆结果。 */
    public static void onHudRender() {
        if (hook == null) return;
        try {
            hook.disableCurrent();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            hook = null;
            LOGGER.warn("已停止调用 Gnetum HUD 兼容接口: " + e);
        }
    }

    static final class Hook {
        private final Field rendering;
        private final Field currentElement;
        private final Method disable;

        Hook(Class<?> gnetum) throws ReflectiveOperationException {
            rendering = gnetum.getField("rendering");
            currentElement = gnetum.getField("currentElement");
            disable = gnetum.getMethod("disableCachingForCurrentElement", String.class);
        }

        void disableCurrent() throws ReflectiveOperationException {
            // 2.x/3.x 的当前元素是监听器键，4.x 是 CachedElement。让 Gnetum 自己处理
            // Post 归属、AUTO 判定和当前缓存帧的丢弃，不读写配置或猜测未知监听器键。
            if (rendering.getBoolean(null) && currentElement.get(null) != null) {
                disable.invoke(null, "MuoniumPlayer uses a separate Skija HUD surface");
            }
        }
    }
}
