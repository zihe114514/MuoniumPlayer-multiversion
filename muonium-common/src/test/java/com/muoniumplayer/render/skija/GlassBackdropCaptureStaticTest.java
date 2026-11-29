package com.muoniumplayer.render.skija;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Guards framebuffer state at the vanilla/Skija handoff. */
class GlassBackdropCaptureStaticTest {
    @Test
    void hostRestoresBothFramebufferBindingsWithoutRebindingIndexBuffer() throws Exception {
        String host = Files.readString(ProjectPaths.sourceFile("com/muoniumplayer/render/skija/SkijaHost.java"));
        assertTrue(host.contains("GL_READ_FRAMEBUFFER_BINDING") && host.contains("GL_READ_FRAMEBUFFER,"),
                "read binding must be captured and restored separately");
        assertTrue(host.contains("GL_DRAW_FRAMEBUFFER,"), "draw binding must be restored separately");
        assertTrue(host.contains("glBindVertexArray(vertexArray)"), "restore the VAO and its existing EBO attachment");
        assertFalse(host.contains("GL_ELEMENT_ARRAY_BUFFER_BINDING"),
                "snapshot must not save and rebind an EBO name: the VAO owns the binding");
    }

    @Test
    void captureRestoresSourceSelectionWithoutChangingCallerDrawLayout() throws Exception {
        Path path = ProjectPaths.sharedJava().resolve(Paths.get("com", "muoniumplayer", "render", "skija", "GlassBackdrop.java"));
        String source = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        assertTrue(source.contains("GL11.GL_READ_BUFFER"), "capture must snapshot the read buffer");
        assertTrue(source.contains("sourceFramebuffer == 0 ? GL11.GL_BACK"),
                "the default framebuffer must explicitly read GL_BACK during live gameplay");
        assertTrue(source.contains("GL30.GL_COLOR_ATTACHMENT0"),
                "offscreen capture target must explicitly select color attachment 0");
        int bindSource = source.indexOf("GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sourceFramebuffer)");
        int saveSource = source.indexOf("int sourceReadBuffer = GL11.glGetInteger(GL11.GL_READ_BUFFER)");
        int restoreSource = source.indexOf("GL11.glReadBuffer(sourceReadBuffer)");
        int restoreCaller = source.indexOf("GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead)");
        assertTrue(bindSource >= 0 && bindSource < saveSource && saveSource < restoreSource && restoreSource < restoreCaller,
                "read-buffer selection belongs to the source FBO, not the caller's read binding");
        assertFalse(source.contains("GL11.glDrawBuffer(previousDrawBuffer)"),
                "calling glDrawBuffer on the caller's FBO would discard all but draw target 0");
        assertTrue(source.contains("GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, 0, previousColorMask)")
                        && source.contains("GL30.glColorMaski(0, false, false, false, true)"),
                "the alpha clear must preserve every color write mask other than index 0");
        assertTrue(source.contains("screenVisible != lastCaptureIncludedScreen"),
                "world/Screen transitions must refresh immediately rather than showing a stale game-only refraction");
    }
}
