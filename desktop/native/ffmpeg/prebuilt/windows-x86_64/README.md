# Embedded Windows x64 media dependency

Pinned FFmpeg 8.1.2, JavaCPP/Presets 1.5.14. Five FFmpeg DLLs are built from the exact source release: avutil, swresample, avcodec, avformat and swscale. The audio whitelist is retained; only H.264/HEVC software video decoders and their parsers are added for bounded cover preparation. Encoders, muxers, filters, devices, hardware acceleration and command-line programs remain disabled. Windows uses Schannel and static zlib.

`manifest.json` pins every input length and SHA-256. `gradle/ffmpeg-audio.gradle` verifies these before creating the single nested runtime. These are intentional native dependency inputs, not MOD build outputs. The five FFmpeg DLLs total 5,132,288 bytes; the complete runtime including Java/JNI and Windows runtime dependencies is about 5.51 MiB.

Five matching official JNI bindings require 869 FFmpeg imports, all verified present. Actual Windows cover tests exercise H.264/HEVC, PTS, orientation, RGBA scaling, cancellation and native cleanup. Source/dependency versions, audio and cover capability inventory, and license texts are under `native/ffmpeg`. TLS identity hardening remains deferred. The Android arm64 slim companion is embedded from [`../android-arm64`](../android-arm64) as a verified ZIP; the Linux x64 companion is source-built separately and downloaded on demand. Cross-build/static validation is not a claim of target-device execution.

## Process-unique DLL base names (2026-12-09)

Windows resolves a DLL's imports by base name against modules already loaded in the process. A modpack that also ships stock bytedeco FFmpeg (`thefool_video` bundles 8.0.1) loads `avutil-60.dll` and friends first, so our JNI bindings bound to that older copy and failed with "The specified procedure could not be found" (`av_alpha_mode_name` is new in 8.1). The five core libraries therefore ship under unique names of identical byte length, so the PE import tables can be rewritten in place:

| stock name | shipped name |
| --- | --- |
| `avutil-60.dll` | `muoavutil.dll` |
| `swresample-6.dll` | `muoresampler.dll` |
| `avcodec-62.dll` | `muocodec62.dll` |
| `avformat-62.dll` | `muoformat62.dll` |
| `swscale-9.dll` | `muoscale9.dll` |

`native/ffmpeg/windows_rename.py` performs the import-table rewrite and rename (`recipe.package_platform` runs it for every Windows candidate; `--verify` checks a directory). The JNI DLL names and the JavaCPP `avutil@.60`-style strings are unchanged — they are not Windows import names. The runtime preloads the five renamed libraries by absolute path before JavaCPP initialization (`FfmpegRuntimeImpl.WINDOWS_PRELOAD`), because JavaCPP still resolves its JNI libraries by their stock stems and a leftover `~/.javacpp/cache` copy or another mod's loaded `jniavutil` would otherwise win.

Verified 2026-12-09 on Windows 11 with JDK 21 and the real cohort: loading the stock 8.0.1 cohort first, then the Muonium preload plus JavaCPP initialization, succeeds in both orders and reports FFmpeg 8.1.2. Not yet verified by playing music inside the pack.
