package com.muoniumplayer.live;

import java.io.IOException;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise javac's real lambda bootstrap and direct method handles, without loading a game. */
final class RenderBodyTest {
    private static final class Renderer {
        int camera, projection, renderer;
        int total;
        private void actual() { total = camera + projection + renderer; }
        private void decoy() { total = projection + renderer + camera; }
        private void onlyCamera() { total = camera; }
        private void onlyProjection() { total = projection + renderer; }
        private void capture(Object context) { total = camera + projection + renderer; }
        private void wrongArgs(double offset) { total = camera + projection + renderer; }
        private static void consume(Runnable draw) { draw.run(); }
        private static void consume(Consumer<Object> draw) { draw.accept(null); }
        void original() { total = projection + camera + renderer; }
        void direct() { actual(); }
        void byReference() { consume(this::actual); }
        private void nested() { consume(ignored -> actual()); }
        void wrapped() { consume(ignored -> nested()); }
        void shared() { consume(ignored -> capture(ignored)); }
        void ambiguous() { actual(); decoy(); }
        void missing() { onlyCamera(); }
        void split() { onlyCamera(); onlyProjection(); }
        void incompatible() { wrongArgs(0.0); }
        void unrelated() { capture(null); }
        private void next() { cycle(); }
        void cycle() { next(); }
        void overloaded(int n) { actual(); }
        void overloaded() { onlyCamera(); }
    }

    private static RenderBody resolve(String name) throws IOException {
        String owner = Type.getInternalName(Renderer.class);
        try (var input = Renderer.class.getResourceAsStream("/" + owner + ".class")) {
            assertNotNull(input);
            return RenderBody.resolve(new ClassReader(input), name, "()V", 7, (op, cls, field, desc) -> {
                if (op != Opcodes.GETFIELD || !owner.equals(cls) || !"I".equals(desc)) return 0;
                return switch (field) {
                    case "projection" -> 1;
                    case "camera" -> 2;
                    case "renderer" -> 4;
                    default -> 0;
                };
            });
        }
    }

    @Test void preservesOriginalAndResolvesOnlyConnectedBodies() throws Exception {
        assertTrue(resolve("original").matches("original", "()V"));
        for (String entry : new String[]{"direct", "byReference", "wrapped"})
            assertTrue(resolve(entry).matches("actual", "()V"), entry);
        assertTrue(resolve("shared").matches("capture", "(Ljava/lang/Object;)V"));
    }

    @Test void refusesAmbiguityPartialBodiesCyclesAndOverloads() {
        for (String entry : new String[]{"ambiguous", "missing", "split", "incompatible",
                "unrelated", "cycle", "overloaded", "absent"}) {
            var error = assertThrows(IllegalStateException.class, () -> resolve(entry), entry);
            assertTrue(error.getMessage().contains(entry), entry);
        }
    }
}
