package com.muoniumplayer;

import com.muoniumplayer.party.net.MpNetFabric;
import com.muoniumplayer.core.screens.TitleMenuAnnouncementButton;
import com.muoniumplayer.compat.mc.WorldLyricsBridge;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.KeyMapping;

/**
 * Fabric 客户端入口。本类只做四件事，业务逻辑全在共享的 {@link MuoniumPlayerClient} 里：
 * <ol>
 *   <li>{@code fabric.mod.json} 的 client entrypoint 让 Loader 加载本类（替代 Forge 的 {@code @Mod}）；</li>
 *   <li>把七个按键交给 {@link KeyBindingHelper} 注册（Forge 侧走 {@code RegisterKeyMappingsEvent}）；</li>
 *   <li>挂三个事件：{@link ClientTickEvents#END_CLIENT_TICK}、{@link HudRenderCallback}、
 *       {@link ScreenEvents#afterRender}（后者必须在 AFTER_INIT 里为每个 Screen 实例挂一次）；</li>
 *   <li>注册一起听通道的 Fabric 实现 {@link MpNetFabric}。</li>
 * </ol>
 */
public class MuoniumPlayerMod implements ClientModInitializer {
    public static void registerSonnet(
            net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback.RegistrationContext context)
            throws java.io.IOException {
        context.register(com.muoniumplayer.compat.mc.WorldBillboard.SONNET_SHADER_ID,
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                com.muoniumplayer.compat.mc.WorldBillboard::setSonnetShader);
    }


    @Override
    public void onInitializeClient() {
        net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback.EVENT.register(MuoniumPlayerMod::registerSonnet);
        MuoniumPlayerClient client = MuoniumPlayerClient.getInstance();

        // 1. OpenAPI 单例 + 扩展初始化（顺序见 MuoniumPlayerClient 的调用契约）
        // 加载器 id 必须在 init() 之前登记：更新检查按「MC 版本 + 加载器」查清单。
        MuoniumPlayerClient.setLoaderId("fabric");
        com.muoniumplayer.render.skija.SkijaHost.setGgtuLoaded(
                net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("resolutionscaler"));
        com.muoniumplayer.render.skija.StartupRecovery.initialize(
                net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("muoniumconfigv1"));
        client.init();

        // 1.5. 3D 世界歌词：装配字形图集宿主（现代化风格的纹理通路）。
        // 漏掉这一句时图集宿主是 null，getGlyph 全部返回 null，
        // drawSmoothGlyph 逐字回退像素兜底 —— 现代化渲染看起来「没有效果」。
        WorldLyricsBridge.install();

        // 2. 一起听（服务端房间）通道：服务器没装一起听服务端 mod 时全程无副作用，
        //    装了则由 MpPartyClient 接管房间内的播放/点歌，复用播放器现有的播放链路。
        MpNetFabric.register();

        // 内嵌一起听房间引擎（局域网主机）：注册服务端方向的 C2S 接收器与生命周期钩子。
        // 集成服务端不存在时全程静止；专用服务器上本 mod 不加载，与此处代码无关。
        com.muoniumplayer.party.lan.LanNetFabric1201.register();

        // 3. 可配置按键（出现在「选项 → 控制 → MuoniumPlayer」分组下）
        for (KeyMapping key : MuoniumPlayerClient.createKeyMappings()) {
            KeyBindingHelper.registerKeyBinding(key);
        }

        // 4. 事件挂点
        ClientTickEvents.END_CLIENT_TICK.register(client::onClientTick);
        // 更激进的适配：光影包激活时 3D 歌词推迟到 HUD 阶段直画（Oculus 后处理链之后）。
        // 注册序 = 调用序，放在 HUD 回调之前 → 歌词画在 HUD 之下。
        HudRenderCallback.EVENT.register((drawContext, tickDelta) ->
                com.muoniumplayer.compat.mc.WorldLyricsBridge.hudPhaseDraw());
        HudRenderCallback.EVENT.register((drawContext, tickDelta) -> {
            client.onHudRender();
            // 第二行是给「渲染层没起来」时的原版 GUI 提示：Skia 那条路整个跳过时，
            // 只有原版 GUI 这条路还能说话，而用户此刻看到的正是一片空白。
            client.onRenderLayerNotice(drawContext, false);
        });
        // 3D 世界歌词：<b>不再挂 Fabric LAST</b>。LAST 注入在 renderChunkDebugInfo
        // （renderLevel 内部，javap 核对 fabric-rendering-v1 3.0.9），那时 Fabulous
        // 的半透明目标还没合成回主目标 —— 水/玻璃会盖住歌词（用户实测「字被水挡住」）。
        // 改由树内 LevelRendererLateStageMixin 在 renderLevel RETURN 画，
        // 那是两加载器共同的、真正的最后一刻（Forge 的 AFTER_LEVEL 也在此时点）。
        // 音箱线框仍留在 LAST：它是世界空间参照物，应当被水/玻璃正确遮挡。
        WorldRenderEvents.LAST.register(context -> {
            // 世界声源线框(有音箱才画;内部第一行判空)
            com.muoniumplayer.compat.mc.SpeakerRenderBridge.render();
        });
        ScreenEvents.AFTER_INIT.register((minecraft, screen, scaledWidth, scaledHeight) -> {
            ScreenEvents.afterRender(screen).register(
                    (renderedScreen, drawContext, mouseX, mouseY, tickDelta) -> {
                        client.onScreenRendered(renderedScreen);
                        client.onRenderLayerNotice(drawContext, true);
                    });
            // 主菜单上的「公告」入口。AFTER_INIT 在原版 init() 之后派发，窗口 resize 时会再来一次，
            // 而那时原版已经清空了自己的组件，所以这里 add 一次就是一次，不会越加越多。
            if (TitleMenuAnnouncementButton.appliesTo(screen)) {
                Screens.getButtons(screen).add(TitleMenuAnnouncementButton.create());
            }
        });
    }
}
