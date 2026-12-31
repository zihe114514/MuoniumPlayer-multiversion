package com.muoniumplayer.render.skija;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GlHandoffStaticTest {
    @Test void modernHostsProtectPixelTransfersAndForceRealTextureBindings() throws IOException {
        for (String name : List.of("1.20.1 recode", "1.21.1", "1.21.10", "1.21.11 recode",
                "26.1.2", "26.2", "26.3", "26.4", "26.4.1")) {
            Path root = ProjectPaths.repoRoot().resolve(name).resolve("src/main/java/com/muoniumplayer");
            String host = Files.readString(root.resolve("render/skija/SkijaHost.java"));
            String snapshot = host.substring(host.indexOf("class GlSnapshot"));
            String restore = snapshot.substring(snapshot.indexOf("void restore()"));
            assertTrue(snapshot.contains("pixels.capture();"), name);
            assertTrue(host.contains("GlPixelTransfer.prepareClientMemory();"), name);
            assertTrue(restore.contains("pixels.restore();"), name);
            assertTrue(restore.contains("GL13.glActiveTexture("), name);
            assertTrue(restore.contains("GL11.glBindTexture("), name);
            assertTrue(restore.contains("_bindTexture("), name);
            String uploads = Files.readString(root.resolve("compat/gl/GL11.java"));
            assertEquals(4L, uploads.lines().filter(line -> line.contains("new GlUnpack()")).count(), name);
        }
    }

    @Test void forgeRegistersBothConfigsWithoutDuplicatingHostEvents() throws IOException {
        Path root = ProjectPaths.repoRoot().resolve("1.20.1 recode/forge");
        String build = Files.readString(root.resolve("build.gradle"));
        assertTrue(build.contains("muonium.startup.mixins.json,muonium.mixins.json"));
        assertTrue(build.contains("add sourceSets.main, 'muonium.refmap.json'"));
        String config = Files.readString(root.resolve("src/main/resources/muonium.mixins.json"));
        for (String entry : List.of("muonium.refmap.json", "MusicManagerDuckMixin",
                "TransparentCameraMixin", "CineCameraMixin", "CineWorldRollMixin")) {
            assertTrue(config.contains(entry), entry);
        }
        assertFalse(config.contains("MusicKeybindMixin"));
        assertFalse(config.contains("LevelRendererLateStageMixin"));
        assertFalse(config.contains("DxWindowMixin"));
        assertTrue(config.contains("\"FramebufferMixin\""));
        String host = Files.readString(root.resolve("src/main/java/com/muoniumplayer/loader/forge/MuoniumPlayerForge.java"));
        assertTrue(host.contains("SkijaHost.usePreBlitDxPresentation()"));
        assertTrue(host.contains("DxSession.finishImmediateFrame(window.getWidth(), window.getHeight(), client.getMainRenderTarget().frameBufferId)"));
        String tail = Files.readString(root.resolve("../src/main/java/com/muoniumplayer/mixin/FramebufferMixin.java"));
        assertTrue(tail.contains("if (!SkijaHost.presentsDxBeforeBlit()) DxSession.finishImmediateFrame(width, height, 0)"));
        assertTrue(tail.indexOf("SkijaHost.drawPostCompositeCineOverlay();") >= 0);
        assertTrue(tail.indexOf("SkijaHost.drawPostCompositeCineOverlay();") < tail.indexOf("if (!SkijaHost.presentsDxBeforeBlit())"));
    }
}
