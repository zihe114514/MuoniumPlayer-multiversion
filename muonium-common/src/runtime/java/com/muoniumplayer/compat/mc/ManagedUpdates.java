package com.muoniumplayer.compat.mc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;

/**
 * Start the existing signed desktop updater only for an opted-in managed
 * installation. Neither a game directory nor a mod can supply an executable
 * path, key or endpoint. Account data never leaves the desktop application.
 */
public final class ManagedUpdates {
    // Public release identity only. Identical to the desktop release verifier.
    private static final String PROFILE = "7b5a9b251d6ccd37";
    private static final String PUBLIC_KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEHuhunwA7BHuEVV0POGuPcLOIFZvxZzgjylHf2QQLO15Fqy5xOwiQ5efQSbtRLW9s+XdRhnP4Uo+99fN25T7Cww==";
    private static final AtomicBoolean STARTED = new AtomicBoolean();

    private ManagedUpdates() {}

    public static void start(String mc, String loader, String version) {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
                || RuntimeAssets.mounted() || !STARTED.compareAndSet(false, true)) return;
        try {
            Path root = Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize();
            String file = "MuoniumPlayer-" + mc + "-" + loader + "-" + version + ".jar";
            var thread = new Thread(() -> check(root, file), "MuoniumPlayer-managed-update");
            thread.setDaemon(true);
            thread.start();
        } catch (RuntimeException | LinkageError failure) {
            unavailable(failure);
        }
    }

    private static void check(Path instance, String file) {
        try {
            String local = System.getenv("LOCALAPPDATA");
            if (local == null || !Path.of(local).isAbsolute()) return;
            Path home = Path.of(local, "MuoniumLoader", PROFILE);
            if (!Files.isDirectory(home, LinkOption.NOFOLLOW_LINKS)) return;
            String key = "install-" + digest(instance.toString().toUpperCase(Locale.ROOT)
                    .getBytes(StandardCharsets.UTF_8));
            if (!regular(home.resolve(key + ".bin")) || !regular(home.resolve(key + "-session.bin"))) return;
            if (!regular(instance.resolve("mods").resolve(file))) return;
            Path updater = home.resolve("Updater.exe");
            if (!regular(updater) || !updater.toRealPath().equals(updater.normalize())
                    || !authentic(updater)) {
                System.getLogger("MuoniumPlayer/Update").log(System.Logger.Level.WARNING,
                        "Managed update helper missing or unsigned. Keeping the installed player.");
                return;
            }
            new ProcessBuilder(updater.toString(), "--update", instance.toString(),
                    Long.toString(ProcessHandle.current().pid()))
                    .directory(home.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (Exception failure) {
            unavailable(failure);
        }
    }

    private static boolean regular(Path file) {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
    }

    private static String digest(byte[] bytes) throws java.security.NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    static boolean authentic(Path file) throws Exception {
        if (Files.size(file) > 32L * 1024 * 1024) return false;
        byte[] bytes = Files.readAllBytes(file);
        int offset = Math.max(0, bytes.length - 180);
        String tail = new String(bytes, offset, bytes.length - offset, StandardCharsets.ISO_8859_1);
        String tag = "\nMuoniumExeV1:";
        int start = tail.lastIndexOf(tag);
        if (start < 0) return false;
        String[] fields = tail.substring(start + tag.length()).split(":", -1);
        if (fields.length != 2 || !fields[0].matches("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}")) return false;
        var hash = MessageDigest.getInstance("SHA-256");
        hash.update(bytes, 0, offset + start);
        String message = "MuoniumLoader/desktop/v1\n" + fields[0] + "\n" + HexFormat.of().formatHex(hash.digest());
        var verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(KeyFactory.getInstance("EC").generatePublic(
                new X509EncodedKeySpec(Base64.getDecoder().decode(PUBLIC_KEY))));
        verifier.update(message.getBytes(StandardCharsets.UTF_8));
        return verifier.verify(Base64.getDecoder().decode(fields[1]));
    }

    private static void unavailable(Throwable failure) {
        System.getLogger("MuoniumPlayer/Update").log(System.Logger.Level.WARNING,
                "Update check unavailable. Keeping the installed player.", failure);
    }
}
