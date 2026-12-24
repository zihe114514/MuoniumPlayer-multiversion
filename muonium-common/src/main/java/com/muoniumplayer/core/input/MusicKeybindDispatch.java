package com.muoniumplayer.core.input;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * 播放快捷键的「按键名 → 动作」分派表（版本中立）。
 *
 * <p>六棵树各有一枚 {@code MusicKeybindMixin} 挂 {@code KeyboardHandler#keyPress} 的 HEAD，
 * 拿到原始按键后把<b>键名</b>交给这里；1.20.1 例外：Forge 47 不读 {@code mods.toml} 的
 * {@code [[mixins]]}、发布 jar 也没有 {@code MixinConfigs} 清单属性，整树 mixin 在 Forge
 * 生产环境不加载（用户实测主菜单按键无反应，Forge {@code debug.log} 无任何本 mod 的
 * mixin 配置注册行）。所以那里改由 {@code compat/mc/MusicKeyPolling} 每 tick 读硬件键态、
 * 取按下沿，再把键名交给本类 —— 两个加载器都成立。绑定注册在各树
 * {@code MuoniumPlayerClient.createKeyMappings()} 里完成（那里本来就在构造 {@code KeyMapping}）。
 * 为什么用键名而不是直接拿 {@code KeyMapping}：
 * {@code KeyMapping#matches} 的签名逐代不同（1.20.1/1.21.1 是 {@code matches(int,int)}，
 * 1.21.10 起是 {@code matches(KeyEvent)}，26.2/26.3 另有 {@code matches(InputConstants.Key)}），
 * 而 {@code KeyMapping#saveString()} 与 {@code InputConstants.Key#getName()} 七树同形，
 * 且两侧都来自同一个 {@code InputConstants} 注册表（逐树反汇编核实：saveString 直接返回
 * 当前 key 的 {@code getName()}；未绑定的键两边都是 {@code key.keyboard.unknown}，不会误匹配）。
 * 这样「哪些键做什么」只有一份，树内只留与版本相关的取键与抑制判断。</p>
 *
 * <p>为什么不能继续用 tick 轮询 {@code consumeClick()}：原版只在<b>没有任何界面打开</b>时
 * 才调用 {@code KeyMapping.click}（逐树反汇编核实），主菜单、暂停菜单、设置页里的
 * 点击计数永远是 0。</p>
 *
 * <p>换屏类动作（打开播放器、灵动岛搜索）不在按键回调里直接执行，而是入队、
 * 由各树 tick 调 {@link #drain()}：{@code keyPress} 之后同一次按键还会触发
 * {@code charTyped}，立刻换屏会让那个字符落进刚打开的输入框；1.20.1 的轮询命中
 * 同样入队，时机与旧实现一致。</p>
 *
 * <p>抑制规则（整段跳过）：本 mod 自绘输入框正在接收文字（{@link TextInputFocus}）、
 * 原版文字输入界面（聊天 / 告示牌 / 书 / 命令方块等）、改键界面。原版 {@code EditBox}
 * 聚焦的判断在树内完成（mixin 用 {@code canConsumeInput} / 26.3 的 {@code isInputCaptured}；
 * 1.20.1 在轮询宿主里做），因为它用的 API 逐代不同。</p>
 *
 * <p>线程：命中与动作执行在客户端输入线程（{@code keyPress} 回调或 1.20.1 的客户端 tick，
 * 与 {@link #drain()} 同线程）上；注册发生在初始化阶段，可能来自另一个加载器的初始化线程。
 * 绑定表与动作队列都用锁保护。</p>
 */
public final class MusicKeybindDispatch {

    /** 快捷键对应的动作。 */
    public enum Action {
        OPEN_PLAYER,
        PREVIOUS,
        NEXT,
        VOLUME_UP,
        VOLUME_DOWN,
        TOGGLE_PAUSE,
        QUICK_SEARCH,
        AMBIENT_NOW,
        SPEAKER_PLACE
    }

    /** 触发范围。 */
    public enum Scope {
        /** 任何界面（含主菜单、暂停菜单、设置页）。 */
        ANY,
        /** 只在世界内；暂停菜单、背包等界面里也响应。 */
        IN_WORLD,
        /** 世界内且没有界面打开：需要游戏画面 / 准星 / 灵动岛表面的动作。 */
        IN_WORLD_NO_SCREEN
    }

    /** 一条绑定：动作 + 当前键名 + 是否仍是出厂键 + 触发范围。 */
    private static final class Binding {
        private final Action action;
        private final Supplier<String> keyName;
        private final BooleanSupplier defaultBinding;
        private final Scope scope;

        private Binding(Action action, Supplier<String> keyName,
                        BooleanSupplier defaultBinding, Scope scope) {
            this.action = action;
            this.keyName = keyName;
            this.defaultBinding = defaultBinding;
            this.scope = scope;
        }
    }

    private static final Object LOCK = new Object();
    private static final List<Binding> BINDINGS = new ArrayList<Binding>();
    /** 打开界面的动作不能在按键回调里直接执行，见 {@link #run}。 */
    private static final Deque<Runnable> PENDING = new ArrayDeque<Runnable>();

    private MusicKeybindDispatch() {
    }

    /** 清空分派表。{@code createKeyMappings()} 每次重建按键时先清后注册，重复调用不会叠加。 */
    public static void reset() {
        synchronized (LOCK) {
            BINDINGS.clear();
            PENDING.clear();
        }
    }

    /**
     * 执行本 tick 入队的动作，由各树客户端 tick 调用。
     *
     * <p>为什么不在按键回调里直接打开界面：{@code KeyboardHandler#keyPress} 之后，同一次
     * 物理按键还会触发 {@code charTyped}。若在回调里立刻换屏，那个字符会打进刚打开的
     * 搜索框 / 播放器输入框（默认的 Ctrl+F 没有字符事件，但玩家改绑成单键就会看到）。
     * 入队到下一 tick 执行与旧实现（tick 轮询）的时机一致，也避开在输入回调里重入换屏。</p>
     */
    public static void drain() {
        while (true) {
            Runnable next;
            synchronized (LOCK) {
                next = PENDING.pollFirst();
            }
            if (next == null) {
                return;
            }
            try {
                next.run();
            } catch (Throwable ignored) {
                // 队列里的一次失败不能卡住后面的动作。
            }
        }
    }

    /**
     * 注册一条绑定。
     *
     * @param keyName        读当前绑定键名，通常是 {@code keyMapping::saveString}
     * @param defaultBinding 该键是否仍是出厂绑定，通常是 {@code keyMapping::isDefault}
     */
    public static void register(Action action, Supplier<String> keyName,
                                BooleanSupplier defaultBinding, Scope scope) {
        if (action == null || keyName == null) {
            return;
        }
        Binding binding = new Binding(action, keyName,
                defaultBinding == null ? () -> true : defaultBinding,
                scope == null ? Scope.ANY : scope);
        synchronized (LOCK) {
            BINDINGS.add(binding);
        }
    }

    /**
     * 一次原始按键按下。
     *
     * @param pressedKeyName 本次按下的键名（树内由 {@code InputConstants.Key#getName()} 得到）
     * @param screen         当前宿主界面，没有时为 {@code null}（树内 mixin 传入，共享层不引用 MC 类型）
     * @param inWorld        当前是否有世界与玩家（主菜单为 false）
     * @return 是否至少命中并执行了一条绑定
     */
    public static boolean onKeyPressed(String pressedKeyName, Object screen, boolean inWorld) {
        if (pressedKeyName == null || pressedKeyName.isEmpty()) {
            return false;
        }
        // 自绘输入框正在收字：Page Up / 小键盘 +/- 属于打字，不是切歌。
        if (TextInputFocus.isActive()) {
            return false;
        }
        if (suppressesHotkeys(screen)) {
            return false;
        }
        boolean playerUiOpen = isPlayerUi(screen);
        Binding[] snapshot;
        synchronized (LOCK) {
            snapshot = BINDINGS.toArray(new Binding[0]);
        }
        boolean handled = false;
        for (Binding binding : snapshot) {
            try {
                if (binding.action == Action.OPEN_PLAYER && playerUiOpen) {
                    // 已经在本 mod 的界面里：再按一次打开只会在原地换屏。
                    continue;
                }
                if ((binding.action == Action.PREVIOUS || binding.action == Action.NEXT)
                        && screen instanceof com.muoniumplayer.core.screens.hud.GuiPresetSettings) {
                    // 模板预设页拿 Page Up / Page Down 翻列表（PresetSettingsPanel 的既有键位）：
                    // 在那里切歌会和滚动抢同一个键。
                    continue;
                }
                if (!allows(binding.scope, screen, inWorld)) {
                    continue;
                }
                String bound = binding.keyName.get();
                if (bound == null || !bound.equals(pressedKeyName)) {
                    continue;
                }
                run(binding.action, binding.defaultBinding.getAsBoolean());
                handled = true;
            } catch (Throwable ignored) {
                // 单个绑定读键名失败不能连累其它键；按键处理跑在输入线程上，绝不抛回宿主。
            }
        }
        return handled;
    }

    private static boolean allows(Scope scope, Object screen, boolean inWorld) {
        switch (scope) {
            case IN_WORLD:
                return inWorld;
            case IN_WORLD_NO_SCREEN:
                return inWorld && screen == null;
            case ANY:
            default:
                return true;
        }
    }

    /**
     * 这些界面里按键属于输入内容或改键操作，整段不响应。
     *
     * <p>用类名而不是 {@code instanceof}：共享层不引用具体 MC 界面类型，七个版本的类路径也各写各的。
     * 名单逐版本核实过七个目标都存在同名类。焦点控件是 {@code EditBox} 的界面
     * （聊天、命令方块、结构方块、命名书）另由树内 mixin 按 {@code canConsumeInput()} 挡住，
     * 这里补的是用 {@code TextFieldHelper} / {@code MultiLineEditBox} 打字、拿不到
     * 「聚焦的 EditBox」的那几类，以及「按什么键就是改成什么键」的改键界面。</p>
     */
    public static boolean suppressesHotkeys(Object screen) {
        if (screen == null) {
            return false;
        }
        if (screen instanceof com.muoniumplayer.core.screens.StartupScreen) return true;
        String name = screen.getClass().getName();
        if (!name.startsWith("net.minecraft.client.gui.screens.")) {
            return false;
        }
        // 后缀匹配覆盖同族的子类（MinecartCommandBlockEditScreen / HangingSignEditScreen 等）；
        // 抽象基类 AbstractCommandBlockEditScreen / AbstractSignEditScreen 是 abstract，
        // 不会作为实例出现，不必单独列出。类名逐版本核实过，1.20.1 没有的类不会命中。
        return name.endsWith("ChatScreen")
                || name.endsWith("SignEditScreen")
                || name.endsWith("BookEditScreen")
                || name.endsWith("BookSignScreen")
                || name.endsWith("CommandBlockEditScreen")
                || name.endsWith("StructureBlockEditScreen")
                || name.endsWith("JigsawBlockEditScreen")
                // 1.20.1 是 screens.controls，1.21.1 起是 screens.options.controls。
                || name.endsWith("KeyBindsScreen");
    }

    /**
     * 当前界面是不是本 mod 自己的界面（播放器 / 引导 / 灵动岛搜索 / 音乐卡 / HUD 工作室 / 模板预设）。
     *
     * <p>树内 mixin 只把宿主 {@code Screen} 当 {@code Object} 传进来；判定用的是共享层自己的类型，
     * 所以这份清单只有一处，七棵树不必各抄一遍。</p>
     */
    public static boolean isPlayerUi(Object screen) {
        return screen instanceof com.muoniumplayer.core.screens.ncm.NCMScreen
                || screen instanceof com.muoniumplayer.core.screens.onboarding.OnboardingScreen
                || screen instanceof com.muoniumplayer.core.screens.ncm.IslandSearchOverlay
                || screen instanceof com.muoniumplayer.core.screens.ncm.MusicCardOverlay
                || screen instanceof com.muoniumplayer.core.screens.hudstudio.HudStudioScreen
                || screen instanceof com.muoniumplayer.core.screens.hud.GuiPresetSettings;
    }

    private static void run(Action action, boolean bindingIsDefault) {
        switch (action) {
            case OPEN_PLAYER:
                // 换屏类动作入队到下一 tick：见 drain() 的说明。
                enqueue(MusicKeyActions::openPlayer);
                break;
            case QUICK_SEARCH: {
                // 同理：灵动岛搜索也是换屏，字符事件不能落进刚打开的输出框。
                final boolean isDefault = bindingIsDefault;
                enqueue(() -> MusicKeyActions.quickSearch(isDefault));
                break;
            }
            case PREVIOUS:
                MusicKeyActions.previousTrack();
                break;
            case NEXT:
                MusicKeyActions.nextTrack();
                break;
            case VOLUME_UP:
                MusicKeyActions.volumeUp();
                break;
            case VOLUME_DOWN:
                MusicKeyActions.volumeDown();
                break;
            case TOGGLE_PAUSE:
                MusicKeyActions.togglePause();
                break;
            case AMBIENT_NOW:
                MusicKeyActions.ambientNow();
                break;
            case SPEAKER_PLACE:
                MusicKeyActions.speakerPlace();
                break;
            default:
                break;
        }
    }

    private static void enqueue(Runnable action) {
        synchronized (LOCK) {
            PENDING.addLast(action);
        }
    }
}
