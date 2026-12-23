package com.muoniumplayer.core.screens.ncm.controls;

import com.muoniumplayer.core.rendering.ui.container.Panel;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SheetButtonTest {
    @Test
    void guestCanLosePermissionBetweenLayoutAndClick() {
        var guest = new AtomicBoolean(true);
        var calls = new AtomicInteger();
        var host = new Panel();
        host.setBounds(474, 544);
        var sync = new SheetButton(host, () -> "同步一次", null, 8, guest::get, calls::incrementAndGet);
        sync.place(482, 0, 2, 32);
        guest.set(false);
        assertTrue(sync.onMouseClicked(1, 1, 0));
        assertEquals(0, calls.get());
        guest.set(true);
        assertFalse(sync.onMouseClicked(1, 1, 1));
        assertTrue(sync.onMouseClicked(1, 1, 0));
        assertEquals(1, calls.get());
    }

    @Test
    void columnLayoutTracksHostResizeAndRoomRole() {
        var host = new Panel();
        host.setBounds(474, 544);
        var leave = new SheetButton(host, () -> "退出房间", null, 8, () -> {});
        leave.place(482, 1, 2, 32);
        assertEquals(217, leave.getWidth());
        assertEquals(241, leave.getX());
        host.setBounds(400, 544);
        leave.place(482, 0, 1, 32);
        assertEquals(368, leave.getWidth());
        assertEquals(16, leave.getX());
    }
}
