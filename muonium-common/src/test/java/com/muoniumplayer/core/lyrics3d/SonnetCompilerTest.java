package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.screens.ncm.LyricLine;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class SonnetCompilerTest {
    @Test void shortGuidesHaveABoundedImmediatePath() {
        assertTrue(SonnetCompiler.small(List.of(new LyricLine(0, "one"))));
        assertFalse(SonnetCompiler.small(List.of(new LyricLine(0, "x".repeat(129)))));
        LyricLine longWord = new LyricLine(0, "x");
        longWord.words.add(new LyricLine.Word("y".repeat(128), 0, 1));
        assertFalse(SonnetCompiler.small(List.of(longWord)));
    }

    @Test void compileCapturesInputsAndDiscardsReplacedTracksAndRevisions() throws Exception {
        List<LyricLine> lines = new ArrayList<>();
        for (int i = 0; i < 160; i++) {
            LyricLine line = new LyricLine(1000L + 2000L * i, "微光 through the night");
            line.words.add(new LyricLine.Word("微光", line.timestamp, 700));
            line.duration = 1400;
            lines.add(line);
        }
        assertFalse(SonnetCompiler.small(lines));
        SonnetProgram reference = SonnetProgram.compile(lines, "current");
        try (SonnetCompiler compiler = new SonnetCompiler()) {
            compiler.poll(lines, 1, "old");
            compiler.poll(lines, 2, "current");
            lines.get(0).timestamp = 1111;
            lines.get(0).lyric = "changed";
            lines.get(0).words.clear();
            SonnetProgram result = await(compiler, lines, 2);
            assertEquals("current", result.seed);
            assertEquals(reference.shots.size(), result.shots.size());
            for (int i = 0; i < result.shots.size(); i++) {
                assertEquals(reference.shots.get(i).id, result.shots.get(i).id);
                assertEquals(reference.shots.get(i).startMs, result.shots.get(i).startMs);
                assertEquals(reference.shots.get(i).endMs, result.shots.get(i).endMs);
            }
            assertSame(result, compiler.poll(lines, 2, "current"));
            assertEquals(1111, await(compiler, lines, 3).shots.get(0).startMs);
        }
    }

    private SonnetProgram await(SonnetCompiler compiler, List<LyricLine> lines, long version) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        SonnetProgram ready;
        while ((ready = compiler.poll(lines, version, "current")) == null) {
            assertTrue(System.nanoTime() < deadline);
            Thread.sleep(2);
        }
        return ready;
    }

    @Test void onlyUnfilteredFullOpacityFramesBypassComposition() {
        SonnetTextMotion.Transition transition = new SonnetTextMotion.Transition();
        assertTrue(SonnetCanvasRenderer.directDraw(transition));
        transition.alpha = 0.995;
        assertFalse(SonnetCanvasRenderer.directDraw(transition));
        transition.reset();
        transition.blur = 1;
        assertFalse(SonnetCanvasRenderer.directDraw(transition));
        transition.reset();
        transition.glitch = 0.1;
        assertFalse(SonnetCanvasRenderer.directDraw(transition));
    }
}
