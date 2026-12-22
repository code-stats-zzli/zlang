package z.compiler;

import z.lang.ZType;
import z.lang.ast.Ast;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ZBC3 类库清单：描述版本、最低字节码版本、所需原生函数与依赖，并从签名导出 API 文档。
 *
 * <p>清单文件名为 zlib.json，与 .zbc 一同分发；解析使用内置轻量 JSON 读取器，
 * 不引入第三方依赖。</p>
 */
public final class ZbcManifest {
    public static final String FILE_NAME = "zlib.json";

    public final String name;
    public final String version;
    public final String description;
    public final int minZbcVersion;
    public final List<String> natives;
    public final List<String> deps;

    public ZbcManifest(String name, String version, String description,
                       int minZbcVersion, List<String> natives, List<String> deps) {
        this.name = name == null ? "unnamed" : name;
        this.version = version == null ? "0.0.0" : version;
        this.description = description == null ? "" : description;
        this.minZbcVersion = minZbcVersion;
        this.natives = Collections.unmodifiableList(new ArrayList<>(natives));
        this.deps = Collections.unmodifiableList(new ArrayList<>(deps));
    }

    public static ZbcManifest empty() {
        return new ZbcManifest("unnamed", "0.0.0", "", 1,
                Collections.emptyList(), Collections.emptyList());
    }

    public static ZbcManifest load(Path file) throws IOException {
        return parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }

    public static ZbcManifest parse(String json) throws IOException {
        Object root = new JsonReader(json).read();
        if (!(root instanceof Map)) throw new IOException("zlib.json 顶层必须是对象");
        Map<?, ?> obj = (Map<?, ?>) root;
        String name = str(obj, "name");
        String version = str(obj, "version");
        String description = str(obj, "description");
        int minZbc = obj.containsKey("minZbcVersion") ? num(obj, "minZbcVersion") : 1;
        List<String> natives = list(obj, "natives");
        List<String> deps = list(obj, "deps");
        if (minZbc < 1 || minZbc > Zbc3.VERSION) {
            throw new IOException("不支持的最低 ZBC 版本: " + minZbc + "（当前 " + Zbc3.VERSION + "）");
        }
        return new ZbcManifest(name, version, description, minZbc, natives, deps);
    }

    /** 校验清单与本库字节码及原生能力集合是否匹配。 */
    public void validate(ZbcLibrary library, java.util.Set<String> availableNatives) throws IOException {
        if (minZbcVersion > Zbc3.VERSION) {
            throw new IOException("类库 " + name + " 需要 ZBC" + minZbcVersion + "，当前仅支持 ZBC" + Zbc3.VERSION);
        }
        for (String nativeName : natives) {
            if (availableNatives != null && !availableNatives.contains(nativeName)) {
                throw new IOException("类库 " + name + " 依赖未授权的原生函数: " + nativeName);
            }
        }
    }

    /** 从无源码签名导出 Markdown API 文档。 */
    public String toApiMarkdown(ZbcLibrary library) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(name).append(" ").append(version).append("\n\n");
        if (!description.isEmpty()) sb.append(description).append("\n\n");
        sb.append("最低 ZBC 版本: ").append(minZbcVersion).append("\n\n");
        if (!deps.isEmpty()) {
            sb.append("依赖: ").append(String.join(", ", deps)).append("\n\n");
        }
        if (!natives.isEmpty()) {
            sb.append("原生函数: ").append(String.join(", ", natives)).append("\n\n");
        }
        for (Ast.ClassDecl c : library.signatures()) {
            sb.append("## ").append(c.qualifiedName()).append("\n\n");
            if (c.superClass != null) sb.append("extends ").append(c.superClass).append("\n\n");
            if (!c.interfaces.isEmpty()) sb.append("implements ").append(String.join(", ", c.interfaces)).append("\n\n");
            for (Ast.FieldDecl f : c.fields) {
                sb.append("- ").append(f.isStatic ? "static " : "")
                        .append(f.isFinal ? "final " : "")
                        .append(f.type.descriptor()).append(' ').append(f.name).append('\n');
            }
            if (!c.fields.isEmpty()) sb.append('\n');
            for (Ast.MethodDecl m : c.methods) {
                sb.append("- ").append(m.isStatic ? "static " : "")
                        .append(m.returnType.descriptor()).append(' ').append(m.name).append('(');
                for (int i = 0; i < m.params.size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(m.params.get(i).type.descriptor()).append(' ').append(m.params.get(i).name);
                }
                sb.append(")\n");
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String str(Map<?, ?> obj, String key) {
        Object value = obj.get(key);
        return value instanceof String ? (String) value : null;
    }

    private static int num(Map<?, ?> obj, String key) {
        Object value = obj.get(key);
        return value instanceof Number ? ((Number) value).intValue() : 1;
    }

    private static List<String> list(Map<?, ?> obj, String key) {
        List<String> out = new ArrayList<>();
        Object value = obj.get(key);
        if (value instanceof List) {
            for (Object item : (List<?>) value) {
                if (item instanceof String) out.add((String) item);
            }
        }
        return out;
    }

    /** 轻量 JSON 递归下降读取器，仅支持清单所需的对象/数组/字符串/数字/布尔/null。 */
    private static final class JsonReader {
        private final String text;
        private int pos;

        JsonReader(String text) { this.text = text; }

        Object read() throws IOException {
            skip();
            Object value = readValue();
            skip();
            if (pos != text.length()) throw new IOException("JSON 尾部存在多余内容: @" + pos);
            return value;
        }

        private Object readValue() throws IOException {
            skip();
            if (pos >= text.length()) throw new IOException("JSON 意外结束");
            char c = text.charAt(pos);
            if (c == '{') return readObject();
            if (c == '[') return readArray();
            if (c == '"') return readString();
            if (text.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (text.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            if (text.startsWith("null", pos)) { pos += 4; return null; }
            return readNumber();
        }

        private Map<String, Object> readObject() throws IOException {
            pos++; // {
            Map<String, Object> obj = new LinkedHashMap<>();
            skip();
            if (pos < text.length() && text.charAt(pos) == '}') { pos++; return obj; }
            while (true) {
                skip();
                String key = readString();
                skip();
                expect(':');
                obj.put(key, readValue());
                skip();
                if (pos < text.length() && text.charAt(pos) == ',') { pos++; continue; }
                expect('}');
                return obj;
            }
        }

        private List<Object> readArray() throws IOException {
            pos++; // [
            List<Object> arr = new ArrayList<>();
            skip();
            if (pos < text.length() && text.charAt(pos) == ']') { pos++; return arr; }
            while (true) {
                arr.add(readValue());
                skip();
                if (pos < text.length() && text.charAt(pos) == ',') { pos++; continue; }
                expect(']');
                return arr;
            }
        }

        private String readString() throws IOException {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < text.length()) {
                char c = text.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= text.length()) throw new IOException("JSON 转义未结束");
                    char esc = text.charAt(pos++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'n': sb.append('\n'); break;
                        case 't': sb.append('\t'); break;
                        case 'r': sb.append('\r'); break;
                        default: throw new IOException("不支持的 JSON 转义: \\" + esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IOException("JSON 字符串未结束");
        }

        private Number readNumber() throws IOException {
            int start = pos;
            while (pos < text.length() && "-+.0123456789eE".indexOf(text.charAt(pos)) >= 0) pos++;
            if (start == pos) throw new IOException("JSON 非法值 @" + pos);
            String raw = text.substring(start, pos);
            try {
                return raw.contains(".") || raw.contains("e") || raw.contains("E")
                        ? Double.parseDouble(raw) : Long.parseLong(raw);
            } catch (NumberFormatException e) {
                throw new IOException("JSON 数字非法: " + raw, e);
            }
        }

        private void expect(char c) throws IOException {
            skip();
            if (pos >= text.length() || text.charAt(pos) != c) {
                throw new IOException("JSON 期望 '" + c + "' @" + pos);
            }
            pos++;
        }

        private void skip() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
        }
    }
}
