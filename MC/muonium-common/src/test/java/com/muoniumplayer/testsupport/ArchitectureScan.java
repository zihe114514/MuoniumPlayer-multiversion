package com.muoniumplayer.testsupport;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** 只解析 Java 语法。记录显式包路径，不加载游戏、解析符号或执行注解处理器。 */
public final class ArchitectureScan {
    private static final String ROOT = "com.muoniumplayer.";
    private final Map<String, Integer> measures = new TreeMap<>();
    private final Map<String, Integer> dependencies = new TreeMap<>();

    private ArchitectureScan() {}

    public static ArchitectureScan scan(Path root) throws IOException {
        var scan = new ArchitectureScan();
        for (String module : List.of("muonium-common", "mpparty-common")) {
            Path source = root.resolve(module).resolve("src/main/java");
            List<Path> files;
            try (var paths = Files.walk(source)) {
                files = paths.filter(f -> f.toString().endsWith(".java")).sorted().toList();
            }
            if (files.isEmpty()) throw new IOException("Empty source root " + source);
            // 分批释放编译器上下文，避免在测试 JVM 中保留两棵源码树的 AST。
            for (int i = 0; i < files.size(); i += 64) {
                scan.parse(files.subList(i, Math.min(i + 64, files.size())));
            }
        }
        return scan;
    }

    private void parse(List<Path> files) throws IOException {
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var manager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            JavacTask task = (JavacTask) compiler.getTask(null, manager, diagnostics,
                    List.of("-proc:none"), null, manager.getJavaFileObjectsFromPaths(files));
            var positions = Trees.instance(task).getSourcePositions();
            for (var unit : task.parse()) inspect(unit, positions);
        }
        for (var problem : diagnostics.getDiagnostics()) {
            if (problem.getKind() == Diagnostic.Kind.ERROR) throw new IOException(problem.toString());
        }
    }

    private void inspect(CompilationUnitTree unit, SourcePositions positions) throws IOException {
        var file = unit.getSourceFile();
        String name = Path.of(file.toUri()).getFileName().toString();
        String owner = unit.getPackageName() + "." + name.substring(0, name.length() - 5);
        int lines = (int) file.getCharContent(true).toString().lines().count();
        if (lines > 600) measures.put("file " + owner, lines);
        new TreeScanner<Void, String>() {
            @Override
            public Void visitClass(ClassTree node, String enclosing) {
                return super.visitClass(node, enclosing + "/" + node.getSimpleName());
            }

            @Override
            public Void visitMethod(MethodTree node, String enclosing) {
                if (node.getBody() != null) {
                    long start = positions.getStartPosition(unit, node);
                    long end = positions.getEndPosition(unit, node);
                    var map = unit.getLineMap();
                    int length = (int) (map.getLineNumber(end - 1) - map.getLineNumber(start) + 1);
                    if (length > 80) {
                        String args = node.getParameters().stream().map(p -> p.getType().toString())
                                .collect(Collectors.joining(","));
                        String key = "method " + enclosing + "#" + node.getName() + "(" + args + ")";
                        measures.merge(key, length, Math::max);
                    }
                }
                return super.visitMethod(node, enclosing);
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree node, String enclosing) {
                String id = node.getIdentifier().toString();
                // 将静态成员及内部类型归到首个类型，避免链式调用重复计数。
                if (id.equals("*") || Character.isUpperCase(id.charAt(0))) {
                    String pkg = node.getExpression().toString();
                    if (pkg.startsWith(ROOT) && pkg.equals(pkg.toLowerCase(java.util.Locale.ROOT))) {
                        String target = pkg + "." + id;
                        if (forbidden(owner, target)) measures.put("edge " + owner + " -> " + target, 1);
                    }
                }
                return super.visitMemberSelect(node, enclosing);
            }
        }.scan(unit, owner);
        for (var entry : unit.getImports()) {
            String target = entry.getQualifiedIdentifier().toString();
            if (target.startsWith(ROOT)) {
                dependencies.merge(group(owner) + " -> " + group(target), 1, Integer::sum);
            }
        }
    }

    /** 音源和账号迁到各自平台后仍受播放层约束。 */
    public static boolean isPlayback(String type) {
        return type.startsWith(ROOT + "core.lyrics.") || type.startsWith(ROOT + "core.ncm.") || type.startsWith(ROOT + "playback.");
    }

    private static boolean forbidden(String owner, String target) {
        boolean base = owner.startsWith(ROOT + "core.rendering.ui.") || owner.startsWith(ROOT + "ui.");
        boolean playback = isPlayback(owner);
        boolean page = target.startsWith(ROOT + "core.screens.") || target.startsWith(ROOT + "features.")
                || target.startsWith(ROOT + "party.ui.");
        boolean playerConfig = owner.equals(ROOT + "core.settings.NCMPlayerConfig");
        return (playback || playerConfig) && target.startsWith(ROOT + "core.widget.")
                || (base || playback || playerConfig) && page || base && isPlayback(target);
    }

    private static String group(String type) {
        String path = type.substring(ROOT.length());
        for (String prefix : List.of("core.rendering.ui", "core.ncm.music", "core.screens", "party.ui")) {
            if (path.startsWith(prefix + ".")) return prefix;
        }
        String[] parts = path.split("\\.");
        return parts[0].equals("core") && parts.length > 2 ? "core." + parts[1] : parts[0];
    }

    public List<String> baseline() {
        var result = new ArrayList<String>();
        measures.forEach((key, value) -> result.add(key + "\t" + value));
        return result;
    }

    public List<String> increases(List<String> baseline) {
        Map<String, Integer> previous = new TreeMap<>();
        for (String line : baseline) {
            int tab = line.lastIndexOf('\t');
            previous.put(line.substring(0, tab), Integer.parseInt(line.substring(tab + 1)));
        }
        var result = new ArrayList<String>();
        measures.forEach((key, value) -> {
            int before = previous.getOrDefault(key, 0);
            if (value > before) result.add(key + " [" + (before == 0 ? "new" : before) + " -> " + value + "]");
        });
        return result;
    }

    /** 从仓库根启动源码文件。候选数据只落在 build 下，基线需要单独审查。 */
    public static void main(String[] args) throws IOException {
        Path root = Path.of(args.length == 0 ? "." : args[0]);
        var scan = scan(root);
        Path output = Files.createDirectories(root.resolve("build/architecture"));
        Files.write(output.resolve("measurements.tsv"), scan.baseline());
        Files.write(output.resolve("imports.tsv"), scan.dependencies.entrySet().stream()
                .map(e -> e.getKey() + "\t" + e.getValue()).toList());
        Path baseline = Path.of("muonium-common/src/test/resources/architecture/shared.tsv");
        if (Files.exists(baseline)) scan.increases(Files.readAllLines(baseline)).forEach(System.out::println);
        System.out.println("Report " + output.toAbsolutePath());
    }
}
