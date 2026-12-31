package com.muoniumplayer.loader.transform;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;

/** Forge 1614, MCP stable_12 or post-deobfuscation SRG names. */
public final class PlayerTransformer implements IClassTransformer {
    private static final String HOOK = "com/muoniumplayer/compat/mc/PlayerEffects";
    private static final String ENTITY = "Lnet/minecraft/entity/Entity;";
    private static final String LIVING = "Lnet/minecraft/entity/EntityLivingBase;";
    private static final String RENDER = "net/minecraft/client/renderer/entity/Render";

    public byte[] transform(String raw, String name, byte[] bytes) {
        if (bytes == null || name == null) return bytes;
        int expected = switch (name) {
            case "net.minecraft.client.renderer.EntityRenderer" -> 3;
            case "net.minecraft.client.renderer.entity.RenderManager" -> 4;
            case "net.minecraft.client.renderer.entity.RendererLivingEntity" -> 24;
            case "net.minecraft.client.entity.EntityClientPlayerMP" -> 96;
            case "net.minecraft.client.Minecraft" -> 128;
            default -> 0;
        };
        if (expected == 0) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        int[] found = {0};
        reader.accept(new ClassVisitor(ASM5, writer) {
            public MethodVisitor visitMethod(int access, String method, String desc, String sig, String[] exceptions) {
                MethodVisitor out = super.visitMethod(access, method, desc, sig, exceptions);
                boolean camera = expected == 3 && matches(method,"orientCamera","func_78467_g") && desc.equals("(F)V");
                boolean fov = expected == 3 && matches(method,"getFOVModifier","func_78481_a") && desc.equals("(FZ)F");
                boolean draw = expected == 4 && method.equals("func_147939_a") && desc.equals("("+ENTITY+"DDDFFZ)Z");
                boolean living = expected == 24 && matches(method,"doRender","func_76986_a") && desc.equals("("+LIVING+"DDDFF)V");
                boolean motion = expected == 96 && matches(method,"sendMotionUpdates","func_71166_b") && desc.equals("()V");
                boolean shutdown = expected == 128 && matches(method,"shutdownMinecraftApplet","func_71405_e")
                        && desc.equals("()V") && (access & ACC_STATIC) == 0;
                if (!(camera || fov || draw || living || motion || shutdown)) return out;
                return new MethodVisitor(ASM5, out) {
                    private boolean head, pitch;
                    private void hook(String id, String signature, int bit) {
                        super.visitMethodInsn(INVOKESTATIC, HOOK, id, signature, false);
                        found[0] |= bit;
                    }
                    public void visitCode() {
                        super.visitCode();
                        if (shutdown) hook("releaseUi", "()V", 128);
                        if (camera) {
                            Label vanilla = new Label();
                            super.visitVarInsn(FLOAD,1);
                            hook("camera","(F)Z",1);
                            super.visitJumpInsn(IFEQ,vanilla);
                            super.visitInsn(RETURN);
                            super.visitLabel(vanilla);
                            super.visitFrame(F_SAME,0,null,0,null);
                        }
                    }
                    public void visitInsn(int op) {
                        if (camera && op == RETURN) hook("cameraHeight","()V",1);
                        if (fov && op == FRETURN) {
                            super.visitVarInsn(FLOAD,1);
                            super.visitVarInsn(ILOAD,2);
                            hook("fov","(FFZ)F",2);
                        }
                        super.visitInsn(op);
                        if (pitch && op == FADD) {
                            pitch = false;
                            super.visitVarInsn(ALOAD,1);
                            hook("headPitch","(F"+LIVING+")F",16);
                        }
                    }
                    public void visitFieldInsn(int op,String owner,String field,String type) {
                        super.visitFieldInsn(op,owner,field,type);
                        if (op != GETFIELD || !type.equals("F")) return;
                        if (motion && owner.equals("net/minecraft/client/entity/EntityClientPlayerMP")) {
                            if (matches(field,"rotationYaw","field_70177_z")) hook("packetYaw","(F)F",32);
                            if (matches(field,"rotationPitch","field_70125_A")) hook("packetPitch","(F)F",64);
                        }
                        if (living && owner.equals("net/minecraft/entity/EntityLivingBase")) {
                            if (matches(field,"rotationYawHead","field_70759_as")) head = true;
                            if (matches(field,"rotationPitch","field_70125_A")) pitch = true;
                        }
                    }
                    public void visitMethodInsn(int op,String owner,String id,String type,boolean itf) {
                        if (draw && op == INVOKEVIRTUAL && owner.equals(RENDER)
                                && matches(id,"doRender","func_76986_a") && type.equals("("+ENTITY+"DDDFF)V")) {
                            hook("render","(L"+RENDER+";"+ENTITY+"DDDFF)V",4);
                            return;
                        }
                        super.visitMethodInsn(op,owner,id,type,itf);
                        if (head && matches(id,"interpolateRotation","func_77034_a") && type.equals("(FFF)F")) {
                            head = false;
                            super.visitVarInsn(ALOAD,1);
                            hook("headYaw","(F"+LIVING+")F",8);
                        }
                    }
                };
            }
        },0);
        if (found[0] != expected) {
            System.err.println("[MuoniumPlayer] Incompatible hooks for "+name+" ("+found[0]+"/"+expected+"), retaining original bytecode");
            return bytes;
        }
        return writer.toByteArray();
    }

    private static boolean matches(String name, String mcp, String srg) {
        return name.equals(mcp) || name.equals(srg);
    }
}
