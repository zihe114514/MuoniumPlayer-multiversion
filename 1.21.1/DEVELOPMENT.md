# 1.21.1 本地开发

在本目录工作；共享主体仍位于仓库根的 `muonium-common/`、`mpparty-common/`，由 Gradle 自动挂载。

需要完整 JDK 21（含 `javac`）。可以使用 IntelliJ IDEA 自带的 Java 21，或单独安装。macOS 使用 Homebrew 时可执行 `brew install openjdk@21`；`dev.sh` 会查找 `JAVA_HOME`、系统登记的 JDK 21 和 Homebrew JDK 21。Gradle 使用仓库 wrapper，无需另装全局 Gradle。

```bash
./dev.sh run                    # 启动 Fabric 开发客户端
./dev.sh debug                  # 等待调试器连接后启动客户端
./dev.sh test                   # 本树 Fabric 测试
./dev.sh build                  # 本树双加载器构建
./dev.sh :neoforge:runClient     # NeoForge 开发客户端
```

调试时，在 IntelliJ IDEA 或支持 Java 的编辑器中添加 Remote JVM Debug / Java Attach，连接 `localhost:5005`。`debug` 模式会暂停启动，连接调试器后继续。Gradle 首次运行需要下载插件、Minecraft、映射和游戏资源。

IDE 以本目录的 `settings.gradle` 导入 Gradle 工程，Gradle JVM 和项目 SDK 均选择 JDK 21。不要把七棵版本树作为同一个 Gradle 工程导入。修改共享源码后重新构建或重新启动客户端；普通 Java 方法体改动可按调试器能力尝试热替换。

Windows 可设置本机 `JAVA_HOME` 后使用 `gradlew.bat :fabric:runClient`，或附加 `--debug-jvm` 等待调试器。机器专属 Java 路径、代理和账号配置不要写入受版本控制的文件；本机 Gradle 配置可放在用户目录的 `.gradle/gradle.properties`。

运行日志、账号 Cookie、令牌和游戏运行目录不应提交。此入口只负责 1.21.1，不代表其他车道已验证。
