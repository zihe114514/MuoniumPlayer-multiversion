package com.muoniumplayer.render.d3d12;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Read only our own bundled resource. Called on the device worker before publishing its handles. */
public final class DxLibrary {
    private static final String NAME = "muonium_d3d12.dll";
    private static volatile Path resolved;
    private DxLibrary() {}

    public static Path ready() {
        Path path = resolved;
        if (path == null) throw new IllegalStateException("DX12 library not ready");
        return path;
    }

    public static synchronized Path resolve() throws IOException {
        if (resolved != null) return resolved;
        String override = System.getProperty("muonium.dx12.native", "");
        if (!override.isBlank()) {
            Path file = Path.of(override);
            if (!file.isAbsolute() || !Files.isRegularFile(file)) throw new IOException("Invalid DX12 library override");
            return resolved = file;
        }
        byte[] data;
        try (InputStream stream = DxLibrary.class.getResourceAsStream("/muonium/native/windows-x86_64/" + NAME)) {
            if (stream == null) throw new IOException("This build does not bundle DX12");
            data = stream.readAllBytes();
        }
        String digest;
        try {
            digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        Path dir = com.muoniumplayer.core.settings.UserStorage.component("runtime/dx12",
                new java.io.File("config/muonium/native/dx12")).toPath().resolve(digest).toAbsolutePath();
        Files.createDirectories(dir);
        Path file = dir.resolve(NAME);
        if (!Files.isRegularFile(file) || Files.size(file) != data.length
                || !MessageDigest.isEqual(data, Files.readAllBytes(file))) {
            Path tmp = Files.createTempFile(dir, "dx12-", ".tmp");
            try {
                Files.write(tmp, data);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
        return resolved = file;
    }
}
