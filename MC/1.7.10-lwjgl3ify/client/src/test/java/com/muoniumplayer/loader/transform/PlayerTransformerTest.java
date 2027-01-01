package com.muoniumplayer.loader.transform;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;
import static org.junit.jupiter.api.Assertions.*;

class PlayerTransformerTest {
    @Test void verifyNamedAndSrgInjectionSites() throws Exception {
        var transformer = new PlayerTransformer();
        for (String jar : List.of("recompiled_minecraft-1.7.10.jar","srg_merged_minecraft.jar")) {
            var calls = new HashMap<String,Integer>();
            try (var file = new JarFile(Path.of(System.getProperty("legacy.rfg"),jar).toFile())) {
                for (String target : List.of("renderer/EntityRenderer","renderer/entity/RenderManager",
                        "renderer/entity/RendererLivingEntity","entity/EntityClientPlayerMP","Minecraft")) {
                    String owner = "net/minecraft/client/" + target;
                    byte[] input = file.getInputStream(file.getJarEntry(owner+".class")).readAllBytes();
                    byte[] out = transformer.transform(null,owner.replace('/','.'),input);
                    assertNotSame(input,out,owner);
                    var node = new ClassNode();
                    new ClassReader(out).accept(node,0);
                    for (var m : node.methods) {
                        boolean changed = false;
                        for (var ins : m.instructions.toArray()) {
                            if (ins instanceof MethodInsnNode call && call.owner.endsWith("/PlayerEffects")) {
                                if (call.name.equals("releaseUi")) {
                                    assertTrue(m.name.equals("shutdownMinecraftApplet") || m.name.equals("func_71405_e"));
                                    assertEquals("()V", m.desc);
                                    assertEquals("()V", call.desc);
                                    for (var prior = ins.getPrevious(); prior != null; prior = prior.getPrevious())
                                        assertTrue(prior.getOpcode() < 0, "Release UI before vanilla shutdown");
                                }
                                calls.merge(call.name,1,Integer::sum);
                                changed = true;
                            }
                        }
                        if (changed) new Analyzer<>(new BasicVerifier()).analyze(owner,m);
                    }
                }
            }
            assertEquals(Map.of("camera",1,"cameraHeight",1,"fov",2,"render",1,
                    "headPitch",1,"headYaw",1,"packetPitch",5,"packetYaw",5,"releaseUi",1),calls,jar);
        }
    }
}
