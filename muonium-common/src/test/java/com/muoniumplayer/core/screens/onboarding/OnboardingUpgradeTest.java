package com.muoniumplayer.core.screens.onboarding;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OnboardingUpgradeTest {
    @Test void oldCompletionAndCopiedScopesDoNotSuppressTheGuide() {
        JsonObject saved = new JsonObject();
        saved.addProperty("completed", true);
        saved.addProperty("introSeen", true);
        saved.addProperty("schemaVersion", 2);
        assertFalse(OnboardingState.matches(saved, "a-local"));
        saved.addProperty("schemaVersion", 3);
        assertFalse(OnboardingState.matches(saved, "a-local"));
        saved.addProperty("scope", "a-local");
        assertFalse(OnboardingState.matches(saved, "a-local"));
        saved.addProperty("schemaVersion", 4);
        assertTrue(OnboardingState.matches(saved, "a-local"));
        assertFalse(OnboardingState.matches(saved, "b-local"));
        assertFalse(OnboardingState.matches(saved, "a-shared"));
    }
}
