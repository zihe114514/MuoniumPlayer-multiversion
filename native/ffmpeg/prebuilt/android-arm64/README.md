# Embedded Android arm64 media dependency

Pinned FFmpeg 8.1.2, JavaCPP/Presets 1.5.14. `manifest.json` pins the companion ZIP (length + SHA-256) and all eleven flat natives it contains. `gradle/ffmpeg-audio.gradle` verifies both before embedding the ZIP in the single nested runtime; a mismatch fails the build. The pinned ZIP is `recipe.write_jar` output at explicit per-entry `compress_level 9` (2026-12-08: the level was silently dropped before — `ZipInfo` passed to `writestr` ignores the constructor's `compresslevel`, costing ~0.23 MB per companion).

The ZIP is the same `package-companion.py` output that the on-demand lane downloads, so the extraction, allowlist and `installed.tsv` verification paths are identical. Shipping it removes the first-use download only — it does not change where the natives end up:

1. `config/muonium/native/ffmpeg/<version>/android-arm64/` — the extracted cohort.
2. A launcher-private directory colocated with `libjvm.so`, chosen by `FfmpegNativeStaging` — required because the Android linker refuses to `dlopen` from external storage (`/storage/emulated/0/...` is not accessible to the linker namespace).

`targetRuntimeTested` is `false`: the cohort was cross-built with NDK 28.2.13676358 (API 24, 16 KiB page alignment verified by `llvm-readelf -l`) and matches the official JNI, but no launcher/device load has been recorded. Treat launcher-specific loading and playback as unverified until measured on a device.

All ELF files carry `0x4000` (16 KiB) LOAD alignment.
