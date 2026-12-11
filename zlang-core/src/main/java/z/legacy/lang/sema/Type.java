package z.legacy.lang.sema;

import java.util.Objects;

/** Z 语言类型：INT / BOOL / VOID / CLASS(name)。 */
public final class Type {
    public enum Kind { INT, BOOL, VOID, CLASS }

    public static final Type INT = new Type(Kind.INT, null);
    public static final Type BOOL = new Type(Kind.BOOL, null);
    public static final Type VOID = new Type(Kind.VOID, null);

    public final Kind kind;
    public final String className;

    private Type(Kind kind, String className) {
        this.kind = kind;
        this.className = className;
    }

    public static Type clazz(String name) {
        return new Type(Kind.CLASS, name);
    }

    public boolean isInt() { return kind == Kind.INT; }
    public boolean isBool() { return kind == Kind.BOOL; }
    public boolean isVoid() { return kind == Kind.VOID; }
    public boolean isClass() { return kind == Kind.CLASS; }
    public boolean isReference() { return kind == Kind.CLASS; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Type)) return false;
        Type other = (Type) o;
        return kind == other.kind && Objects.equals(className, other.className);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, className);
    }

    @Override
    public String toString() {
        return kind == Kind.CLASS ? className : kind.name().toLowerCase();
    }
}
