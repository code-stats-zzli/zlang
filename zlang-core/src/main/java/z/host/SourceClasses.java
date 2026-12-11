package z.host;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 源码类抽取工具：从一段 Z/类 Java 源码中切出每个完整的类声明块。
 *
 * <p>Web 的「代码」页签用它把选中的目录/文件走底层 CREATE CLASS FROM SOURCE
 * 逻辑注册到运行态；命令行调试入口也复用同一份实现，避免两处括号配对逻辑漂移。</p>
 */
public final class SourceClasses {
    private static final Pattern CLASS_PATTERN =
            Pattern.compile("\\b(?:public\\s+)?class\\s+([A-Za-z_$][\\w$]*)");

    private SourceClasses() {}

    /** 按 class 声明抽取完整类块（含修饰符），键为类名，保持出现顺序。 */
    public static Map<String, String> extract(String source) {
        Map<String, String> result = new LinkedHashMap<>();
        if (source == null || source.trim().isEmpty()) return result;
        Matcher matcher = CLASS_PATTERN.matcher(source);
        while (matcher.find()) {
            int brace = source.indexOf('{', matcher.end());
            if (brace < 0) continue;
            int end = matchingBrace(source, brace);
            if (end < 0) continue;
            result.put(matcher.group(1), source.substring(matcher.start(), end + 1).trim());
        }
        return result;
    }

    /** 跳过字符串、字符与注释的括号配对，返回与 open 对应的右花括号下标。 */
    public static int matchingBrace(String s, int open) {
        int depth = 0;
        boolean inString = false;
        boolean inChar = false;
        boolean inLine = false;
        boolean inBlock = false;
        boolean escape = false;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inLine) {
                if (c == '\n') inLine = false;
                continue;
            }
            if (inBlock) {
                if (c == '*' && i + 1 < s.length() && s.charAt(i + 1) == '/') {
                    inBlock = false;
                    i++;
                }
                continue;
            }
            if (escape) {
                escape = false;
                continue;
            }
            if (inString || inChar) {
                if (c == '\\') escape = true;
                else if (inString && c == '"') inString = false;
                else if (inChar && c == '\'') inChar = false;
                continue;
            }
            if (c == '/' && i + 1 < s.length()) {
                if (s.charAt(i + 1) == '/') { inLine = true; i++; continue; }
                if (s.charAt(i + 1) == '*') { inBlock = true; i++; continue; }
            }
            if (c == '"') { inString = true; continue; }
            if (c == '\'') { inChar = true; continue; }
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }
}
