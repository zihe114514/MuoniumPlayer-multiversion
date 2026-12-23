package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.utils.other.multithreading.LatestWork;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/** 渲染线程只复制输入和领取成品。分词、时间轴与段落划分不访问字体、画布或原行的惰性缓存。 */
final class SonnetCompiler implements AutoCloseable {
    private final LatestWork work = new LatestWork("Muonium-Sonnet", 1);
    private List<LyricLine> source;
    private long revision;
    private String key;
    private CompletableFuture<SonnetProgram> pending;

    /** 短字幕要求首帧就能画前导线。限制行数、总文本和逐词数据，长轨走后台。 */
    static boolean small(List<LyricLine> lines) {
        if (lines.size() > 8) return false;
        int remaining = 128;
        for (LyricLine line : lines) {
            remaining -= line.lyric.length();
            if (remaining < 0 || line.words.size() > remaining) return false;
            for (LyricLine.Word word : line.words) {
                if (word != null && (remaining -= word.word.length()) < 0) return false;
            }
        }
        return true;
    }

    SonnetProgram poll(List<LyricLine> lyrics, long version, String track) {
        if (pending == null || source != lyrics || revision != version || !Objects.equals(key, track)) {
            source = lyrics;
            revision = version;
            key = track;
            List<Line> input = new ArrayList<>(lyrics.size());
            for (LyricLine line : lyrics) input.add(new Line(line));
            CompletableFuture<SonnetProgram> result = new CompletableFuture<>();
            pending = result;
            work.submit(ticket -> {
                try {
                    List<LyricLine> copies = new ArrayList<>(input.size());
                    for (Line line : input) {
                        if (!ticket.current()) return;
                        copies.add(line.materialize());
                    }
                    SonnetProgram program = SonnetProgram.compile(copies, track, ticket::current);
                    if (ticket.current()) result.complete(program);
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
        }
        return pending.getNow(null);
    }

    @Override public void close() {
        if (pending == null) return;
        work.invalidate();
        source = null;
        pending = null;
    }

    // Word 的文本、时间、时长均为 final。编译器不读动画进度和其他可变显示字段。
    private record Line(long start, long duration, String text, boolean chorus, int chorusIndex,
                        boolean breakLine, LyricLine.Word[] words) {
        Line(LyricLine line) {
            this(line.timestamp, line.duration, line.lyric, line.isChorus, line.chorusIndex,
                    line.isBreakLine, line.words.toArray(LyricLine.Word[]::new));
        }

        LyricLine materialize() {
            LyricLine line = new LyricLine(start, text);
            line.duration = duration;
            line.isChorus = chorus;
            line.chorusIndex = chorusIndex;
            line.isBreakLine = breakLine;
            line.words.addAll(Arrays.asList(words));
            return line;
        }
    }
}
