package com.muoniumplayer.compat.terrain;

import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.injection.selectors.ElementNode;
import org.spongepowered.asm.mixin.injection.selectors.ISelectorContext;
import org.spongepowered.asm.mixin.injection.selectors.ITargetSelector;
import org.spongepowered.asm.mixin.injection.selectors.ITargetSelectorDynamic;
import org.spongepowered.asm.mixin.injection.selectors.MatchResult;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;
import org.spongepowered.asm.util.Annotations;

/**
 * The terrain cache is valid only inside the original section loop. An
 * overwritten method may keep the exact same descriptor. Mixin checks
 * ownership before counting instruction matches, so require=0 alone cannot
 * make a redirect into an overwritten method optional.
 */
@ITargetSelectorDynamic.SelectorId(namespace = "muonium", value = "vanillasection")
public final class VanillaSectionSelector implements ITargetSelectorDynamic {
    private final String signature;

    private VanillaSectionSelector(String signature) {
        this.signature = signature;
    }

    public static VanillaSectionSelector parse(String input, ISelectorContext context) {
        if (input.indexOf('(') <= 0 || input.indexOf(')') <= input.indexOf('(')
                || input.endsWith(")")) {
            throw new IllegalArgumentException("Expected a section method and its full descriptor");
        }
        return new VanillaSectionSelector(input);
    }

    @Override public <T> MatchResult match(ElementNode<T> element) {
        MethodNode method = element.getMethod();
        if (method == null || !signature.equals(method.name + method.desc)) return MatchResult.NONE;
        return Annotations.getVisible(method, MixinMerged.class) == null
                ? MatchResult.EXACT_MATCH : MatchResult.NONE;
    }

    // Only one exact, optional method. Never widen a miss to a name-only match.
    @Override public int getMinMatchCount() { return 0; }
    @Override public int getMaxMatchCount() { return 1; }
    @Override public ITargetSelector configure(Configure option, String... args) { return this; }
    @Override public ITargetSelector validate() { return this; }
    @Override public ITargetSelector attach(ISelectorContext context) { return this; }
    @Override public ITargetSelector next() { return null; }
    @Override public String toString() { return "@muonium:vanillasection(" + signature + ")"; }
}
