package com.muoniumplayer.core.settings;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** One OS-held secret per vault. Never pass secret bytes in process arguments or logs. */
final class DesktopSecrets {
    private static final boolean MAC = System.getProperty("os.name", "").startsWith("Mac");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static SecretKeySpec key;
    private DesktopSecrets() {}

    static byte[] transform(Path root, byte[] input, boolean encrypt) throws IOException {
        if (key == null) {
            Path identifier = root.resolve(".key-id");
            UserStorage.locked(identifier, () -> {
                if (!Files.exists(identifier, LinkOption.NOFOLLOW_LINKS)) {
                    if (!encrypt) throw new IOException("Missing credential key identifier");
                    String id = UUID.randomUUID().toString();
                    byte[] value = new byte[32];
                    RANDOM.nextBytes(value);
                    String encoded = Base64.getEncoder().encodeToString(value);
                    if (MAC) {
                        run("add-generic-password -a " + id + " -s MuoniumPlayer -w " + encoded + "\n",
                                "/usr/bin/security", "-i");
                    } else {
                        run(encoded, "/usr/bin/secret-tool", "store", "--label=MuoniumPlayer",
                                "application", "MuoniumPlayer", "vault", id);
                    }
                    if (!Arrays.equals(value, lookup(id))) throw new IOException("Key verification failed");
                    UserStorage.publish(identifier, id.getBytes(StandardCharsets.US_ASCII));
                    key = new SecretKeySpec(value, "AES");
                    Arrays.fill(value, (byte) 0);
                } else {
                    if (!Files.isRegularFile(identifier, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid key reference");
                    String id = UUID.fromString(Files.readString(identifier)).toString();
                    key = new SecretKeySpec(lookup(id), "AES");
                }
            });
        }
        try {
            if (!encrypt && input.length < 28) throw new IOException("Incomplete credential");
            byte[] nonce = new byte[12];
            if (encrypt) RANDOM.nextBytes(nonce);
            else System.arraycopy(input, 0, nonce, 0, nonce.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            if (!encrypt) return cipher.doFinal(input, nonce.length, input.length - nonce.length);
            byte[] output = Arrays.copyOf(nonce, nonce.length + cipher.getOutputSize(input.length));
            cipher.doFinal(input, 0, input.length, output, nonce.length);
            return output;
        } catch (GeneralSecurityException failure) { throw new IOException("Credential protection failed", failure); }
    }

    private static byte[] lookup(String id) throws IOException {
        String value = MAC ? run(null, "/usr/bin/security", "find-generic-password", "-s", "MuoniumPlayer", "-a", id, "-w")
                : run(null, "/usr/bin/secret-tool", "lookup", "application", "MuoniumPlayer", "vault", id);
        byte[] bytes = Base64.getDecoder().decode(value.strip());
        if (bytes.length != 32) throw new IOException("Invalid credential key");
        return bytes;
    }

    private static String run(String input, String... args) throws IOException {
        Process process = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            try (var writer = process.getOutputStream()) {
                if (input != null) writer.write(input.getBytes(StandardCharsets.US_ASCII));
            }
            if (!process.waitFor(15, TimeUnit.SECONDS) || process.exitValue() != 0)
                throw new IOException("System credential store unavailable");
            try (var reader = process.getInputStream()) {
                return new String(reader.readNBytes(512), StandardCharsets.US_ASCII);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException("Credential operation cancelled");
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }
}
