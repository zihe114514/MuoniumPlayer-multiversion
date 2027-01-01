package com.muoniumplayer.testsupport;

import com.muoniumplayer.core.ncm.lxsource.LxSourceStore;
import java.lang.reflect.Field;

/** Tests for the built-in playback path must not load or persist a local LX script. */
public final class NoActiveLxSource implements AutoCloseable {
    private final Object lock;
    private final Field loaded;
    private final Field activeId;
    private final boolean previousLoaded;
    private final String previousId;

    public NoActiveLxSource() throws ReflectiveOperationException {
        lock = field("LOCK").get(null);
        loaded = field("loaded");
        activeId = field("activeId");
        synchronized (lock) {
            previousLoaded = loaded.getBoolean(null);
            previousId = (String) activeId.get(null);
            activeId.set(null, "");
            loaded.setBoolean(null, true);
        }
    }

    private static Field field(String name) throws NoSuchFieldException {
        Field field = LxSourceStore.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @Override public void close() throws IllegalAccessException {
        synchronized (lock) {
            activeId.set(null, previousId);
            loaded.setBoolean(null, previousLoaded);
        }
    }
}
