package com.muoniumplayer.core.screens.ncm;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ThemeColorsTest {
    @Test
    void themeOverridesRoundTripIndependentlyAndReplaceOlderState() {
        var values = new HashMap<String, EnumMap<NCMScreen.ColorType, Integer>>();
        JsonObject root = new JsonObject();
        JsonObject dark = new JsonObject();
        JsonObject light = new JsonObject();
        dark.addProperty("accent", "#123456");
        light.addProperty("accent", "fedcba");
        root.add("dark", dark);
        root.add("light", light);
        root.addProperty("broken", "invalid");
        ThemeColors.readThemes(root, values);
        assertEquals(2, values.size());
        assertEquals(0x123456, values.get("dark").get(NCMScreen.ColorType.ACCENT));
        assertEquals(0xfedcba, values.get("light").get(NCMScreen.ColorType.ACCENT));

        var saved = ThemeColors.writeThemes(values);
        values.put("old", new EnumMap<>(NCMScreen.ColorType.class));
        ThemeColors.readThemes(saved, values);
        assertEquals(2, values.size());
        assertEquals(saved, ThemeColors.writeThemes(values));
    }

    @Test
    void malformedOrUnknownColorsDoNotDiscardValidLegacyEntries() {
        JsonObject data = new JsonObject();
        data.addProperty(" primary_text ", " #aa00ff ");
        data.addProperty("accent", "FF010203");
        data.addProperty("secondary_text", "wrong");
        data.addProperty("unknown", "#010203");
        data.add("border", new JsonObject());
        data.add("input_background", null);

        var colors = ThemeColors.read(data);
        assertEquals(2, colors.size());
        assertEquals(0xaa00ff, colors.get(NCMScreen.ColorType.PRIMARY_TEXT));
        assertEquals(0x010203, colors.get(NCMScreen.ColorType.ACCENT));
        JsonObject saved = ThemeColors.write(colors);
        assertEquals("#010203", saved.get("ACCENT").getAsString());
        assertEquals(colors, ThemeColors.read(saved));
    }
}
