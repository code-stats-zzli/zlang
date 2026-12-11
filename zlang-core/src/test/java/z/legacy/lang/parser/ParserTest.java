package z.legacy.lang.parser;

import org.junit.jupiter.api.Test;
import z.legacy.lang.ast.Expr;
import z.legacy.lang.ast.Program;
import z.legacy.lang.ast.Stmt;
import z.legacy.lang.lexer.Lexer;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class ParserTest {

    @Test
    void arithmeticPrecedenceIsEncodedInAst() {
        Program program = new Parser(new Lexer(
                "fn main() { var a: int = 1 + 2 * 3; print(a); }").tokenize()).parseProgram();

        assertEquals(1, program.functions.size());
        assertEquals("main", program.functions.get(0).name);
        List<Stmt> statements = program.functions.get(0).body.statements;
        assertEquals(2, statements.size());

        Stmt.VarDecl decl = assertInstanceOf(Stmt.VarDecl.class, statements.get(0));
        assertEquals("a", decl.name);
        Expr.Binary add = assertInstanceOf(Expr.Binary.class, decl.init);
        assertEquals("+", add.op);
        assertEquals(1, ((Expr.IntLit) add.left).value);
        Expr.Binary mul = assertInstanceOf(Expr.Binary.class, add.right);
        assertEquals("*", mul.op);
        assertEquals(2, ((Expr.IntLit) mul.left).value);
        assertEquals(3, ((Expr.IntLit) mul.right).value);

        assertInstanceOf(Stmt.PrintStmt.class, statements.get(1));
    }

    @Test
    void logicOperatorsFollowPrecedenceAndNewIsParsed() {
        Program program = new Parser(new Lexer(
                "class C { var n: int; }\n"
                        + "fn main() { var b: bool = true || false && false; var c: C = new C(); }"
        ).tokenize()).parseProgram();

        assertEquals(1, program.classes.size());
        assertEquals("C", program.classes.get(0).name);

        List<Stmt> statements = program.functions.get(0).body.statements;
        Stmt.VarDecl boolDecl = assertInstanceOf(Stmt.VarDecl.class, statements.get(0));
        Expr.Binary or = assertInstanceOf(Expr.Binary.class, boolDecl.init);
        assertEquals("||", or.op);
        assertEquals("&&", assertInstanceOf(Expr.Binary.class, or.right).op);

        Stmt.VarDecl refDecl = assertInstanceOf(Stmt.VarDecl.class, statements.get(1));
        assertEquals("C", assertInstanceOf(Expr.New.class, refDecl.init).className);
    }
}
