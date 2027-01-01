package com.muoniumplayer.compat.gl;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/**
 * 绕过 Angelica {@code GLSMRedirector} 字节码重定向的直通 LWJGL 3 OpenGL 调用层。
 *
 * <p>为什么必须这样做：Angelica 的 {@code GLSMRedirector} 会把所有直接字节码调用 {@code org/lwjgl/opengl/GL*}
 * （即使带 {@code @Lwjgl3Aware}）改写到 {@code GLStateManager}。而 {@code SkijaHost} 需要对原生 C++
 * Skia 修改过的真实 GPU 状态做「快照 → 还原」——如果还原调用被重定向到 {@code GLStateManager}，
 * 后者会因为自身 Java 缓存未变化而把所有还原调用静默吞成空操作，导致真实 GPU 永久残留 Skia 状态，
 * 引发 3D 世界漆黑/闪烁或 {@code NoSuchMethodError}。</p>
 *
 * <p>本类通过 {@code Class.forName + MethodHandles.findStatic} 在运行期解析真正的 LWJGL 3 静态方法，
 * 字节码中不含任何 {@code org/lwjgl/opengl/GL*} 方法指令，既 100% 不被重定向，又具备近零开销的 JIT 内联性能。</p>
 */
public final class RawGl {

    private static final String GL_PKG = "org.lwjgl.opengl.";

    private static final MethodHandle MH_GL_GET_STRING;
    private static final MethodHandle MH_GL_GET_INTEGER;
    private static final MethodHandle MH_GL_GET_INTEGERV;
    private static final MethodHandle MH_GL_GET_FLOAT;
    private static final MethodHandle MH_GL_GET_FLOATV;
    private static final MethodHandle MH_GL_IS_ENABLED;
    private static final MethodHandle MH_GL_ENABLE;
    private static final MethodHandle MH_GL_DISABLE;
    private static final MethodHandle MH_GL_VIEWPORT;
    private static final MethodHandle MH_GL_SCISSOR;
    private static final MethodHandle MH_GL_COLOR_MASK;
    private static final MethodHandle MH_GL_CLEAR_COLOR;
    private static final MethodHandle MH_GL_CLEAR;
    private static final MethodHandle MH_GL_DEPTH_MASK;
    private static final MethodHandle MH_GL_DEPTH_FUNC;
    private static final MethodHandle MH_GL_DEPTH_RANGE;
    private static final MethodHandle MH_GL_CULL_FACE;
    private static final MethodHandle MH_GL_FRONT_FACE;
    private static final MethodHandle MH_GL_POLYGON_OFFSET;
    private static final MethodHandle MH_GL_POLYGON_MODE;
    private static final MethodHandle MH_GL_LOGIC_OP;
    private static final MethodHandle MH_GL_PIXEL_STOREI;
    private static final MethodHandle MH_GL_READ_BUFFER;
    private static final MethodHandle MH_GL_DRAW_BUFFER;
    private static final MethodHandle MH_GL_DRAW_ARRAYS;
    private static final MethodHandle MH_GL_GET_BOOLEAN;
    private static final MethodHandle MH_GL_GET_ERROR;
    private static final MethodHandle MH_GL_READ_PIXELS_BYTE;
    private static final MethodHandle MH_GL_GEN_TEXTURES;
    private static final MethodHandle MH_GL_DELETE_TEXTURES;
    private static final MethodHandle MH_GL_BIND_TEXTURE;
    private static final MethodHandle MH_GL_TEX_PARAMETERI;
    private static final MethodHandle MH_GL_TEX_PARAMETERF;
    private static final MethodHandle MH_GL_TEX_IMAGE_2D_BYTE;
    private static final MethodHandle MH_GL_TEX_IMAGE_2D_INT;
    private static final MethodHandle MH_GL_TEX_SUB_IMAGE_2D_BYTE;
    private static final MethodHandle MH_GL_TEX_SUB_IMAGE_2D_INT;

    private static final MethodHandle MH_GL_ACTIVE_TEXTURE;
    private static final MethodHandle MH_GL_BLEND_FUNC_SEPARATE;
    private static final MethodHandle MH_GL_BLEND_COLOR;
    private static final MethodHandle MH_GL_BIND_BUFFER;

    private static final MethodHandle MH_GL_USE_PROGRAM;
    private static final MethodHandle MH_GL_BLEND_EQUATION_SEPARATE;
    private static final MethodHandle MH_GL_STENCIL_MASK_SEPARATE;
    private static final MethodHandle MH_GL_STENCIL_FUNC_SEPARATE;
    private static final MethodHandle MH_GL_STENCIL_OP_SEPARATE;
    private static final MethodHandle MH_GL_DRAW_BUFFERS_ARR;
    private static final MethodHandle MH_GL_ATTACH_SHADER;
    private static final MethodHandle MH_GL_COMPILE_SHADER;
    private static final MethodHandle MH_GL_CREATE_PROGRAM;
    private static final MethodHandle MH_GL_CREATE_SHADER;
    private static final MethodHandle MH_GL_DELETE_PROGRAM;
    private static final MethodHandle MH_GL_DELETE_SHADER;
    private static final MethodHandle MH_GL_GET_PROGRAMI;
    private static final MethodHandle MH_GL_GET_PROGRAM_INFO_LOG;
    private static final MethodHandle MH_GL_GET_SHADERI;
    private static final MethodHandle MH_GL_GET_SHADER_INFO_LOG;
    private static final MethodHandle MH_GL_GET_UNIFORM_LOCATION;
    private static final MethodHandle MH_GL_LINK_PROGRAM;
    private static final MethodHandle MH_GL_SHADER_SOURCE;
    private static final MethodHandle MH_GL_UNIFORM1I;
    private static final MethodHandle MH_GL_UNIFORM2I;

    private static final MethodHandle MH_GL_BIND_VERTEX_ARRAY;
    private static final MethodHandle MH_GL_GEN_VERTEX_ARRAYS;
    private static final MethodHandle MH_GL_DELETE_VERTEX_ARRAYS;
    private static final MethodHandle MH_GL_BLIT_FRAMEBUFFER;
    private static final MethodHandle MH_GL_COLOR_MASKI;
    private static final MethodHandle MH_GL_IS_ENABLEDI;
    private static final MethodHandle MH_GL_ENABLEI;
    private static final MethodHandle MH_GL_DISABLEI;
    private static final MethodHandle MH_GL_GET_INTEGERI_V;
    private static final MethodHandle MH_GL_GEN_FRAMEBUFFERS;
    private static final MethodHandle MH_GL_DELETE_FRAMEBUFFERS;
    private static final MethodHandle MH_GL_BIND_FRAMEBUFFER;
    private static final MethodHandle MH_GL_FRAMEBUFFER_TEXTURE_2D;
    private static final MethodHandle MH_GL_FRAMEBUFFER_RENDERBUFFER;
    private static final MethodHandle MH_GL_CHECK_FRAMEBUFFER_STATUS;
    private static final MethodHandle MH_GL_GEN_RENDERBUFFERS;
    private static final MethodHandle MH_GL_DELETE_RENDERBUFFERS;
    private static final MethodHandle MH_GL_BIND_RENDERBUFFER;
    private static final MethodHandle MH_GL_RENDERBUFFER_STORAGE;
    private static final MethodHandle MH_GL_GET_INTEGERI;
    private static final MethodHandle MH_GL_BIND_BUFFER_BASE;
    private static final MethodHandle MH_GL_BIND_BUFFER_RANGE;

    private static final MethodHandle MH_GL_GET_INTEGER64I;
    private static final MethodHandle MH_GL_BIND_SAMPLER;

    static {
        try {
            MethodHandles.Lookup l = MethodHandles.publicLookup();
            Class<?> gl11 = Class.forName(GL_PKG + "GL11");
            Class<?> gl13 = Class.forName(GL_PKG + "GL13");
            Class<?> gl14 = Class.forName(GL_PKG + "GL14");
            Class<?> gl15 = Class.forName(GL_PKG + "GL15");
            Class<?> gl20 = Class.forName(GL_PKG + "GL20");
            Class<?> gl30 = Class.forName(GL_PKG + "GL30");
            Class<?> gl32 = Class.forName(GL_PKG + "GL32");
            Class<?> gl33 = Class.forName(GL_PKG + "GL33");

            MH_GL_GET_STRING = l.findStatic(gl11, "glGetString", MethodType.methodType(String.class, int.class));
            MH_GL_GET_INTEGER = l.findStatic(gl11, "glGetInteger", MethodType.methodType(int.class, int.class));
            MH_GL_GET_INTEGERV = l.findStatic(gl11, "glGetIntegerv", MethodType.methodType(void.class, int.class, int[].class));
            MH_GL_GET_FLOAT = l.findStatic(gl11, "glGetFloat", MethodType.methodType(float.class, int.class));
            MH_GL_GET_FLOATV = l.findStatic(gl11, "glGetFloatv", MethodType.methodType(void.class, int.class, float[].class));
            MH_GL_IS_ENABLED = l.findStatic(gl11, "glIsEnabled", MethodType.methodType(boolean.class, int.class));
            MH_GL_ENABLE = l.findStatic(gl11, "glEnable", MethodType.methodType(void.class, int.class));
            MH_GL_DISABLE = l.findStatic(gl11, "glDisable", MethodType.methodType(void.class, int.class));
            MH_GL_VIEWPORT = l.findStatic(gl11, "glViewport", MethodType.methodType(void.class, int.class, int.class, int.class, int.class));
            MH_GL_SCISSOR = l.findStatic(gl11, "glScissor", MethodType.methodType(void.class, int.class, int.class, int.class, int.class));
            MH_GL_COLOR_MASK = l.findStatic(gl11, "glColorMask", MethodType.methodType(void.class, boolean.class, boolean.class, boolean.class, boolean.class));
            MH_GL_CLEAR_COLOR = l.findStatic(gl11, "glClearColor", MethodType.methodType(void.class, float.class, float.class, float.class, float.class));
            MH_GL_CLEAR = l.findStatic(gl11, "glClear", MethodType.methodType(void.class, int.class));
            MH_GL_DEPTH_MASK = l.findStatic(gl11, "glDepthMask", MethodType.methodType(void.class, boolean.class));
            MH_GL_DEPTH_FUNC = l.findStatic(gl11, "glDepthFunc", MethodType.methodType(void.class, int.class));
            MH_GL_DEPTH_RANGE = l.findStatic(gl11, "glDepthRange", MethodType.methodType(void.class, double.class, double.class));
            MH_GL_CULL_FACE = l.findStatic(gl11, "glCullFace", MethodType.methodType(void.class, int.class));
            MH_GL_FRONT_FACE = l.findStatic(gl11, "glFrontFace", MethodType.methodType(void.class, int.class));
            MH_GL_POLYGON_OFFSET = l.findStatic(gl11, "glPolygonOffset", MethodType.methodType(void.class, float.class, float.class));
            MH_GL_POLYGON_MODE = l.findStatic(gl11, "glPolygonMode", MethodType.methodType(void.class, int.class, int.class));
            MH_GL_LOGIC_OP = l.findStatic(gl11, "glLogicOp", MethodType.methodType(void.class, int.class));
            MH_GL_PIXEL_STOREI = l.findStatic(gl11, "glPixelStorei", MethodType.methodType(void.class, int.class, int.class));
            MH_GL_READ_BUFFER = l.findStatic(gl11, "glReadBuffer", MethodType.methodType(void.class, int.class));
            MH_GL_DRAW_BUFFER = l.findStatic(gl11, "glDrawBuffer", MethodType.methodType(void.class, int.class));
            MH_GL_DRAW_ARRAYS = l.findStatic(gl11, "glDrawArrays", MethodType.methodType(void.class, int.class, int.class, int.class));
            MH_GL_GET_BOOLEAN = l.findStatic(gl11, "glGetBoolean", MethodType.methodType(boolean.class, int.class));
            MH_GL_GET_ERROR = l.findStatic(gl11, "glGetError", MethodType.methodType(int.class));
            MH_GL_READ_PIXELS_BYTE = l.findStatic(gl11, "glReadPixels",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class, int.class, int.class, ByteBuffer.class));
            MH_GL_GEN_TEXTURES = l.findStatic(gl11, "glGenTextures", MethodType.methodType(int.class));
            MH_GL_DELETE_TEXTURES = l.findStatic(gl11, "glDeleteTextures", MethodType.methodType(void.class, int.class));
            MH_GL_BIND_TEXTURE = l.findStatic(gl11, "glBindTexture", MethodType.methodType(void.class, int.class, int.class));
            MH_GL_TEX_PARAMETERI = l.findStatic(gl11, "glTexParameteri", MethodType.methodType(void.class, int.class, int.class, int.class));
            MH_GL_TEX_PARAMETERF = l.findStatic(gl11, "glTexParameterf", MethodType.methodType(void.class, int.class, int.class, float.class));
            MH_GL_TEX_IMAGE_2D_BYTE = l.findStatic(gl11, "glTexImage2D",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, ByteBuffer.class));
            MH_GL_TEX_IMAGE_2D_INT = l.findStatic(gl11, "glTexImage2D",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, IntBuffer.class));
            MH_GL_TEX_SUB_IMAGE_2D_BYTE = l.findStatic(gl11, "glTexSubImage2D",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, ByteBuffer.class));
            MH_GL_TEX_SUB_IMAGE_2D_INT = l.findStatic(gl11, "glTexSubImage2D",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, IntBuffer.class));

            MH_GL_ACTIVE_TEXTURE = l.findStatic(gl13, "glActiveTexture", MethodType.methodType(void.class, int.class));
            MH_GL_BLEND_FUNC_SEPARATE = l.findStatic(gl14, "glBlendFuncSeparate",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class));
            MH_GL_BLEND_COLOR = l.findStatic(gl14, "glBlendColor",
                    MethodType.methodType(void.class, float.class, float.class, float.class, float.class));
            MH_GL_BIND_BUFFER = l.findStatic(gl15, "glBindBuffer", MethodType.methodType(void.class, int.class, int.class));

            MH_GL_USE_PROGRAM = l.findStatic(gl20, "glUseProgram", MethodType.methodType(void.class, int.class));
            MH_GL_BLEND_EQUATION_SEPARATE = l.findStatic(gl20, "glBlendEquationSeparate",
                    MethodType.methodType(void.class, int.class, int.class));
            MH_GL_STENCIL_MASK_SEPARATE = l.findStatic(gl20, "glStencilMaskSeparate",
                    MethodType.methodType(void.class, int.class, int.class));
            MH_GL_STENCIL_FUNC_SEPARATE = l.findStatic(gl20, "glStencilFuncSeparate",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class));
            MH_GL_STENCIL_OP_SEPARATE = l.findStatic(gl20, "glStencilOpSeparate",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class));
            MH_GL_DRAW_BUFFERS_ARR = l.findStatic(gl20, "glDrawBuffers", MethodType.methodType(void.class, int[].class));
            MH_GL_ATTACH_SHADER = l.findStatic(gl20, "glAttachShader", MethodType.methodType(void.class, int.class, int.class));
            MH_GL_COMPILE_SHADER = l.findStatic(gl20, "glCompileShader", MethodType.methodType(void.class, int.class));
            MH_GL_CREATE_PROGRAM = l.findStatic(gl20, "glCreateProgram", MethodType.methodType(int.class));
            MH_GL_CREATE_SHADER = l.findStatic(gl20, "glCreateShader", MethodType.methodType(int.class, int.class));
            MH_GL_DELETE_PROGRAM = l.findStatic(gl20, "glDeleteProgram", MethodType.methodType(void.class, int.class));
            MH_GL_DELETE_SHADER = l.findStatic(gl20, "glDeleteShader", MethodType.methodType(void.class, int.class));
            MH_GL_GET_PROGRAMI = l.findStatic(gl20, "glGetProgrami", MethodType.methodType(int.class, int.class, int.class));
            MH_GL_GET_PROGRAM_INFO_LOG = l.findStatic(gl20, "glGetProgramInfoLog", MethodType.methodType(String.class, int.class));
            MH_GL_GET_SHADERI = l.findStatic(gl20, "glGetShaderi", MethodType.methodType(int.class, int.class, int.class));
            MH_GL_GET_SHADER_INFO_LOG = l.findStatic(gl20, "glGetShaderInfoLog", MethodType.methodType(String.class, int.class));
            MH_GL_GET_UNIFORM_LOCATION = l.findStatic(gl20, "glGetUniformLocation", MethodType.methodType(int.class, int.class, CharSequence.class));
            MH_GL_LINK_PROGRAM = l.findStatic(gl20, "glLinkProgram", MethodType.methodType(void.class, int.class));
            MH_GL_SHADER_SOURCE = l.findStatic(gl20, "glShaderSource", MethodType.methodType(void.class, int.class, CharSequence.class));
            MH_GL_UNIFORM1I = l.findStatic(gl20, "glUniform1i", MethodType.methodType(void.class, int.class, int.class));
            MH_GL_UNIFORM2I = l.findStatic(gl20, "glUniform2i", MethodType.methodType(void.class, int.class, int.class, int.class));

            MH_GL_BIND_VERTEX_ARRAY = l.findStatic(gl30, "glBindVertexArray", MethodType.methodType(void.class, int.class));
            MH_GL_GEN_VERTEX_ARRAYS = l.findStatic(gl30, "glGenVertexArrays", MethodType.methodType(int.class));
            MH_GL_DELETE_VERTEX_ARRAYS = l.findStatic(gl30, "glDeleteVertexArrays", MethodType.methodType(void.class, int.class));
            MH_GL_BLIT_FRAMEBUFFER = l.findStatic(gl30, "glBlitFramebuffer",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class,
                            int.class, int.class, int.class, int.class, int.class, int.class));
            MH_GL_COLOR_MASKI = l.findStatic(gl30, "glColorMaski",
                    MethodType.methodType(void.class, int.class, boolean.class, boolean.class, boolean.class, boolean.class));
            MH_GL_IS_ENABLEDI = l.findStatic(gl30, "glIsEnabledi",
                    MethodType.methodType(boolean.class, int.class, int.class));
            MH_GL_ENABLEI = l.findStatic(gl30, "glEnablei",
                    MethodType.methodType(void.class, int.class, int.class));
            MH_GL_DISABLEI = l.findStatic(gl30, "glDisablei",
                    MethodType.methodType(void.class, int.class, int.class));
            MH_GL_GET_INTEGERI_V = l.findStatic(gl30, "glGetIntegeri_v",
                    MethodType.methodType(void.class, int.class, int.class, int[].class));
            MH_GL_GEN_FRAMEBUFFERS = l.findStatic(gl30, "glGenFramebuffers", MethodType.methodType(int.class));
            MH_GL_DELETE_FRAMEBUFFERS = l.findStatic(gl30, "glDeleteFramebuffers", MethodType.methodType(void.class, int.class));
            MH_GL_BIND_FRAMEBUFFER = l.findStatic(gl30, "glBindFramebuffer", MethodType.methodType(void.class, int.class, int.class));
            MH_GL_FRAMEBUFFER_TEXTURE_2D = l.findStatic(gl30, "glFramebufferTexture2D",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class, int.class));
            MH_GL_FRAMEBUFFER_RENDERBUFFER = l.findStatic(gl30, "glFramebufferRenderbuffer",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class));
            MH_GL_CHECK_FRAMEBUFFER_STATUS = l.findStatic(gl30, "glCheckFramebufferStatus",
                    MethodType.methodType(int.class, int.class));
            MH_GL_GEN_RENDERBUFFERS = l.findStatic(gl30, "glGenRenderbuffers", MethodType.methodType(int.class));
            MH_GL_DELETE_RENDERBUFFERS = l.findStatic(gl30, "glDeleteRenderbuffers", MethodType.methodType(void.class, int.class));
            MH_GL_BIND_RENDERBUFFER = l.findStatic(gl30, "glBindRenderbuffer", MethodType.methodType(void.class, int.class, int.class));
            MH_GL_RENDERBUFFER_STORAGE = l.findStatic(gl30, "glRenderbufferStorage",
                    MethodType.methodType(void.class, int.class, int.class, int.class, int.class));
            MH_GL_GET_INTEGERI = l.findStatic(gl30, "glGetIntegeri", MethodType.methodType(int.class, int.class, int.class));
            MH_GL_BIND_BUFFER_BASE = l.findStatic(gl30, "glBindBufferBase",
                    MethodType.methodType(void.class, int.class, int.class, int.class));
            MH_GL_BIND_BUFFER_RANGE = l.findStatic(gl30, "glBindBufferRange",
                    MethodType.methodType(void.class, int.class, int.class, int.class, long.class, long.class));

            MH_GL_GET_INTEGER64I = l.findStatic(gl32, "glGetInteger64i", MethodType.methodType(long.class, int.class, int.class));
            MH_GL_BIND_SAMPLER = l.findStatic(gl33, "glBindSampler", MethodType.methodType(void.class, int.class, int.class));
        } catch (Throwable t) {
            throw new ExceptionInInitializerError(t);
        }
    }

    private RawGl() {
    }

    private static RuntimeException rethrow(Throwable t) {
        if (t instanceof RuntimeException) {
            return (RuntimeException) t;
        }
        if (t instanceof Error) {
            throw (Error) t;
        }
        return new RuntimeException(t);
    }

    public static String glGetString(int name) {
        try { return (String) MH_GL_GET_STRING.invokeExact(name); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGetInteger(int pname) {
        try { return (int) MH_GL_GET_INTEGER.invokeExact(pname); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glGetIntegerv(int pname, int[] params) {
        try { MH_GL_GET_INTEGERV.invokeExact(pname, params); } catch (Throwable t) { throw rethrow(t); }
    }

    public static float glGetFloat(int pname) {
        try { return (float) MH_GL_GET_FLOAT.invokeExact(pname); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glGetFloatv(int pname, float[] params) {
        try { MH_GL_GET_FLOATV.invokeExact(pname, params); } catch (Throwable t) { throw rethrow(t); }
    }

    public static boolean glIsEnabled(int cap) {
        try { return (boolean) MH_GL_IS_ENABLED.invokeExact(cap); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glEnable(int cap) {
        try { MH_GL_ENABLE.invokeExact(cap); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDisable(int cap) {
        try { MH_GL_DISABLE.invokeExact(cap); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glViewport(int x, int y, int w, int h) {
        try { MH_GL_VIEWPORT.invokeExact(x, y, w, h); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glScissor(int x, int y, int w, int h) {
        try { MH_GL_SCISSOR.invokeExact(x, y, w, h); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glColorMask(boolean r, boolean g, boolean b, boolean a) {
        try { MH_GL_COLOR_MASK.invokeExact(r, g, b, a); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glClearColor(float r, float g, float b, float a) {
        try { MH_GL_CLEAR_COLOR.invokeExact(r, g, b, a); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glClear(int mask) {
        try { MH_GL_CLEAR.invokeExact(mask); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDepthMask(boolean flag) {
        try { MH_GL_DEPTH_MASK.invokeExact(flag); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDepthFunc(int func) {
        try { MH_GL_DEPTH_FUNC.invokeExact(func); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDepthRange(double nearVal, double farVal) {
        try { MH_GL_DEPTH_RANGE.invokeExact(nearVal, farVal); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glCullFace(int mode) {
        try { MH_GL_CULL_FACE.invokeExact(mode); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glFrontFace(int dir) {
        try { MH_GL_FRONT_FACE.invokeExact(dir); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glPolygonOffset(float factor, float units) {
        try { MH_GL_POLYGON_OFFSET.invokeExact(factor, units); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glPolygonMode(int face, int mode) {
        try { MH_GL_POLYGON_MODE.invokeExact(face, mode); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glLogicOp(int op) {
        try { MH_GL_LOGIC_OP.invokeExact(op); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glPixelStorei(int pname, int param) {
        try { MH_GL_PIXEL_STOREI.invokeExact(pname, param); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glReadBuffer(int src) {
        try { MH_GL_READ_BUFFER.invokeExact(src); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDrawBuffer(int buf) {
        try { MH_GL_DRAW_BUFFER.invokeExact(buf); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGenTextures() {
        try { return (int) MH_GL_GEN_TEXTURES.invokeExact(); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDeleteTextures(int tex) {
        try { MH_GL_DELETE_TEXTURES.invokeExact(tex); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBindTexture(int target, int tex) {
        try { MH_GL_BIND_TEXTURE.invokeExact(target, tex); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glTexParameteri(int target, int pname, int param) {
        try { MH_GL_TEX_PARAMETERI.invokeExact(target, pname, param); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glTexParameterf(int target, int pname, float param) {
        try { MH_GL_TEX_PARAMETERF.invokeExact(target, pname, param); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glTexImage2D(int target, int level, int internalFormat, int width, int height,
                                    int border, int format, int type, ByteBuffer pixels) {
        try { MH_GL_TEX_IMAGE_2D_BYTE.invokeExact(target, level, internalFormat, width, height, border, format, type, pixels); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glTexImage2D(int target, int level, int internalFormat, int width, int height,
                                    int border, int format, int type, IntBuffer pixels) {
        try { MH_GL_TEX_IMAGE_2D_INT.invokeExact(target, level, internalFormat, width, height, border, format, type, pixels); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glTexSubImage2D(int target, int level, int xOffset, int yOffset,
                                       int width, int height, int format, int type, ByteBuffer pixels) {
        try { MH_GL_TEX_SUB_IMAGE_2D_BYTE.invokeExact(target, level, xOffset, yOffset, width, height, format, type, pixels); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glTexSubImage2D(int target, int level, int xOffset, int yOffset,
                                       int width, int height, int format, int type, IntBuffer pixels) {
        try { MH_GL_TEX_SUB_IMAGE_2D_INT.invokeExact(target, level, xOffset, yOffset, width, height, format, type, pixels); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glActiveTexture(int texture) {
        try { MH_GL_ACTIVE_TEXTURE.invokeExact(texture); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBlendFuncSeparate(int sRgb, int dRgb, int sAlpha, int dAlpha) {
        try { MH_GL_BLEND_FUNC_SEPARATE.invokeExact(sRgb, dRgb, sAlpha, dAlpha); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBlendColor(float r, float g, float b, float a) {
        try { MH_GL_BLEND_COLOR.invokeExact(r, g, b, a); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBindBuffer(int target, int buffer) {
        try { MH_GL_BIND_BUFFER.invokeExact(target, buffer); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glUseProgram(int program) {
        try { MH_GL_USE_PROGRAM.invokeExact(program); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBlendEquationSeparate(int modeRgb, int modeAlpha) {
        try { MH_GL_BLEND_EQUATION_SEPARATE.invokeExact(modeRgb, modeAlpha); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glStencilMaskSeparate(int face, int mask) {
        try { MH_GL_STENCIL_MASK_SEPARATE.invokeExact(face, mask); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glStencilFuncSeparate(int face, int func, int ref, int mask) {
        try { MH_GL_STENCIL_FUNC_SEPARATE.invokeExact(face, func, ref, mask); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glStencilOpSeparate(int face, int sfail, int dpfail, int dppass) {
        try { MH_GL_STENCIL_OP_SEPARATE.invokeExact(face, sfail, dpfail, dppass); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDrawBuffers(int[] bufs) {
        try { MH_GL_DRAW_BUFFERS_ARR.invokeExact(bufs); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBindVertexArray(int array) {
        try { MH_GL_BIND_VERTEX_ARRAY.invokeExact(array); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGenFramebuffers() {
        try { return (int) MH_GL_GEN_FRAMEBUFFERS.invokeExact(); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDeleteFramebuffers(int fb) {
        try { MH_GL_DELETE_FRAMEBUFFERS.invokeExact(fb); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBindFramebuffer(int target, int fb) {
        try { MH_GL_BIND_FRAMEBUFFER.invokeExact(target, fb); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glFramebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        try { MH_GL_FRAMEBUFFER_TEXTURE_2D.invokeExact(target, attachment, textarget, texture, level); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glFramebufferRenderbuffer(int target, int attachment, int rbTarget, int rb) {
        try { MH_GL_FRAMEBUFFER_RENDERBUFFER.invokeExact(target, attachment, rbTarget, rb); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static int glCheckFramebufferStatus(int target) {
        try { return (int) MH_GL_CHECK_FRAMEBUFFER_STATUS.invokeExact(target); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGenRenderbuffers() {
        try { return (int) MH_GL_GEN_RENDERBUFFERS.invokeExact(); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDeleteRenderbuffers(int rb) {
        try { MH_GL_DELETE_RENDERBUFFERS.invokeExact(rb); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBindRenderbuffer(int target, int rb) {
        try { MH_GL_BIND_RENDERBUFFER.invokeExact(target, rb); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glRenderbufferStorage(int target, int internalFormat, int width, int height) {
        try { MH_GL_RENDERBUFFER_STORAGE.invokeExact(target, internalFormat, width, height); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGetIntegeri(int target, int index) {
        try { return (int) MH_GL_GET_INTEGERI.invokeExact(target, index); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBindBufferBase(int target, int index, int buffer) {
        try { MH_GL_BIND_BUFFER_BASE.invokeExact(target, index, buffer); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBindBufferRange(int target, int index, int buffer, long offset, long size) {
        try { MH_GL_BIND_BUFFER_RANGE.invokeExact(target, index, buffer, offset, size); } catch (Throwable t) { throw rethrow(t); }
    }

    public static long glGetInteger64i(int target, int index) {
        try { return (long) MH_GL_GET_INTEGER64I.invokeExact(target, index); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBindSampler(int unit, int sampler) {
        try { MH_GL_BIND_SAMPLER.invokeExact(unit, sampler); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDrawArrays(int mode, int first, int count) {
        try { MH_GL_DRAW_ARRAYS.invokeExact(mode, first, count); } catch (Throwable t) { throw rethrow(t); }
    }

    public static boolean glGetBoolean(int pname) {
        try { return (boolean) MH_GL_GET_BOOLEAN.invokeExact(pname); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGetError() {
        try { return (int) MH_GL_GET_ERROR.invokeExact(); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glReadPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        try { MH_GL_READ_PIXELS_BYTE.invokeExact(x, y, width, height, format, type, pixels); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glAttachShader(int program, int shader) {
        try { MH_GL_ATTACH_SHADER.invokeExact(program, shader); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glCompileShader(int shader) {
        try { MH_GL_COMPILE_SHADER.invokeExact(shader); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glCreateProgram() {
        try { return (int) MH_GL_CREATE_PROGRAM.invokeExact(); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glCreateShader(int type) {
        try { return (int) MH_GL_CREATE_SHADER.invokeExact(type); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDeleteProgram(int program) {
        try { MH_GL_DELETE_PROGRAM.invokeExact(program); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDeleteShader(int shader) {
        try { MH_GL_DELETE_SHADER.invokeExact(shader); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGetProgrami(int program, int pname) {
        try { return (int) MH_GL_GET_PROGRAMI.invokeExact(program, pname); } catch (Throwable t) { throw rethrow(t); }
    }

    public static String glGetProgramInfoLog(int program) {
        try { return (String) MH_GL_GET_PROGRAM_INFO_LOG.invokeExact(program); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGetShaderi(int shader, int pname) {
        try { return (int) MH_GL_GET_SHADERI.invokeExact(shader, pname); } catch (Throwable t) { throw rethrow(t); }
    }

    public static String glGetShaderInfoLog(int shader) {
        try { return (String) MH_GL_GET_SHADER_INFO_LOG.invokeExact(shader); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGetUniformLocation(int program, CharSequence name) {
        try { return (int) MH_GL_GET_UNIFORM_LOCATION.invokeExact(program, name); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glLinkProgram(int program) {
        try { MH_GL_LINK_PROGRAM.invokeExact(program); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glShaderSource(int shader, CharSequence source) {
        try { MH_GL_SHADER_SOURCE.invokeExact(shader, source); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glUniform1i(int location, int v0) {
        try { MH_GL_UNIFORM1I.invokeExact(location, v0); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glUniform2i(int location, int x, int y) {
        try { MH_GL_UNIFORM2I.invokeExact(location, x, y); } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGenVertexArrays() {
        try { return (int) MH_GL_GEN_VERTEX_ARRAYS.invokeExact(); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDeleteVertexArrays(int array) {
        try { MH_GL_DELETE_VERTEX_ARRAYS.invokeExact(array); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBlitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1,
                                         int dstX0, int dstY0, int dstX1, int dstY1,
                                         int mask, int filter) {
        try {
            MH_GL_BLIT_FRAMEBUFFER.invokeExact(srcX0, srcY0, srcX1, srcY1,
                    dstX0, dstY0, dstX1, dstY1, mask, filter);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public static void glColorMaski(int buf, boolean r, boolean g, boolean b, boolean a) {
        try { MH_GL_COLOR_MASKI.invokeExact(buf, r, g, b, a); } catch (Throwable t) { throw rethrow(t); }
    }

    public static boolean glIsEnabledi(int target, int index) {
        try { return (boolean) MH_GL_IS_ENABLEDI.invokeExact(target, index); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glEnablei(int target, int index) {
        try { MH_GL_ENABLEI.invokeExact(target, index); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDisablei(int target, int index) {
        try { MH_GL_DISABLEI.invokeExact(target, index); } catch (Throwable t) { throw rethrow(t); }
    }

    public static void glGetIntegeri_v(int target, int index, int[] data) {
        try { MH_GL_GET_INTEGERI_V.invokeExact(target, index, data); } catch (Throwable t) { throw rethrow(t); }
    }

    /** 按 LWJGL 3.4.3 的实际声明延迟链接。未使用歌词绘制时不初始化这一组。 */
    private static final class LyricCalls {
        private static MethodHandle bind(String type, String name, Class<?> result, Class<?>... params) {
            try {
                return MethodHandles.publicLookup().findStatic(Class.forName(GL_PKG + type), name,
                        MethodType.methodType(result, params));
            } catch (ReflectiveOperationException error) {
                throw new ExceptionInInitializerError(error);
            }
        }

        static final MethodHandle BLEND_EQUATION_ARB = bind("ARBDrawBuffersBlend", "glBlendEquationSeparateiARB",
                void.class, int.class, int.class, int.class);
        static final MethodHandle BLEND_FUNC_ARB = bind("ARBDrawBuffersBlend", "glBlendFuncSeparateiARB",
                void.class, int.class, int.class, int.class, int.class, int.class);
        static final MethodHandle COPY_IMAGE = bind("ARBCopyImage", "glCopyImageSubData",
                void.class, int.class, int.class, int.class, int.class, int.class, int.class,
                int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class);
        static final MethodHandle TEXTURE_LEVEL_PARAM = bind("ARBDirectStateAccess", "glGetTextureLevelParameteri",
                int.class, int.class, int.class, int.class);
        static final MethodHandle TEXTURE_PARAM = bind("ARBDirectStateAccess", "glGetTextureParameteri",
                int.class, int.class, int.class);
        static final MethodHandle GL_BLEND_EQUATION = bind("GL14", "glBlendEquation",
                void.class, int.class);
        static final MethodHandle GL_BLEND_EQUATION_SEPARATEI = bind("GL40", "glBlendEquationSeparatei",
                void.class, int.class, int.class, int.class);
        static final MethodHandle GL_BLEND_FUNC = bind("GL11", "glBlendFunc",
                void.class, int.class, int.class);
        static final MethodHandle GL_BLEND_FUNC_SEPARATEI = bind("GL40", "glBlendFuncSeparatei",
                void.class, int.class, int.class, int.class, int.class, int.class);
        static final MethodHandle GL_BUFFER_DATA_BYTES = bind("GL15", "glBufferData",
                void.class, int.class, long.class, int.class);
        static final MethodHandle GL_BUFFER_SUB_DATA_BUFFER = bind("GL15", "glBufferSubData",
                void.class, int.class, long.class, ByteBuffer.class);
        static final MethodHandle GL_BUFFER_DATA_BUFFER = bind("GL15", "glBufferData",
                void.class, int.class, ByteBuffer.class, int.class);
        static final MethodHandle GL_BUFFER_DATA_ARRAY = bind("GL15", "glBufferData",
                void.class, int.class, int[].class, int.class);
        static final MethodHandle GL_CLEAR_BUFFERFV = bind("GL30", "glClearBufferfv",
                void.class, int.class, int.class, float[].class);
        static final MethodHandle GL_CLIENT_WAIT_SYNC = bind("GL32", "glClientWaitSync",
                int.class, long.class, int.class, long.class);
        static final MethodHandle GL_DELETE_BUFFERS = bind("GL15", "glDeleteBuffers",
                void.class, int.class);
        static final MethodHandle GL_DELETE_SAMPLERS = bind("GL33", "glDeleteSamplers",
                void.class, int.class);
        static final MethodHandle GL_DELETE_SYNC = bind("GL32", "glDeleteSync",
                void.class, long.class);
        static final MethodHandle GL_DRAW_ARRAYS_INSTANCED = bind("GL31", "glDrawArraysInstanced",
                void.class, int.class, int.class, int.class, int.class);
        static final MethodHandle GL_DRAW_ELEMENTS = bind("GL11", "glDrawElements",
                void.class, int.class, int.class, int.class, long.class);
        static final MethodHandle GL_ENABLE_VERTEX_ATTRIB_ARRAY = bind("GL20", "glEnableVertexAttribArray",
                void.class, int.class);
        static final MethodHandle GL_FENCE_SYNC = bind("GL32", "glFenceSync",
                long.class, int.class, int.class);
        static final MethodHandle GL_FLUSH = bind("GL11", "glFlush",
                void.class);
        static final MethodHandle GL_GEN_BUFFERS = bind("GL15", "glGenBuffers",
                int.class);
        static final MethodHandle GL_GEN_SAMPLERS = bind("GL33", "glGenSamplers",
                int.class);
        static final MethodHandle GL_GET_ATTRIB_LOCATION = bind("GL20", "glGetAttribLocation",
                int.class, int.class, CharSequence.class);
        static final MethodHandle GL_SAMPLER_PARAMETERI = bind("GL33", "glSamplerParameteri",
                void.class, int.class, int.class, int.class);
        static final MethodHandle GL_TEX_IMAGE2D = bind("GL11", "glTexImage2D",
                void.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int[].class);
        static final MethodHandle GL_UNIFORM1F = bind("GL20", "glUniform1f",
                void.class, int.class, float.class);
        static final MethodHandle GL_UNIFORM2F = bind("GL20", "glUniform2f",
                void.class, int.class, float.class, float.class);
        static final MethodHandle GL_UNIFORM4F = bind("GL20", "glUniform4f",
                void.class, int.class, float.class, float.class, float.class, float.class);
        static final MethodHandle GL_UNIFORM4FV_BUFFER = bind("GL20", "glUniform4fv",
                void.class, int.class, java.nio.FloatBuffer.class);
        static final MethodHandle GL_UNIFORM4FV_ARRAY = bind("GL20", "glUniform4fv",
                void.class, int.class, float[].class);
        static final MethodHandle GL_UNIFORM4UIV = bind("GL30", "glUniform4uiv",
                void.class, int.class, IntBuffer.class);
        static final MethodHandle GL_UNIFORM_MATRIX4FV = bind("GL20", "glUniformMatrix4fv",
                void.class, int.class, boolean.class, float[].class);
        static final MethodHandle GL_VERTEX_ATTRIB_POINTER = bind("GL20", "glVertexAttribPointer",
                void.class, int.class, int.class, int.class, boolean.class, int.class, long.class);
    }

    public static void glBlendEquation(int mode) {
        try { LyricCalls.GL_BLEND_EQUATION.invokeExact(mode); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBlendEquationSeparateiARB(int index, int rgb, int alpha) {
        try { LyricCalls.BLEND_EQUATION_ARB.invokeExact(index, rgb, alpha); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBlendFuncSeparateiARB(int index, int source, int dest, int sourceAlpha, int destAlpha) {
        try { LyricCalls.BLEND_FUNC_ARB.invokeExact(index, source, dest, sourceAlpha, destAlpha); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glCopyImageSubData(int source, int sourceTarget, int sourceLevel, int sx, int sy, int sz,
                                          int target, int targetType, int targetLevel, int x, int y, int z,
                                          int width, int height, int depth) {
        try {
            LyricCalls.COPY_IMAGE.invokeExact(source, sourceTarget, sourceLevel, sx, sy, sz,
                    target, targetType, targetLevel, x, y, z, width, height, depth);
        } catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGetTextureLevelParameteri(int texture, int level, int param) {
        try { return (int) LyricCalls.TEXTURE_LEVEL_PARAM.invokeExact(texture, level, param); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGetTextureParameteri(int texture, int param) {
        try { return (int) LyricCalls.TEXTURE_PARAM.invokeExact(texture, param); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBlendEquationSeparatei(int index, int rgb, int alpha) {
        try { LyricCalls.GL_BLEND_EQUATION_SEPARATEI.invokeExact(index, rgb, alpha); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBlendFunc(int source, int dest) {
        try { LyricCalls.GL_BLEND_FUNC.invokeExact(source, dest); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBlendFuncSeparatei(int index, int source, int dest, int sourceAlpha, int destAlpha) {
        try { LyricCalls.GL_BLEND_FUNC_SEPARATEI.invokeExact(index, source, dest, sourceAlpha, destAlpha); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBufferData(int target, long size, int usage) {
        try { LyricCalls.GL_BUFFER_DATA_BYTES.invokeExact(target, size, usage); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBufferSubData(int target, long offset, ByteBuffer data) {
        try { LyricCalls.GL_BUFFER_SUB_DATA_BUFFER.invokeExact(target, offset, data); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBufferData(int target, ByteBuffer data, int usage) {
        try { LyricCalls.GL_BUFFER_DATA_BUFFER.invokeExact(target, data, usage); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glBufferData(int target, int[] data, int usage) {
        try { LyricCalls.GL_BUFFER_DATA_ARRAY.invokeExact(target, data, usage); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glClearBufferfv(int buffer, int index, float[] values) {
        try { LyricCalls.GL_CLEAR_BUFFERFV.invokeExact(buffer, index, values); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static int glClientWaitSync(long sync, int flags, long timeout) {
        try { return (int) LyricCalls.GL_CLIENT_WAIT_SYNC.invokeExact(sync, flags, timeout); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDeleteBuffers(int id) {
        try { LyricCalls.GL_DELETE_BUFFERS.invokeExact(id); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDeleteSamplers(int id) {
        try { LyricCalls.GL_DELETE_SAMPLERS.invokeExact(id); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDeleteSync(long sync) {
        try { LyricCalls.GL_DELETE_SYNC.invokeExact(sync); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDrawArraysInstanced(int mode, int first, int count, int instances) {
        try { LyricCalls.GL_DRAW_ARRAYS_INSTANCED.invokeExact(mode, first, count, instances); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glDrawElements(int mode, int count, int type, long offset) {
        try { LyricCalls.GL_DRAW_ELEMENTS.invokeExact(mode, count, type, offset); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glEnableVertexAttribArray(int index) {
        try { LyricCalls.GL_ENABLE_VERTEX_ATTRIB_ARRAY.invokeExact(index); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static long glFenceSync(int condition, int flags) {
        try { return (long) LyricCalls.GL_FENCE_SYNC.invokeExact(condition, flags); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glFlush() {
        try { LyricCalls.GL_FLUSH.invokeExact(); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGenBuffers() {
        try { return (int) LyricCalls.GL_GEN_BUFFERS.invokeExact(); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGenSamplers() {
        try { return (int) LyricCalls.GL_GEN_SAMPLERS.invokeExact(); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static int glGetAttribLocation(int program, CharSequence name) {
        try { return (int) LyricCalls.GL_GET_ATTRIB_LOCATION.invokeExact(program, name); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glSamplerParameteri(int sampler, int name, int value) {
        try { LyricCalls.GL_SAMPLER_PARAMETERI.invokeExact(sampler, name, value); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glTexImage2D(int target, int level, int internal, int width, int height, int border, int format, int type, int[] data) {
        try { LyricCalls.GL_TEX_IMAGE2D.invokeExact(target, level, internal, width, height, border, format, type, data); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glUniform1f(int location, float value) {
        try { LyricCalls.GL_UNIFORM1F.invokeExact(location, value); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glUniform2f(int location, float x, float y) {
        try { LyricCalls.GL_UNIFORM2F.invokeExact(location, x, y); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glUniform4f(int location, float x, float y, float z, float w) {
        try { LyricCalls.GL_UNIFORM4F.invokeExact(location, x, y, z, w); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glUniform4fv(int location, java.nio.FloatBuffer values) {
        try { LyricCalls.GL_UNIFORM4FV_BUFFER.invokeExact(location, values); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glUniform4fv(int location, float[] values) {
        try { LyricCalls.GL_UNIFORM4FV_ARRAY.invokeExact(location, values); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glUniform4uiv(int location, IntBuffer values) {
        try { LyricCalls.GL_UNIFORM4UIV.invokeExact(location, values); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glUniformMatrix4fv(int location, boolean transpose, float[] matrix) {
        try { LyricCalls.GL_UNIFORM_MATRIX4FV.invokeExact(location, transpose, matrix); }
        catch (Throwable t) { throw rethrow(t); }
    }

    public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long offset) {
        try { LyricCalls.GL_VERTEX_ATTRIB_POINTER.invokeExact(index, size, type, normalized, stride, offset); }
        catch (Throwable t) { throw rethrow(t); }
    }
}
