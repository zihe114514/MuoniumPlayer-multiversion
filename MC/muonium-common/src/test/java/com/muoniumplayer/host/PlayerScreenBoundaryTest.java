package com.muoniumplayer.host;

import com.muoniumplayer.testsupport.ProjectPaths;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlayerScreenBoundaryTest {
    @Test void mainPageHasNoDirectGameDescriptorsOrVersionInputClasses() throws IOException {
        String name = "/com/muoniumplayer/core/screens/ncm/NCMScreen.class";
        try (var stream = getClass().getResourceAsStream(name)) {
            assertNotNull(stream);
            // Class names and JVM descriptors are ASCII in the class-file constant pool.
            String bytes = new String(stream.readAllBytes(), StandardCharsets.ISO_8859_1);
            for (String prefix : List.of("net/minecraft/", "com/mojang/", "net/fabricmc/",
                    "net/neoforged/", "net/minecraftforge/", "com/muoniumplayer/compat/",
                    "com/muoniumplayer/core/screens/GuiAnnouncements", "com/muoniumplayer/core/utils/KeyboardUtils")) {
                assertFalse(bytes.contains(prefix), prefix);
            }
            assertTrue(bytes.contains("com/muoniumplayer/host/PlayerControls"));
        }
    }

    @Test void hostRetainsTheOriginalCommandsAndReturnOwner() throws IOException {
        var root = ProjectPaths.sharedJava().resolve("com/muoniumplayer");
        String adapter = Files.readString(root.resolve("compat/mc/GamePlayerControls.java"));
        for (String call : List.of("Mouse.isButtonDown(button)", "Mouse.getDWheel()",
                "Keyboard.enableRepeatEvents(enabled)", "Keyboard.KEY_ESCAPE", "Keyboard.KEY_SPACE",
                "KeyboardUtils.isKeyComboCtrl(key, Keyboard.KEY_F)", "GuiAnnouncements.open(parent)")) {
            assertTrue(adapter.contains(call), call);
        }
        String screen = Files.readString(root.resolve("core/screens/ncm/NCMScreen.java"));
        assertTrue(screen.contains("controls().openAnnouncements(this)"));
        assertTrue(screen.contains("controls().repeatEvents(true)"));
        assertTrue(screen.contains("controls().repeatEvents(false)"));
    }
}
