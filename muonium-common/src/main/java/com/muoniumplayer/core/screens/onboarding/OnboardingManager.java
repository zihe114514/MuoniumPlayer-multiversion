package com.muoniumplayer.core.screens.onboarding;

import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.screens.ncm.NCMScreen;

/**
 * 播放器开启决策的唯一入口。
 *
 * <p>未完成时由同一个 OnboardingScreen 承载问候、偏好与详细设置。完成或跳过后直接打开播放器。</p>
 */
public final class OnboardingManager implements SharedConstants {
    private OnboardingManager() {
    }

    public static boolean shouldShow() {
        return !OnboardingState.isCompleted();
    }

    public static void replay() {
        api.displayScreen(new OnboardingScreen(true));
    }

    public static void openPlayerEntry() {
        if (OnboardingState.isCompleted()) {
            api.displayScreen(NCMScreen.getInstance());
        } else {
            api.displayScreen(new OnboardingScreen());
        }
    }

    public static void finish(OnboardingScreen screen) {
        OnboardingState.markCompleted();
        api.displayScreen(NCMScreen.getInstance());
    }

    public static void skip(OnboardingScreen screen) {
        // 跳过是对首次运行设置的显式 opt-out。既有设置
        //和账号入口仍可从普通播放器 UI 访问。
        skipAll();
    }

    /** 快速进入播放器并记录已完成。 */
    public static void skipAll() {
        OnboardingState.markCompleted();
        api.displayScreen(NCMScreen.getInstance());
    }
}
