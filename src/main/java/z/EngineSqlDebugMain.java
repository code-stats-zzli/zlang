package z;

import z.console.Repl;
import z.console.SqlEngine;
import z.console.SqlResult;
import z.engine.ZEngine;
import z.engine.api.LoadResult;
import z.lang.ZType;
import z.runtime.ZObject;
import z.store.ClassDef;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 源码引擎 + SQL 控制台调试启动类。
 *
 * <p>一条命令完成三件事：</p>
 * <ol>
 *   <li>用 {@link ZEngine} 加载并运行若干 .z 源码示例；</li>
 *   <li>把示例中的类注册到 SQL Catalog，使 sql 控制台能 SHOW/DESCRIBE/INSERT/SELECT/CALL；</li>
 *   <li>进入 SQL 控制台，或用 --sql / --file 非交互执行调试命令。</li>
 * </ol>
 *
 * <p>无参数直接运行默认示例：class_field.z、gc_stress.z、v2/main.z。</p>
 */
public final class EngineSqlDebugMain {
    private static final String[] DEFAULT_SOURCES = {
            "examples/v2/main.z",
            "examples/class_field.z",
            "examples/gc_stress.z"
    };

    private static final Pattern CLASS_PATTERN =
            Pattern.compile("\\b(?:public\\s+)?class\\s+([A-Za-z_$][\\w$]*)");

    private EngineSqlDebugMain() {}

    public static void main(String[] args) throws Exception {
        Options options = Options.parse(args);
        if (options.help) {
            printHelp();
            return;
        }

        Path root = findProjectRoot();
        System.out.println("=== Z 源码引擎 + SQL 调试控制台 | 项目根: " + root + " ===");

        List<Path> sources = resolveSources(root, options.sources);
        Map<String, String> classes = new LinkedHashMap<>();
        for (Path file : sources) {
            runSource(file, options.noRun, classes);
        }

        Path sqlDir = options.dir == null ? root.resolve(".zrun") : resolvePath(root, options.dir);
        SqlEngine sql = SqlEngine.open(sqlDir, System.out::println);
        System.out.println("\n--- [SQL Catalog] 注册源码示例中的类 ---");
        for (Map.Entry<String, String> entry : classes.entrySet()) {
            String command = "CREATE OR REPLACE CLASS " + entry.getKey()
                    + " FROM SOURCE \"" + sqlString(entry.getValue()) + "\";";
            SqlResult result = sql.sql(command);
            if (!result.ok()) {
                throw new IllegalStateException("注册类 " + entry.getKey() + " 失败:\n" + result.render());
            }
            System.out.println("[注册] " + entry.getKey());
        }

        if (!options.noSeed) {
            seedObjects(sql, classes.keySet());
        }
        sql.sql("CHECKPOINT;");

        System.out.println("\n--- [SQL 控制台] 就绪 ---");
        System.out.println("可直接输入: SHOW CLASSES; DESCRIBE CLASS Counter; SELECT OID, value FROM Counter; CALL @1.inc(); EXIT;");

        if (options.inlineSql != null) {
            executeInlineSql(sql, options.inlineSql);
            return;
        }
        if (options.sqlFile != null) {
            new Repl(sql).runFile(resolvePath(root, options.sqlFile));
            return;
        }
        new Repl(sql).run(Repl.stdin());
    }

    /** 执行 --sql 传入的一条或多条命令；按分号切分，忽略字符串/注释中的分号。 */
    private static void executeInlineSql(SqlEngine sql, String text) {
        for (String command : splitCommands(text)) {
            if (command.isEmpty()) continue;
            System.out.println(sql.sql(command).render());
        }
    }

    /** SQL 命令切分器：支持双引号字符串、单引号字符、行注释和块注释。 */
    private static List<String> splitCommands(String text) {
        List<String> commands = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inString = false;
        boolean inChar = false;
        boolean inLine = false;
        boolean inBlock = false;
        boolean escape = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inLine) {
                if (c == '\n') { inLine = false; current.append(' '); }
                continue;
            }
            if (inBlock) {
                if (c == '*' && i + 1 < text.length() && text.charAt(i + 1) == '/') {
                    inBlock = false;
                    i++;
                    current.append(' ');
                }
                continue;
            }
            if (escape) {
                current.append(c);
                escape = false;
                continue;
            }
            if (inString || inChar) {
                current.append(c);
                if (c == '\\') escape = true;
                else if (inString && c == '"') inString = false;
                else if (inChar && c == '\'') inChar = false;
                continue;
            }
            if (c == '/' && i + 1 < text.length()) {
                if (text.charAt(i + 1) == '/') { inLine = true; i++; current.append(' '); continue; }
                if (text.charAt(i + 1) == '*') { inBlock = true; i++; current.append(' '); continue; }
            }
            if (c == '"') { inString = true; current.append(c); continue; }
            if (c == '\'') { inChar = true; current.append(c); continue; }
            if (c == ';') {
                commands.add(current.toString().trim());
                current.setLength(0);
                continue;
            }
            current.append(c);
        }
        if (current.toString().trim().length() > 0) commands.add(current.toString().trim());
        return commands;
    }

    /** 加载单个源码文件、运行 main，并抽取其中的类源码交给 SQL Catalog。 */
    private static void runSource(Path file, boolean noRun, Map<String, String> classes)
            throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("源码文件不存在: " + file);
        }
        String source = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        System.out.println("\n--- [源码引擎] " + file.getFileName() + " ---");

        ZEngine engine = ZEngine.create();
        LoadResult loaded = engine.loadFile(file);
        System.out.println("[加载] " + loaded);
        if (!noRun) {
            engine.runMain();
            System.out.println("[运行] main() 完成");
        }
        System.out.println("[引擎] GC 次数=" + engine.gcCount()
                + ", 存活对象=" + engine.liveCount());

        for (Map.Entry<String, String> entry : extractClasses(source).entrySet()) {
            classes.put(entry.getKey(), entry.getValue());
        }
    }

    /** 从源码中按 class 声明抽取完整类块，供 SQL FROM SOURCE 使用。 */
    private static Map<String, String> extractClasses(String source) {
        Map<String, String> result = new LinkedHashMap<>();
        Matcher matcher = CLASS_PATTERN.matcher(source);
        while (matcher.find()) {
            int start = matcher.start();
            int brace = source.indexOf('{', matcher.end());
            if (brace < 0) continue;
            int end = matchingBrace(source, brace);
            if (end < 0) continue;
            result.put(matcher.group(1), source.substring(start, end + 1).trim());
        }
        return result;
    }

    /** 跳过字符串、字符和注释的括号配对，返回与 open 对应的右花括号下标。 */
    private static int matchingBrace(String s, int open) {
        int depth = 0;
        boolean inString = false;
        boolean inChar = false;
        boolean inLine = false;
        boolean inBlock = false;
        boolean escape = false;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inLine) {
                if (c == '\n') inLine = false;
                continue;
            }
            if (inBlock) {
                if (c == '*' && i + 1 < s.length() && s.charAt(i + 1) == '/') {
                    inBlock = false;
                    i++;
                }
                continue;
            }
            if (escape) {
                escape = false;
                continue;
            }
            if (inString || inChar) {
                if (c == '\\') escape = true;
                else if (inString && c == '"') inString = false;
                else if (inChar && c == '\'') inChar = false;
                continue;
            }
            if (c == '/' && i + 1 < s.length()) {
                if (s.charAt(i + 1) == '/') { inLine = true; i++; continue; }
                if (s.charAt(i + 1) == '*') { inBlock = true; i++; continue; }
            }
            if (c == '"') { inString = true; continue; }
            if (c == '\'') { inChar = true; continue; }
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    /** 每个类重置为一条默认值对象，方便用户马上 SELECT / CALL。 */
    private static void seedObjects(SqlEngine sql, Iterable<String> classNames) {
        System.out.println("\n--- [SQL 种子数据] 每个类初始化一条默认值对象 ---");
        for (String name : classNames) {
            for (ZObject old : new ArrayList<>(sql.store().ofClass(name))) {
                SqlResult deleted = sql.sql("DELETE FROM " + name + " WHERE OID = @" + old.oid + ";");
                if (!deleted.ok()) {
                    throw new IllegalStateException("清理旧对象失败: " + deleted.render());
                }
            }
            ClassDef def = sql.catalog().get(name);
            if (def == null) continue;
            StringBuilder cols = new StringBuilder();
            StringBuilder vals = new StringBuilder();
            for (int i = 0; i < def.fields.size(); i++) {
                ClassDef.FieldDef field = def.fields.get(i);
                if (i > 0) { cols.append(", "); vals.append(", "); }
                cols.append(field.name);
                vals.append(sqlLiteral(field.type, field.defaultValue));
            }
            String command = "INSERT INTO " + name + " (" + cols + ") VALUES (" + vals + ") RETURN OID;";
            SqlResult inserted = sql.sql(command);
            if (!inserted.ok()) {
                throw new IllegalStateException("种子对象创建失败: " + inserted.render());
            }
            System.out.println("[种子] " + name + " -> " + inserted.message);
        }
    }

    /** Java 值转 SQL 字面量。 */
    private static String sqlLiteral(ZType type, Object value) {
        if (value == null) return "NULL";
        switch (type.kind) {
            case BYTE:
            case SHORT:
            case INT:
                return String.valueOf(((Number) value).intValue());
            case LONG:
                return ((Number) value).longValue() + "L";
            case FLOAT:
                return ((Number) value).floatValue() + "f";
            case DOUBLE:
                return String.valueOf(((Number) value).doubleValue());
            case CHAR: {
                char c = (Character) value;
                if (c == '\n') return "'\\n'";
                if (c == '\t') return "'\\t'";
                if (c == '\'') return "'\\''";
                return "'" + c + "'";
            }
            case BOOLEAN:
                return ((Boolean) value) ? "TRUE" : "FALSE";
            default:
                return "NULL";
        }
    }

    /** Z 源码嵌入 SQL 字符串时的转义，匹配 SqlLexer 的转义规则。 */
    private static String sqlString(String source) {
        return source.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", "\\r")
                .replace("\n", "\\n")
                .replace("\t", "\\t");
    }

    private static List<Path> resolveSources(Path root, List<String> configured) {
        List<String> names = configured == null || configured.isEmpty()
                ? java.util.Arrays.asList(DEFAULT_SOURCES)
                : configured;
        List<Path> paths = new ArrayList<>();
        for (String name : names) paths.add(resolvePath(root, name));
        return paths;
    }

    /** 相对路径优先按当前目录解析，找不到时再按项目根解析。 */
    private static Path resolvePath(Path root, String value) {
        Path path = Paths.get(value);
        if (path.isAbsolute()) return path;
        Path fromCwd = path.toAbsolutePath();
        if (Files.exists(fromCwd)) return fromCwd;
        return root.resolve(value).toAbsolutePath();
    }

    private static Path findProjectRoot() {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (Path p = dir; p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("pom.xml"))
                    && Files.isDirectory(p.resolve("examples"))) {
                return p;
            }
        }
        return dir;
    }

    private static void printHelp() {
        System.out.println("EngineSqlDebugMain —— 源码引擎 + SQL 调试控制台");
        System.out.println("  无参数                    加载并运行默认 3 个示例，然后进入 SQL 控制台");
        System.out.println("  --src <path>              指定源码文件（可重复；默认 v2.main/class_field/gc_stress）");
        System.out.println("  --dir <path>              SQL 运行目录（默认 .zrun）");
        System.out.println("  --sql <sql>               启动后执行一条/多条 SQL 并退出");
        System.out.println("  --file <path>             启动后执行 SQL 文件并退出");
        System.out.println("  --no-run                  只加载源码，不执行 main()");
        System.out.println("  --no-seed                 不自动创建默认值对象");
        System.out.println("  --help                    显示帮助");
    }

    private static final class Options {
        boolean help;
        boolean noRun;
        boolean noSeed;
        String dir;
        String inlineSql;
        String sqlFile;
        final List<String> sources = new ArrayList<>();

        static Options parse(String[] args) {
            Options options = new Options();
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                switch (arg) {
                    case "--help":
                    case "-h":
                        options.help = true;
                        break;
                    case "--src":
                    case "-s":
                        options.sources.add(value(args, ++i, arg));
                        break;
                    case "--dir":
                        options.dir = value(args, ++i, arg);
                        break;
                    case "--sql":
                    case "-e":
                        options.inlineSql = value(args, ++i, arg);
                        break;
                    case "--file":
                    case "-f":
                        options.sqlFile = value(args, ++i, arg);
                        break;
                    case "--no-run":
                        options.noRun = true;
                        break;
                    case "--no-seed":
                        options.noSeed = true;
                        break;
                    default:
                        throw new IllegalArgumentException("未知参数: " + arg + "（使用 --help 查看用法）");
                }
            }
            return options;
        }

        private static String value(String[] args, int index, String option) {
            if (index >= args.length) throw new IllegalArgumentException(option + " 缺少参数");
            return args[index];
        }
    }
}
