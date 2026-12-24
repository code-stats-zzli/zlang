package z.shell;

import z.db.data.engine.SchemaSource;
import z.db.data.engine.SqlEngine;
import z.db.data.sql.SqlStatements;
import z.db.data.store.ClassDef;
import z.engine.ZEngine;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 统一交互 shell：SQL 命令交给 {@link SqlEngine}，Z 语句交给绑定同一 ObjectStore 的
 * {@link ZEngine}，两者在共享对象表上交替执行、实时互见。
 *
 * <p>本类只做宿主编排，不定义语言、SQL 或存储规则。每次 Z 输入都按会话历史重放，
 * 仅输出本次新增的 print 行；执行失败的片段被回滚，不污染会话。</p>
 */
public final class ZShell {
    private static final Set<String> STATEMENT_KEYWORDS = new HashSet<>(Arrays.asList(
            "IF", "FOR", "WHILE", "DO", "RETURN", "BREAK", "CONTINUE", "TRY", "THROW", "SWITCH"));
    private static final String[] PRIMITIVE_TYPES = {
            "byte", "short", "int", "long", "float", "double", "boolean", "char"
    };

    private final SqlEngine sql;
    private final Consumer<String> out;
    private final SessionBuffer buffer = new SessionBuffer();
    private int printedLines;

    public ZShell(SqlEngine sql, Consumer<String> out) {
        this.sql = sql;
        this.out = out == null ? line -> {} : out;
    }

    public SqlEngine sqlEngine() { return sql; }

    /** 从 reader 逐行读取并处理，直到 EXIT 或 EOF。 */
    public void run(BufferedReader reader) throws IOException {
        StringBuilder sqlPending = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            String trimmed = line.trim();
            if (buffer.pending().isEmpty() && sqlPending.length() == 0
                    && (trimmed.isEmpty() || trimmed.startsWith("--") || trimmed.startsWith("//"))) {
                continue;
            }
            if (!buffer.pending().isEmpty()) {
                if (buffer.appendLine(line)) continue;
                executeZ(buffer.pending());
                continue;
            }
            ShellRouter.Kind kind = ShellRouter.classify(sqlPending.length() == 0 ? trimmed : sqlPending.toString());
            if (kind == ShellRouter.Kind.EXIT && sqlPending.length() == 0) return;
            if (kind == ShellRouter.Kind.SQL) {
                sqlPending.append(trimmed).append('\n');
                if (!SqlStatements.isComplete(sqlPending.toString())) continue;
                String batch = sqlPending.toString();
                sqlPending.setLength(0);
                for (String command : SqlStatements.split(batch)) {
                    if (command.equalsIgnoreCase("EXIT")) return;
                    out.accept(sql.sql(command).render());
                }
                continue;
            }
            if (kind == ShellRouter.Kind.EMPTY || kind == ShellRouter.Kind.COMMENT) continue;
            if (buffer.appendLine(line)) continue;
            executeZ(buffer.pending());
        }
    }

    /** 执行单条输入（单行或完整多行片段），返回 false 表示 EXIT；供批处理与测试调用。 */
    public boolean execute(String input) {
        if (input == null) return true;
        String text = input.trim();
        if (text.isEmpty() || text.startsWith("--") || text.startsWith("//")) return true;
        ShellRouter.Kind kind = ShellRouter.classify(text);
        if (kind == ShellRouter.Kind.EXIT) return false;
        if (kind == ShellRouter.Kind.SQL) {
            for (String command : SqlStatements.split(text)) {
                if (command.equalsIgnoreCase("EXIT")) return false;
                out.accept(sql.sql(command).render());
            }
            return true;
        }
        if (kind == ShellRouter.Kind.EMPTY || kind == ShellRouter.Kind.COMMENT) return true;
        executeZ(text);
        return true;
    }

    private void executeZ(String snippet) {
        String code = asPrintableExpression(snippet);
        if (code == null) code = snippet;
        buffer.rollback();
        buffer.appendLine(code);
        List<String> captured = new ArrayList<>();
        try {
            StringBuilder source = new StringBuilder();
            for (ClassDef def : sql.catalog().all()) {
                source.append(SchemaSource.renderClass(def)).append('\n');
            }
            source.append(buffer.program());
            ZEngine engine = ZEngine.withStore(captured::add, () -> sql.store());
            engine.loadSource(source.toString(), "<shell>");
            engine.runMain();
            for (int i = printedLines; i < captured.size(); i++) out.accept(captured.get(i));
            printedLines = captured.size();
            buffer.commit();
        } catch (RuntimeException e) {
            out.accept("错误: " + e.getMessage());
            buffer.rollback();
        }
    }

    /** 裸表达式包装为 print(...)，其余语句原样交给 Z 引擎。 */
    private static String asPrintableExpression(String snippet) {
        String raw = snippet.trim();
        String code = raw.endsWith(";") ? raw.substring(0, raw.length() - 1).trim() : raw;
        if (code.isEmpty() || code.indexOf(';') >= 0 || code.indexOf('{') >= 0
                || code.indexOf('}') >= 0 || code.contains("//") || code.contains("/*")) return null;
        int end = 0;
        while (end < code.length() && (Character.isLetterOrDigit(code.charAt(end)) || code.charAt(end) == '_')) {
            end++;
        }
        String first = end == 0 ? "" : code.substring(0, end).toUpperCase(Locale.ROOT);
        if (STATEMENT_KEYWORDS.contains(first)) return null;
        for (String type : PRIMITIVE_TYPES) {
            if (code.startsWith(type + " ")) return null;
        }
        if (code.matches("^[A-Za-z_][\\w.\\[\\]]*\\s*(\\+|-|\\*|/|%)?=\\s*.*")) return null;
        if (looksLikeVariableDeclaration(code)) return null;
        if (SessionBuffer.isDeclaration(code)) return null;
        // 带分号的调用语句或不含运算符的语句按原样执行，避免重复包装
        if (raw.endsWith(";") && (code.matches("^[A-Za-z_][\\w.]*\\(.*\\)$")
                || !code.matches(".*[+\\-*/%<>!=&|].*"))) return null;
        return "print(" + code + ");";
    }

    private static boolean looksLikeVariableDeclaration(String code) {
        String[] parts = code.split("\\s+", 3);
        return parts.length >= 3 && parts[1].matches("[A-Za-z_]\\w*")
                && (parts[2].startsWith("=") || parts[2].startsWith(";"));
    }
}
