# JavaCPP FFmpeg audio core

This package owns demuxing, audio track selection, decoding and PCM conversion. It is
shared Java 17 code with no Minecraft or loader API. PCM cache and output-device policy live outside the decoder.
Call it from a background worker. Playback, offline analysis and radio each open an
independent decoder; they do not share its seek cursor or native buffers.

## Public contract

```java
DecodeOptions options = DecodeOptions.builder()
        .openTimeout(Duration.ofSeconds(15))
        .readTimeout(Duration.ofSeconds(30))
        .header("User-Agent", "MuoniumPlayer")
        .caFile(trustedCaPem)
        .live(true)
        .build();
AudioInput input = AudioInput.uri(uri).withOptions(options);
CancellationToken cancellation = new CancellationToken();
try (FfmpegAudioDecoder decoder = FfmpegAudioDecoder.open(
        input, OutputSpec.preserveSource(), cancellation)) {
    AudioInfo info = decoder.info();
    PcmBlock block = new PcmBlock(4096, info.outputChannels());
    while (decoder.read(block) != -1) {
        consume(block.samples(), block.frames(), block.channels());
    }
}
```

- Files use `AudioInput.file(Path)`. URI inputs accept file/HTTP/HTTPS, including
  HLS playlists. Detection and the default audio track come from libavformat.
  `DecodeOptions.streamIndex(int)` selects an absolute audio stream index.
- Output is interleaved float32. `OutputSpec.preserveSource()` retains the first
  decoded frame's rate and layout; `mono(rate)`, `stereo(rate)` or
  `new OutputSpec(rate, nativeLayoutName)` request a conversion. A zero rate
  preserves the source rate. Both source and output support at most eight channels.
- `AudioInfo` is an immutable record with `streamIndex`, decoder `codec` name,
  `container`, source/output rate, channel count and layout description,
  `durationMicros` (-1 when unknown), `seekable`, and unconsumed native options.
  Decoder implementation names are literal native names, such as `mp3float`.
- `decoder.outputChannelMask()` is the native speaker mask only for
  `AV_CHANNEL_ORDER_NATIVE`; unspecified/custom/ambisonic orders return zero.
  A consumer must not infer a speaker arrangement solely from the channel count.
- `PcmBlock` is caller-owned and reused. Only `frames() * channels()` entries of
  `samples()` are valid; the unused tail is not cleared. `startFrame()` is the first
  output timeline frame. `read` returns actual positive frames or -1 after both the
  decoder and swresample have drained, and sets block frames to zero at EOF.
- `seek(Duration)` is media-relative. It flushes codec packets/frames, recreates
  swresample, decodes preroll, aligns the resampling phase and discards output up to
  `floor(position * outputRate)`. Fine native timebases use decoded timestamps;
  coarse timebases require decoding from the beginning and can be expensive.
  A required but missing timestamp causes IOException. Live/non-seekable inputs fail
  explicitly and the native `avformat_seek_file` result is authoritative.
- Mid-stream sample format, rate or layout changes fail explicitly; the caller must
  reopen and renegotiate. There is no implicit stereo reduction or PCM16 conversion.

## Bounded video covers

`FfmpegCoverDecoder.decode(File)` opens an independent worker-owned local input,
decodes H.264/HEVC and uses swscale for RGBA output. It samples PTS at 10 fps,
keeps at most fifty 256x256 frames with aspect-preserving transparent padding,
and handles display-matrix right-angle transforms. Input dimensions, packet/frame
counts, retained pixels and the thirty-second deadline are bounded. Cancellation
signals the AVIO callback; native resources are freed by the owner in `finally`.
No command-line process, PNG encoding pipe, avfilter, video encoder or JavaCV is
involved. GIF/image animation remains on the existing image path. Unsupported video
codecs retain static artwork. Fifteen actual Windows native cover tests passed;
Android/Linux device behavior remains separately unverified.

## 装载隔离（2026-12-04）

- 公开契约、DTO 与门面留在 `com.muoniumplayer.core.audio.ffmpeg`；所有 bytedeco/JavaCPP 实现位于
  `com.muoniumplayer.ffmpeg.bridge`，由 `gradle/ffmpeg-audio.gradle` 单独编译成
  `muonium-ffmpeg-audio` 运行时 JAR。
- 该 JAR 作为普通资源 `META-INF/muonium/ffmpeg/muonium-ffmpeg-audio.jar` 嵌在 MOD 内，
  由 `FfmpegBridge` 解出后用私有 `IsolatedLoader` 加载；不再走 JarJar / Loom `include`。
- Android companion ZIP 也在该运行时 JAR 内（`META-INF/muonium/ffmpeg/embedded/android-arm64/`），
  与 `org.bytedeco/`、`META-INF/muonium/ffmpeg/` 一样对私有加载器 **child-first**：bridge 包内的
  `FfmpegNativeAssetsImpl` 用 `getResourceAsStream` 读它，不会落到同层其他 mod 的同名资源上。
- 原因：FML 把每个嵌套 mod/library JAR 解析进同一 JPMS 层，且整层共用一个 `ModuleClassLoader`。
  同层两个模块只要包含相同包（例如 `org.bytedeco.*`）就会在层定义阶段失败，即使该包并未导出。
  作为资源加载的运行时处于 unnamed module，不参与该层，因而可与 WaterMedia 等同样自带
  bytedeco 的 mod 共存。仅给运行时加 `module-info` 隐藏导出并不能解决同层分包。
- 私有加载器必须对 `org.bytedeco.*`、bridge 包及其资源、以及 `META-INF/maven/org.bytedeco/` **child-first**：
  FML 的层类加载器能看到同层其他 mod 的 bytedeco；parent-first 会静默加载对方（例如
  `videomod`/WaterMedia）的 JavaCPP/FFmpeg，再拿对方的资源路径找本运行时的 native manifest，
  表现为播放时报 `Missing embedded FFmpeg native manifest`。门面、DTO、`ConfigPaths` 等主 MOD
  契约仍委派父层。隔离 maven 元数据还能让 JavaCPP 读到本运行时自己的版本，而不是父层的
  另一份 bytedeco。
- Windows 内嵌运行时**一律先解出到真实目录**（`<FFMPEG_NATIVE_ROOT>/embedded/windows-x86_64`），
  再把该目录加入 `platform.preloadpath`/`linkpath` 后加载；不依赖 JavaCPP 在私有加载器里按资源名
  找 DLL。大整合包 / 非 ASCII 游戏路径下，JavaCPP 的资源查找可能退到 `java.library.path` 并报
  `Could not find jniavutil in class, module, and library paths` / `no jniavutil in java.library.path`。
- 主 MOD 只引用门面与 DTO；`testImplementation` 仍可在测试 classpath 上直接访问 bridge 包。
  运行时 JAR 的解出路径为 `<ConfigPaths.FFMPEG_NATIVE_ROOT>/bundle/<sha256>.jar`。

### Windows 进程内唯一基名（2026-12-09）

- Windows 按**基名**把 DLL 导入解析到进程内已加载的模块，而不是按完整路径。整合包里
  `thefool_video` 自带 stock bytedeco FFmpeg 8.0.1（`avutil-60.dll` 等），在主菜单视频解码时
  先于本 MOD 加载；我们的 slim 8.1.2 JNI 仍按同名导入，于是绑定到旧版，缺
  `av_alpha_mode_name` 等 8.1 新增符号，报 `jniavutil.dll: 找不到指定的程序`，
  随后 JavaCPP 兜底解压 `~/.javacpp/cache` 又被对方已加载文件锁住。非 ASCII 安装路径不是原因：
  ASCII 路径同样复现，中文路径下单独加载整个 cohort 也正常。
- 修复：自带的五个 FFmpeg 核心库改为进程内唯一基名，且**保持字节长度不变**以便原地改写 PE
  导入表：`avutil-60.dll→muoavutil.dll`、`swresample-6.dll→muoresampler.dll`、
  `avcodec-62.dll→muocodec62.dll`、`avformat-62.dll→muoformat62.dll`、`swscale-9.dll→muoscale9.dll`。
  工具是 `native/ffmpeg/windows_rename.py`，由 `recipe.package_platform` 在打包时调用，
  `native/ffmpeg/prebuilt/windows-x86_64/` 中的预编译文件已按此改名。
- 运行时在 JavaCPP 初始化前用 `System.load(绝对路径)` 按依赖顺序预加载这五个库
  （`FfmpegRuntimeImpl.WINDOWS_PRELOAD`）。只改文件名不够：JavaCPP 的 JNI 加载仍按
  `jniavutil` 等名字解析，若进程里已有同名 JNI 或 `~/.javacpp/cache` 里残留旧文件，会失败；
  预加载后这些模块常驻，JNI 的导入只会绑定到本 cohort。
- 导入表里 `avutil@.60` 这类 SONAME 字符串（JavaCPP 自己的解析用）与预设类的
  `link`/`preload` 常量不改：它们不是 Windows 的导入名，改文件名即可消除冲突。
- 验证（2026-12-09，Windows 11 / JDK 21，真实 PE cohort）：先在进程内加载 stock 8.0.1 cohort
  再执行本 MOD 的预加载与 JavaCPP 初始化，五个库与 `av_version_info()` 均成功（8.1.2）；
  反向顺序（先本 MOD、后 stock cohort）同样全部成功。`WindowsBaseNameGuardTest` 读真实导入表，
  确认无 stock 基名残留、预加载顺序满足依赖。**尚未**在整合包内实机播放验证。

## Thread and resource ownership

Open, read and seek belong to the opening worker thread. They perform blocking IO
and native decode and must never run on an audio/render/client callback. The core
rejects known Minecraft render/client and JSyn thread names, but the caller remains
responsible for its executor. A single source AVFrame is limited to 262144 samples
per channel and a converted frame to 1048576 samples per channel (at most 32 MiB
of retained float output); normal reads copy only the caller's bounded block.
These limits do not purport to cap every allocation inside a codec or demuxer.

`CancellationToken.cancel()` and `decoder.cancel()` only publish flags. The strongly
referenced `AVIOInterruptCB.Callback_Pointer` checks cancellation, owner thread
interruption and a monotonic operation deadline. Native failures are IOException
with the FFmpeg operation, error text and error code. Cancellation is
InterruptedIOException and timeout is SocketTimeoutException, with a native cause
when a native operation returned an error. Java interruption is never cleared.

`close()` first publishes a close flag, then waits for the operation lock and releases
objects only after the active native call returns. It is idempotent and may be called
from another cleanup worker, but is blocking and must not be called on an audio/UI
callback. DNS/platform operations that do not consult FFmpeg's interrupt callback
cannot be forcibly stopped by freeing live pointers. IO failures are terminal for a
session; close it and open a new session for a retry.

Ownership was checked against the 8.1.2-1.5.14 sources JAR and bytecode:

| Allocation / view | Ownership and release |
| --- | --- |
| `avformat_alloc_context` / `avformat_open_input(@ByPtrPtr ...)` | `avformat_close_input`; open failure frees and nulls the supplied context |
| `avcodec_alloc_context3` | `avcodec_free_context(@ByPtrPtr ...)` |
| `av_packet_alloc` | `av_packet_unref` after accepted sends / ignored streams, then `av_packet_free` |
| `av_frame_alloc` | `av_frame_unref` after conversion / seek, then `av_frame_free` |
| `swr_alloc_set_opts2(@ByPtrPtr ...)` | `swr_free`; null input to `swr_convert` only at decoder EOF |
| JavaCPP `AVChannelLayout` plus `av_channel_layout_copy/from_string` | `av_channel_layout_uninit`, then JavaCPP `close` |
| JavaCPP `FloatPointer`, `PointerPointer`, callback | JavaCPP `close`, callback after format/IO close |
| `AVStream`, `AVCodecParameters`, frame layouts/data, static codec names/configuration/iteration results | Borrowed; never native-free or JavaCPP-close these views |
| `AVDictionary` populated by `av_dict_set` | `av_dict_free`, including unconsumed options |

The receive-first state machine retains a packet on send EAGAIN, sends a null packet
only after demux EOF, receives all delayed frames, then drains swresample. A decoder
that returns EAGAIN from both sides is rejected rather than spinning or losing data.
Corrupt packets and strict decoder checksum failures are errors. FLAC demux durations
are validated as exact source sample counts only when the selected FLAC stream uses
its verified 1/sampleRate timebase. Lossy duration estimates are not used as an exact
length assertion. Whole-source length validation is disabled after an explicit seek.

## Network and native loading

Per-input native options include validated HTTP headers, protocol whitelist, read
microsecond timeout, probe/analyze budget, forced `tls_verify=1` and optional
`ca_file`. The host application supplies a PEM trust bundle; the core does not depend
on game paths or download roots. HTTP/HTTPS/TCP/TLS/crypto remain enabled for nested
HLS playlist, key and media reads. Local files additionally allow the file and subfile protocols.
Reconnect and other demux/protocol options remain explicit; unsupported/unconsumed
options are observable in `AudioInfo`. TLS verification cannot be disabled through
`DecodeOptions.option`.

`FfmpegRuntime` loads JavaCPP avutil, swresample, avcodec and avformat bindings. It
starts FFmpeg network support once for the process lifetime, with no concurrent
network deinitialization and no executable, JavaCV or external codec fallback.
The one MOD embeds the slim Windows x64 runtime (unpacked DLLs), including swscale
and only the H.264/HEVC cover-video decoders, plus the Android arm64 slim companion
ZIP as a resource. `FfmpegNativeAssets` installs that embedded Android archive — and
the Linux x64 slim companion, which still downloads — on first background use, before
any JavaCPP native initializer. An embedded archive skips `transport.fetch` only: it
is still length- and SHA-256-verified, still extracted into
`config/muonium/native/ffmpeg`, and still staged into a launcher-private directory on
Android; `muonium.ffmpeg.autoDownload=false` does not block it. The public
`/muonium/ffmpeg-native.properties` descriptor pins one archive identity and multiple
HTTPS mirrors per platform. Existing
`HttpDownloadRace` handles mirror racing; cache and extraction validate lengths,
SHA-256, required libraries and transaction boundaries. Download state is exposed
in the existing dependency manager. No object-storage credential is shipped.
Android copies verified libraries into a launcher-private executable directory;
the versioned content identity prevents overwriting a loaded native cohort.
Temporary JavaCPP search properties are restored after recursive binding initialization. `NativeCapabilities.query()` enumerates the loaded audio decoders, demuxers and
input protocols and reports all four actual versions and build configurations.

After loading avutil, the runtime sets `av_log_set_level(AV_LOG_ERROR)` once. This
suppresses native INFO/VERBOSE request logs such as signed HLS URLs while retaining
ERROR/FATAL diagnostics. The level is global to that loaded native library instance
and can affect other mods sharing it; the runtime does not replace the log callback
or repeatedly reset the level for individual decoders. Error messages can still
contain resource URLs, so this is not a complete credential-redaction guarantee.
JavaCPP 1.5.14 caches `Loader.PLATFORM` at class initialization, and preset static
initializers re-enter Loader with default properties. On OpenJDK Android the Android
markers (system build marker / ANDROID_ROOT / ANDROID_DATA) must therefore select
`org.bytedeco.javacpp.platform` before the first active use of Loader. This override
is persistent and affects other JavaCPP consumers in the JVM. Desktop platforms do
not change this property. An already cached Linux platform on Android fails explicitly;
no Linux native is attempted as an Android fallback. Runtime Android linker/cache
permissions and actual hardware compatibility require separate device validation.

## Verified scope and unresolved stock-native boundaries

Verified on 2026-11-25 with JavaCPP 1.5.14 / FFmpeg 8.1.2 Windows x86_64, a real JDK 17,
synthetic fixtures and loopback servers: PCM16/float precision and headroom, 5.1 channel
order, source rate, compressed MP3/FLAC/AAC-in-TS, arbitrary block tails, resampler
EOF, source and resampled seeks, cancellation, timeout, worker ownership, close during
HTTP read, HTTP headers, HTTP HLS, TLS unknown-CA rejection / explicit-CA acceptance,
and HTTPS master/media/key/encrypted-segment HLS with request headers and AES-128.
Tests do not need ffmpeg.exe, keytool, internet access or downloaded music at runtime.
The self-signed localhost PKCS12 is a synthetic test-only fixture. Native tests use an
explicit assumption only for an unpublished platform classifier. A supported
platform's installation/loading failure is a test failure. Windows uses the slim
Schannel build; its two synthetic `ca_file` fixtures require OpenSSL and are skipped
explicitly. Ordinary system-trusted Windows HTTPS/HLS has separate positive smoke evidence.

Local trailing TAG compatibility is implemented in the input bridge. After the native
probe identifies the raw FLAC demuxer, `LocalFileReadView` reads at most the final 128
bytes. A complete ID3v1 tag must have plausible text/year fields (with binary v1.1
track/genre bytes allowed). The legacy truncated form is accepted only for a
24..127-byte TAG followed entirely by spaces/NUL padding. Other suffixes are left
visible so normal strict decode errors are preserved.

For a recognized tail the decoder closes its initial native probe context and reopens
`subfile,,start,0,end,N,,:file:<absolutePath>`, with start/end also forced as final native
options so caller options cannot widen the bound. This syntax and exclusive read bound
were checked in FFmpeg 8.1.2 `doc/protocols.texi`, `libavformat/avio.c` and `subfile.c`.
The view is seekable, creates no copy, edits no source bytes, and leaves decoder CRC
and STREAMINFO sample-count checks intact. It is local-file-only; network inputs
continue unchanged. Large (>2 GiB) subfile seeking has not been verified.

The original 24/40/44/128-byte TAG regression cases now pass. Additional negative
cases retain errors for CRC damage, missing/extra frames and wrong declared counts
with each of those tails. Tests also cover Unicode/spaces/commas in a non-FLAC-named
path, seek after EOF through the view, and an unknown-count FLAC with a full tag.

The stock Windows OpenSSL backend's numeric-IP certificate identity gap remains
recorded and its dedicated remediation/testing is deferred per the current work
priority. A trusted certificate for the wrong DNS hostname is rejected, while the
same mismatched certificate was accepted for a numeric HTTPS IP. The 8.1.2
`tls_openssl.c` path skips `SSL_set1_host` for `numerichost`; `tls_verify=1` checks its
chain but does not fix that identity gap. Existing verification/CA configuration and
ordinary HTTPS/HLS tests stay enabled. No test is changed to bless the insecure
behavior, and stock numeric-IP, redirect or mixed-scheme HLS TLS security is not a
production-verified claim. Media transport remains native; native-dependency downloads use the existing Java download service.

Linux, macOS and Android native loading/playback, packaged trimmed libraries and
Minecraft loader/game integration have not been tested by this package's independent
checks. No Gradle task is launched by this package's development probes.
