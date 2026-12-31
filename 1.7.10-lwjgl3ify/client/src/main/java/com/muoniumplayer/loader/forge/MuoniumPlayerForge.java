package com.muoniumplayer.loader.forge;

import com.muoniumplayer.MuoniumPlayerClient;
import com.muoniumplayer.compat.mc.SpeakerRenderBridge;
import com.muoniumplayer.compat.mc.WorldLyricsBridge;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.screens.GuiAnnouncements;
import com.muoniumplayer.core.screens.TitleMenuAnnouncementButton;
import com.muoniumplayer.party.lan.LanNetForge;
import com.muoniumplayer.party.net.MpNetForge;
import cpw.mods.fml.client.registry.ClientRegistry;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.event.FMLServerStoppedEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;

/**
 * 1.7.10 Forge（lwjgl3ify + Java 17+）客户端入口。
 */
@Mod(
        modid = MuoniumPlayerClient.MOD_ID,
        name = MuoniumPlayerClient.MOD_NAME,
        version = MuoniumPlayerClient.MOD_VERSION,
        acceptableRemoteVersions = "*"
)
public final class MuoniumPlayerForge {

    @Mod.EventHandler
    public void onPreInit(FMLPreInitializationEvent event) {
        if (!event.getSide().isClient()) {
            return;
        }
        MpNetForge.register();
        LanNetForge.register(event.getModConfigurationDirectory());
    }

    @Mod.EventHandler
    public void onInit(FMLInitializationEvent event) {
        if (!event.getSide().isClient()) {
            return;
        }
        for (KeyBinding key : MuoniumPlayerClient.createKeyBindings()) {
            ClientRegistry.registerKeyBinding(key);
        }
        MuoniumPlayerClient.setLoaderId("forge-lwjgl3ify");
        com.muoniumplayer.render.skija.StartupRecovery.initialize(
                cpw.mods.fml.common.Loader.isModLoaded("muoniumconfigv1"));
        MuoniumPlayerClient.getInstance().init();
        // FML takes the --server branch immediately after finishMinecraftLoading.
        if (!com.muoniumplayer.render.skija.SkijaNatives.status().loaded()) {
            Minecraft.getMinecraft().setServer(null, 0);
        }

        try {
            chat = java.util.ServiceLoader.load(ChatHost.class, ChatHost.class.getClassLoader()).findFirst().orElse(null);
            if (chat != null) {
                chat.initialize();
                System.getLogger("MuoniumPlayer").log(System.Logger.Level.INFO, "IRC host initialized");
            }
        } catch (java.util.ServiceConfigurationError | LinkageError | RuntimeException failure) {
            disableChat(failure);
        }
        FMLCommonHandler.instance().bus().register(this);
        MinecraftForge.EVENT_BUS.register(this);
    }

    @Mod.EventHandler
    public void onServerStarting(FMLServerStartingEvent event) {
        LanNetForge.onServerStarting(event);
    }

    @Mod.EventHandler
    public void onServerStopped(FMLServerStoppedEvent event) {
        LanNetForge.onServerStopped();
    }

    @SubscribeEvent
    public void onStartupMenu(net.minecraftforge.client.event.GuiOpenEvent event) {
        if (event.gui instanceof net.minecraft.client.gui.GuiMainMenu
                && com.muoniumplayer.render.skija.StartupRecovery.required()) {
            event.gui = new com.muoniumplayer.core.screens.StartupScreen(event.gui);
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        MuoniumPlayerClient.getInstance().onClientTick(mc, mc != null && ownsChatScreen(mc.currentScreen));
        if (chat != null) {
            try {
                chat.tick();
            } catch (LinkageError | RuntimeException failure) {
                disableChat(failure);
            }
        }
    }

    @SubscribeEvent
    public void onRenderOverlayPre(RenderGameOverlayEvent.Pre event) {
        if (event.type != RenderGameOverlayEvent.ElementType.ALL) {
            return;
        }
        WorldLyricsBridge.hudPhaseDraw();
    }

    @SubscribeEvent
    public void onRenderOverlay(RenderGameOverlayEvent.Post event) {
        if (event.type != RenderGameOverlayEvent.ElementType.ALL) {
            return;
        }
        MuoniumPlayerClient.getInstance().onHudRender();
        MuoniumPlayerClient.getInstance().onRenderLayerNotice(false);
        if (chat != null) {
            try {
                chat.renderHud();
            } catch (LinkageError | RuntimeException failure) {
                disableChat(failure);
            }
        }
    }

    @SubscribeEvent
    public void onCineKey(cpw.mods.fml.common.gameevent.InputEvent.KeyInputEvent event) {
        com.muoniumplayer.compat.mc.CineProbe.input();
    }

    @SubscribeEvent
    public void onCineMouse(net.minecraftforge.client.event.MouseEvent event) {
        if (event.dx != 0 || event.dy != 0 || event.dwheel != 0 || event.button >= 0) {
            com.muoniumplayer.compat.mc.CineProbe.input();
        }
    }

    @SubscribeEvent
    public void onCineFrame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        try {
            MuoniumPlayerClient.getInstance().onCineOverlay();
        } finally {
            // Forge 1614 posts END inside runGameLoop, before Framebuffer.framebufferRender.
            if (com.muoniumplayer.render.skija.DxSession.needsFrame()) {
                com.muoniumplayer.render.skija.DxSession.finishImmediateFrame(
                        com.muoniumplayer.compat.lwjgl2.Display.getWidth(),
                        com.muoniumplayer.compat.lwjgl2.Display.getHeight(), 0);
            }
        }
    }

    private boolean ownsChatScreen(net.minecraft.client.gui.GuiScreen screen) {
        if (chat == null || screen == null) return false;
        try {
            return chat.ownsScreen(screen);
        } catch (LinkageError | RuntimeException failure) {
            disableChat(failure);
            return false;
        }
    }

    private void disableChat(Throwable failure) {
        chat = null;
        System.getLogger("MuoniumPlayer").log(System.Logger.Level.WARNING, "IRC disabled for this session", failure);
    }

    private ChatHost chat;
    private boolean chatLeftDown;

    @SubscribeEvent
    public void onScreenRendered(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (event.gui instanceof net.minecraft.client.gui.GuiChat) {
            boolean down = com.muoniumplayer.compat.lwjgl2.Mouse.isButtonDown(0);
            if (down != chatLeftDown) {
                chatLeftDown = down;
                DownloadDynamicIsland.handleMusicCardMouseButton(0, down ? 1 : 0);
            }
        } else if (chatLeftDown) {
            chatLeftDown = false;
            DownloadDynamicIsland.handleMusicCardMouseButton(0, 0);
        }
        if (ownsChatScreen(event.gui)) return;
        MuoniumPlayerClient.getInstance().onScreenRendered(event.gui);
        MuoniumPlayerClient.getInstance().onRenderLayerNotice(true);
    }

    @SubscribeEvent
    public void onRenderWorldLast(RenderWorldLastEvent event) {
        WorldLyricsBridge.worldRenderEnd(event.partialTicks);
        SpeakerRenderBridge.render();
    }

    @SuppressWarnings("unchecked")
    @SubscribeEvent
    public void onInitGuiPost(GuiScreenEvent.InitGuiEvent.Post event) {
        if (event.gui != null && TitleMenuAnnouncementButton.appliesTo(event.gui) && event.buttonList != null) {
            event.buttonList.add(TitleMenuAnnouncementButton.create(event.gui));
        }
    }

    @SubscribeEvent
    public void onActionPerformed(GuiScreenEvent.ActionPerformedEvent.Post event) {
        if (event.gui != null && TitleMenuAnnouncementButton.appliesTo(event.gui)
                && event.button != null && event.button.id == TitleMenuAnnouncementButton.BUTTON_ID) {
            GuiAnnouncements.open(event.gui);
        }
    }
}
