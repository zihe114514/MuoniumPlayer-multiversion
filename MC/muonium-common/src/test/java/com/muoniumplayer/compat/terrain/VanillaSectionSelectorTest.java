package com.muoniumplayer.compat.terrain;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.injection.selectors.ElementNode;
import org.spongepowered.asm.mixin.injection.selectors.MatchResult;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;
import org.spongepowered.asm.util.Annotations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class VanillaSectionSelectorTest {
    @Test void selectsOnlyTheOriginalOverload() {
        ClassNode type = new ClassNode();
        type.name = "example/Renderer";
        for (String signature : List.of(
                "prepareChunkRenders(Lorg/joml/Matrix4fc;)Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;",
                "extractSectionDrawGroups(ZLjava/util/List;Ljava/util/Map;)I")) {
            var selector = VanillaSectionSelector.parse(signature, null);
            int start = signature.indexOf('(');
            var original = new MethodNode(0, signature.substring(0, start), signature.substring(start), null, null);
            assertEquals(MatchResult.EXACT_MATCH, selector.match(ElementNode.of(type, original)));
            var overload = new MethodNode(0, original.name, "()V", null, null);
            assertEquals(MatchResult.NONE, selector.match(ElementNode.of(type, overload)));
            for (int priority : new int[]{400, 800, 1000, 1600}) {
                var replacement = new MethodNode(0, original.name, original.desc, null, null);
                Annotations.setVisible(replacement, MixinMerged.class, "mixin", "example.Replacement", "priority", priority);
                assertEquals(MatchResult.NONE, selector.match(ElementNode.of(type, replacement)));
            }
            assertEquals(0, selector.getMinMatchCount());
            assertEquals(1, selector.getMaxMatchCount());
        }
        assertThrows(IllegalArgumentException.class, () -> VanillaSectionSelector.parse("prepareChunkRenders", null));
    }
}
