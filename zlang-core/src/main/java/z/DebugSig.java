package z;

import z.compiler.Bytecode;
import z.compiler.Zbc3;
import z.lang.Parser;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class DebugSig {
    public static void main(String[] args) throws Exception {
        NativeRegistry natives = NativeRegistry.standard();
        Map<String, Bytecode.ClassCode> classes = new LinkedHashMap<>();
        Map<String, Ast.ClassDecl> signatures = new LinkedHashMap<>();
        List<Path> sources;
        try (var walk = Files.walk(Paths.get("stdlib"))) {
            sources = walk.filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().endsWith(".z"))
                .filter(p -> !p.toString().replace('\\','/').contains("/tests/"))
                .sorted().collect(java.util.stream.Collectors.toList());
        }
        for (int pass = 0; pass < 6; pass++) {
            for (Path source : sources) {
                try {
                    String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
                    List<Ast.ClassDecl> own = Parser.parse(text).classes;
                    List<Ast.ClassDecl> visible = new ArrayList<>(signatures.values());
                    for (int i = visible.size() - 1; i >= 0; i--) {
                        String q = visible.get(i).qualifiedName();
                        for (Ast.ClassDecl o : own) if (o.qualifiedName().equals(q)) visible.remove(i);
                    }
                    byte[] bytes = z.compiler.Compiler.compileClassSource(text, visible, natives);
                    Bytecode.ClassCode cls = Zbc3.readClass(bytes);
                    classes.put(cls.name, cls);
                    signatures.put(cls.name, Zbc3.signature(cls));
                } catch (IllegalArgumentException e) { /* 忽略中间失败 */ }
            }
        }
        Bytecode.ClassCode llc = classes.get("std.util.LinkedList");
        if (llc != null) {
            System.out.println("=== LinkedList MethodCode 原始 ===");
            for (var e : llc.methods.entrySet()) {
                var m = e.getValue();
                if (m.name.equals("removeFirst") || m.name.equals("getFirst")) {
                    System.out.println(m.name + ": returnType=" + m.returnType
                        + " genericReturnType=" + m.genericReturnType);
                }
            }
        }
        Ast.ClassDecl ll = signatures.get("std.util.LinkedList");
        if (ll != null) {
            System.out.println("=== LinkedList signature 恢复 ===");
            for (Ast.MethodDecl m : ll.methods) {
                if (m.name.equals("removeFirst") || m.name.equals("getFirst")) {
                    System.out.println(m.name + " -> " + m.returnType);
                }
            }
        }
    }
}
