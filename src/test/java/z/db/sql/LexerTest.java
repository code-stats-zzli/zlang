package z.db.sql;

import z.db.sql.lexer.Lexer;
import z.db.sql.lexer.Token;
import z.db.sql.lexer.TokenType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static z.db.testutil.TestUtil.eq;
import static z.db.testutil.TestUtil.expectThrows;
import static z.db.testutil.TestUtil.run;
import static z.db.testutil.TestUtil.check;

/** 词法分析测试：逐 token 断言。 */
public final class LexerTest {
    public static void main(String[] args) {
        run("基础 SELECT 逐 token", () -> {
            List<Token> tokens = lex("SELECT * FROM user WHERE age > 26;");
            List<TokenType> expected = Arrays.asList(
                    TokenType.KEYWORD, TokenType.STAR, TokenType.KEYWORD, TokenType.IDENT,
                    TokenType.KEYWORD, TokenType.IDENT, TokenType.GT, TokenType.INT_LIT,
                    TokenType.SEMI, TokenType.EOF);
            eq(expected.size(), tokens.size(), "token 数量");
            for (int i = 0; i < expected.size(); i++) {
                eq(expected.get(i), tokens.get(i).type(), "第 " + i + " 个 token 类型");
            }
            eq("age", tokens.get(5).text(), "列名文本");
        });

        run("关键字大小写不敏感", () -> {
            List<Token> tokens = lex("select id from t");
            eq("SELECT", tokens.get(0).text(), "关键字规范化为大写");
            eq(TokenType.IDENT, tokens.get(1).type(), "id 是标识符");
        });

        run("字符串转义与注释", () -> {
            List<Token> tokens = lex("INSERT INTO t VALUES ('O''Brien') -- 注释\n;");
            eq(TokenType.STR_LIT, tokens.get(5).type(), "字符串 token");
            eq("O'Brien", tokens.get(5).text(), "'' 转义还原为单引号");
            eq(TokenType.SEMI, tokens.get(7).type(), "注释后的分号");
        });

        run("比较运算符全集", () -> {
            List<Token> tokens = lex("= <> != < > <= >=");
            eq(Arrays.asList(TokenType.EQ, TokenType.NE, TokenType.NE, TokenType.LT,
                    TokenType.GT, TokenType.LE, TokenType.GE),
                    tokens.subList(0, 7).stream().map(Token::type).collect(java.util.stream.Collectors.toList()),
                    "运算符类型序列");
        });

        run("非法字符报错", () -> expectThrows(
                z.db.common.ZdbException.class,
                () -> lex("@"), "未知字符应抛异常"));
    }

    private static List<Token> lex(String sql) {
        Lexer lexer = new Lexer(sql);
        List<Token> tokens = new ArrayList<>();
        Token token;
        do {
            token = lexer.next();
            tokens.add(token);
        } while (!token.is(TokenType.EOF) && tokens.size() < 200);
        check(tokens.get(tokens.size() - 1).is(TokenType.EOF), "必须以 EOF 结束");
        return tokens;
    }
}
