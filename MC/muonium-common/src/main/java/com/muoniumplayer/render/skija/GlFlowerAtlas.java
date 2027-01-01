package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.BlossomMesh;

import java.nio.ByteBuffer;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL15.glBindBuffer;
import static org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER;
import static org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER_BINDING;
import static org.lwjgl.opengl.GL30.GL_R8;

/** Called inside the host GL state guard, on the renderer thread. */
final class GlFlowerAtlas implements BlossomMesh.Upload, AutoCloseable {
    int sprites, masks;

    void create() {
        if (glGetInteger(GL_MAX_TEXTURE_SIZE) < BlossomMesh.WIDTH)
            throw new IllegalStateException("Small GL texture limit");
        int unpack = begin();
        try {
            sprites = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, sprites);
            // All channels of the precalculated petal/leaf images have the same grayscale value.
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, BlossomMesh.SPRITE_WIDTH, BlossomMesh.SPRITE_HEIGHT,
                    0, GL_RGBA, GL_UNSIGNED_BYTE, BlossomMesh.sprites());
            masks = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, masks);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, BlossomMesh.WIDTH, BlossomMesh.HEIGHT, 0,
                    GL_RED, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        } finally {
            if (unpack != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack);
        }
    }

    private static int begin() {
        int unpack = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        if (unpack != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glActiveTexture(GL_TEXTURE0);
        return unpack;
    }

    void upload(BlossomMesh mesh) {
        int unpack = begin();
        try {
            glBindTexture(GL_TEXTURE_2D, masks);
            mesh.upload(this);
        } finally {
            if (unpack != 0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack);
        }
    }

    @Override public void copy(int x, int y, int w, int h, ByteBuffer pixels) {
        glTexSubImage2D(GL_TEXTURE_2D, 0, x, y, w, h, GL_RED, GL_UNSIGNED_BYTE, pixels);
    }

    @Override public void close() {
        if (sprites != 0) glDeleteTextures(sprites);
        if (masks != 0) glDeleteTextures(masks);
        sprites = masks = 0;
    }
}
