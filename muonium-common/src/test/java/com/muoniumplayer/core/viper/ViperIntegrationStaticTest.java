package com.muoniumplayer.core.viper;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 接线回归：这些断言保护的是「一次顺手重构把 ViPER 从音频链上摘掉」这类事故 ——
 * 只读源码串，不启动游戏、不碰音频设备。
 */
class ViperIntegrationStaticTest {

    private static String shared(String relative) throws IOException {
        Path path = ProjectPaths.sharedJava().resolve(relative);
        // 行尾免疫:编辑器把文件按 CRLF 重存时(git autocrlf 下 diff 看不出来),
        // 按 \n 写的断言会集体误红 —— 静态测试看的是结构,不是字节。
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
    }

    @Test
    @DisplayName("合成引擎在写设备前、观察者前调用输出处理器")
    void engineInvokesProcessorBeforeObserver() throws IOException {
        String source = shared("repackage/com/jsyn/engine/SynthesisEngine.java");
        assertTrue(source.contains("public interface OutputProcessor"), "可写钩子接口");
        assertTrue(source.contains("processOutput();\n        observeOutput();"),
                "处理器必须排在观察者之前（频谱看到的应是处理后音频）");
        assertTrue(source.contains("setOutputProcessor"), "引擎必须暴露挂接入口");
    }

    @Test
    @DisplayName("Engine 在换音频驱动后重新挂接处理器")
    void engineReappliesProcessorOnDriverSwitch() throws IOException {
        String source = shared("repackage/processing/sound/Engine.java");
        assertTrue(source.contains("setOutputProcessor(outputProcessor);"),
                "createSynth 重建合成器后必须补挂");
    }

    @Test
    @DisplayName("播放器装载 deck 时挂接 ViPER 运行时")
    void playerInstallsRuntime() throws IOException {
        String source = shared("com/muoniumplayer/core/ncm/music/AudioPlayer.java");
        assertTrue(source.contains("ViperRuntime.ensureInstalled();"), "出声前的挂接点");
    }

    @Test
    @DisplayName("配置路径暴露 ViPER 目录")
    void configPathsExposeViper() throws IOException {
        String source = shared("com/muoniumplayer/core/settings/ConfigPaths.java");
        assertTrue(source.contains("VIPER_DIR"));
        assertTrue(source.contains("VIPER_SETTINGS"));
        assertTrue(source.contains("VIPER_PRESETS"));
        assertTrue(source.contains("\"viper\""));
    }

    @Test
    @DisplayName("主限幅器保留 256 前瞻与 80ms 释放，并按实际处理率更新系数")
    void processorConstantsMatchUpstream() throws IOException {
        String limiter = shared("com/muoniumplayer/core/viper/dsp/SoftwareLimiter.java");
        assertTrue(limiter.contains("K_LOOKAHEAD = 256"), "前瞻窗口 256");
        assertTrue(limiter.contains("K_RELEASE_TAU_SEC = 0.080f"), "80ms 释放");
        assertTrue(limiter.contains("public void setSampleRate(int samplingRate)"),
                "释放系数必须跟随统一处理率，不能固定停在 44.1k");
        assertTrue(limiter.contains("releaseCoefficient(samplingRate)"),
                "释放系数按 tau × fs 重新计算");

        String processor = shared("com/muoniumplayer/core/viper/ViperMasterProcessor.java");
        assertTrue(processor.contains("new ViPER()"), "处理器持有全链引擎");
        assertTrue(processor.contains("engine.process(buffer, frames)"), "音频线程驱动引擎 Process 链");
        assertTrue(processor.contains("engine.applySnapshot(next.params)"),
                "重载时全量快照下发（对应上游 DspGraph::Prepare → ApplySnapshot 的无条件语义）");
        assertTrue(processor.contains("AudioResampler.resampleInterleaved"),
                "文件 IR 必须在控制线程按自身采样率准备到统一处理域");

        String engine = shared("com/muoniumplayer/core/viper/dsp/ViPER.java");
        assertTrue(engine.contains("public void applySnapshot(ViPERParams params)"), "引擎提供快照全量入口");
        assertTrue(engine.contains("public void applyParams(ViPERParams params)"), "增量 diff 通道保留");
    }

    @Test
    @DisplayName("蝰蛇音效面板接线：播放条入口、NCMScreen 六处接入、面板动作全走运行时")
    void viperPanelWiring() throws IOException {
        String screen = shared("com/muoniumplayer/core/screens/ncm/NCMScreen.java");
        assertTrue(screen.contains("public ViperOverlay viperOverlay = null;"), "面板字段");
        assertTrue(screen.contains("public void openViperEffects()"), "打开入口");
        assertTrue(screen.contains("this.viperOverlay.renderWidget(mouseX, mouseY, effectsWorkbenchOwnsInput() ? dWheel : 0);"),
                "渲染接入；被其他模态盖住时不得继续滚动工作台");
        assertTrue(screen.contains("this.viperOverlay.setInteractionOwned(effectsWorkbenchOwnsInput());"), "原始拖动与宿主共用输入权");
        assertTrue(screen.contains("this.viperOverlay.onHostClosed();"), "回收/强制关宿主必须结算交互并释放页面资源");
        assertTrue(screen.contains("this.viperOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);"), "点击接入");
        assertTrue(screen.contains("this.viperOverlay.onKeyTypedReceived(typedChar, keyCode)"), "键盘接入");
        assertTrue(screen.contains("this.viperOverlay.handleEscape();"), "ESC 接入");
        assertTrue(screen.contains("|| this.viperOverlay != null"), "模态判断");

        String bar = shared("com/muoniumplayer/core/screens/ncm/panels/ControlsBar.java");
        assertTrue(bar.contains("NCMScreen.getInstance().openViperEffects();"), "播放条入口指向面板");

        String entry = shared("com/muoniumplayer/core/screens/ncm/ViperOverlay.java");
        assertTrue(entry.contains("extends EffectsWorkbench"), "原播放条入口只保留薄壳");
        String overlay = shared("com/muoniumplayer/core/screens/ncm/effects/EffectsWorkbench.java");
        assertTrue(overlay.contains("extends NcmSheet"), "独立工作台仍保留共用进退场生命周期");
        assertTrue(overlay.contains("ViperRuntime.applyState("), "选用与总开关走 checked 运行时接口");
        assertTrue(overlay.contains("EffectsPresetFiles.read("), "文件导入有界读取，不在渲染线程解析");
        assertTrue(overlay.contains("ViperRuntime.importPresetJson("), "导入走防占名的运行时接口");
        assertTrue(overlay.contains("ViperRuntime.removePreset("), "删除走运行时");
        assertTrue(overlay.contains("ViperRuntime.syncFromDisk()"), "开面板先在后台对齐磁盘状态");
        assertTrue(overlay.contains("snapshot.persistChecked()"), "保存捕获独立工作副本，并报告失败");
        assertTrue(overlay.contains("editor.acknowledgeCommit(snapshot)"), "完成回调不覆盖较新的参数编辑");

        String runtime = shared("com/muoniumplayer/core/viper/ViperRuntime.java");
        assertTrue(runtime.contains("ViperBuiltin.ensureProvisioned()"), "运行时必须铺设随包内置内核/预设");
        assertEquals(2, runtime.split("provisionBuiltins\\(\\);", -1).length - 1, "装载与面板同步两条路径都要铺设");

        // JamesDSP 混响（本模组扩展）：引擎链尾驱动 + 参数入口 + 三层接线齐全。
        String jdspEngine = shared("com/muoniumplayer/core/viper/dsp/ViPER.java");
        assertTrue(jdspEngine.contains("jdspReverb_.process(tmpBuf, tmpBufSize);"),
                "引擎链尾驱动 JamesDSP 混响（ViPER 全效果之后、输出段之前）");
        assertTrue(jdspEngine.contains("public void applyJdspReverb("), "JamesDSP 混响参数入口");
        assertTrue(jdspEngine.contains("private final JdspReverb jdspReverb_ = JdspReverb.forMusic();"),
                "引擎持有独立的音乐混音版 JamesDSP 实例");
        String jdspMapper = shared("com/muoniumplayer/core/viper/ViperParamMapper.java");
        assertTrue(jdspMapper.contains("\"jdspReverb\""), "映射层覆盖 JamesDSP 混响组");
        String jdspSchema = shared("com/muoniumplayer/core/viper/ViperPresetSchema.java");
        assertTrue(jdspSchema.contains("group(\"jdspReverb\""), "schema 定义该组（面板据此生成表单）");
        String jdspCatalog = shared("com/muoniumplayer/core/viper/ViperTuningCatalog.java");
        assertTrue(jdspCatalog.contains("GROUP_NAMES.put(\"jdspReverb\""), "分组显示名");
        assertTrue(jdspCatalog.contains("INT_CHOICES.put(\"jdspReverb.preset\""), "19 预设档位表");
        assertTrue(jdspCatalog.contains("INT_CHOICE_NAMES.put(\"jdspReverb.preset\""), "预设中文名");
    }
}
