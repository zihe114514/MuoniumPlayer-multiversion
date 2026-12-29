package com.muoniumplayer.core.screens;

import com.muoniumplayer.core.update.GameRestart;
import com.muoniumplayer.render.skija.StartupRecovery;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

/** Vanilla widgets stay available even when the native library cannot be linked. */
public final class StartupScreen extends Screen {
    private static StartupScreen active;
    private final Runnable resume;
    private StartupRecovery.Action action;

    private StartupScreen(Runnable resume) {
        super(Component.literal("MuoniumPlayer · 启动检查"));
        this.resume = resume;
    }

    public static void releaseSession() {
        if (GameRestart.isSessionOnly()) active = null;
    }

    public static void open(Runnable resume) {
        Minecraft mc = Minecraft.getInstance();
        active = new StartupScreen(resume);
        mc.gui.setScreen(active);
    }

    public static boolean hold(Minecraft mc) {
        if (mc.level != null) return false;
        Screen current = mc.gui.screen();
        if (active == null && current instanceof TitleScreen && StartupRecovery.required()) {
            open(() -> mc.gui.setScreen(current));
        } else if (active != null && current != active) {
            mc.gui.setScreen(active);
        }
        if (active == null) return false;
        StartupRecovery.tick();
        return true;
    }

    @Override public boolean shouldCloseOnEsc() { return false; }

    @Override protected void init() {
        action = StartupRecovery.action();
        int y = StartupRecovery.buttonsY(height);
        int center = width / 2;
        if (action != StartupRecovery.Action.WAIT) {
            addRenderableWidget(Button.builder(Component.literal(action.label), button -> {
                if (action == StartupRecovery.Action.RETRY) StartupRecovery.retry();
                else if (StartupRecovery.proceed()) {
                    active = null;
                    resume.run();
                }
            }).bounds(center - (action == StartupRecovery.Action.RETRY ? 115 : 77), y, 74, 20).build());
        }
        if (action != StartupRecovery.Action.CONTINUE) {
            int copyX = center - (action == StartupRecovery.Action.RETRY ? 37 : 77);
            addRenderableWidget(Button.builder(Component.literal("复制安装信息"), button ->
                    Minecraft.getInstance().keyboardHandler.setClipboard(StartupRecovery.repairInfo()))
                    .bounds(copyX, y, 74, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal(GameRestart.isSessionOnly() ? "取消加载" : "退出游戏"), button -> {
            if (GameRestart.isSessionOnly()) {
                com.muoniumplayer.compat.mc.RuntimePlayer.cancelStartup();
                return;
            }
            GameRestart.cancel();
            Minecraft.getInstance().stop();
        }).bounds(center + (action == StartupRecovery.Action.RETRY ? 41 : 3), y, 74, 20).build());
    }

    @Override public void tick() {
        if (action != StartupRecovery.action()) {
            clearWidgets();
            init();
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        StartupRecovery.draw(width, height, font::width, graphics::fill,
                (line, x, y, color) -> graphics.text(font, line, x, y, color, false));
    }
}
