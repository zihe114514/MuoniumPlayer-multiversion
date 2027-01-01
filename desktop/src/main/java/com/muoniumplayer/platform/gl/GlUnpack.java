package com.muoniumplayer.platform.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL15.glBindBuffer;
import static org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER;
import static org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER_BINDING;

/** A single tightly packed client-memory upload, including calls outside a Skija frame. */
final class GlUnpack implements AutoCloseable {
    private final int buffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
    private final int length = glGetInteger(GL_UNPACK_ROW_LENGTH);
    private final int x = glGetInteger(GL_UNPACK_SKIP_PIXELS);
    private final int y = glGetInteger(GL_UNPACK_SKIP_ROWS);
    private final int alignment = glGetInteger(GL_UNPACK_ALIGNMENT);

    GlUnpack() {
        if (buffer != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        if (length != 0) glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        if (x != 0) glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
        if (y != 0) glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
        if (alignment != 4) glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    }

    @Override
    public void close() {
        if (alignment != 4) glPixelStorei(GL_UNPACK_ALIGNMENT, alignment);
        if (y != 0) glPixelStorei(GL_UNPACK_SKIP_ROWS, y);
        if (x != 0) glPixelStorei(GL_UNPACK_SKIP_PIXELS, x);
        if (length != 0) glPixelStorei(GL_UNPACK_ROW_LENGTH, length);
        if (buffer != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, buffer);
    }
}
