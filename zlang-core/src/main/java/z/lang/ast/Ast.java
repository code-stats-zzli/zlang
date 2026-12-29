package z.lang.ast;

import z.lang.Token;
import z.lang.ZType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Ast {
    private Ast() {}

    public static final class Program {
        public final String packageName;
        public final List<String> imports;
        public final List<ClassDecl> classes;
        public final List<MethodDecl> functions;
        public final List<ExternDecl> externs;
        public Program(List<ClassDecl> classes, List<MethodDecl> functions) {
            this("", new ArrayList<String>(), classes, functions, new ArrayList<ExternDecl>());
        }
        public Program(String packageName, List<String> imports, List<ClassDecl> classes,
                       List<MethodDecl> functions, List<ExternDecl> externs) {
            this.packageName = packageName == null ? "" : packageName;
            this.imports = imports;
            this.classes = classes;
            this.functions = functions;
            this.externs = externs;
        }
    }

    /** 原生函数声明：extern int math.sqrt(double x); */
    /** 注解声明或使用：@Name 或 @Name(key=value, ...)。 */
    public static final class Annotation {
        public final String name;
        public final Map<String, Expr> values;
        public final Token token;

        public Annotation(String name, Map<String, Expr> values, Token token) {
            this.name = name;
            this.values = values == null ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(values));
            this.token = token;
        }
    }

    public static final class ExternDecl {
        public final String namespace;
        public final String name;
        public final ZType returnType;
        public final List<Param> params;
        public final Token token;
        public ExternDecl(String namespace, String name, ZType returnType, List<Param> params, Token token) {
            this.namespace = namespace;
            this.name = name;
            this.returnType = returnType;
            this.params = params;
            this.token = token;
        }
        public String fullName() { return namespace.isEmpty() ? name : namespace + "." + name; }
    }

    public static final class ClassDecl {
        public final String name;
        public final String qualifiedName;
        public final List<FieldDecl> fields;
        public final List<MethodDecl> methods;
        /** 兼容字段：首个构造器；完整重载列表见 constructors。 */
        public final ConstructorDecl constructor;
        public final List<ConstructorDecl> constructors;
        public final boolean isInterface;
        public final boolean isFinal;
        public final boolean isAbstract;
        public String superClass;
        public final List<String> interfaces;
        public final List<String> typeParams;
        /** 类级类型变量上界；未声明上界时对应 Object。 */
        public final java.util.Map<String, ZType> typeBounds;
        public final List<Annotation> annotations;
        public final boolean isAnnotation;
        /** 父类类型实参（extends Base<T> 中的 T）；无泛型父类时为空列表。 */
        public List<ZType> superTypeArgs = java.util.Collections.emptyList();
        /** 各接口的类型实参（implements I<T>）；与 interfaces 一一对应，可为空列表。 */
        public List<List<ZType>> interfaceTypeArgs = java.util.Collections.emptyList();
        /** 嵌套类声明（由 Desugar 展平为顶层类，保留 Outer.Inner 限定名）。 */
        public final List<ClassDecl> nested = new ArrayList<>();
        /** 静态嵌套类标记；非静态成员类（持有隐式外部实例引用）为 false。 */
        public boolean isStaticNested;
        /** 匿名类标记。 */
        public boolean isAnonymous;

        public ClassDecl(String name, List<FieldDecl> fields, List<MethodDecl> methods, ConstructorDecl constructor) {
            this(name, name, fields, methods, constructor, false, null, new ArrayList<String>(), new ArrayList<String>());
        }
        public ClassDecl(String name, String qualifiedName, List<FieldDecl> fields, List<MethodDecl> methods,
                         ConstructorDecl constructor, boolean isInterface,
                         List<String> interfaces, List<String> typeParams) {
            this(name, qualifiedName, fields, methods, constructor, isInterface,
                    false, null, interfaces, typeParams);
        }
        public ClassDecl(String name, String qualifiedName, List<FieldDecl> fields, List<MethodDecl> methods,
                         ConstructorDecl constructor, boolean isInterface,
                         String superClass, List<String> interfaces, List<String> typeParams) {
            this(name, qualifiedName, fields, methods, constructor, isInterface,
                    false, superClass, interfaces, typeParams);
        }
        public ClassDecl(String name, String qualifiedName, List<FieldDecl> fields, List<MethodDecl> methods,
                         ConstructorDecl constructor, boolean isInterface, boolean isFinal,
                         String superClass, List<String> interfaces, List<String> typeParams) {
            this(name, qualifiedName, fields, methods, constructor, isInterface, isFinal,
                    superClass, interfaces, typeParams, new ArrayList<Annotation>(), false);
        }
        public ClassDecl(String name, String qualifiedName, List<FieldDecl> fields, List<MethodDecl> methods,
                         ConstructorDecl constructor, boolean isInterface, boolean isFinal,
                         String superClass, List<String> interfaces, List<String> typeParams,
                         List<Annotation> annotations, boolean isAnnotation) {
            this(name, qualifiedName, fields, methods,
                    constructor == null ? new ArrayList<ConstructorDecl>()
                            : new ArrayList<>(Collections.singletonList(constructor)),
                    isInterface, isFinal, false, superClass, interfaces, typeParams,
                    annotations, isAnnotation);
        }
        public ClassDecl(String name, String qualifiedName, List<FieldDecl> fields, List<MethodDecl> methods,
                         List<ConstructorDecl> constructors, boolean isInterface, boolean isFinal,
                         boolean isAbstract, String superClass, List<String> interfaces, List<String> typeParams,
                         List<Annotation> annotations, boolean isAnnotation) {
            this.name = name;
            this.qualifiedName = qualifiedName == null || qualifiedName.isEmpty() ? name : qualifiedName;
            this.fields = fields;
            this.methods = methods;
            this.constructors = constructors == null ? new ArrayList<ConstructorDecl>() : constructors;
            this.constructor = this.constructors.isEmpty() ? null : this.constructors.get(0);
            this.isInterface = isInterface;
            this.isFinal = isFinal;
            this.isAbstract = isAbstract;
            this.superClass = superClass;
            this.interfaces = interfaces;
            this.typeParams = typeParams;
            this.typeBounds = java.util.Collections.emptyMap();
            this.annotations = annotations == null ? new ArrayList<Annotation>() : annotations;
            this.isAnnotation = isAnnotation;
        }
        public ClassDecl(String name, String qualifiedName, List<FieldDecl> fields, List<MethodDecl> methods,
                         List<ConstructorDecl> constructors, boolean isInterface, boolean isFinal,
                         boolean isAbstract, String superClass, List<String> interfaces, List<String> typeParams,
                         java.util.Map<String, ZType> typeBounds,
                         List<Annotation> annotations, boolean isAnnotation) {
            this.name = name;
            this.qualifiedName = qualifiedName == null || qualifiedName.isEmpty() ? name : qualifiedName;
            this.fields = fields;
            this.methods = methods;
            this.constructors = constructors == null ? new ArrayList<ConstructorDecl>() : constructors;
            this.constructor = this.constructors.isEmpty() ? null : this.constructors.get(0);
            this.isInterface = isInterface;
            this.isFinal = isFinal;
            this.isAbstract = isAbstract;
            this.superClass = superClass;
            this.interfaces = interfaces;
            this.typeParams = typeParams;
            this.typeBounds = typeBounds == null ? java.util.Collections.emptyMap() : typeBounds;
            this.annotations = annotations == null ? new ArrayList<Annotation>() : annotations;
            this.isAnnotation = isAnnotation;
        }
        public String qualifiedName() { return qualifiedName; }

        /** 直接父类与直接接口的合并列表，按 Java 语义父类在前。 */
        public List<String> directParents() {
            List<String> all = new ArrayList<>();
            if (superClass != null && !superClass.isEmpty()) all.add(superClass);
            all.addAll(interfaces);
            return all;
        }

        public boolean isInstanceOfInterface(String interfaceName) {
            if (interfaceName == null) return false;
            if (qualifiedName.equals(interfaceName) || name.equals(interfaceName)) return true;
            for (String p : interfaces) {
                if (p.equals(interfaceName) || p.endsWith("." + interfaceName)) return true;
            }
            return false;
        }
    }

    public static final class FieldDecl {
        public final String name;
        public final ZType type;
        public final Expr initializer;
        public final boolean isPrivate;
        public final boolean isStatic;
        public final boolean isFinal;
        public final boolean isVolatile;
        public final boolean isTransient;
        public final List<Annotation> annotations;
        public FieldDecl(String name, ZType type, Expr initializer, boolean isPrivate) {
            this(name, type, initializer, isPrivate, false, false);
        }
        public FieldDecl(String name, ZType type, Expr initializer, boolean isPrivate,
                         boolean isStatic, boolean isFinal) {
            this(name, type, initializer, isPrivate, isStatic, isFinal, new ArrayList<Annotation>());
        }
        public FieldDecl(String name, ZType type, Expr initializer, boolean isPrivate,
                         boolean isStatic, boolean isFinal, List<Annotation> annotations) {
            this(name, type, initializer, isPrivate, isStatic, isFinal, annotations, false, false);
        }
        public FieldDecl(String name, ZType type, Expr initializer, boolean isPrivate,
                         boolean isStatic, boolean isFinal, List<Annotation> annotations,
                         boolean isVolatile, boolean isTransient) {
            this.name = name;
            this.type = type;
            this.initializer = initializer;
            this.isPrivate = isPrivate;
            this.isStatic = isStatic;
            this.isFinal = isFinal;
            this.isVolatile = isVolatile;
            this.isTransient = isTransient;
            this.annotations = annotations == null ? new ArrayList<Annotation>() : annotations;
        }
    }

    public static final class Param {
        public final String name;
        public final ZType type;
        public final boolean isFinal;
        public final boolean isVarargs;
        /** 参数级注解（如 @Param("id")）。 */
        public final List<Annotation> annotations;
        public Param(String name, ZType type) {
            this(name, type, false, false, new ArrayList<Annotation>());
        }
        public Param(String name, ZType type, boolean isFinal) {
            this(name, type, isFinal, false, new ArrayList<Annotation>());
        }
        public Param(String name, ZType type, boolean isFinal, boolean isVarargs) {
            this(name, type, isFinal, isVarargs, new ArrayList<Annotation>());
        }
        public Param(String name, ZType type, boolean isFinal, boolean isVarargs,
                     List<Annotation> annotations) {
            this.name = name;
            this.type = type;
            this.isFinal = isFinal;
            this.isVarargs = isVarargs;
            this.annotations = annotations == null ? new ArrayList<Annotation>() : annotations;
        }
    }

    public static final class MethodDecl {
        public final String name;
        public final ZType returnType;
        public final List<Param> params;
        public final Block body;
        public final boolean isStatic;
        public final boolean isPrivate;
        public final Token token;
        public final boolean isExtern;
        public final String nativeName;
        public final List<String> throwsTypes;
        public final boolean isFinal;
        public final boolean isAbstract;
        public final List<Annotation> annotations;
        public final Expr annotationDefault;
        /** 方法级类型参数（泛型方法）。 */
        public final List<String> typeParams;
        /** 方法级类型变量上界。 */
        public final java.util.Map<String, ZType> typeBounds;
        /** 接口 default 方法标记（有方法体的实例接口方法）。 */
        public boolean isDefault;

        public MethodDecl(String name, ZType returnType, List<Param> params, Block body,
                          boolean isStatic, boolean isPrivate, Token token) {
            this(name, returnType, params, body, isStatic, isPrivate, token,
                    false, null, new ArrayList<String>(), false);
        }
        public MethodDecl(String name, ZType returnType, List<Param> params, Block body,
                          boolean isStatic, boolean isPrivate, Token token,
                          boolean isExtern, String nativeName, List<String> throwsTypes) {
            this(name, returnType, params, body, isStatic, isPrivate, token,
                    isExtern, nativeName, throwsTypes, false);
        }
        public MethodDecl(String name, ZType returnType, List<Param> params, Block body,
                          boolean isStatic, boolean isPrivate, Token token,
                          boolean isExtern, String nativeName, List<String> throwsTypes,
                          boolean isFinal) {
            this(name, returnType, params, body, isStatic, isPrivate, token,
                    isExtern, nativeName, throwsTypes, isFinal, new ArrayList<Annotation>(), null);
        }
        public MethodDecl(String name, ZType returnType, List<Param> params, Block body,
                          boolean isStatic, boolean isPrivate, Token token,
                          boolean isExtern, String nativeName, List<String> throwsTypes,
                          boolean isFinal, List<Annotation> annotations, Expr annotationDefault) {
            this(name, returnType, params, body, isStatic, isPrivate, token,
                    isExtern, nativeName, throwsTypes, isFinal, false, annotations, annotationDefault);
        }
        public MethodDecl(String name, ZType returnType, List<Param> params, Block body,
                          boolean isStatic, boolean isPrivate, Token token,
                          boolean isExtern, String nativeName, List<String> throwsTypes,
                          boolean isFinal, boolean isAbstract, List<Annotation> annotations,
                          Expr annotationDefault) {
            this(name, returnType, params, body, isStatic, isPrivate, token,
                    isExtern, nativeName, throwsTypes, isFinal, isAbstract, annotations,
                    annotationDefault, new ArrayList<String>(), java.util.Collections.emptyMap());
        }
        public MethodDecl(String name, ZType returnType, List<Param> params, Block body,
                          boolean isStatic, boolean isPrivate, Token token,
                          boolean isExtern, String nativeName, List<String> throwsTypes,
                          boolean isFinal, boolean isAbstract, List<Annotation> annotations,
                          Expr annotationDefault, List<String> typeParams,
                          java.util.Map<String, ZType> typeBounds) {
            this.name = name;
            this.returnType = returnType;
            this.params = params;
            this.body = body;
            this.isStatic = isStatic;
            this.isPrivate = isPrivate;
            this.token = token;
            this.isExtern = isExtern;
            this.nativeName = nativeName;
            this.throwsTypes = throwsTypes;
            this.isFinal = isFinal;
            this.isAbstract = isAbstract;
            this.annotations = annotations == null ? new ArrayList<Annotation>() : annotations;
            this.annotationDefault = annotationDefault;
            this.typeParams = typeParams == null ? new ArrayList<String>() : typeParams;
            this.typeBounds = typeBounds == null ? java.util.Collections.emptyMap() : typeBounds;
        }
    }

    public static final class ConstructorDecl {
        public final List<Param> params;
        public final Block body;
        public final Token token;
        public final List<String> throwsTypes;
        public ConstructorDecl(List<Param> params, Block body) {
            this(params, body, null, new ArrayList<String>());
        }
        public ConstructorDecl(List<Param> params, Block body, Token token) {
            this(params, body, token, new ArrayList<String>());
        }
        public ConstructorDecl(List<Param> params, Block body, Token token, List<String> throwsTypes) {
            this.params = params;
            this.body = body;
            this.token = token;
            this.throwsTypes = throwsTypes == null ? new ArrayList<String>() : throwsTypes;
        }
    }

    public abstract static class Stmt {
        public final Token token;
        protected Stmt(Token token) { this.token = token; }
    }

    public static final class Block extends Stmt {
        public final List<Stmt> statements;
        public Block(Token token, List<Stmt> statements) { super(token); this.statements = statements; }
    }

    public static final class VarDecl extends Stmt {
        public final String name;
        public final ZType type;
        public final Expr initializer;
        public final boolean isFinal;
        public VarDecl(Token token, String name, ZType type, Expr initializer) {
            this(token, name, type, initializer, false);
        }
        public VarDecl(Token token, String name, ZType type, Expr initializer, boolean isFinal) {
            super(token); this.name = name; this.type = type; this.initializer = initializer;
            this.isFinal = isFinal;
        }
    }

    public static final class ExprStmt extends Stmt {
        public final Expr expr;
        public ExprStmt(Token token, Expr expr) { super(token); this.expr = expr; }
    }

    public static final class If extends Stmt {
        public final Expr condition;
        public final Stmt thenBranch;
        public final Stmt elseBranch;
        public If(Token token, Expr condition, Stmt thenBranch, Stmt elseBranch) {
            super(token); this.condition = condition; this.thenBranch = thenBranch; this.elseBranch = elseBranch;
        }
    }

    public static final class While extends Stmt {
        public final Expr condition;
        public final Stmt body;
        public While(Token token, Expr condition, Stmt body) { super(token); this.condition = condition; this.body = body; }
    }

    public static final class For extends Stmt {
        public final Stmt init;
        public final Expr condition;
        public final Expr update;
        public final Stmt body;
        public For(Token token, Stmt init, Expr condition, Expr update, Stmt body) {
            super(token); this.init = init; this.condition = condition; this.update = update; this.body = body;
        }
    }

    public static final class DoWhile extends Stmt {
        public final Stmt body;
        public final Expr condition;
        public DoWhile(Token token, Stmt body, Expr condition) { super(token); this.body = body; this.condition = condition; }
    }

    public static final class Break extends Stmt {
        public Break(Token token) { super(token); }
    }

    public static final class Continue extends Stmt {
        public Continue(Token token) { super(token); }
    }

    public static final class Return extends Stmt {
        public final Expr value;
        public Return(Token token, Expr value) { super(token); this.value = value; }
    }

    public static final class Catch extends Stmt {
        public final ZType type;
        public final List<ZType> types;
        /** Sema 解析后的 catch 全限定类型名，与 types 一一对应；避免短名指向内核引导异常类。 */
        public List<String> resolvedNames;
        public final String name;
        public final Block body;
        public Catch(Token token, ZType type, String name, Block body) {
            this(token, type, Collections.singletonList(type), name, body);
        }
        public Catch(Token token, ZType type, List<ZType> types, String name, Block body) {
            super(token);
            this.type = type;
            this.types = types == null || types.isEmpty() ? Collections.singletonList(type) : types;
            this.name = name;
            this.body = body;
        }
    }

    public static final class Assert extends Stmt {
        public final Expr condition;
        public final Expr message;
        public Assert(Token token, Expr condition, Expr message) {
            super(token); this.condition = condition; this.message = message;
        }
    }

    public static final class Try extends Stmt {
        public final Block body;
        public final List<Catch> catches;
        public final Block finallyBlock;
        public Try(Token token, Block body, List<Catch> catches, Block finallyBlock) {
            super(token); this.body = body; this.catches = catches; this.finallyBlock = finallyBlock;
        }
    }

    public static final class Throw extends Stmt {
        public final Expr value;
        public Throw(Token token, Expr value) { super(token); this.value = value; }
    }

    /** synchronized (lock) { ... }：对对象监视器加锁的语句。 */
    public static final class Synchronized extends Stmt {
        public final Expr lock;
        public final Block body;
        public Synchronized(Token token, Expr lock, Block body) {
            super(token); this.lock = lock; this.body = body;
        }
    }

    /** 构造器内的 super(args) 调用。 */
    public static final class SuperCall extends Stmt {
        public final List<Expr> args;
        public SuperCall(Token token, List<Expr> args) { super(token); this.args = args; }
    }

    /** 构造器首句 this(...) 委托调用本类另一构造器。 */
    public static final class ThisCall extends Stmt {
        public final List<Expr> args;
        public ThisCall(Token token, List<Expr> args) { super(token); this.args = args; }
    }

    /** 增强 for：Sema 判定源为数组或 Iterable 后填充 arraySource，双模式按同一语义执行。 */
    public static final class ForEach extends Stmt {
        public final String name;
        public final ZType elemType;
        public final Expr source;
        public final Stmt body;
        public boolean arraySource;
        public ForEach(Token token, String name, ZType elemType, Expr source, Stmt body) {
            super(token);
            this.name = name;
            this.elemType = elemType;
            this.source = source;
            this.body = body;
        }
    }

    public abstract static class Expr {
        public final Token token;
        protected Expr(Token token) { this.token = token; }
    }

    public static final class Literal extends Expr {
        public final Object value;
        public final ZType type;
        public Literal(Token token, Object value, ZType type) { super(token); this.value = value; this.type = type; }
    }

    public static final class Var extends Expr {
        public final String name;
        /** Sema 标注：静态导入的所属类名（如 import static Math.PI 中的 Math）。 */
        public String staticImportOwner;
        public Var(Token token, String name) { super(token); this.name = name; }
    }

    public static final class This extends Expr {
        public This(Token token) { super(token); }
    }

    /** super.method(...) 调用目标。 */
    public static final class Super extends Expr {
        public Super(Token token) { super(token); }
    }

    public static final class Binary extends Expr {
        public final Expr left;
        public final Token op;
        public final Expr right;
        public Binary(Expr left, Token op, Expr right) { super(op); this.left = left; this.op = op; this.right = right; }
    }

    public static final class Unary extends Expr {
        public final Token op;
        public final Expr operand;
        public Unary(Token op, Expr operand) { super(op); this.op = op; this.operand = operand; }
    }

    public static final class Assign extends Expr {
        public final Expr target;
        public final Token op;
        public final Expr value;
        public Assign(Expr target, Token op, Expr value) { super(op); this.target = target; this.op = op; this.value = value; }
    }

    public static final class Call extends Expr {
        public final Expr callee;
        public final Token token;
        public final List<Expr> args;
        /** 显式泛型方法类型实参，如 Collections.<Integer>emptyList()。 */
        public final List<ZType> typeArgs;
        /** Sema 标注：该调用需要将尾部实参打包为 varargs 数组。 */
        public boolean varargsPack;
        /** Sema 标注：varargs 数组的元素类型（已擦除）。 */
        public ZType varargsElemType;
        /** Sema 标注：varargs 固定参数个数。 */
        public int varargsFixed;
        /** Sema 标注：静态导入的所属类名（用于静态导入方法调用）。 */
        public String staticImportOwner;
        public Call(Expr callee, Token token, List<Expr> args) {
            this(callee, token, args, new ArrayList<ZType>());
        }
        public Call(Expr callee, Token token, List<Expr> args, List<ZType> typeArgs) {
            super(token); this.callee = callee; this.token = token; this.args = args;
            this.typeArgs = typeArgs == null ? new ArrayList<ZType>() : typeArgs;
        }
    }

    public static final class FieldAccess extends Expr {
        public final Expr object;
        public final String name;
        public final Token token;
        /** Sema 标注：'.length' 访问的是数组长度而非同名对象字段。 */
        public boolean arrayLength;
        public FieldAccess(Expr object, String name, Token token) { super(token); this.object = object; this.name = name; this.token = token; }
    }

    public static final class New extends Expr {
        public String className;
        public final Token token;
        public final List<Expr> args;
        public final List<ZType> typeArgs;
        /** 是否使用了 diamond <>（类型实参省略，待目标类型推断）。 */
        public final boolean diamond;
        /** 限定 new 表达式 outer.new Inner(...) 中的外部实例。 */
        public Expr enclosingInstance;
        /** 匿名类体（new Type(args) { ... }），由 Desugar 展平为合成类。 */
        public ClassDecl anonymousBody;
        public New(Token token, String className, List<Expr> args) {
            this(token, className, args, new ArrayList<ZType>(), false);
        }
        public New(Token token, String className, List<Expr> args, List<ZType> typeArgs) {
            this(token, className, args, typeArgs, false);
        }
        public New(Token token, String className, List<Expr> args, List<ZType> typeArgs, boolean diamond) {
            super(token); this.className = className; this.token = token; this.args = args;
            this.typeArgs = typeArgs == null ? new ArrayList<ZType>() : typeArgs;
            this.diamond = diamond;
        }
    }

    public static final class Cast extends Expr {
        public final ZType type;
        public final Expr value;
        public Cast(Token token, ZType type, Expr value) { super(token); this.type = type; this.value = value; }
    }

    public static final class Ternary extends Expr {
        public final Expr condition;
        public final Expr thenExpr;
        public final Expr elseExpr;
        public Ternary(Token token, Expr condition, Expr thenExpr, Expr elseExpr) {
            super(token); this.condition = condition; this.thenExpr = thenExpr; this.elseExpr = elseExpr;
        }
    }

    public static final class Postfix extends Expr {
        public final Expr target;
        public final Token op;
        public Postfix(Expr target, Token op) { super(op); this.target = target; this.op = op; }
    }

    public static final class ArrayNew extends Expr {
        public final ZType elementType;
        public final Expr size;
        public ArrayNew(Token token, ZType elementType, Expr size) {
            super(token); this.elementType = elementType; this.size = size;
        }
    }

    public static final class ArrayInit extends Expr {
        public final ZType elementType;
        public final List<Expr> elements;
        public ArrayInit(Token token, ZType elementType, List<Expr> elements) {
            super(token); this.elementType = elementType; this.elements = elements;
        }
    }

    public static final class Index extends Expr {
        public final Expr target;
        public final Expr index;
        public Index(Token token, Expr target, Expr index) {
            super(token); this.target = target; this.index = index;
        }
    }

    public static final class ArrayLength extends Expr {
        public final Expr target;
        public ArrayLength(Token token, Expr target) { super(token); this.target = target; }
    }

    /** Lambda 表达式：由目标函数式接口在 Sema 中补全 SAM 签名与捕获变量。 */
    public static final class Lambda extends Expr {
        public final List<Param> params;
        public final Expr body;
        public final Block block;
        // 以下字段由 Sema / Compiler 填充
        public String interfaceName;
        public String samName;
        public List<String> captured = new ArrayList<>();
        public List<ZType> capturedTypes = new ArrayList<>();
        public List<ZType> samParamTypes = new ArrayList<>();
        public ZType returnType = ZType.OBJECT;
        public String functionName;

        public Lambda(Token token, List<Param> params, Expr body, Block block) {
            super(token);
            this.params = params;
            this.body = body;
            this.block = block;
        }
    }
}
