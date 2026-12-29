package z.lang;

import z.compiler.Compiler;
import z.db.data.store.Json;
import z.lang.ast.Ast;
import z.runtime.FsService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 Z 源码经真实 Parser 解析后输出结构化 AST JSON，供统一页面的
 * 「AST / 类持有树」浏览与动态代码分析使用。
 */
public final class AstJson {
    private AstJson() {}

    public static String parse(String source) {
        Map<String, Object> root = new LinkedHashMap<>();
        try {
            Ast.Program program = Parser.parse(source == null ? "" : source);
            root.put("ok", true);
            root.put("package", program.packageName);
            root.put("imports", new ArrayList<String>(program.imports));
            List<Object> classes = new ArrayList<>();
            for (Ast.ClassDecl c : program.classes) classes.add(classNode(c));
            root.put("classes", classes);
            List<Object> functions = new ArrayList<>();
            for (Ast.MethodDecl m : program.functions) functions.add(methodNode(m, false));
            root.put("functions", functions);
        } catch (Exception e) {
            root.put("ok", false);
            root.put("error", e.getMessage() == null ? e.toString() : e.getMessage());
        }
        return Json.stringify(root);
    }

    /** 批量解析授权目录下的 Z 源码，一次性输出「AST 类持有树」JSON。 */
    public static String tree(FsService fs, String pathsText) {
        List<Object> classes = new ArrayList<>();
        int parsedFiles = 0;
        if (fs != null && pathsText != null && !pathsText.isEmpty()) {
            for (String path : pathsText.split("\n")) {
                String p = path.trim();
                if (p.isEmpty() || !p.endsWith(".z")) continue;
                try {
                    String source = fs.readAllText(p);
                    Ast.Program program = Parser.parse(source);
                    parsedFiles++;
                    for (Ast.ClassDecl c : program.classes) {
                        Map<String, Object> node = classNode(c);
                        node.put("file", p);
                        node.put("package", program.packageName == null ? "" : program.packageName);
                        classes.add(node);
                    }
                    for (Ast.MethodDecl m : program.functions) {
                        Map<String, Object> fn = methodNode(m, false);
                        fn.put("file", p);
                        fn.put("package", program.packageName == null ? "" : program.packageName);
                        fn.put("kind", "function");
                        classes.add(fn);
                    }
                } catch (Exception ignored) {
                    // 单文件语法异常不影响全量 AST 树
                }
            }
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("ok", true);
        root.put("parsedFiles", parsedFiles);
        root.put("classCount", classes.size());
        root.put("classes", classes);
        return Json.stringify(root);
    }

    private static Map<String, Object> classNode(Ast.ClassDecl c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", c.name);
        m.put("qualifiedName", c.qualifiedName);
        m.put("kind", c.isAnnotation ? "annotation" : c.isInterface ? "interface" : "class");
        m.put("extends", c.superClass == null ? "" : c.superClass);
        m.put("implements", new ArrayList<String>(c.interfaces));
        m.put("static", c.isStaticNested);
        m.put("abstract", c.isAbstract);
        m.put("final", c.isFinal);
        m.put("annotations", annotationNodes(c.annotations));
        List<Object> fields = new ArrayList<>();
        for (Ast.FieldDecl f : c.fields) fields.add(fieldNode(f));
        m.put("fields", fields);
        List<Object> methods = new ArrayList<>();
        for (Ast.MethodDecl md : c.methods) methods.add(methodNode(md, c.isInterface || c.isAnnotation));
        m.put("methods", methods);
        List<Object> nested = new ArrayList<>();
        for (Ast.ClassDecl n : c.nested) nested.add(classNode(n));
        m.put("nested", nested);
        return m;
    }

    private static Map<String, Object> fieldNode(Ast.FieldDecl f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", f.name);
        m.put("type", f.type == null ? "" : f.type.descriptor());
        m.put("static", f.isStatic);
        m.put("final", f.isFinal);
        m.put("private", f.isPrivate);
        m.put("annotations", annotationNodes(f.annotations));
        return m;
    }

    private static Map<String, Object> methodNode(Ast.MethodDecl md, boolean declaration) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", md.name);
        m.put("returnType", md.returnType == null ? "" : md.returnType.descriptor());
        m.put("static", md.isStatic);
        m.put("abstract", md.isAbstract || declaration);
        m.put("extern", md.isExtern);
        m.put("annotations", annotationNodes(md.annotations));
        m.put("line", md.token == null ? 0 : md.token.line);
        List<Object> params = new ArrayList<>();
        for (Ast.Param p : md.params) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("name", p.name);
            pm.put("type", p.type == null ? "" : p.type.descriptor());
            pm.put("annotations", annotationNodes(p.annotations));
            params.add(pm);
        }
        m.put("params", params);
        return m;
    }

    private static List<Object> annotationNodes(List<Ast.Annotation> annotations) {
        List<Object> out = new ArrayList<>();
        if (annotations == null) return out;
        for (Ast.Annotation a : annotations) {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("name", a.name);
            Map<String, Object> values = new LinkedHashMap<>();
            for (Map.Entry<String, Ast.Expr> e : a.values.entrySet()) {
                values.put(e.getKey(), Compiler.annotationValue(e.getValue()));
            }
            node.put("values", values);
            out.add(node);
        }
        return out;
    }
}
