package z.db.cli;

import z.db.api.Database;
import z.db.api.ResultSet;
import z.db.api.Session;
import z.db.common.Row;
import z.db.common.ZdbException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 交互式命令行。支持 SQL、分号分隔的多语句以及少量元命令。 */
public final class Repl {
    private final Database database;
    private final Session session;
    private final BufferedReader reader;
    private final PrintStream out;

    public Repl(Database database, InputStream in, PrintStream out) {
        this.database = database;
        this.session = database.createSession();
        this.reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        this.out = out;
    }

    public void run() throws IOException {
        out.println("zdb 0.1.0 — in-memory SQL database");
        out.println("输入 SQL 以分号结尾；.help 查看元命令；exit 退出。");
        String line;
        while (true) {
            out.print("zdb> ");
            out.flush();
            line = reader.readLine();
            if (line == null) {
                out.println();
                break;
            }
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            if ("exit".equalsIgnoreCase(line) || "quit".equalsIgnoreCase(line)) {
                break;
            }
            try {
                executeLine(line);
            } catch (ZdbException e) {
                out.println("ERROR: " + e.getMessage());
            }
        }
        session.close();
        out.println("bye.");
    }

    private void executeLine(String line) {
        if (line.startsWith(".")) {
            executeMetaCommand(line);
            return;
        }
        List<ResultSet> results = session.executeAll(line);
        for (ResultSet result : results) {
            printResult(result, out);
        }
    }

    private void executeMetaCommand(String line) {
        String[] parts = line.split("\\s+");
        switch (parts[0].toLowerCase()) {
            case ".help":
                out.println(".help            显示帮助");
                out.println(".tables          列出所有表");
                out.println(".schema <table>  显示表结构");
                out.println(".version         显示版本");
                out.println("exit / quit      退出");
                break;
            case ".tables":
                for (String table : database.engine().catalog().listTables()) {
                    out.println(table);
                }
                break;
            case ".schema":
                if (parts.length < 2) {
                    out.println("用法: .schema <table>");
                } else {
                    out.println(database.engine().catalog().getTable(parts[1]).schema());
                }
                break;
            case ".version":
                out.println("zdb 0.1.0");
                break;
            default:
                out.println("未知元命令: " + parts[0]);
        }
    }

    /** 以 ASCII 表格打印一个 ResultSet。 */
    public static void printResult(ResultSet result, PrintStream out) {
        int updateCount = result.getUpdateCount();
        if (updateCount >= 0) {
            out.println("OK, " + updateCount + " row(s) affected.");
            return;
        }
        List<String> header = result.columnNames();
        if (header.isEmpty()) {
            out.println("(no result)");
            return;
        }
        List<List<String>> cells = new ArrayList<>();
        for (Row row : result.rows()) {
            List<String> line = new ArrayList<>();
            for (int i = 0; i < header.size(); i++) {
                Object value = row.get(i);
                line.add(value == null ? "NULL" : String.valueOf(value));
            }
            cells.add(line);
        }
        int[] widths = new int[header.size()];
        for (int i = 0; i < widths.length; i++) {
            widths[i] = header.get(i).length();
        }
        for (List<String> line : cells) {
            for (int i = 0; i < widths.length; i++) {
                widths[i] = Math.max(widths[i], line.get(i).length());
            }
        }
        out.println(border(widths));
        out.println(format(header, widths));
        out.println(border(widths));
        for (List<String> line : cells) {
            out.println(format(line, widths));
        }
        out.println(border(widths));
        out.println("(" + cells.size() + " row(s))");
    }

    private static String border(int[] widths) {
        StringBuilder sb = new StringBuilder("+");
        for (int width : widths) {
            sb.append(repeat('-', width + 2)).append('+');
        }
        return sb.toString();
    }

    private static String format(List<String> values, int[] widths) {
        StringBuilder sb = new StringBuilder("|");
        for (int i = 0; i < widths.length; i++) {
            String text = values.get(i);
            sb.append(' ').append(text);
            sb.append(repeat(' ', widths[i] - text.length())).append(" |");
        }
        return sb.toString();
    }

    private static String repeat(char c, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            sb.append(c);
        }
        return sb.toString();
    }
}
