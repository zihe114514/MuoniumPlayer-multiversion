package com.muoniumplayer;

import com.mojang.blaze3d.platform.InputConstants;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.input.MusicKeybindDispatch;
import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.automix.ui.AutomixTransitionAnimation;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.screens.GuiAnnouncements;
import com.muoniumplayer.core.screens.GuiUpdateNotice;
import com.muoniumplayer.core.screens.ncm.MusicCardOverlay;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.update.AnnouncementChecker;
import com.muoniumplayer.core.update.UpdateChecker;
import com.muoniumplayer.core.screens.RenderLayerNotice;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaNatives;
import net.minecraft.client.KeyMapping;
import com.mojang.blaze3d.platform.InputConstants;
import com.muoniumplayer.core.screens.onboarding.ShortcutGuide;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.client.gui.screens.Screen;
import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.api.events.EventRender2D;
import com.muoniumplayer.api.features.ExtensionModule;
import com.muoniumplayer.api.features.ExtensionWidget;
import com.muoniumplayer.api.impl.OpenAPIImpl;
import com.muoniumplayer.api.impl.WindowResolutionImpl;
import com.muoniumplayer.api.interfaces.EventHandler;

import java.util.List;

/**
 * 与加载器无关的客户端主体（原 {@code MuoniumPlayerMod} 的全部业务逻辑）。
 *
 * <p>拆出这一层的原因：Fabric 与 NeoForge 的差别只有四件事 —— 入口注解、按键注册、
 * 事件挂点、自定义通道。把这四件事留给 {@code fabric/} 与 {@code neoforge/} 两个子工程，
 * 其余（初始化顺序、tick 里的按键语义、Skia 帧的开合、渲染兜底闸门）在这里只写一份。
 *
 * <p>调用契约（两个加载器都必须照做，顺序不能换）：
 * <ol>
 *   <li>{@link #createKeyMappings()} —— 只构造 {@link KeyMapping}，注册交给加载器
 *       （Fabric 用 {@code KeyBindingHelper}，NeoForge 用 {@code RegisterKeyMappingsEvent}）；</li>
 *   <li>{@link #init()} —— 注入 OpenAPI 单例并初始化扩展。必须在任何引用
 *       {@code Extension.getAPI()} / {@code SharedConstants.api} 的类加载之前完成；</li>
 *   <li>加载器自己注册一起听通道（{@code MpNetFabric} / {@code MpNetNeoForge}）；</li>
 *   <li>每 tick 调 {@link #onClientTick(Minecraft)}，HUD 画完调 {@link #onHudRender()}，
 *       Screen 画完调 {@link #onScreenRendered(Screen)}。</li>
 * </ol>
 */
public final class MuoniumPlayerClient {

    public static final String MOD_ID = "muonium";
    public static final String MOD_NAME = "MuoniumPlayer";
    public static final String MOD_VERSION = "3.0.0";

    /**
     * 本工程对应的 Minecraft 版本。刻意写死而不是问原版要：共享源码不许引用加载器 API，
     * 而原版取版本号的入口四个版本各不相同。静态测试钉住它与 gradle.properties 的
     * minecraft_version 一致，改一处漏另一处会直接构建失败。
     */
    public static final String MC_VERSION = "26.3";
    static final String PLAYER_HUD_PATH = "player_hud";

    /**
     * 加载器 id（{@code fabric} / {@code forge} / {@code neoforge}），由入口外壳在 {@link #init()}
     * 之前登记一次。共享源码没法自己判断跑在哪个加载器上（判断本身就要引用加载器 API），
     * 而更新清单是按「MC 版本 + 加载器」分桶的，所以必须由外壳告诉它。
     */
    private static volatile String loaderId = "unknown";

    /** 由 Fabric / NeoForge 外壳在 {@link #init()} 之前调用。 */
    public static void setLoaderId(String id) {
        if (id != null && !id.trim().isEmpty()) {
            loaderId = id.trim();
        }
    }

    /** 登记过的加载器 id；没登记时是 {@code unknown}，更新检查会退到清单里的 fallback。 */
    public static String loaderId() {
        return loaderId;
    }

    /**
     * 按键分类，在「选项 → 控制」中作为分组标题显示。
     *
     * <p>1.20.1 时这里是一个字符串翻译键（{@code "key.categories.muonium"}）。26.2 把它
     * 换成了 {@code KeyMapping.Category} 记录类型，由一个 {@link Identifier} 构造，
     * 标题的翻译键由它自己按 {@code key.category.<namespace>.<path>} 推导（单数，不是旧式的
     * {@code key.categories.*}）。
     * 所以语言文件里的键名需要相应调整，见 {@code assets/muonium/lang/*.json}。
     */
    public static final KeyMapping.Category KEY_CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("muonium", "player"));

    // ==================== 可配置按键绑定 ====================
    // 由 createKeyMappings() 构造、由各加载器注册；按键触发走 MusicKeybindMixin →
    // 共享 MusicKeybindDispatch，tick 只负责执行入队的换屏动作。
    /** 打开网易云音乐主界面，默认右 Shift。可在「选项 → 控制」中修改。 */
    public static KeyMapping keyOpenMusic;
    /** 世界声源放置/移除（单键智能切换），默认不占键位。可在「选项 → 控制」中修改。 */
    public static KeyMapping keySpeakerPlace;
    /** 切换到上一曲，默认 Page Up。可在「选项 → 控制」中修改。 */
    public static KeyMapping keyPreviousTrack;
    /** 切换到下一曲，默认 Page Down。可在「选项 → 控制」中修改。 */
    public static KeyMapping keyNextTrack;
    /** 增加播放器音量，默认数字键盘 +。可在「选项 → 控制」中修改。 */
    public static KeyMapping keyVolumeUp;
    /** 降低播放器音量，默认数字键盘 -。可在「选项 → 控制」中修改。 */
    public static KeyMapping keyVolumeDown;
    /** 暂停 / 继续播放，默认数字键盘 *。可在「选项 → 控制」中修改。 */
    public static KeyMapping keyTogglePause;
    /** 游戏内唤出灵动岛搜索栏，默认 Ctrl+F（修饰键要求见共享 MusicKeyActions.quickSearch）。 */
    public static KeyMapping keyQuickSearch;
    /** 立即按当前环境切一首（环境选曲手动入口），默认不占键位，需玩家自行绑定。 */
    public static KeyMapping keyAmbientNow;

    private static final MuoniumPlayerClient INSTANCE = new MuoniumPlayerClient();

    private OpenAPIImpl api;

    private MuoniumPlayerClient() {
    }

    public static MuoniumPlayerClient getInstance() {
        return INSTANCE;
    }

    /**
     * 构造七个可重绑定按键（不注册）。
     *
     * <p>默认值仍写作 {@code Keyboard.KEY_*}（LWJGL2 码值），构造时用
     * {@link Keyboard#toGlfw(int)} 翻成 GLFW 码值，这样默认键位与 1.8.9 一模一样。
     *
     * <p>幂等：重复调用会重新构造并覆盖静态字段，方便 NeoForge 在
     * {@code RegisterKeyMappingsEvent} 里按需取用。
     */
    public static List<KeyMapping> createKeyMappings() {
        keyOpenMusic = key("key.muonium.open_music", Keyboard.KEY_RSHIFT);
        // Page Up / Page Down 避开原版移动与物品栏按键，
        // 同时仍可在「选项 → 控制」中完全重绑定。
        keyPreviousTrack = key("key.muonium.previous_track", Keyboard.KEY_PRIOR);
        keyNextTrack = key("key.muonium.next_track", Keyboard.KEY_NEXT);
        keyVolumeUp = key("key.muonium.volume_up", Keyboard.KEY_ADD);
        keyVolumeDown = key("key.muonium.volume_down", Keyboard.KEY_SUBTRACT);
        // 和音量的小键盘 +/- 放在一起，构成一组「媒体键」；原版没有占用小键盘 *，因此默认不冲突。
        keyTogglePause = key("key.muonium.toggle_pause", Keyboard.KEY_MULTIPLY);
        // 快捷搜索默认 F；绑定仍是默认键时由共享动作层要求 Ctrl 一起按下（即 Ctrl+F），
        // 玩家改绑其它键后直接触发，不再要求修饰键。
        keyQuickSearch = key("key.muonium.quick_search", Keyboard.KEY_F);
        // 环境选曲手动切换：默认不占键位（KEY_NONE），想要键位的玩家在控制设置里自行绑定。
        keyAmbientNow = key("key.muonium.ambient_now", Keyboard.KEY_NONE);
        // 世界声源放置/移除（单键智能切换）：默认不占键位,同 keyAmbientNow 的理由 ——
        // 玩家自己决定要不要把音乐「放进世界」。
        keySpeakerPlace = key("key.muonium.speaker_place", Keyboard.KEY_NONE);
        // ---- 播放快捷键的动作分派 ----
        // 键名用 saveString()：它与 mixin 那边 InputConstants.Key#getName() 来自同一个注册表。
        // 触发不再靠 tick 轮询 consumeClick()——原版只在没有界面打开时才喂点击计数，
        // 主菜单、暂停菜单、设置页里的按键拿不到；由本树 MusicKeybindMixin 直接消费原始按键。
        MusicKeybindDispatch.reset();
        MusicKeybindDispatch.register(MusicKeybindDispatch.Action.OPEN_PLAYER,
                keyOpenMusic::saveString, keyOpenMusic::isDefault, MusicKeybindDispatch.Scope.ANY);
        MusicKeybindDispatch.register(MusicKeybindDispatch.Action.PREVIOUS,
                keyPreviousTrack::saveString, keyPreviousTrack::isDefault, MusicKeybindDispatch.Scope.ANY);
        MusicKeybindDispatch.register(MusicKeybindDispatch.Action.NEXT,
                keyNextTrack::saveString, keyNextTrack::isDefault, MusicKeybindDispatch.Scope.ANY);
        MusicKeybindDispatch.register(MusicKeybindDispatch.Action.VOLUME_UP,
                keyVolumeUp::saveString, keyVolumeUp::isDefault, MusicKeybindDispatch.Scope.ANY);
        MusicKeybindDispatch.register(MusicKeybindDispatch.Action.VOLUME_DOWN,
                keyVolumeDown::saveString, keyVolumeDown::isDefault, MusicKeybindDispatch.Scope.ANY);
        MusicKeybindDispatch.register(MusicKeybindDispatch.Action.TOGGLE_PAUSE,
                keyTogglePause::saveString, keyTogglePause::isDefault, MusicKeybindDispatch.Scope.ANY);
        // 灵动岛搜索要一张能显示出来的岛：世界内且没有界面打开（与旧实现一致）。
        MusicKeybindDispatch.register(MusicKeybindDispatch.Action.QUICK_SEARCH,
                keyQuickSearch::saveString, keyQuickSearch::isDefault,
                MusicKeybindDispatch.Scope.IN_WORLD_NO_SCREEN);
        // 环境选曲与声源放置需要世界环境 / 准星：世界内即可，暂停菜单里也能按。
        MusicKeybindDispatch.register(MusicKeybindDispatch.Action.AMBIENT_NOW,
                keyAmbientNow::saveString, keyAmbientNow::isDefault, MusicKeybindDispatch.Scope.IN_WORLD);
        MusicKeybindDispatch.register(MusicKeybindDispatch.Action.SPEAKER_PLACE,
                keySpeakerPlace::saveString, keySpeakerPlace::isDefault, MusicKeybindDispatch.Scope.IN_WORLD);
        return List.of(keyOpenMusic, keyPreviousTrack, keyNextTrack,
                keyVolumeUp, keyVolumeDown, keyTogglePause, keyQuickSearch, keyAmbientNow,
                keySpeakerPlace);
    }

    private static KeyMapping key(String translationKey, int lwjgl2DefaultKey) {
        // 26.3 的 InputConstants.Type 只剩 KEYBOARD / MOUSE：原版把键码空间统一成
        // SDL scancode，「按符号 KEYSYM 还是按物理位置 SCANCODE」这个区分没有了。
        return new KeyMapping(translationKey, InputConstants.Type.KEYBOARD,
                Keyboard.toGlfw(lwjgl2DefaultKey), KEY_CATEGORY);
    }

    /**
     * 客户端初始化（原 Forge 1.8.9 的 preInit + init 两阶段合并）。
     *
     * <p>两阶段之间原本没有跨 mod 依赖，合并不改变顺序语义。
     */
    public void init() {
        // 0. 把运行时身份打出来。
        //    这一行的存在理由：「装了模组、游戏正常、界面一个像素都没有」这类反馈，
        //    根因要么是原生库平台判定、要么是加载器/运行时缺东西，而两者都要看
        //    os.name/os.arch/java.vm.name/java.vendor 才能分辨——以前这些只藏在
        //    SkijaNatives 的失败文案里，用户不会去读，我们只能靠猜。手机端尤其如此：
        //    Android 的 JVM 报的是 os.name=Linux，光看它永远分不清「真 Linux」和「Android」。
        logRuntimeEnvironment();

        // 1. 注入 OpenAPI 单例（必须在任何引用 Extension.getAPI() / SharedConstants.api 的类加载之前完成）
        this.api = new OpenAPIImpl();
        OpenAPI.setInstance(this.api);

        // 2. 初始化 MuoniumPlayer 音乐扩展（注册事件处理器、模块、Widget）
        MuoniumPlayerExtension.getInstance().init(this.api);

        // 4. 更新检查：守护线程上最多拉一次远端版本清单（结果缓存 30 分钟，失败静默），
        //    有新版本时由 GuiUpdateNotice 在主菜单弹一次提示。检查不可关闭，用户只能「先不更新」有限几次。
        UpdateChecker.beginCheck(MOD_VERSION, MC_VERSION, loaderId);

        // 5. 公告：与更新检查读同一份远端清单，但自己拉、自己记「哪些看过」，两条路互不牵连。
        //    有未读时由 GuiAnnouncements 在主菜单弹一次，关掉即整批记为已读；拉不到什么都不提示。
        AnnouncementChecker.beginFetch(MOD_VERSION, MC_VERSION, loaderId);

        // 6. 世界声源:读回上次放置的锚点(speaker.json,坏数据按无锚点)。
        com.muoniumplayer.compat.mc.SpeakerManager.init();
    }

    /** 供加载器侧的事件回调判断初始化是否已完成（NeoForge 的事件可能早于 clientSetup 触发）。 */
    public boolean isReady() {
        return this.api != null;
    }

    // ==================== 事件桥接 ====================

    private final ShortcutGuide shortcuts = new ShortcutGuide();
    private boolean checkedBindings;
    private boolean showShortcuts;

    // Vanilla actions in 26.3 Options. Mods can register under vanilla categories too.
    private static final java.util.Set<String> VANILLA_KEYS = java.util.Set.of(
            "key.advancements", "key.attack", "key.back", "key.chat", "key.command", "key.drop",
            "key.forward", "key.friends", "key.fullscreen", "key.inventory", "key.jump", "key.left",
            "key.loadToolbarActivator", "key.pickItem", "key.playerlist", "key.quickActions", "key.right",
            "key.saveToolbarActivator", "key.screenshot", "key.smoothCamera", "key.sneak",
            "key.socialInteractions", "key.spectatorHotbar", "key.spectatorOutlines", "key.sprint",
            "key.swapOffhand", "key.toggleGui", "key.togglePerspective", "key.toggleSpectatorShaderEffects", "key.use");

    private void updateShortcuts(Minecraft mc) {
        boolean playing = mc.level != null && mc.player != null && mc.gui.screen() == null && mc.isWindowActive();
        if (!playing) checkedBindings = false;
        if (playing && !checkedBindings && keyOpenMusic != null) {
            KeyMapping chat = null;
            for (KeyMapping key : mc.options.keyMappings) {
                if ("key.muonium.open_irc".equals(key.getName())) chat = key;
            }
            boolean changed = false;
            for (KeyMapping key : mc.options.keyMappings) {
                String name = key.getName();
                if (key == keyOpenMusic || key == chat || key.isUnbound() || name.startsWith("key.muonium.")
                        || VANILLA_KEYS.contains(name) || name.startsWith("key.debug.") || name.startsWith("key.hotbar.")) continue;
                if (conflicts(keyOpenMusic, key) || conflicts(chat, key)) {
                    System.out.println("[Muonium] Unbinding " + name + " from " + key.saveString());
                    key.setDown(false);
                    key.setKey(InputConstants.UNKNOWN);
                    changed = true;
                }
            }
            if (changed) {
                KeyMapping.resetMapping();
                mc.options.save();
            }
            shortcuts.bindings(shortcut(keyOpenMusic, "右 Shift"), chat == null ? null : shortcut(chat, "右 Alt"));
            checkedBindings = true;
        }
        boolean visible = shortcuts.visible(playing);
        if (visible != showShortcuts) com.muoniumplayer.render.skija.SkijaHudCache.markDirty();
        showShortcuts = visible;
    }

    private static boolean conflicts(KeyMapping owner, KeyMapping other) {
        return owner != null && !owner.isUnbound() && owner.saveString().equals(other.saveString()) && owner.same(other);
    }

    private static ShortcutGuide.Shortcut shortcut(KeyMapping key, String standard) {
        if (key.isUnbound()) return new ShortcutGuide.Shortcut("未绑定", false);
        if (key.isDefault()) return new ShortcutGuide.Shortcut(standard, true);
        return new ShortcutGuide.Shortcut(key.getTranslatedKeyMessage().getString(), false);
    }

    /**
     * 客户端 Tick（对应 1.8.9 的 {@code TickEvent.ClientTickEvent} END 阶段）：
     *  - 驱动 OpenAPI EventHandler.onLoop()
     *  - 驱动所有模块（含模块自身的 eventHandler）的 onTick()
     *  - 执行入队的播放快捷键动作（原始按键由 MusicKeybindMixin 分派）
     */
    public void onClientTick(Minecraft mc) {
        if (this.api == null) {
            return;
        }

        updateShortcuts(mc);

        // ---- 播放快捷键的排队动作 ----
        // mixin 只入队，这里在 tick 上执行（与旧轮询时机一致，避开 keyPress 之后
        // 同一次按键的 charTyped 打进刚打开的搜索框）。API 未就绪时留在队列里，下一 tick 再试。
        com.muoniumplayer.core.input.MusicKeybindDispatch.drain();

        // ---- Gnetum 共存兼容：检测 + 自动关 Muonium HUD 元素缓存 + 聊天栏告知 ----
        // Gnetum 的 HUD 分帧缓存只认走原版 GUI 管线的回调；本 mod 的 HUD 是 Skija 离屏 +
        // 帧末合成的旁路渲染，它的缓存 FBO 里没有我们的像素，回调被跳帧 = HUD 整块消失
        //（闪烁）。Fabric 走完整元素 ID，原地更新 Gnetum 缓存开关以保留分帧计时。
        // 内部自带「本次启动只查一次」「已关就不说话」闸门，未装 Gnetum 时零成本。
        com.muoniumplayer.core.thirdparty.GnetumCompat.clientTick(
                mc.player != null && mc.level != null, this.api,
                "fabric".equals(loaderId) ? MOD_ID + ":" + PLAYER_HUD_PATH : null);

        // ---- 驱动所有注册的 EventHandler（如 MuoniumPlayerEventHandler 的调度队列）----
        for (EventHandler handler : this.api.getEventHandlers()) {
            handler.onLoop();
        }

        // ---- 驱动所有模块：onTick + 模块自身 eventHandler 的 onLoop ----
        for (ExtensionModule module : this.api.getModules()) {
            // 模块自身的 EventHandler（MusicInfoWidget / MusicLyricsWidget / OpenNCMScreen 均 setEventHandler(this)）
            EventHandler moduleHandler = module.getEventHandler();
            if (moduleHandler != null) {
                moduleHandler.onLoop();
            }
            // 启用的模块执行 onTick（OpenNCMScreen.onTick 会自动 setEnabled(false)，实现按钮式触发）
            if (module.isEnabled()) {
                module.onTick();
            }
        }

        // ---- 陀螺模式（发包两档的驱动入口）----
        // 「视角跟着转」档在这里把真实 yaw 写成旋转角（每 tick 一次，暂停/未播放返回
        // NaN 原样不动）；「视角不动」档的包层替换在 SpinPacketMixin，本机模型旋转在
        // SpinEntityMixin。角度推进与节拍步进在共享层按墙上时钟去重，这里只是一次
        // 浮点比较；共享层不碰 MC 符号，yaw 的读写都留在树内。
        float spinYaw = com.muoniumplayer.core.ncm.music.MusicSpin.onClientTick(
                mc.player != null, mc.player == null ? 0f : mc.player.getYRot(),
                mc.player == null ? 0f : mc.player.getXRot());
        if (mc.player != null && !Float.isNaN(spinYaw)) {
            mc.player.setYRot(spinYaw);
        }
        // 头乱晃发包在「视角跟着转」档的相机俯仰通道：真实俯仰叠上点头/压低，
        // 其他人可见（代价是自己视角跟着点头——derp 档本意）；NaN = 原样不动。
        float spinPitch = com.muoniumplayer.core.ncm.music.MusicSpin.cameraPitchOverride();
        if (mc.player != null && !Float.isNaN(spinPitch)) {
            mc.player.setXRot(spinPitch);
        }

        // ---- 有新版本的一次性主菜单提示 ----
        GuiUpdateNotice.tickAutoShow(mc);

        // ---- 有未读公告时的一次性主菜单提示 ----
        // 排在更新提示后面调：前两个提示任一在屏幕上时，这里读到的当前界面不是主菜单，本 tick 跳过 ——
        // 三个提示天然排队。公告自己只管「这批看过没有」，不参与更新提示那套次数额度。
        GuiAnnouncements.tickAutoShow(mc);

        // ---- 原生库装好、热启用又失败：模组替用户把游戏关掉再原样打开 ----
        // 只在主菜单（mc.level == null）倒计时；游戏世界里绝不自动关人。ESC 取消；
        // 重启上限、拿不到启动命令等安全阀都在 GameRestart 内部，这里一次布尔判断。
        com.muoniumplayer.core.update.GameRestart.tick(mc::stop, mc.level == null);

        // ---- 【只给开发验证】一个文件等价于按一次右 Shift ----
        // 自动化环境里合成按键驱动不了 KeyMapping（要等 tick 循环里的 consumeClick），
        // 而首启的覆盖层与引导必须真的开出来才看得到效果。这条只补「按那一下」，
        // 走的还是同一个 OnboardingManager.openPlayerEntry()，不绕任何状态闸；文件用完即删。
        devOpenPlayerEntry(mc);
        // ---- 系统播放器镜像（SMTC）----
        // 主线程每 tick 问一次：换歌检测、解析结果落地、命令回执播报都在里面。真正的耗时
        // 部分（起进程、联网搜曲库）都在这个调用返回之后由后台线程做，这里只是一次内存读
        // 加几个布尔判断。放在按键检测之前，是因为按键那一段要求 mc.player != null，而镜像
        // 在主菜单里也该继续跟随外部播放器（岛的常驻页在那儿也画）。
        ExternalPlayback.onClientTick();

        // ---- 失焦压低音乐 ----
        // 切出游戏窗口时把本 mod 的输出按档位压下去，回来再推回。焦点状态由树内读、传给共享层
        // （共享层不碰 MC 符号）；内部带时间斜坡与全 Throwable 闸，稳态下是一次浮点比较。
        com.muoniumplayer.core.ncm.music.FocusVolumeDucker.onClientTick(mc.isWindowActive());

        // ---- 场景声学 ----
        // 声源状态先更新;打开 GUI、切换维度时也不能沿用旧的 ACTIVE。
        com.muoniumplayer.compat.mc.SpeakerManager.tick();
        // 探针后台采样,移动/转头150ms、站定500ms;主菜单使旧结果失效。
        com.muoniumplayer.core.ncm.music.acoustics.AcousticsRuntime.onClientTick(
                com.muoniumplayer.compat.mc.ListenerProbe.of(mc));
        // 听者位姿每 tick 投递(50ms):转头/移动的 AL listener 更新粒度,
        // 决定 HRTF 声场的连续性 —— 走探针(500ms)会整块跳变,生硬。
        if (mc.player != null) {
            final double ex = mc.player.getX();
            final double ey = mc.player.getEyeY();
            final double ez = mc.player.getZ();
            final float yaw = mc.player.getYRot() * ((float) Math.PI / 180f);
            final float pitch = mc.player.getXRot() * ((float) Math.PI / 180f);
            // MC 坐标系:yaw=0 面南(+Z);视线 = (−sinYaw·cosPitch, −sinPitch, cosYaw·cosPitch)
            com.muoniumplayer.core.ncm.music.acoustics.SceneAcoustics.setListenerPose(
                    ex, ey, ez,
                    (float) (-Math.sin(yaw) * Math.cos(pitch)),
                    (float) (-Math.sin(pitch)),
                    (float) (Math.cos(yaw) * Math.cos(pitch)),
                    (float) (-Math.sin(yaw) * Math.sin(pitch)),
                    (float) Math.cos(pitch),
                    (float) (Math.cos(yaw) * Math.sin(pitch)));
        }

        // ---- 环境选曲 ----
        // 每 tick 送一帧环境快照;控制器自带稳定期/冷却与全 Throwable 闸,开关关着
        // 时是一次布尔判断。采样只有十几次方块读 + 一次实体盒查询,与声学射线同量级。
        com.muoniumplayer.core.ncm.music.ambient.AmbientMusicController.onClientTick(
                com.muoniumplayer.compat.mc.AmbientProbe.captureOrNull(mc));

        // ---- 卡点运镜：tick 独占调度，宿主每 tick 对账并恢复相机/HUD ----
        com.muoniumplayer.core.cine.CineDirector.onClientTick(
                com.muoniumplayer.compat.mc.CineProbe.of(mc));
        com.muoniumplayer.compat.mc.CineProbe.sync();
    }


    /**
     * 渲染后端移植未完成期间的兜底闸门。
     *
     * <p>HUD / Screen 回调里抛出的异常会直接让游戏崩溃，因此这里加闸：
     * 首次失败记一条明确日志并永久关闭该条渲染路径，保证「mod 装上后游戏还能正常玩」。
     * 渲染重写完成后这两个 boolean 会一直是 false，闸门不产生任何开销。
     */
    private static boolean hudRenderDisabled;
    private static boolean screenRenderDisabled;

    /** 停用提示自身的兜底闸：提示画不出来时只关它，不能连累 HUD 那条路。 */
    private static boolean noticeRenderDisabled;

    /**
     * 一次性把运行时身份打进日志。
     *
     * <p>读的是系统属性与 {@link SkijaNatives#mappedPlatform()} 的判定结果，不发网络、不碰 GL，
     * 所以放在 {@code init()} 最前面也是安全的。
     *
     * <p>为什么必须有这一行：非 Windows 用户报「没有界面」时，光靠描述分不出
     * 「平台判错了」「伴生包没放对地方」还是「放了但版本不对」——这三种的修法完全不同，
     * 而它们在这行里一眼就能分开。
     */
    private static void logRuntimeEnvironment() {
        System.out.println("[MuoniumPlayer/runtime] os.name=" + System.getProperty("os.name", "")
                + " | os.arch=" + System.getProperty("os.arch", "")
                + " | os.version=" + System.getProperty("os.version", "")
                + " | java=" + System.getProperty("java.version", "")
                + " | vm=" + System.getProperty("java.vm.name", "")
                + " | vendor=" + System.getProperty("java.vendor", "")
                + " | 判定平台=" + SkijaNatives.mappedPlatform()
                + " | 伴生包目录=" + SkijaNatives.nativeRoot().getAbsolutePath());
    }

    /**
     * 渲染层停用时的原版 GUI 提示。
     *
     * <p>与 {@code inSkijaFrame} 那条路完全无关：它用的是原版字体与原版 GUI 提交，
     * Skia 起不来也照样能说话。两个加载器都要在 HUD 回调与界面绘制回调里各调一次
     * （前者 {@code onScreen=false}，后者 {@code true}）。
     *
     * <p>异常单独吞在自己的闸里：如果提示本身画不出来（缺字体之类的运行时问题），
     * 关掉提示就行，不能把「还活着的 HUD」一起带走。
     */
    public void onRenderLayerNotice(net.minecraft.client.gui.GuiGraphicsExtractor graphics, boolean onScreen) {
        if (noticeRenderDisabled || graphics == null) {
            return;
        }
        try {
            RenderLayerNotice.draw(graphics, onScreen);
        } catch (Throwable t) {
            noticeRenderDisabled = true;
            System.err.println("[MuoniumPlayer] 停用提示渲染已关闭：" + t);
        }
    }

    private static void reportRenderFailure(String where, Throwable t) {
        System.err.println("[MuoniumPlayer] " + where + " 渲染已关闭：" + t);
        t.printStackTrace();
    }

    /**
     * 把一段界面绘制包在一个 Skia 帧里。
     *
     * <p>{@code beginFrame} 返回 null 表示这一帧不可用（还没初始化 / 已停用 / 窗口尺寸异常），
     * 这时整段跳过而不是画一半——半帧的画面比不画更难排查。
     *
     * <p>{@code endFrame} 放在 finally 里：它负责「把 Skia 排的活提交给 GPU」和
     * 「把 GL 状态交还给 Minecraft」。漏掉后者会让 Minecraft 随后的绘制全部错乱，
     * 所以哪怕界面绘制抛了异常也必须执行。
     *
     * <p>注意<b>合成不在这里发生</b>。26.2 的 GUI 是延迟批处理，本回调运行时原版 GUI
     * 一个像素都还没画；离屏图统一由共享的 {@code GlSurfaceMixin} 在帧末贴上去
     * （见 {@code SkijaHost#compositeFrame}）。同一帧里 begin/end 可以成对出现多次，
     * 内容会累积到同一张离屏图上。
     */
    private void inSkijaFrame(Runnable draw) {
        if (SkijaHost.beginFrame() == null) {
            return;
        }
        try {
            draw.run();
        } finally {
            SkijaHost.endFrame();
        }
    }

    /**
     * HUD 渲染（对应 1.8.9 的 {@code RenderGameOverlayEvent.Post} + {@code ElementType.TEXT}）。
     *
     * <p>两个加载器都在「原版 HUD 全部画完之后」调用本方法：Fabric 是
     * {@code HudRenderCallback}，NeoForge 是 {@code RenderGuiEvent.Post}。
     * 注意 26.x 起 Screen 打开期间这条回调照常触发（不再有 1.8.9 的「开界面即停 HUD」），
     * 所以编辑器打开时要在这里显式停掉真实 HUD，否则它和编辑器的实时预览同屏各画一份。</p>
     */
    /** 记录上一帧是否有 Screen 打开，开关界面/收起灵动岛时立即标脏 HUD 缓存，避免丢帧闪烁。 */
    private boolean lastHudScreenOpen;

    public void onHudRender() {
        if (this.api == null) {
            return;
        }
        try {
            if (hudRenderDisabled) return;
            Screen open = Minecraft.getInstance().gui.screen();
            if (open != null && !(open instanceof NCMScreen) && !(open instanceof MusicCardOverlay)
                    && !isHudEditorScreen(open) && !DownloadDynamicIsland.isDownloadActive()
                    && !DownloadDynamicIsland.needsTrackNoticeOverlay()) {
                return;
            }
            boolean noScreen = open == null;
            boolean screenOpenNow = !noScreen;
            if (screenOpenNow != lastHudScreenOpen) {
                lastHudScreenOpen = screenOpenNow;
                com.muoniumplayer.render.skija.SkijaHudCache.markDirty();
            }
            boolean deferIsland = noScreen && DownloadDynamicIsland.needsLivePostCompositeBackdrop();
            boolean bypassThrottle = !noScreen || showShortcuts;
            boolean hudIdle = noScreen
                    && !DownloadDynamicIsland.isDownloadActive()
                    && !DownloadDynamicIsland.needsTrackNoticeOverlay()
                    && !com.muoniumplayer.core.ncm.music.CloudMusic.hasLiveTrack();
            double currentDelta = RenderSystem.getFrameDeltaTime();
            DownloadDynamicIsland.setHudOverlayDeferred(deferIsland);
            try {
                SkijaHost.renderCachedHud(bypassThrottle, hudIdle, this::onHudRenderUnguarded,
                        currentDelta, RenderSystem::setFrameDeltaTime);
            } finally {
                DownloadDynamicIsland.setHudOverlayDeferred(false);
            }
            if (deferIsland) {
                Runnable islandOverlay = () -> {
                    DownloadDynamicIsland.maintainMusicCardContext();
                    RenderSystem.refreshResolution();
                    Interpolations.calcFrameDelta();
                    DownloadDynamicIsland.renderPostCompositeHudIsland();
                };
                if (!SkijaHost.deferHudPostCompositeOverlay(islandOverlay)) inSkijaFrame(islandOverlay);
            }
        } catch (Throwable t) {
            hudRenderDisabled = true;
            reportRenderFailure("HUD", t);
        }
    }

    /**
     * 驱动所有 HUD 绘制。
     *
     * <p>界面全部画在 Skia 自己的离屏目标上，与 Minecraft 的 GL 状态只在
     * {@code SkijaHost.endFrame()} 那一刻交接一次，状态泄漏窗口不存在。
     *
     * <p>仍然压一层变换与绘制状态：业务代码里存在 push/pop 不配对的写法，
     * 压一层能把影响限制在本帧（宿主层每帧还会再兜一次底）。
     */
    /**
     * 当前 Screen 是不是 HUD 工作室。
     *
     * <p>工作室需要看到真实 HUD，否则进去反而一片空白。</p>
     */
    private static boolean isHudEditorScreen(Screen screen) {
        // SPlayer 的 HUD 工作室（HudStudioScreen）要看到真实 HUD，进了工作室反而一片空白。
        return screen instanceof com.muoniumplayer.core.screens.hudstudio.HudStudioScreen;
    }

    private void onHudRenderUnguarded() {
        // 26.x 的 HUD 回调在 Screen 打开期间照常触发。两头要区别对待：
        // 1) HUD 工作室需要看到真实 HUD —— 工作室的意义就是「一边拖一边看效果」。
        //    工作室按实际类型放行。
        // 2) 背包/原版设置/聊天等任何其它界面——mod 的 HUD 附加层叠在上面既挡操作又无意义
        //   （全屏播放器 NCMScreen 不走这条回调，自己管理岛与频谱；下载进度灵动岛保留，
        //    它是用户主动触发的进度反馈，跟随界面消失反而丢失状态）。
        //
        Screen open = Minecraft.getInstance().gui.screen();
        // MusicCardOverlay：音乐胶囊迷你卡的全透明输入浮层，岛在它底下照常画迷你卡。
        if (open != null && !(open instanceof NCMScreen) && !(open instanceof MusicCardOverlay)
                && !isHudEditorScreen(open) && !DownloadDynamicIsland.isDownloadActive()
                && !DownloadDynamicIsland.needsTrackNoticeOverlay()) {
            return;
        }
        api.getGLStateManager().pushAttrib();
        api.getGLStateManager().pushMatrix();
        try {
            EventRender2D renderEvent = new EventRender2D(new WindowResolutionImpl());

            // 驱动所有注册的 EventHandler 的 2D 渲染
            for (EventHandler handler : this.api.getEventHandlers()) {
                handler.onRender2D(renderEvent);
            }

            // 驱动所有模块自身 eventHandler 的 2D 渲染
            for (ExtensionModule module : this.api.getModules()) {
                EventHandler moduleHandler = module.getEventHandler();
                if (moduleHandler != null) {
                    moduleHandler.onRender2D(renderEvent);
                }
            }

            // 驱动所有满足渲染条件的 Widget（歌曲信息卡片 / 歌词等）
            for (ExtensionWidget widget : this.api.getWidgets()) {
                if (widget.renderPredicate()) {
                    widget.render();
                }
            }

            if (open == null && showShortcuts) shortcuts.draw();

            // 【只给开发验证】背景采集探针，-Dmuonium.debug.glass=false（默认）时整段不执行。
            com.muoniumplayer.render.skija.GlassBackdropProbe.renderIfDebugging();
        } finally {
            // 收尾本身也可能抛异常；不能让它盖住上面真正的根因。
            try {
                api.getGLStateManager().popMatrix();
            } catch (Throwable ignored) {
            }
            try {
                api.getGLStateManager().popAttrib();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 【只给开发验证】存在 {@code config/muonium/dev_open_player} 就等价于按了一次右 Shift。
     *
     * <p>见 {@link com.muoniumplayer.core.settings.ConfigPaths#DEV_OPEN_PLAYER} 的注释：
     * 自动化环境驱动不了 {@code KeyMapping}，而覆盖层与引导只有真的开出来才看得见。
     * 本次启动最多触发一次——删文件失败也不能让它每 tick 重开一次界面。</p>
     */
    private void devOpenPlayerEntry(Minecraft mc) {
        if (devTriggerUsed) {
            return;
        }
        java.io.File trigger = com.muoniumplayer.core.settings.ConfigPaths.DEV_OPEN_PLAYER;
        if (!trigger.isFile()) {
            return;
        }
        // 与 GuiAnnouncements.tickAutoShow 同一道闸：主菜单真的挂在屏幕上才换界面。
        // 第一个 tick 就换会被原版随后的 setScreen(TitleScreen) 顶掉，
        // 症状是「触发文件被吃了，但一个画面都没出现过」——排查时极易误判成界面本身坏了。
        Screen current = mc.gui.screen();
        boolean atMainMenu = current instanceof net.minecraft.client.gui.screens.TitleScreen;
        boolean inGameIdle = current == null && mc.level != null && mc.player != null;
        if (!atMainMenu && !inGameIdle) {
            return;
        }
        // 文件内容可选写一个秒数，让触发推迟到那一刻发生（无人值守截图要能把快门压在
        // 只有四秒的覆盖层上；当场触发只会拍到它自动翻过去之后的向导）。
        if (!devTriggerReadyToFire(trigger)) {
            return;
        }
        devTriggerUsed = true;
        try {
            java.nio.file.Files.delete(trigger.toPath());
        } catch (java.io.IOException stuck) {
            System.out.println("[MuoniumPlayer] dev_open_player 删不掉，本次启动不再触发: " + stuck);
        }
        com.muoniumplayer.core.screens.onboarding.OnboardingManager.openPlayerEntry();
    }

    /** 第一次看见触发文件时记下时刻；等到文件里写的秒数走完才放行。 */
    private boolean devTriggerReadyToFire(java.io.File trigger) {
        if (devTriggerSeenAt == 0L) {
            devTriggerSeenAt = System.nanoTime();
            devTriggerDelayNanos = readDelaySeconds(trigger) * 1_000_000_000L;
        }
        return System.nanoTime() - devTriggerSeenAt >= devTriggerDelayNanos;
    }

    private static long readDelaySeconds(java.io.File trigger) {
        try {
            String text = new String(java.nio.file.Files.readAllBytes(trigger.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return 0;
            }
            return Math.max(0L, Math.min(600L, Long.parseLong(text)));
        } catch (Throwable unreadable) {
            // 读不到内容就当「立刻触发」，与空文件同义。
            return 0;
        }
    }

    private boolean devTriggerUsed;
    private long devTriggerSeenAt;
    private long devTriggerDelayNanos;

    /**
     * Screen 顶层覆盖（对应 1.8.9 的 {@code GuiScreenEvent.DrawScreenEvent.Post}）：
     * 灵动岛不再由 NCMScreen 调用，因此玩家打开播放器、背包或其他界面时
     * 都使用同一套全局坐标和尺寸。工作室里常驻岛由下方按既有规则处理。
     */
    public void onScreenRendered(Screen screen) {
        if (this.api == null) {
            return;
        }
        try {
            if (screenRenderDisabled) return;
            onScreenRenderedUnguarded(screen);
        } catch (Throwable t) {
            screenRenderDisabled = true;
            reportRenderFailure("GuiScreen 覆盖层", t);
        }
    }

    private void onScreenRenderedUnguarded(Screen screen) {
        DownloadDynamicIsland.maintainMusicCardContext();
        RenderSystem.refreshResolution();
        Interpolations.calcFrameDelta();

        boolean editorOrOtherUi = screen != null && !(screen instanceof NCMScreen);
        if (editorOrOtherUi && !DownloadDynamicIsland.isDownloadActive()
                && !DownloadDynamicIsland.needsChatOverlay()
                && !DownloadDynamicIsland.needsTrackNoticeOverlay()) return;
        if (screen instanceof NCMScreen && !DownloadDynamicIsland.needsScreenOverlay()
                && !AutomixTransitionAnimation.hasStandaloneOverlay()) return;
        Runnable islandOverlay = () -> {
            if (DownloadDynamicIsland.isDownloadActive() || !editorOrOtherUi
                    || DownloadDynamicIsland.needsChatOverlay()
                    || DownloadDynamicIsland.needsTrackNoticeOverlay()) {
                DownloadDynamicIsland.render();
            }
            if (!editorOrOtherUi) {
                AutomixTransitionAnimation.render();
            }
        };
        // Deferred hosts own the drawing frame; immediate hosts still need a paired wrapper.
        if (!SkijaHost.deferPostCompositeOverlay(islandOverlay)) inSkijaFrame(islandOverlay);
    }
}
