package z.shell;

import java.util.regex.Pattern;

/**
 * 统一 shell 的 Z 会话缓冲：维护跨行续行、顶层声明与 main 语句历史。
 *
 * <p>只做文本级缓冲与括号配平，不解析 Z 语法、不执行代码。{@link #program()} 把
 * 累积的声明与语句拼成一份可被 {@code ZEngine.loadSource} 加载的完整程序。</p>
 */
public final class SessionBuffer {
    private static final Pattern TYPE_OR_MODIFIER = Pattern.compile(
            "^(public|private|protected|class|interface|enum|abstract|final|static|extern)\\b");
    private static final Pattern FUNCTION_HEADER = Pattern.compile(
            "^[A-Za-z_][\\w.<>\\[\\], ?]*\\s+[A-Za-z_]\\w*\\s*\\([^)]*\\)\\s*\\{");

    private final StringBuilder declarations = new StringBuilder();
    private final StringBuilder body = new StringBuilder();
    private final StringBuilder pending = new StringBuilder();

    /** 追加一行；返回 true 表示括号未配平，需要继续输入。 */
    public boolean appendLine(String line) {
        pending.append(line == null ? "" : line).append('\n');
        return !isComplete(pending.toString());
    }

    public String pending() {
        return pending.toString();
    }

    /** 判定片段是否为顶层声明（类、函数、extern 等），而非 main 内语句。 */
    public static boolean isDeclaration(String snippet) {
        String code = snippet == null ? "" : snippet.trim();
        if (code.isEmpty()) return false;
        return TYPE_OR_MODIFIER.matcher(code).find()
                || FUNCTION_HEADER.matcher(code).find();
    }

    /** 把当前片段归入声明区或 main 语句区；失败时可调用 {@link #rollback()} 丢弃。 */
    public void commit() {
        String snippet = pending.toString().trim();
        pending.setLength(0);
        if (snippet.isEmpty()) return;
        if (isDeclaration(snippet)) {
            declarations.append(snippet).append('\n');
        } else {
            body.append(snippet).append('\n');
        }
    }

    /** 执行失败时丢弃当前片段，不污染会话历史。 */
    public void rollback() {
        pending.setLength(0);
    }

    /** 生成当前会话的完整 Z 程序源码。 */
    public String program() {
        String p = pending.toString();
        if (isDeclaration(p)) {
            return declarations.toString() + p + "\npublic static void main() {\n"
                    + body.toString() + "}\n";
        }
        return declarations.toString() + "\npublic static void main() {\n"
                + body.toString() + p + "}\n";
    }

    public void clear() {
        declarations.setLength(0);
        body.setLength(0);
        pending.setLength(0);
    }

    /** 括号与花括号配平判断，忽略字符串/字符字面量与注释。 */
    public static boolean isComplete(String text) {
        if (text == null) return true;
        int paren = 0;
        int brace = 0;
        int bracket = 0;
        boolean inString = false;
        boolean inChar = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char next = i + 1 < text.length() ? text.charAt(i + 1) : '\0';
            if (inLineComment) {
                if (c == '\n') inLineComment = false;
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') { inBlockComment = false; i++; }
                continue;
            }
            if (inString) {
                if (c == '\\') { i++; continue; }
                if (c == '"') inString = false;
                continue;
            }
            if (inChar) {
                if (c == '\\') { i++; continue; }
                if (c == '\'') inChar = false;
                continue;
            }
            if (c == '/' && next == '/') { inLineComment = true; i++; continue; }
            if (c == '/' && next == '*') { inBlockComment = true; i++; continue; }
            if (c == '"') { inString = true; continue; }
            if (c == '\'') { inChar = true; continue; }
            if (c == '(') paren++;
            else if (c == ')') paren--;
            else if (c == '{') brace++;
            else if (c == '}') brace--;
            else if (c == '[') bracket++;
            else if (c == ']') bracket--;
        }
        return paren <= 0 && brace <= 0 && bracket <= 0
                && !inString && !inChar && !inBlockComment;
    }
}
