package z.engine;

import z.compiler.ZbcLibrary;
import z.runtime.ZObject;
import z.runtime.ZThrowSignal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Z 源码级单元测试 runner：约定所有 test 开头的无参顶层函数为用例，
 * 用例通过 throw new AssertionError("...") 表达失败。
 */
public final class ZTestRunner {
    private ZTestRunner() {}

    public static final class Result {
        public final int passed;
        public final int failed;
        public final List<String> failures;

        Result(int passed, int failed, List<String> failures) {
            this.passed = passed;
            this.failed = failed;
            this.failures = Collections.unmodifiableList(failures);
        }

        public boolean ok() { return failed == 0; }

        @Override public String toString() {
            return passed + " 通过, " + failed + " 失败";
        }
    }

    public static Result runSource(String source, Consumer<String> sink) {
        return runSource(source, ZbcLibrary.empty(), sink);
    }

    public static Result runSource(String source, ZbcLibrary library, Consumer<String> sink) {
        return runSource(source, library, sink, null);
    }

    public static Result runSource(String source, ZbcLibrary library, Consumer<String> sink, Path fsRoot) {
        return runSource(source, library, sink, fsRoot, false);
    }

    public static Result runSource(String source, ZbcLibrary library, Consumer<String> sink,
                                   Path fsRoot, boolean allowNetwork) {
        String full = source + "\npublic static void main() {}\n";
        ZEngine engine = fsRoot == null ? ZEngine.withOutput(sink)
                : ZEngine.withCapabilities(sink, fsRoot, null, allowNetwork);
        try {
            engine.loadLibrary(library);
        } catch (IOException e) {
            throw new IllegalStateException("挂载类库失败: " + e.getMessage(), e);
        }
        engine.loadSource(full);
        List<String> tests = engine.loadedFunctions().stream()
                .filter(name -> name.startsWith("test"))
                .sorted().collect(Collectors.toList());
        int passed = 0;
        List<String> failures = new ArrayList<>();
        for (String name : tests) {
            try {
                engine.invoke(name);
                passed++;
                sink.accept("PASS " + name);
            } catch (Throwable t) {
                String message = failureMessage(t);
                failures.add(name + ": " + message);
                sink.accept("FAIL " + name + ": " + message);
            }
        }
        return new Result(passed, failures.size(), failures);
    }

    /** 运行目录下所有 .z 测试文件，汇总结果。 */
    public static Result runDirectory(Path dir, ZbcLibrary library, Consumer<String> sink) throws IOException {
        return runDirectory(dir, library, sink, null);
    }

    public static Result runDirectory(Path dir, ZbcLibrary library, Consumer<String> sink, Path fsRoot) throws IOException {
        return runDirectory(dir, library, sink, fsRoot, false);
    }

    public static Result runDirectory(Path dir, ZbcLibrary library, Consumer<String> sink,
                                      Path fsRoot, boolean allowNetwork) throws IOException {
        List<Path> sources;
        try (Stream<Path> stream = Files.walk(dir)) {
            sources = stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted().collect(Collectors.toList());
        }
        int passed = 0;
        List<String> failures = new ArrayList<>();
        for (Path source : sources) {
            sink.accept("=== " + source.getFileName());
            Result one = runSource(new String(Files.readAllBytes(source), StandardCharsets.UTF_8),
                    library, sink, fsRoot, allowNetwork);
            passed += one.passed;
            failures.addAll(one.failures);
        }
        return new Result(passed, failures.size(), failures);
    }

    private static String failureMessage(Throwable t) {
        Throwable cause = t;
        if (Boolean.getBoolean("ztest.stack")) {
            java.io.StringWriter trace = new java.io.StringWriter();
            Throwable cur = t;
            while (cur != null) {
                trace.append(cur.getClass().getName()).append(": ").append(cur.getMessage()).append('\n');
                if (cur instanceof ZThrowSignal) {
                    Object payload = ((ZThrowSignal) cur).payload;
                    trace.append("  payload=").append(String.valueOf(payload));
                    if (payload instanceof ZObject) {
                        trace.append(" fields=").append(String.valueOf(((ZObject) payload).fields));
                    }
                    trace.append('\n');
                }
                for (StackTraceElement el : cur.getStackTrace()) trace.append("\tat ").append(String.valueOf(el)).append('\n');
                cur = cur.getCause();
            }
            return trace.toString();
        }
        while (cause.getCause() != null && cause.getMessage() == null) cause = cause.getCause();
        if (cause instanceof ZThrowSignal && ((ZThrowSignal) cause).payload instanceof ZObject) {
            Object message = ((ZObject) ((ZThrowSignal) cause).payload).fields.get("message");
            if (message != null) return message.toString();
        }
        return cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : ": " + cause.getMessage());
    }
}
