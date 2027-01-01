package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PlayerPromptTest {
    @Test void warningsAreDistinctFromPermissionAndSaveRequests() {
        assertTrue(ConfirmationOverlay.destructive("取消收藏歌曲？", "取消收藏"));
        assertTrue(ConfirmationOverlay.destructive("取消收藏歌单？", "取消收藏"));
        assertTrue(ConfirmationOverlay.destructive("删除云歌单？", "删除"));
        assertTrue(ConfirmationOverlay.destructive("清空播放队列？", "确认"));
        assertFalse(ConfirmationOverlay.destructive("开启后会上报数据到网易云", "我已了解，开启"));
        assertFalse(ConfirmationOverlay.destructive("保存到资料库？", "保存"));
    }

    @Test void cancellationNeverGrantsConsentEvenIfConfirmationIsDispatchedLate() throws Exception {
        var calls = new AtomicInteger();
        var prompt = new ConfirmationOverlay("开启后会上报数据到网易云", "说明", "我已了解，开启", calls::incrementAndGet);
        prompt.cancel();
        prompt.cancel();
        confirm(prompt);
        assertEquals(0, calls.get());
    }

    @Test void repeatedConfirmationResolvesOnlyOnce() throws Exception {
        var calls = new AtomicInteger();
        var prompt = new ConfirmationOverlay("取消收藏歌曲？", "说明", "取消收藏", calls::incrementAndGet);
        confirm(prompt);
        prompt.cancel();
        confirm(prompt);
        assertEquals(1, calls.get());
    }

    private static void confirm(ConfirmationOverlay prompt) throws Exception {
        var method = ConfirmationOverlay.class.getDeclaredMethod("resolve", boolean.class);
        method.setAccessible(true);
        method.invoke(prompt, true);
    }
}
