package com.muoniumplayer.core.settings;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UserStorageTest {
    private static JsonObject json(String value) {
        return new Gson().fromJson(value, JsonObject.class);
    }

    @Test void preservesUnknownFieldsAndConcurrentChanges() {
        var before = json("{volume:2,theme:{color:1},future:42}");
        var disk = json("{volume:2,theme:{color:9},future:42}");
        assertEquals(json("{volume:3,theme:{color:9},future:42}"),
                UserStorage.merge(before, json("{volume:3,theme:{color:1}}"), disk, false, ""));
    }

    @Test void libraryRemovalsSurviveRestartWithoutLosingConcurrentEdits() {
        for (String name : java.util.List.of("library_metadata.json", "library_favorites.json",
                "library_rules.json", "library_attachments.json")) {
            var result = UserStorage.mergeFile(java.nio.file.Path.of("userdata", name),
                    json("{a:1,b:2}"), json("{}"), json("{a:1,b:3,c:4}"));
            assertEquals(json("{b:3,c:4}"), result, name);
        }
        var ordinary = UserStorage.mergeFile(java.nio.file.Path.of("settings.json"),
                json("{future:1}"), json("{}"), json("{future:1}"));
        assertEquals(json("{future:1}"), ordinary);
    }

    @Test void clearingOneAttachmentPreservesOtherFilesAndNewerAssignments() {
        var path = java.nio.file.Path.of("library_attachments.json");
        var base = json("{song:{cover:'a',lyrics:'b'}}");
        var local = json("{song:{lyrics:'b'}}");
        assertEquals(json("{song:{lyrics:'c'}}"),
                UserStorage.mergeFile(path, base, local, json("{song:{cover:'a',lyrics:'c'}}")));
        assertEquals(json("{song:{cover:'d',lyrics:'b'}}"),
                UserStorage.mergeFile(path, base, local, json("{song:{cover:'d',lyrics:'b'}}")));
    }

    @Test void sumsOnlyLocalIncrements() {
        var result = UserStorage.merge(json("{listen:{day:5},hours:[2],tracks:[{music:{id:4},count:2}]}"),
                json("{listen:{day:7},hours:[3],tracks:[{music:{id:4},count:3}]}"),
                json("{listen:{day:9},hours:[4],tracks:[{music:{id:4},count:6}]}"), true, "");
        assertEquals(json("{listen:{day:11},hours:[5],tracks:[{music:{id:4},count:7}]}"), result);
    }

    @Test void preservesConcurrentPlaylistAdditionsAndRemovals() {
        var result = UserStorage.merge(json("{playlists:[{id:1},{id:2}]}"),
                json("{playlists:[{id:1},{id:3}]}"), json("{playlists:[{id:2},{id:4}]}"), false, "");
        assertEquals(json("{playlists:[{id:3},{id:4}]}"), result);
    }
}
