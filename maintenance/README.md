# 产品开发入口

| 需要修改 | 代码与命令 |
| --- | --- |
| 游戏版本、加载器、HUD、世界歌词、一起听 | [MC 维护导航](../MC/maintenance/README.md) · [版本矩阵](../MC/AGENTS.md) |
| 独立桌面播放器、Skija 窗口、播放服务、音源和 MSI | [桌面工程](../desktop/README.md) · [窗口与资源约定](../desktop/AGENTS.md) |

两端分别拥有页面、播放、设置、图形资源和构建输入。桌面源码来自拆分时的可运行版本，之后分别维护。没有从一个产品覆盖另一个产品的步骤。移植修复时先看接收端的调用和测试，再把需要的行为带过去。

## 路径变化

- 旧的游戏版本目录、muonium-common、mpparty-common、mpserver-core、gradle、native、muonium-native、工具和游戏文档已整体迁到 [MC](../MC)。每棵版本树内部和相邻共享目录的相对路径保留。
- 游戏相关 Python 命令从 MC 目录运行。外部构建参数和 MU_MUSIC_ROOT 指向包含版本树的 MC 目录，Git 操作仍以仓库根为准。外部 IRC 源码、签名、开发工具和本地测试依赖按 [MC 约定](../MC/AGENTS.md) 配置。
- 桌面工程用 [PlayerScreen](../desktop/src/main/java/com/muoniumplayer/ui/player/PlayerScreen.java)，游戏使用 [NCMScreen](../MC/muonium-common/src/main/java/com/muoniumplayer/core/screens/ncm/NCMScreen.java)。桌面修改无需运行游戏构建。窗口逻辑和桌面打包只进 desktop。
- 产品本地构建目录与交付目录分开。MC 中的 collectDist 输出到 MC/dist，桌面打包默认输出到 desktop/build/windows。核验后按产品放入仓库根的 dist/MC 或 dist/desktop。保留历史包、签名、账号和开发资料。

## 独立构建与成品检查

只做一端时直接使用产品自己的入口。从仓库根可运行下面的检查，前两条执行维护脚本测试，第三条只读展示完整游戏构建计划。

~~~powershell
py -B -m unittest discover -s maintenance
py -B -m unittest discover -s MC/maintenance
py -B MC/maintenance/minecraft.py all build --plan
~~~

验证物理隔离时，在仓库外单独复制一个产品的源码及构建输入，保留该产品的目录结构。不要复制 build、run、.gradle 或账号。游戏端可在 MC 目录运行 [stage.py](../MC/maintenance/stage.py) 准备构建副本。桌面端从干净的 desktop 目录运行下列命令，制作安装包还需安装适用的工具链。

~~~powershell
.\gradlew.bat check verifyWindow verifyPlayer nativeInputs
.\gradlew.bat run --args=--verify-window
.\package-native.ps1
~~~

当两侧都有成品时，从仓库根运行 [host_edges.py](host_edges.py)。用 JDK 25，将 $playerJar 指向已核验的游戏主包。桌面侧使用 nativeInputs 生成的 Java 主包。

~~~powershell
py -B maintenance/host_edges.py $playerJar desktop/build/native-input/muonium-desktop.jar
~~~

检查会拒绝产品入口缺失、交叉装入对方页面、桌面依赖游戏类以及游戏依赖桌面宿主等情况。页面内的相对类名重合和资源内容差异用于复查，不要求两端同步。最终 EXE、MSI 和实际游戏需另行验证。
