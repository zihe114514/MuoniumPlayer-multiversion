package com.muoniumplayer.core.screens.ncm;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ThemeColorsTest {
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
