package com.muoniumplayer.testsupport;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.core.interfaces.SharedConstants;

import java.lang.reflect.Field;

/**
 * 测试宿主对 {@link OpenAPI} 单例的接管与恢复。
 *
 * <p>OpenAPI 是进程级静态单例，而 {@link SharedConstants#api} 又是<b>接口里的
 * {@code static final} 字段</b>：它只在该接口首次初始化时捕获一次 {@code OpenAPI.getInstance()}，
 * 之后永远指向那一刻的实例。多个渲染探针各自 {@code setInstance} 一个只实现自己用得到的
 * 门面的假宿主，但从不还原；测试类之间只要有一类（比如只需要 ValueManager 的
 * 歌词测试）先把 {@code SharedConstants} 初始化了，它就把一个
 * {@code getGLStateManager() == null} 的桩冻进了 {@code SharedConstants.api}，
 * 后面别的探针再 {@code setInstance} 也改不动——全量跑红、单独跑绿。</p>
 *
 * <p>{@link #install} 同时改 {@code OpenAPI.instance} 与那一格被冻住的
 * {@code SharedConstants.api}（反射写静态字段，绕过 final），{@link #restore} 把两者都还回去。
 * 只动测试进程，不改生产语义：生产里 preInit 在加载任何实现类之前注入。</p>
 */
public final class ApiHost {

    private static final Field SHARED_API = sharedApiField();
    private static final sun.misc.Unsafe UNSAFE = unsafe();

    private ApiHost() {
    }

    /** 装成当前宿主，返回被替换掉的旧实例（可能是 null）。 */
    public static OpenAPI install(OpenAPI api) {
        OpenAPI previous = OpenAPI.getInstance();
        OpenAPI.setInstance(api);
        writeSharedApi(api);
        return previous;
    }

    /** 还原 {@link #install} 返回的旧实例。 */
    public static void restore(OpenAPI previous) {
        OpenAPI.setInstance(previous);
        writeSharedApi(previous);
    }

    private static void writeSharedApi(OpenAPI api) {
        if (SHARED_API == null || UNSAFE == null) return;
        try {
            UNSAFE.putObject(UNSAFE.staticFieldBase(SHARED_API), UNSAFE.staticFieldOffset(SHARED_API), api);
        } catch (Throwable ignored) {
            // 老 JDK / 受限运行时下写不进去：退化成只改 OpenAPI.instance，行为与修复前一致。
        }
    }

    private static Field sharedApiField() {
        try {
            return SharedConstants.class.getDeclaredField("api");
        } catch (NoSuchFieldException missing) {
            return null;
        }
    }

    private static sun.misc.Unsafe unsafe() {
        try {
            Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (sun.misc.Unsafe) field.get(null);
        } catch (Throwable unavailable) {
            return null;
        }
    }
}
