package com.muoniumplayer.core.screens.onboarding;

import com.muoniumplayer.render.skija.SkijaHudCache;

import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** Host keys stay in the client. A null code denotes an unbound action. */
public final class ShortcutBindings<K> {
    private static final Set<String> VANILLA = Set.of(
            "key.advancements", "key.attack", "key.back", "key.chat", "key.command", "key.drop",
            "key.forward", "key.friends", "key.fullscreen", "key.inventory", "key.jump", "key.left",
            "key.loadToolbarActivator", "key.pickItem", "key.playerlist", "key.quickActions", "key.right",
            "key.saveToolbarActivator", "key.screenshot", "key.smoothCamera", "key.sneak",
            "key.socialInteractions", "key.spectatorHotbar", "key.spectatorOutlines", "key.sprint",
            "key.swapOffhand", "key.toggleGui", "key.togglePerspective", "key.toggleSpectatorShaderEffects",
            "key.otherPlayers", "key.repeatRecipeOrTrade", "key.streamCommercial", "key.streamPauseUnpause",
            "key.streamStartStop", "key.streamToggleMic", "key.use");

    private final ShortcutGuide guide = new ShortcutGuide();
    private final Function<K, String> id;
    private final Function<K, String> code;
    private final Predicate<K> standard;
    private final Function<K, String> label;
    private final BiPredicate<K, K> same;
    private final Consumer<K> clear;
    private K chat;
    private String playerCode;
    private String chatCode;
    private boolean checked;
    private boolean visible;

    public ShortcutBindings(Function<K, String> id, Function<K, String> code, Predicate<K> standard,
                            Function<K, String> label, BiPredicate<K, K> same, Consumer<K> clear) {
        this.id = id;
        this.code = code;
        this.standard = standard;
        this.label = label;
        this.same = same;
        this.clear = clear;
    }

    public K chat() { return chat; }
    public boolean visible() { return visible; }
    public void draw() { if (visible) guide.draw(); }

    public void press(String name) {
        if (!visible || name == null || !(name.equals(playerCode) || name.equals(chatCode))) return;
        guide.acknowledge();
        setVisible(false);
    }

    private void setVisible(boolean value) {
        if (visible != value) SkijaHudCache.markDirty();
        visible = value;
    }

    /** Check once on world entry and after returning from menus or losing focus. */
    public void tick(boolean playing, K player, K[] keys, Runnable save) {
        if (!playing || player == null) {
            checked = false;
        } else if (!checked) {
            chat = null;
            for (K key : keys) {
                if (key != null && "key.muonium.open_irc".equals(id.apply(key))) chat = key;
            }
            playerCode = code.apply(player);
            chatCode = chat == null ? null : code.apply(chat);
            boolean changed = false;
            for (K key : keys) {
                if (key == null || key == player || key == chat) continue;
                String name = id.apply(key);
                if (name == null || name.startsWith("key.muonium.") || VANILLA.contains(name)
                        || name.startsWith("key.debug.") || name.startsWith("key.hotbar.")) continue;
                String bound = code.apply(key);
                if (bound == null) continue;
                if ((bound.equals(playerCode) && same.test(player, key))
                        || (bound.equals(chatCode) && same.test(chat, key))) {
                    System.out.println("[Muonium] Unbinding " + name + " from " + bound);
                    clear.accept(key);
                    changed = true;
                }
            }
            if (changed) save.run();
            guide.bindings(shortcut(player, playerCode, "右 Shift"),
                    chat == null ? null : shortcut(chat, chatCode, "右 Alt"));
            checked = true;
        }
        setVisible(guide.visible(checked && (playerCode != null || chatCode != null)));
    }

    private ShortcutGuide.Shortcut shortcut(K key, String bound, String defaultName) {
        if (bound == null) return new ShortcutGuide.Shortcut("未绑定", false);
        if (standard.test(key)) return new ShortcutGuide.Shortcut(defaultName, true);
        return new ShortcutGuide.Shortcut(label.apply(key), false);
    }
}
