package com.muoniumplayer.compat.mc;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * 1.7.10 光影包探测（兼容 Angelica / IrisApi）。
 */
public final class ShaderPackProbe {

    private static volatile boolean active;
    private static volatile boolean probed;
    private static volatile MethodHandle getInstanceHandle;
    private static volatile MethodHandle packInUse;
    private static boolean resolved;

    private ShaderPackProbe() {
    }

    public static void refresh() {
        active = probePackInUse();
        probed = true;
    }

    public static boolean isActive() {
        if (!probed) {
            active = probePackInUse();
            probed = true;
        }
        return active;
    }

    private static boolean probePackInUse() {
        MethodHandle handle = resolve();
        if (handle == null || getInstanceHandle == null) {
            return false;
        }
        try {
            Object api = getInstanceHandle.invoke();
            if (api == null) {
                return false;
            }
            return (boolean) handle.invoke(api);
        } catch (Throwable t) {
            packInUse = null;
            return false;
        }
    }

    private static MethodHandle resolve() {
        if (resolved) {
            return packInUse;
        }
        synchronized (ShaderPackProbe.class) {
            if (resolved) {
                return packInUse;
            }
            resolved = true;
            try {
                Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                getInstanceHandle = lookup.findStatic(api, "getInstance", MethodType.methodType(api));
                packInUse = lookup.findVirtual(api, "isShaderPackInUse", MethodType.methodType(boolean.class));
            } catch (Throwable t) {
                packInUse = null;
            }
        }
        return packInUse;
    }
}
