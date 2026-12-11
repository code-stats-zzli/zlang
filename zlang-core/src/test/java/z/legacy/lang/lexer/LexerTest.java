package z.legacy.lang.lexer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LexerTest {

    @Test
    void tokenizesDeclarationsExpressionsAndComments() {
        String source = "var a: int = 1 + 2 * 3; // 行注释\nprint(a);";
        List<Token> tokens = new Lexer(source).tokenize();

        TokenType[] expected = {
                TokenType.VAR, TokenType.IDENT, TokenType.COLON, TokenType.INT,
                TokenType.ASSIGN, TokenType.INT_LIT, TokenType.PLUS,
                TokenType.INT_LIT, TokenType.STAR, TokenType.INT_LIT, TokenType.SEMI,
                TokenType.PRINT, TokenType.LPAREN, TokenType.IDENT,
                TokenType.RPAREN, TokenType.SEMI, TokenType.EOF
        };
        assertEquals(expected.length, tokens.size());
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], tokens.get(i).type, "token[" + i + "]");
        }
        assertEquals("a", tokens.get(1).text);
        assertEquals(1, tokens.get(5).intValue);
        assertEquals(2, tokens.get(11).line);
        assertEquals(1, tokens.get(11).col);
    }

    @Test
    void skipsBlockCommentsAndTracksPosition() {
        List<Token> tokens = new Lexer("/* first\n second */ fn main() {}").tokenize();
        assertEquals(TokenType.FN, tokens.get(0).type);
        assertEquals(2, tokens.get(0).line);
        assertEquals(12, tokens.get(0).col);
        assertEquals(TokenType.EOF, tokens.get(tokens.size() - 1).type);
    }
}
