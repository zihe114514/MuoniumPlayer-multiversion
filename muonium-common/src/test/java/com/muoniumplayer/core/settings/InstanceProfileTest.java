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
        first.choose(false);
        Files.writeString(dir.resolve("instances/" + first.id + ".profile"), "broken");
        assertFalse(new InstanceProfile(dir, dir).shared);
    }
}
