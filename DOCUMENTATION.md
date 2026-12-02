# 文档索引

项目介绍与使用说明见 [主 README](README.md)。本页整理开发说明、模块说明和历史资料的入口。

## 本地开发

- [1.21.1 开发说明](1.21.1/DEVELOPMENT.md)：Java 环境、启动客户端、连接调试器与 IDE 导入。
- [仓库开发规范](AGENTS.md)：工程边界、源码归属与验证要求；各版本目录的 `AGENTS.md` 补充本车道规则。

## 模块与原生库说明

| 主题 | 文档 |
| --- | --- |
| 共享主体 | [muonium-common](muonium-common/README.md) |
| 一起听客户端 | [mpparty-common](mpparty-common/README.md) |
| 服务端 core 镜像 | [mpserver-core](mpserver-core/README.md) |
| 音频输出 | [输出层说明](muonium-common/src/main/java/com/muoniumplayer/core/audio/output/README.md) |
| FFmpeg 接入 | [Java 接入说明](muonium-common/src/main/java/com/muoniumplayer/core/audio/ffmpeg/README.md) |
| FFmpeg 原生库 | [构建与打包说明](native/ffmpeg/README.md)、[Windows 预编译库](native/ffmpeg/prebuilt/windows-x86_64/README.md)、[许可证说明](native/ffmpeg/licenses/README.md) |

## 历史移植记录与方案

以下文件保留原位置与技术记录。它们描述各自写作时的实现、计划和验证结果；当前依赖与 API 以对应版本树的配置和源码为准。某个目录保留了其他版本的记录，不表示该记录适用于所在版本。

| 所在版本目录 | 移植记录 | 历史方案 |
| --- | --- | --- |
| `1.20.1 recode` | [1.8.9 → 1.20.1 记录](1.20.1%20recode/docs/PORTING-STATUS.md) | [Skija 渲染重写方案](1.20.1%20recode/docs/RENDER-REWRITE-PLAN.md) |
| `1.21.1` | [1.21.1 记录](1.21.1/docs/PORTING-1.21.1-STATUS.md)、[1.8.9 → 1.20.1 记录](1.21.1/docs/PORTING-STATUS.md) | [Skija 渲染重写方案](1.21.1/docs/RENDER-REWRITE-PLAN.md) |
| `1.21.10` | [1.21.10 笔记](1.21.10/docs/PORTING-1.21.10-NOTES.md) | — |
| `1.21.11 recode` | [1.21.11 记录](1.21.11%20recode/docs/PORTING-1.21.11-STATUS.md)、[1.8.9 → 1.20.1 记录](1.21.11%20recode/docs/PORTING-STATUS.md) | [Skija 渲染重写方案](1.21.11%20recode/docs/RENDER-REWRITE-PLAN.md) |
| `26.1.2` | [26.1.2 笔记](26.1.2/docs/PORTING-26.1.2-NOTES.md) | — |
| `26.2` | [1.21.11 记录](26.2/docs/PORTING-1.21.11-STATUS.md)、[1.8.9 → 1.20.1 记录](26.2/docs/PORTING-STATUS.md) | [Skija 渲染重写方案](26.2/docs/RENDER-REWRITE-PLAN.md) |
| `26.3` | [1.21.11 记录](26.3/docs/PORTING-1.21.11-STATUS.md)、[1.8.9 → 1.20.1 记录](26.3/docs/PORTING-STATUS.md) | [Skija 渲染重写方案](26.3/docs/RENDER-REWRITE-PLAN.md) |
