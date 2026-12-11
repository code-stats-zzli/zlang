package z.db.data.engine;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import z.db.data.sql.SqlStatements;

/** SQL 控制台：逐行读命令，支持 --file 批处理；多行命令以分号结束累积。 */
public final class Repl {
    private final SqlEngine engine;

    public Repl(SqlEngine engine) {
        this.engine = engine;
    }

    public void run(BufferedReader reader) throws IOException {
        System.out.println("Z2 SQL Console. 输入命令，EXIT 退出。");
        StringBuilder buffer = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) continue;
            buffer.append(trimmed).append('\n');
            if (!SqlStatements.isComplete(buffer.toString())) continue;
            String batch = buffer.toString();
            buffer.setLength(0);
            for (String command : SqlStatements.split(batch)) {
                if (command.equalsIgnoreCase("EXIT")) {
                    System.out.println(engine.sql(command).render());
                    return;
                }
                System.out.println(engine.sql(command).render());
            }
        }
    }

    public void runFile(Path file) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        List<String> commands = SqlStatements.split(text);
        for (String command : commands) {
            System.out.println("> " + command);
            System.out.println(engine.sql(command).render());
        }
    }

    public static BufferedReader stdin() {
        return new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
    }
}