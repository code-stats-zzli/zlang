package z.db.data.engine;

import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.db.data.store.ClassDef;

import java.util.ArrayList;
import java.util.List;

/**
 * 把结构化 ClassDef 渲染成 Z2 源码，再用 Z2 自带 Parser + Sema 校验。
 * 这是「SQL 产生的类必须通过 Z 类型检查器」这一不变量的关键落点。
 */
public final class SchemaSource {
    private SchemaSource() {}

    /** 渲染一个可独立通过 Sema 的程序：所有类 + 一个空 main。 */
    public static String renderProgram(Iterable<ClassDef> defs) {
        StringBuilder sb = new StringBuilder();
        for (ClassDef def : defs) {
            sb.append(renderClass(def)).append('\n');
        }
        sb.append("public static void main() {}\n");
        return sb.toString();
    }

    /** 校验一组类定义；失败抛 IllegalArgumentException（带 TYPE 诊断）。 */
    public static Ast.Program validate(Iterable<ClassDef> defs) {
        return validate(defs, java.util.Collections.emptyList());
    }

    /** 校验一组类定义，并允许引用外部只读依赖签名。 */
    public static Ast.Program validate(Iterable<ClassDef> defs, List<Ast.ClassDecl> external) {
        String source = renderProgram(defs);
        Ast.Program program = Parser.parse(source);
        Sema.check(program, external == null ? java.util.Collections.emptyList() : external,
                z.runtime.NativeRegistry.standard());
        return program;
    }

    public static String renderClass(ClassDef def) {
        StringBuilder sb = new StringBuilder();
        sb.append("public class ").append(def.name).append(" {\n");
        for (ClassDef.FieldDef f : def.fields) {
            sb.append("  private ").append(f.type).append(' ').append(f.name);
            if (f.defaultValue != null) {
                sb.append(" = ").append(literal(f.type, f.defaultValue));
            }
            sb.append(";\n");
        }
        // 生成一个覆盖所有字段的全参构造器，供 INSERT 使用
        sb.append("  public ").append(def.name).append("(");
        for (int i = 0; i < def.fields.size(); i++) {
            if (i > 0) sb.append(", ");
            ClassDef.FieldDef f = def.fields.get(i);
            sb.append(f.type).append(' ').append(f.name);
        }
        sb.append(") {\n");
        for (ClassDef.FieldDef f : def.fields) {
            sb.append("    this.").append(f.name).append(" = ").append(f.name).append(";\n");
        }
        sb.append("  }\n");
        for (ClassDef.MethodDef m : def.methods) {
            sb.append("  ").append(normalizeMethodSource(m.source)).append('\n');
        }
        sb.append("}\n");
        return sb.toString();
    }

    private static String normalizeMethodSource(String source) {
        String s = source == null ? "" : source.trim();
        while (s.endsWith(";")) s = s.substring(0, s.length() - 1).trim();
        return s;
    }

    /** 渲染可直接在 Z SQL 控制台执行的类 DDL（含字段与方法）。 */
    public static String renderClassDdl(ClassDef def) {
        StringBuilder sb = new StringBuilder();
        sb.append("CREATE OR REPLACE CLASS ").append(def.name).append(" (\n");
        for (int i = 0; i < def.fields.size(); i++) {
            ClassDef.FieldDef f = def.fields.get(i);
            sb.append("  ").append(f.name).append(' ').append(typeName(f.type));
            if (f.defaultValue != null && f.type.kind != z.lang.ZType.Kind.REF) {
                sb.append(" DEFAULT ").append(literal(f.type, f.defaultValue));
            }
            sb.append(i + 1 < def.fields.size() ? ",\n" : "\n");
        }
        sb.append(");\n");
        for (ClassDef.MethodDef m : def.methods) {
            sb.append("ALTER CLASS ").append(def.name).append(" ADD METHOD ").append(m.name)
                    .append(" AS $$").append(normalizeMethodSource(m.source)).append("$$;\n");
        }
        return sb.toString();
    }

    /** SQL DDL 中展示的类型名：引用类型写类名，基本类型写关键字。 */
    private static String typeName(z.lang.ZType type) {
        return type.isReference() && type.className != null ? type.className : type.toString();
    }

    /** 把 Java 值渲染成 Z2 字面量文本。 */
    public static String literal(z.lang.ZType type, Object value) {
        if (value == null) return "null";
        switch (type.kind) {
            case BYTE: return "(byte)" + ((Number) value).intValue();
            case SHORT: return "(short)" + ((Number) value).intValue();
            case CHAR: {
                char c = (Character) value;
                if (c == '\0') return "(char)0";
                if (c == '\n') return "'\\n'";
                if (c == '\t') return "'\\t'";
                if (c == '\'') return "'\\''";
                return "'" + c + "'";
            }
            case INT: return String.valueOf(((Number) value).intValue());
            case LONG: return ((Number) value).longValue() + "L";
            case FLOAT: return ((Number) value).floatValue() + "f";
            case DOUBLE: return String.valueOf(((Number) value).doubleValue());
            case BOOLEAN: return ((Boolean) value) ? "true" : "false";
            case REF:
                if ((type.isString() || value instanceof z.runtime.ZString)
                        && (value instanceof z.runtime.ZString || value instanceof String)) {
                    String s = value instanceof z.runtime.ZString
                            ? ((z.runtime.ZString) value).value() : (String) value;
                    return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"")
                            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + '"';
                }
                return "null";
            default: return "null";
        }
    }

    /** 把 SQL 字面量按字段类型做 checked 转换；溢出抛异常以回滚命令。 */
    public static Object coerce(String context, z.lang.ZType type, Object value) {
        if (value == null) {
            if (type.kind == z.lang.ZType.Kind.REF) return null;
            return type.zeroValue();
        }
        if (type.isString()) {
            if (value == null) return null;
            if (value instanceof z.runtime.ZString) return value;
            return new z.runtime.ZString(0, String.valueOf(value));
        }
        if (type.kind == z.lang.ZType.Kind.REF) {
            if (value instanceof z.runtime.ZObject) return value;
            throw new IllegalArgumentException(context + " 需要对象引用");
        }
        if (z.runtime.Values.convertSafe(value, type) == null) {
            throw new IllegalArgumentException(context + " 无法转换为 " + type);
        }
        return z.runtime.Values.convertChecked(context, value, type);
    }
}