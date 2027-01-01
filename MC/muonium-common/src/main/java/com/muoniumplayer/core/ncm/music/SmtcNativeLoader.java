package com.muoniumplayer.core.ncm.music;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;

final class SmtcNativeLoader {
    private static boolean loaded;
    private SmtcNativeLoader() {}

    static synchronized void load(Path root) throws IOException {
        if (loaded) return;
        if (!SmtcPlatform.WINDOWS) throw new UnsupportedOperationException("仅 Windows");
        String arch = SmtcPlatform.dllArchitecture(System.getProperty("os.arch", ""));
        String resource = "/muonium/native/windows-" + arch + "/MuoniumMedia.dll";
        byte[] bytes;
        try (InputStream in = SmtcNativeLoader.class.getResourceAsStream(resource)) {
            if (in == null) throw new FileNotFoundException(resource);
            bytes = in.readAllBytes();
        }
        String hash;
        try {
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        Files.createDirectories(root);
        Path target = root.resolve("MuoniumMedia-" + hash + ".dll").toAbsolutePath();
        if (!Files.exists(target)) {
            Path tmp = Files.createTempFile(root, "media-", ".tmp");
            try {
                Files.write(tmp, bytes);
                Files.move(tmp, target);
            } catch (FileAlreadyExistsException concurrentLaunch) {
                // Verify the winner's contents below.
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
        if (Files.isSymbolicLink(target) || Files.size(target) != bytes.length
                || !MessageDigest.isEqual(bytes, Files.readAllBytes(target))) {
            throw new IOException("SMTC DLL 校验失败");
        }
        System.load(target.toString());
        loaded = true;
    }
}
