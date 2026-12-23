package com.muoniumplayer.core.settings;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.utils.logging.PrivateData;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class PrivateDataTest {
    @Test void credentialsCannotEscapeViaDiagnosticsOrExport() {
        for (String sample : new String[] {"Authorization: Bearer demoSecret", "Cookie: session=demoSecret",
                "https://user:demoSecret@example.invalid/path", "api_key=demoSecret", "accessToken: demoSecret"})
            assertFalse(PrivateData.redact(sample).contains("demoSecret"));
        var json = new Gson().fromJson("{items:[{name:'music',refresh_token:'demoSecret',proxy:'demoSecret'}]}", JsonObject.class);
        String backup = PrivateData.backup(json).toString();
        assertFalse(backup.contains("demoSecret"));
        assertTrue(backup.contains("music"));
        assertTrue(json.toString().contains("demoSecret"));
    }
}
