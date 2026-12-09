package z.engine.rt;

import z.lang.ast.ClassDecl;
import z.lang.ast.FieldDecl;
import z.lang.ast.FnDecl;
import z.lang.ast.Program;
import z.lang.sema.Type;
import z.lang.sema.TypeChecker;
import z.runtime.classfile.ClassFile;
import z.runtime.classfile.FieldInfo;
import z.runtime.classfile.MethodInfo;
import z.runtime.gc.MarkSweepGC;
import z.runtime.vm.Heap;
import z.runtime.vm.ZClass;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 源码模式的运行时：与字节码 VM 共享 Heap / ZObject / ZClass，
 * 但方法表来自 AST，GC 根集由解释器注册。
 */
public final class SourceRuntime {
    private final Program program;
    private final TypeChecker sema;
    private final Map<String, AstClass> classes = new LinkedHashMap<>();
    private final Map<String, ZClass> zClasses = new LinkedHashMap<>();
    private final Heap heap = new Heap();
    private final MarkSweepGC gc;

    private Supplier<Iterable<?>> frameRoots = Collections::emptyList;
    private Supplier<Iterable<?>> evalRoots = Collections::emptyList;

    public SourceRuntime(Program program, TypeChecker sema) {
        this.program = program;
        this.sema = sema;
        buildClasses();
        this.gc = new MarkSweepGC(heap, zClasses, sink -> {
            for (Object root : frameRoots.get()) sink.accept(root);
            for (Object root : evalRoots.get()) sink.accept(root);
        });
        heap.setGC(gc);
    }

    /** 解释器把活跃帧与中间表达式结果注册为 GC 根。 */
    public void setRootSources(Supplier<Iterable<?>> frames, Supplier<Iterable<?>> evaluations) {
        this.frameRoots = frames;
        this.evalRoots = evaluations;
    }

    private void buildClasses() {
        for (ClassDecl c : sema.getClasses().values()) {
            List<FieldInfo> fields = new ArrayList<>();
            for (FieldDecl f : c.fields) {
                fields.add(new FieldInfo(f.name, f.type.toString(), false));
            }
            List<MethodInfo> methods = new ArrayList<>();
            for (FnDecl m : c.methods) {
                String[] params = new String[m.params.size()];
                for (int i = 0; i < params.length; i++) params[i] = m.params.get(i).type.toString();
                methods.add(new MethodInfo(m.name, m.retType.toString(), params,
                        0, m.maxLocals, new byte[0], false));
            }
            ClassFile.ClassInfo ci = ClassFile.ClassInfo.of(c.name, fields, methods);
            ZClass zc = new ZClass(ci);
            zClasses.put(c.name, zc);
            classes.put(c.name, new AstClass(c, zc));
        }
    }

    public AstClass astClass(String name) {
        AstClass c = classes.get(name);
        if (c == null) throw new IllegalStateException("未知类: " + name);
        return c;
    }

    public ZClass zClass(String name) {
        return astClass(name).zclass;
    }

    public Object newObject(String className) {
        return heap.alloc(zClass(className));
    }

    public static Object defaultValue(Type type) {
        return type.isInt() || type.isBool() ? Integer.valueOf(0) : null;
    }

    public Program program() { return program; }
    public TypeChecker sema() { return sema; }
    public Map<String, AstClass> classes() { return classes; }
    public int gcCount() { return heap.gcCount(); }
    public int liveCount() { return heap.liveCount(); }
}
