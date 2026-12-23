package z.runtime;

import z.lang.ZType;
import z.lang.ast.Ast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Lambda 运行值：继承 ZObject 以便作为函数式接口对象传递、参与类型判断与统一 OID。
 * 源码直跑模式保存 AST 体与捕获环境；字节码模式保存合成函数名与捕获值列表。
 */
public final class ZClosure extends ZObject {
    public final String samName;
    public final Ast.Lambda lambda;
    public final Interpreter.Env capturedEnv;
    public final String functionName;
    public final List<Object> capturedValues;
    public final List<String> paramNames;
    public final List<ZType> paramTypes;
    public final ZType returnType;

    public ZClosure(long oid, String interfaceName, Ast.Lambda lambda, Interpreter.Env capturedEnv) {
        super(oid, interfaceName, Collections.singletonList(interfaceName));
        this.samName = lambda.samName;
        this.lambda = lambda;
        this.capturedEnv = capturedEnv;
        this.functionName = null;
        this.capturedValues = Collections.emptyList();
        this.paramNames = namesOf(lambda.params);
        this.paramTypes = typesOf(lambda.params);
        this.returnType = lambda.returnType;
    }

    public ZClosure(long oid, String interfaceName, String functionName, List<Object> capturedValues,
                    List<String> paramNames, List<ZType> paramTypes, ZType returnType) {
        super(oid, interfaceName, Collections.singletonList(interfaceName));
        this.samName = null;
        this.lambda = null;
        this.capturedEnv = null;
        this.functionName = functionName;
        this.capturedValues = capturedValues == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(capturedValues));
        this.paramNames = paramNames;
        this.paramTypes = paramTypes;
        this.returnType = returnType;
    }

    private static List<String> namesOf(List<Ast.Param> params) {
        List<String> names = new ArrayList<>();
        for (Ast.Param p : params) names.add(p.name);
        return names;
    }

    private static List<ZType> typesOf(List<Ast.Param> params) {
        List<ZType> types = new ArrayList<>();
        for (Ast.Param p : params) types.add(p.type.erase());
        return types;
    }
}
