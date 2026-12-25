package z.shell;

import z.db.data.engine.SchemaSource;
import z.db.data.engine.SqlEngine;
import z.db.data.sql.SqlStatements;
import z.db.data.store.ClassDef;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.ast.Ast;
import z.runtime.Values;
import z.runtime.ZObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 统一交互 shell：SQL 命令交给 {@link SqlEngine}，Z 语句交给绑定同一 ObjectStore 的
 * 持久化 {@link ZEngine.ReplSession}，两者在共享对象表上交替执行、实时互见。
 *
 * <p>本类只做宿主编排，不定义语言、SQL 或存储规则。Z 输入按当前片段增量求值，
 * 变量、函数与类在会话中跨输入保留，历史语句不再重放，因此 new 与方法调用不重复执行。</p>
 */
public final class ZShell {
    private static final Set<String> STATEMENT_KEYWORDS = new HashSet<>(Arrays.asList(
            "IF", "FOR", "WHILE", "DO", "RETURN", "BREAK", "CONTINUE", "TRY", "THROW", "SWITCH"));
    private static final String[] PRIMITIVE_TYPES = {
            "byte", "short", "int", "long", "float", "double", "boolean", "char"
    };
    private static final Pattern OID_REF = Pattern.compile("@(\\d+)\\b");

    private final SqlEngine sql;
    private final Consumer<String> out;
    private final SessionBuffer buffer = new SessionBuffer();
    private ZEngine engine;
    private ZEngine.ReplSession repl;
    private String catalogSources = "";

    public ZShell(SqlEngine sql, Consumer<String> out) {
        this.sql = sql;
        this.out = out == null ? line -> {} : out;
    }

    public SqlEngine sqlEngine() { return sql; }

    /** 当前 REPL 会话全局变量（类型 = 值），供宿主展示运行态环境。 */
    public Map<String, String> variables() {
        return engine == null ? Collections.emptyMap() : engine.replVariables();
    }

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

    private void ensureRepl() {
        StringBuilder current = new StringBuilder();
        List<Ast.ClassDecl> rendered = new ArrayList<>();
        for (ClassDef def : sql.catalog().all()) {
            String source = SchemaSource.renderClass(def);
            current.append(source).append('\n');
            rendered.add(Parser.parse(source).classes.get(0));
        }
        if (repl == null) {
            engine = ZEngine.withStore(out, () -> sql.store());
            try {
                engine.loadStandardLibrary();
            } catch (IOException e) {
                out.accept("警告: 标准类库加载失败: " + e.getMessage());
            }
            engine.loadSource(current.toString() + "public static void main() {}\n", "<shell>");
            repl = engine.repl();
            catalogSources = current.toString();
        } else if (!current.toString().equals(catalogSources)) {
            repl.syncClasses(rendered);
            catalogSources = current.toString();
        }
    }

    private void executeZ(String snippet) {
        boolean expression = isBareExpression(snippet);
        buffer.rollback();
        try {
            ensureRepl();
            String code = bindOidRefs(snippet.trim());
            if (SessionBuffer.isDeclaration(code)) {
                repl.declare(code);
                out.accept(acknowledge(snippet));
            } else {
                Object value = repl.eval(code);
                if (expression && value != null) out.accept(Values.print(value));
                else out.accept(acknowledge(snippet));
            }
        } catch (RuntimeException e) {
            out.accept("错误: " + e.getMessage());
        }
    }

    /** 声明、赋值与语句成功执行后也给出明确回显，避免交互界面看起来像没执行。 */
    private static String acknowledge(String snippet) {
        String single = snippet.trim();
        if (single.indexOf('\n') >= 0) return "[OK] 多行片段已执行";
        return single.length() > 120 ? "[OK] " + single.substring(0, 120) + "..." : "[OK] " + single;
    }

    /** 把 Z 输入里的 @OID 绑定到会话变量，直接引用 SQL 已存在的对象。 */
    private String bindOidRefs(String code) {
        Matcher m = OID_REF.matcher(code);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            long oid = Long.parseLong(m.group(1));
            ZObject obj = sql.store().get(oid);
            if (obj == null) continue;
            String name = "_sql_oid_" + oid;
            repl.bind(name, obj);
            m.appendReplacement(sb, Matcher.quoteReplacement(name));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 判定输入是否为裸表达式（不含分号与语句关键字），用于回显求值结果。 */
    private static boolean isBareExpression(String snippet) {
        String raw = snippet.trim();
        String code = raw.endsWith(";") ? raw.substring(0, raw.length() - 1).trim() : raw;
        if (code.isEmpty() || code.indexOf(';') >= 0 || code.indexOf('{') >= 0
                || code.indexOf('}') >= 0 || code.contains("//") || code.contains("/*")) return false;
        int end = 0;
        while (end < code.length() && (Character.isLetterOrDigit(code.charAt(end)) || code.charAt(end) == '_')) {
            end++;
        }
        String first = end == 0 ? "" : code.substring(0, end).toUpperCase(Locale.ROOT);
        if (STATEMENT_KEYWORDS.contains(first) || "PRINT".equals(first)) return false;
        for (String type : PRIMITIVE_TYPES) {
            if (code.startsWith(type + " ")) return false;
        }
        if (code.matches("^[A-Za-z_][\\w.\\[\\]]*\\s*(\\+|-|\\*|/|%)?=\\s*.*")) return false;
        if (looksLikeVariableDeclaration(code)) return false;
        return !SessionBuffer.isDeclaration(code);
    }

    private static boolean looksLikeVariableDeclaration(String code) {
        String[] parts = code.split("\\s+", 3);
        return parts.length >= 3 && parts[1].matches("[A-Za-z_]\\w*")
                && (parts[2].startsWith("=") || parts[2].startsWith(";"));
    }
}
