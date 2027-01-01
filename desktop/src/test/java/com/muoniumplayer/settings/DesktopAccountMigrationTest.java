package com.muoniumplayer.settings;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.Crypt32Util;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
final class DesktopAccountMigrationTest {
    @TempDir Path temp;

    @Test void upgradesAnEncryptedDesktopProfileWithoutRevivingALogout() throws Exception {
        launch("app", "old");
        launch("app", "shared");
        launch("app", "logout");
        launch("app", "logged-out");
        launch("other", "logged-out");
    }

    @Test void existingSharedStateTakesPriorityAndPortableCopiesStayIndependent() throws Exception {
        launch("app", "old");
        launch("other", "seed");
        launch("app", "newer");
        launch("app", "old-unchanged");
    }

    @Test void anOlderPrivateCookieCannotDisplaceASharedLogin() throws Exception {
        launch("app", "old");
        launch("other", "combined");
        launch("app", "combined-only");
    }

    @Test void damagedSharedVaultIsRetainedAndDoesNotFallBackToAPrivateLogin() throws Exception {
        launch("app", "old");
        Path path = temp.resolve("user/MuoniumPlayer/auth/vault-v1/netease_cookie.txt");
        Files.createDirectories(path.getParent());
        byte[] broken = {12, 37, 0, 9};
        Files.write(path, broken);
        launch("app", "unreadable");
        assertArrayEquals(broken, Files.readAllBytes(path));
    }

    private void launch(String name, String action) throws Exception {
        Path profile = Files.createDirectories(temp.resolve(name));
        Path user = Files.createDirectories(temp.resolve("user"));
        String cp = String.join(File.pathSeparator, code(Probe.class), code(UserStorage.class), code(Gson.class),
                code(Native.class), code(Crypt32Util.class));
        var run = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin/java").toString(),
                "--enable-native-access=ALL-UNNAMED", "-Duser.home=" + user, "-cp", cp, Probe.class.getName(), action);
        run.environment().put("LOCALAPPDATA", user.toString());
        run.environment().put("APPDATA", user.toString());
        Path log = temp.resolve(action + ".log");
        var child = run.directory(profile.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS));
            assertEquals(0, child.exitValue(), () -> {
                try { return Files.readString(log); }
                catch (Exception e) { return action; }
            });
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    private static String code(Class<?> owner) throws Exception {
        return Path.of(owner.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    public static final class Probe {
        public static void main(String[] args) throws Exception {
            boolean old = args[0].startsWith("old");
            if (old) {
                System.setProperty("muonium.storage.privateProfile", "true");
                System.setProperty("muonium.storage.mode", "portable");
                System.setProperty("muonium.storage.instanceOnly", "true");
            }
            Path path = ConfigPaths.NETEASE_COOKIE.toPath();
            if (ConfigPaths.sharedAccounts() == old || UserStorage.usingSharedSettings() == old)
                throw new AssertionError("Wrong account scope");
            Path expected = old ? Path.of("MuoniumPlayer/auth/portable/vault-v1").toRealPath()
                    : Path.of(System.getenv("LOCALAPPDATA"), "MuoniumPlayer/auth/vault-v1").toRealPath();
            if (!path.getParent().equals(expected)) throw new AssertionError("Unexpected vault");
            switch (args[0]) {
                case "old", "seed" -> {
                    AccountStorage.save(path, old ? "fixture1" : "fixture2");
                    JsonObject prefs = new JsonObject();
                    prefs.addProperty("playerScale", old ? 0.85 : 0.95);
                    JsonConfigStorage.writeObject(ConfigPaths.PLAYER, new Gson(), prefs);
                }
                case "old-unchanged", "shared", "newer" -> {
                    boolean recent = args[0].equals("newer");
                    if (!AccountStorage.text(path).equals(recent ? "fixture2" : "fixture1"))
                        throw new AssertionError("Credential precedence");
                    double scale = JsonConfigStorage.readObject(ConfigPaths.PLAYER, new Gson()).get("playerScale").getAsDouble();
                    if (scale != (recent ? 0.95 : 0.85)) throw new AssertionError("Preference precedence");
                }
                case "combined" -> AccountStorage.save(ConfigPaths.MUSIC_AUTH, "{\"neteaseCookie\":\"active\"}");
                case "combined-only" -> {
                    if (Files.exists(path) || !AccountStorage.text(ConfigPaths.MUSIC_AUTH).contains("active"))
                        throw new AssertionError("Old fallback displaced shared account");
                }

                case "logout" -> AccountStorage.remove(path);
                case "logged-out" -> { if (Files.exists(path)) throw new AssertionError("Stale login returned"); }
                case "unreadable" -> {
                    try { AccountStorage.text(path); throw new AssertionError("Replaced invalid credential"); }
                    catch (java.io.IOException expectedFailure) { /* Keep the original ciphertext. */ }
                }
                default -> throw new IllegalArgumentException();
            }
        }
    }
}
