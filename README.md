# MuoniumPlayer

[**Minecraft 播放器**](MC/README.md) · [**Windows 桌面播放器**](desktop/README.md)

两个产品在同一个仓库中独立维护。各自拥有界面、播放服务、配置、构建脚本和版本号。单独开发一端只需要它的目录和对应工具链。

| 我要做什么 | 从哪里进入 |
| --- | --- |
| 开发 Minecraft 版、适配版本或打包 | [MC](MC/) · [版本与构建说明](MC/AGENTS.md) · [按功能找代码](MC/maintenance/README.md) |
| 开发桌面版、运行或制作安装包 | [desktop](desktop/) · [开发说明](desktop/README.md) · [维护边界](desktop/AGENTS.md) |
| 检查两个成品的依赖边界 | [仓库维护](maintenance/README.md) |

## 日常命令

从仓库根目录使用 PowerShell。查看游戏构建计划不会运行构建，也不会清理已有产物。

~~~powershell
py -B MC/maintenance/minecraft.py 26.3/fabric build --plan
py -B MC/maintenance/minecraft.py all build --plan
~~~

进入桌面工程后可直接启动、测试和打包。打包所需的 Windows 工具见[桌面说明](desktop/README.md)。

~~~powershell
Set-Location desktop
.\gradlew.bat run
.\gradlew.bat check verifyWindow verifyPlayer
.\package-native.ps1
~~~

源码不依赖根目录的产物。MC 版本树保留各自 wrapper，桌面版的 MSI 输出到 desktop/build/windows。统一交付目录按 dist/MC 和 dist/desktop 分类，不提交二进制成品。
