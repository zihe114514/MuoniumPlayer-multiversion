package com.muoniumplayer.core.settings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class InstanceProfileTest {
    @Test void aGrantIsNotPartOfThePackOrAnotherSystemUser(@TempDir Path dir) throws Exception {
        Path home = dir.resolve("home"), a = dir.resolve("a"), b = dir.resolve("b");
        Files.createDirectories(home.resolve("config"));
        Files.writeString(home.resolve("config/hud.json"), "{}");
        InstanceProfile initial = new InstanceProfile(home, a);
        assertTrue(initial.sharedData);
        assertFalse(initial.shared);
        mark(a, initial);
        initial.choose(false);
        assertFalse(initial.shared);
        assertTrue(new InstanceProfile(home, a).shared);
        assertFalse(new InstanceProfile(home, b).shared);
        assertFalse(new InstanceProfile(dir.resolve("other"), a).shared);
        initial.choose(true);
        assertFalse(new InstanceProfile(home, a).shared);
        assertEquals("{}", Files.readString(home.resolve("config/hud.json")));
    }

    @Test void unavailableOrCorruptChoiceNeverOptsIn(@TempDir Path dir) throws Exception {
        assertFalse(new InstanceProfile(null, dir).shared);
        var first = new InstanceProfile(dir, dir);
        assertFalse(first.sharedData);
        mark(dir, first);
        first.choose(false);
        Files.writeString(dir.resolve("instances/" + first.id + ".profile"), "broken");
        assertFalse(new InstanceProfile(dir, dir).shared);
    }
    private static Path mark(Path instance, InstanceProfile profile) throws Exception {
        Path marker = instance.resolve("config/muonium/onboarding.json");
        Files.createDirectories(marker.getParent());
        var json = new com.google.gson.JsonObject();
        json.addProperty("schemaVersion", InstanceProfile.GUIDE_VERSION);
        json.addProperty("scope", profile.id + "-local");
        json.addProperty("receipt", profile.receipt);
        json.addProperty("completed", true);
        return Files.writeString(marker, json.toString());
    }

    @Test void samePathOnAnotherMachineOrWithoutMarkerCannotReusePermission(@TempDir Path home) throws Exception {
        Path instance = home.resolve("game");
        var first = new InstanceProfile(home, instance, "device-a");
        Path marker = mark(instance, first);
        first.choose(false);
        assertTrue(new InstanceProfile(home, instance, "device-a").shared);
        var other = new InstanceProfile(home, instance, "device-b");
        assertNotEquals(first.id, other.id);
        assertFalse(other.shared);
        Files.delete(marker);
        var fresh = new InstanceProfile(home, instance, "device-a");
        assertFalse(fresh.shared);
        assertNotEquals(first.receipt, fresh.receipt);
        mark(instance, fresh);
        assertFalse(new InstanceProfile(home, instance, "device-a").shared);
    }
    @Test void onlyPopulatedInstancePreferencesOfferImport(@TempDir Path dir) throws Exception {
        Path shared = dir.resolve("system"), source = dir.resolve("hud.json");
        Path target = shared.resolve("config/hud.json");
        assertFalse(UserStorage.legacySetting(shared, target, source));
        Files.writeString(source, "{}");
        assertFalse(UserStorage.legacySetting(shared, target, source));
        Files.writeString(source, "{");
        assertFalse(UserStorage.legacySetting(shared, target, source));
        Files.writeString(source, "{\"lyricScale\":1.2}");
        assertTrue(UserStorage.legacySetting(shared, target, source));
        assertFalse(UserStorage.legacySetting(shared, shared.resolve("userdata/history.json"), source));
        assertFalse(UserStorage.legacySetting(shared, shared.resolve("auth/account.json"), source));
    }
}
