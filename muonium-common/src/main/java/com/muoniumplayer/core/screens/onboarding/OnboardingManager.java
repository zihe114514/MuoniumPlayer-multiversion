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

    public static void skip(OnboardingScreen screen) {
        // Leaving an unfinished guide must not grant completion.
        api.displayScreen(OnboardingState.isCompleted() ? NCMScreen.getInstance() : null);
    }

    static void completeGuide() {
        OnboardingState.markCompleted();
        api.displayScreen(NCMScreen.getInstance());
    }
}
