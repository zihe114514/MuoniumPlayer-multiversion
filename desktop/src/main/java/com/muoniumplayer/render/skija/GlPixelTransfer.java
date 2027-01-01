package com.muoniumplayer.render.skija;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL15.glBindBuffer;
import static org.lwjgl.opengl.GL15.glIsBuffer;
import static org.lwjgl.opengl.GL21.*;

/** Borrowed bindings only. The caller snapshots UNPACK layout alongside the other host state. */
final class GlPixelTransfer {
    private int pack, unpack, rowLength, skipPixels, skipRows, alignment;

    void capture() {
        pack = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
        unpack = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        rowLength = glGetInteger(GL_PACK_ROW_LENGTH);
        skipPixels = glGetInteger(GL_PACK_SKIP_PIXELS);
        skipRows = glGetInteger(GL_PACK_SKIP_ROWS);
        alignment = glGetInteger(GL_PACK_ALIGNMENT);
    }

    static void prepareClientMemory() {
        // A bound PBO changes a client pointer into a buffer offset, even for a null allocation.
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
        glPixelStorei(GL_PACK_ROW_LENGTH, 0);
        glPixelStorei(GL_PACK_SKIP_PIXELS, 0);
        glPixelStorei(GL_PACK_SKIP_ROWS, 0);
        glPixelStorei(GL_PACK_ALIGNMENT, 4);
    }

    void restore() {
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, live(unpack));
        glBindBuffer(GL_PIXEL_PACK_BUFFER, live(pack));
        glPixelStorei(GL_PACK_ROW_LENGTH, rowLength);
        glPixelStorei(GL_PACK_SKIP_PIXELS, skipPixels);
        glPixelStorei(GL_PACK_SKIP_ROWS, skipRows);
        glPixelStorei(GL_PACK_ALIGNMENT, alignment);
    }

    private static int live(int id) {
        return id != 0 && glIsBuffer(id) ? id : 0;
    }
}
