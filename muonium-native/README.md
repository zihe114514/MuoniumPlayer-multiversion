# Windows 系统媒体服务

共享 Java 17 代码通过 JNI 加载与 JVM 机器类型匹配的 DLL。Windows ARM64 上的 x64 JVM 使用 x64 资源。系统不匹配、资源缺失、DLL 校验失败或 WinRT 不可用时，内置播放器仍可独立使用。

## 构建与验证

在提供 msvc-x64.cmd、msvc-arm64.cmd 的 PowerShell 环境中，从仓库根目录运行以下命令。构建脚本使用 MSVC、C++20、静态 CRT 和包含 C++/WinRT 的 Windows SDK。它将成功生成的 DLL 复制到共享资源目录。发布前应一起更新两个架构。

~~~powershell
.\muonium-native\build-msvc.ps1 -Architecture x64 -Jdk $env:JAVA_HOME
.\muonium-native\build-msvc.ps1 -Architecture arm64 -Jdk $env:JAVA_HOME
$m='muonium-common/src/main/java/com/muoniumplayer/core/ncm/music'
javac --release 17 -encoding UTF-8 -d build/smtc-check "$m/SmtcPlatform.java" "$m/SmtcNativeLoader.java" "$m/SmtcNativeBridge.java" muonium-native/NativeSmoke.java
java -Xcheck:jni -cp 'build/smtc-check;muonium-common/src/main/resources' com.muoniumplayer.core.ncm.music.NativeSmoke build/smtc-check
~~~

独立探针会短暂创建暂停的测试会话。运行前关闭其他 MuoniumPlayer 发布实例。无外部会话时，枚举返回零条属于正常情况。探针不测试实际扬声器音量。

## 线程与协议

ExternalMediaService 的单一守护线程拥有 COM apartment、隐藏窗口、事件撤销器和直接缓冲区。所有 JNI 入口都在这一线程执行。回调捕获独立共享状态，只置位或排队。媒体键随客户端 tick 进入 CloudMusic 播控。停止镜像时撤销选中会话订阅，最后一个使用方退出时释放窗口和会话并反初始化 WinRT。

快照字段按 MuoniumMedia.cpp 的 Runtime::snapshot 和 ExternalMediaService.decode 对应，小端数字，字符串长度以 UTF-16 代码单元计。封面按修订号单独传输。事件触发更新，另有两秒校准。应用音量仅操作默认多媒体输出端点上按身份匹配的会话。不能匹配时返回不可用。设备变化在下一次采样时重新枚举。

## 验收范围

原生探针、共享测试和游戏内测试分别记录。需要另测实际播放器、多个实例、切换默认设备、休眠恢复、资源重载与退出。ARM64 交叉编译不能代替 ARM64 JVM 实测。
