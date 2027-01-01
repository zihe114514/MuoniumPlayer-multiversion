package com.muoniumplayer.core.settings;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class StoragePreferencesFallbackTest {
    @TempDir Path temp;

    @Test void androidSavesModeAndOrdinarySettingsAcrossLaunches() throws Exception {
        launch("write");
        assertEquals(new Gson().fromJson("{\"mode\":\"portable\"}", JsonObject.class),
                new Gson().fromJson(Files.readString(modeFile()), JsonObject.class));
        launch("restart");
        launch("override");
        launch("restart");
    }

    @Test void androidAccountsPersistInPlaintextAndLogoutSurvivesRestart() throws Exception {
        launch("login");
        Path dir = temp.resolve("game/MuoniumPlayer/auth/android-v1");
        assertEquals("登录测试", Files.readString(dir.resolve("kugou_auth.json")));
        assertEquals("cookie", Files.readString(dir.resolve("apple-music/cookies.txt")));
        launch("logged-out", "second-game");
        launch("logout");
        launch("logged-out");
        launch("login");
    }

    @Test void packCannotSupplyComponentPathsAndBrokenPreferencesArePreserved() throws Exception {
        Files.createDirectories(modeFile().getParent());
        Path external = Files.createDirectory(temp.resolve("external")).toRealPath();
        Files.writeString(modeFile(), new Gson().toJson(new StoragePreferences.Selection(
                "isolated", external.toString(), external.toString())));
        launch("pack");
        assertFalse(Files.exists(external.resolve("MuoniumPlayer-runtime")));
        assertFalse(Files.exists(external.resolve("MuoniumPlayer-models")));
        Files.writeString(modeFile(), "{");
        launch("broken");
        assertEquals("{", Files.readString(modeFile()));
    }

    private Path modeFile() {
        return temp.resolve("game/config/muonium/storage/mode-v1.json");
    }

    // UserStorage freezes the layout during initialization. Exercise the real startup and async save in separate JVMs.
    private void launch(String action) throws Exception {
        launch(action, "game");
    }

    private void launch(String action, String instance) throws Exception {
        Path game = Files.createDirectories(temp.resolve(instance));
        Path home = Files.createDirectories(temp.resolve("profile"));
        String cp = classes(Probe.class) + File.pathSeparator + classes(StoragePreferences.class)
                + File.pathSeparator + classes(Gson.class);
        ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + home, "-cp", cp, Probe.class.getName(), action);
        builder.environment().put("ANDROID_ROOT", "/system");
        for (String key : new String[]{"LOCALAPPDATA", "XDG_DATA_HOME", "XDG_CACHE_HOME"})
            builder.environment().put(key, home.toString());
        Path log = temp.resolve(action + ".log");
        Process child = builder.directory(game.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS));
            assertEquals(0, child.exitValue(), new String(Files.readAllBytes(log)));
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    private static String classes(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    public static class Probe {
        public static void main(String[] args) throws Exception {
            String action = args[0];
            if (action.equals("override")) System.setProperty("muonium.storage.mode", "isolated");
            var layout = UserStorage.LAYOUT;
            if (layout.system != null || layout.settings != null || !layout.androidAccounts || layout.sharedAccounts
                    || !Path.of("").toRealPath().resolve("MuoniumPlayer/auth/android-v1").equals(layout.vault)
                    || layout.runtime != null || layout.models != null) throw new AssertionError("Unexpected storage access");
            switch (action) {
                case "login" -> {
                    AccountStorage.save(ConfigPaths.KUGOU_AUTH.toPath(), "登录测试");
                    AccountStorage.save(ConfigPaths.APPLE_MUSIC_DIR.toPath().resolve("cookies.txt"), "cookie");
                    try {
                        AccountStorage.save(ConfigPaths.YOUTUBE_PROXY.toPath(), "private");
                        throw new AssertionError("Proxy written in plaintext");
                    } catch (java.io.IOException expected) {
                        if (ConfigPaths.YOUTUBE_PROXY.exists()) throw new AssertionError("Unexpected proxy file");
                    }
                }
                case "logout" -> {
                    Path file = ConfigPaths.KUGOU_AUTH.toPath();
                    if (!"登录测试".equals(AccountStorage.text(file))) throw new AssertionError("Lost account");
                    AccountStorage.save(file, "updated");
                    AccountStorage.remove(file);
                }
                case "logged-out" -> {
                    if (ConfigPaths.KUGOU_AUTH.exists()) throw new AssertionError("Restored logged-out account");
                }
                case "write" -> {
                    settings(true);
                    select("独立实例", "独立实例");
                    select("便携模式", "便携模式");
                }
                case "restart" -> {
                    if (layout.mode != StorageManager.Mode.PORTABLE || !StoragePreferences.modeLabel().equals("便携模式"))
                        throw new AssertionError("Lost storage choice");
                    settings(false);
                }
                case "override" -> select("标准共享", "独立实例");
                case "pack" -> {
                    if (layout.mode != StorageManager.Mode.ISOLATED) throw new AssertionError("Expected isolated mode");
                }
                case "broken" -> {
                    if (layout.mode != StorageManager.Mode.PORTABLE) throw new AssertionError("Expected safe fallback");
                    select("标准共享", "便携模式");
                }
                default -> throw new AssertionError(action);
            }
        }

        private static void select(String label, String expected) throws Exception {
            StoragePreferences.selectMode(label);
            while (StoragePreferences.status().equals("正在保存…")) Thread.sleep(10);
            if (!StoragePreferences.modeLabel().equals(expected)) throw new AssertionError(StoragePreferences.status());
        }

        private static void settings(boolean write) throws Exception {
            Gson gson = new Gson();
            for (File file : new File[]{ConfigPaths.HUD, ConfigPaths.PLAYER, ConfigPaths.THEME, ConfigPaths.TOUCH}) {
                if (write) {
                    JsonConfigStorage.writeObject(file, gson, gson.fromJson("{\"x\":1}", JsonObject.class));
                    JsonConfigStorage.writeObject(file, gson, gson.fromJson("{\"x\":2}", JsonObject.class));
                }
                if (!JsonConfigStorage.readObject(file, gson).equals(gson.fromJson("{\"x\":2}", JsonObject.class)))
                    throw new AssertionError(file);
            }
        }
    }
}
