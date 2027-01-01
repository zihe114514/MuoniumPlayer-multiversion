package com.muoniumplayer.live;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Type;
import static org.objectweb.asm.Opcodes.*;

/**
 * Resolve a render stage in the bytes that the loader actually supplied. A method
 * wrapper can leave the public entry as a trampoline, passing the real implementation
 * to its handler via a lambda. Only follow same-class, private continuations from
 * the exact entry. No generated names, mod identifiers or class loading here.
 */
record RenderBody(String name, String descriptor) {
    @FunctionalInterface
    interface Anchor {
        int mask(int opcode, String owner, String member, String desc);
    }

    boolean matches(String method, String desc) {
        return name.equals(method) && descriptor.equals(desc);
    }

    private static final class Method {
        final int access;
        final Set<RenderBody> direct = new LinkedHashSet<>();
        final Set<RenderBody> lambdas = new LinkedHashSet<>();
        int mask;
        Method(int access) { this.access = access; }
    }

    // Wrappers may append reference slots for shared locals. Never shift the
    // receiver or the original parameters, particularly the entity and pose.
    private boolean compatible(String desc) {
        if (descriptor.equals(desc)) return true;
        if (!desc.startsWith(descriptor.substring(0, descriptor.indexOf(')')))
                || !Type.getReturnType(desc).equals(Type.getReturnType(descriptor))) return false;
        Type[] args = Type.getArgumentTypes(desc);
        for (int i = Type.getArgumentTypes(descriptor).length; i < args.length; i++) {
            if (args[i].getSort() != Type.OBJECT) return false;
        }
        return true;
    }

    static RenderBody resolve(ClassReader source, String name, String desc, int required, Anchor anchor) {
        var root = new RenderBody(name, desc);
        var owner = source.getClassName();
        var methods = new HashMap<RenderBody, Method>();
        source.accept(new ClassVisitor(ASM9) {
            @Override public MethodVisitor visitMethod(int flags, String n, String d, String sig, String[] ex) {
                if (!root.matches(n, d) && (flags & ACC_PRIVATE) == 0) return null;
                if (n.startsWith("<") || (flags & (ACC_NATIVE | ACC_ABSTRACT)) != 0) return null;
                var info = new Method(flags);
                methods.put(new RenderBody(n, d), info);
                return new MethodVisitor(ASM9) {
                    @Override public void visitFieldInsn(int op, String cls, String field, String type) {
                        info.mask |= anchor.mask(op, cls, field, type);
                    }
                    @Override public void visitMethodInsn(int op, String cls, String method, String args, boolean itf) {
                        info.mask |= anchor.mask(op, cls, method, args);
                        if (owner.equals(cls) && (op == INVOKESPECIAL || op == INVOKEVIRTUAL))
                            info.direct.add(new RenderBody(method, args));
                    }
                    @Override public void visitInvokeDynamicInsn(String call, String args, Handle factory, Object... params) {
                        if (!factory.getOwner().equals("java/lang/invoke/LambdaMetafactory")
                                || !(factory.getName().equals("metafactory") || factory.getName().equals("altMetafactory"))
                                || params.length < 2 || !(params[1] instanceof Handle target)
                                || !target.getOwner().equals(owner)) return;
                        info.lambdas.add(new RenderBody(target.getName(), target.getDesc()));
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

        var entry = methods.get(root);
        if (entry == null || (entry.access & ACC_STATIC) != 0)
            throw new IllegalStateException("Missing instance entry " + owner + "." + name + desc);
        if ((entry.mask & required) == required) return root;

        var queue = new ArrayDeque<RenderBody>();
        var visited = new HashSet<RenderBody>();
        var candidates = new LinkedHashSet<RenderBody>();
        queue.add(root);
        while (!queue.isEmpty()) {
            var key = queue.removeFirst();
            if (!visited.add(key)) continue;
            var info = methods.get(key);
            if (root.compatible(key.descriptor) && (info.access & ACC_STATIC) == 0
                    && (info.mask & required) == required) {
                candidates.add(key);
                continue;
            }
            for (var next : info.direct) {
                // Plain forwards must preserve all argument slots. Only a lambda
                // adapter may unpack the invocation and append shared references.
                if (methods.containsKey(next) && (desc.equals(next.descriptor)
                        || key.descriptor.equals(next.descriptor)
                        || ((info.access & ACC_SYNTHETIC) != 0 && root.compatible(next.descriptor))))
                    queue.add(next);
            }
            for (var next : info.lambdas) {
                var impl = methods.get(next);
                if (impl != null && ((impl.access & ACC_SYNTHETIC) != 0 || desc.equals(next.descriptor)))
                    queue.add(next);
            }
        }
        if (candidates.size() != 1)
            throw new IllegalStateException("Unresolved render body " + owner + "." + name + desc
                    + " [entry mask=" + entry.mask + ", required=" + required
                    + ", reachable=" + visited.size() + ", matches=" + candidates.size() + "]");
        var found = candidates.iterator().next();
        System.getLogger("MuoniumPlayer/Runtime").log(System.Logger.Level.DEBUG,
                "Resolved render stage " + owner + "." + name + " -> " + found.name);
        return found;
    }
}
