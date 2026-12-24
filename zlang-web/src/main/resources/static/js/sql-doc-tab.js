(function () {
  'use strict';

  var App = window.ZApp;
  var activeCategory = 'all';

  // 控制台状态：关键字固定，类/字段/方法/对象数据随运行态 status 实时刷新
  var SQL_KEYWORDS = [
    'SELECT', 'FROM', 'WHERE', 'INSERT', 'INTO', 'VALUES', 'RETURN', 'OID',
    'UPDATE', 'SET', 'DELETE', 'CREATE', 'OR', 'REPLACE', 'CLASS', 'ALTER',
    'ADD', 'FIELD', 'MODIFY', 'DROP', 'METHOD', 'AS', 'SOURCE', 'CALL', 'RUN',
    'DESCRIBE', 'SHOW', 'CLASSES', 'COMMANDS', 'STATUS', 'BEGIN', 'COMMIT',
    'ROLLBACK', 'CHECKPOINT', 'EXIT', 'DEFAULT', 'TRUE', 'FALSE', 'NULL',
    'AND', 'IS', 'NOT', 'COUNT', 'PRINT'
  ];
  var hintData = { classes: [], fields: [], methods: [], objects: [] };
  var currentHints = [];
  var hintIndex = -1;
  var hintSelected = false;

  /**
   * 这里只收录当前 SqlParser / SqlEngine 真正实现的命令。
   * 设计稿中的 ORDER BY、LIMIT、CASCADE、USING、CALL Class.method(...) 尚未实现，
   * 不在手册里伪装成可用语法。
   */
  var CATEGORIES = [
    {
      id: 'ddl', name: 'DDL · 类定义', items: [
        {
          id: 'create-class', title: 'CREATE CLASS',
          syntax: 'CREATE [OR REPLACE] CLASS <类名> (<字段> <类型> [DEFAULT <字面量>], ...);',
          example: 'CREATE OR REPLACE CLASS DocCounter (value int DEFAULT 0, step int DEFAULT 1);\n'
            + 'INSERT INTO DocCounter (value, step) VALUES (10, 2) RETURN OID;\n'
            + 'SELECT OID, value, step FROM DocCounter;',
          desc: '创建类（schema 本身也是数据）。类型支持 byte/short/int/long/float/double/char/boolean 或类名引用；OR REPLACE 覆盖定义并把版本 +1。',
          note: '类已存在且不带 OR REPLACE 时会报错。'
        },
        {
          id: 'create-from-source', title: 'CREATE OR REPLACE CLASS ... FROM SOURCE',
          syntax: 'CREATE OR REPLACE CLASS <类名> FROM SOURCE $$<完整 class 源码>$$;',
          example: 'CREATE OR REPLACE CLASS DocTick FROM SOURCE $$public class DocTick {\n'
            + '  private int tick = 0;\n'
            + '  public DocTick(int tick) { this.tick = tick; }\n'
            + '  public int step() { this.tick = this.tick + 1; return this.tick; }\n'
            + '}$$;\n'
            + 'INSERT INTO DocTick (tick) VALUES (0) RETURN OID;\n'
            + 'CALL @1.step();\n'
            + 'SELECT OID, tick FROM DocTick;',
          desc: '从 Java 风格 class 源码创建/热替换类，字段、构造器参数、方法体都会进入运行态 Catalog，下次 CALL/RUN 立即使用新版本。',
          note: '$$...$$ 内是完整类定义；CALL 的 @1 请按实际 OID 调整。'
        },
        {
          id: 'alter-add-field', title: 'ALTER CLASS ... ADD FIELD',
          syntax: 'ALTER CLASS <类名> ADD FIELD <字段> <类型> [DEFAULT <字面量>];',
          example: 'CREATE OR REPLACE CLASS DocNote (n int DEFAULT 0);\n'
            + 'INSERT INTO DocNote (n) VALUES (1);\n'
            + 'ALTER CLASS DocNote ADD FIELD level int DEFAULT 0;\n'
            + 'UPDATE DocNote SET level = 7;\n'
            + 'SELECT OID, n, level FROM DocNote;',
          desc: '运行中给类加字段；已有实例自动填默认值，类版本 +1。'
        },
        {
          id: 'alter-modify-field', title: 'ALTER CLASS ... MODIFY FIELD',
          syntax: 'ALTER CLASS <类名> MODIFY FIELD <字段> FROM <旧类型> TO <新类型>;',
          example: 'CREATE OR REPLACE CLASS DocScale (v int DEFAULT 3);\n'
            + 'INSERT INTO DocScale (v) VALUES (9);\n'
            + 'ALTER CLASS DocScale MODIFY FIELD v FROM int TO long;\n'
            + 'SELECT OID, v FROM DocScale;',
          desc: '迁移字段类型并转换已有实例的值；FROM 后的旧类型只做语法占位，实际以当前 schema 为准。',
          note: '转换失败时整条命令回滚，旧 schema 保留。'
        },
        {
          id: 'alter-drop-field', title: 'ALTER CLASS ... DROP FIELD',
          syntax: 'ALTER CLASS <类名> DROP FIELD <字段>;',
          example: 'CREATE OR REPLACE CLASS DocTemp (a int DEFAULT 1, b int DEFAULT 2);\n'
            + 'INSERT INTO DocTemp (a, b) VALUES (3, 4);\n'
            + 'ALTER CLASS DocTemp DROP FIELD b;\n'
            + 'SELECT OID, a FROM DocTemp;',
          desc: '删除字段并重排槽位，已有实例的该字段值一并移除。'
        },
        {
          id: 'alter-add-method', title: 'ALTER CLASS ... ADD METHOD',
          syntax: 'ALTER CLASS <类名> ADD METHOD <方法名> AS $$<完整方法源码>$$;',
          example: 'CREATE OR REPLACE CLASS DocCalc (n int DEFAULT 4);\n'
            + 'ALTER CLASS DocCalc ADD METHOD twice AS $$public int twice() { return this.n * 2; }$$;\n'
            + 'INSERT INTO DocCalc (n) VALUES (6);\n'
            + 'RUN CLASS DocCalc CALL twice;',
          desc: '运行中给类加方法。方法体按完整 Java 风格方法源码校验，可用 this.<字段> 与已有方法。'
        },
        {
          id: 'alter-drop-method', title: 'ALTER CLASS ... DROP METHOD',
          syntax: 'ALTER CLASS <类名> DROP METHOD <方法名>;',
          example: 'CREATE OR REPLACE CLASS DocStep FROM SOURCE $$public class DocStep {\n'
            + '  private int n;\n'
            + '  public DocStep(int n) { this.n = n; }\n'
            + '  public int get() { return this.n; }\n'
            + '}$$;\n'
            + 'ALTER CLASS DocStep DROP METHOD get;\n'
            + 'DESCRIBE CLASS DocStep;',
          desc: '删除类中的一个方法，下次调用该名字会报「没有方法」。'
        },
        {
          id: 'drop-class', title: 'DROP CLASS',
          syntax: 'DROP CLASS <类名>;',
          example: 'CREATE OR REPLACE CLASS DocGone (n int DEFAULT 0);\n'
            + 'INSERT INTO DocGone (n) VALUES (1);\n'
            + 'DELETE FROM DocGone;\n'
            + 'DROP CLASS DocGone;\n'
            + 'SHOW CLASSES;',
          desc: '删除类及其对象定义；如果其他对象还引用该类，命令会被拒绝。',
          note: '设计稿里的 DROP CLASS ... CASCADE 尚未实现。'
        }
      ]
    },
    {
      id: 'dml', name: 'DML · 对象数据', items: [
        {
          id: 'insert', title: 'INSERT INTO',
          syntax: 'INSERT INTO <类名> (<字段>, ...) VALUES (<字面量>, ...) [RETURN OID];',
          example: 'CREATE OR REPLACE CLASS DocUser (name char DEFAULT 65, age int DEFAULT 0);\n'
            + 'INSERT INTO DocUser (name, age) VALUES (65, 18) RETURN OID;\n'
            + 'SELECT OID, name, age FROM DocUser;',
          desc: '创建对象实例。未给出的列使用字段默认值；RETURN OID 让结果直接返回新对象编号。',
          note: 'char 字段这里用字符码字面量（65 = A）；对象引用字段可直接写 @oid。'
        },
        {
          id: 'select', title: 'SELECT',
          syntax: 'SELECT * | <字段>, OID FROM <类名> [WHERE <条件>];',
          example: 'CREATE OR REPLACE CLASS DocBook (title char DEFAULT 65, price int DEFAULT 0);\n'
            + 'INSERT INTO DocBook (title, price) VALUES (65, 30);\n'
            + 'INSERT INTO DocBook (title, price) VALUES (66, 50);\n'
            + 'SELECT * FROM DocBook;\n'
            + 'SELECT OID, price FROM DocBook WHERE price >= 50;',
          desc: '查询对象行，OID 是保留列名；* 展开 OID 与全部字段。',
          note: 'WHERE 支持比较、IS NULL、AND/OR；ORDER BY / LIMIT 尚未实现。'
        },
        {
          id: 'update', title: 'UPDATE',
          syntax: 'UPDATE <类名> SET <字段> = <字面量>, ... [WHERE <条件>];',
          example: 'CREATE OR REPLACE CLASS DocTask (done boolean DEFAULT false, score int DEFAULT 0);\n'
            + 'INSERT INTO DocTask (done, score) VALUES (false, 1);\n'
            + 'UPDATE DocTask SET done = true, score = 9 WHERE OID = @1;\n'
            + 'SELECT OID, done, score FROM DocTask;',
          desc: '批量修改对象字段，返回 UPDATED <数量>；不带 WHERE 时修改该类全部实例。',
          note: 'SET 右侧当前只接受字面量，不支持字段间表达式（如 score = score + 1）。'
        },
        {
          id: 'delete', title: 'DELETE FROM',
          syntax: 'DELETE FROM <类名> [WHERE <条件>];',
          example: 'CREATE OR REPLACE CLASS DocTrash (n int DEFAULT 0);\n'
            + 'INSERT INTO DocTrash (n) VALUES (1);\n'
            + 'INSERT INTO DocTrash (n) VALUES (2);\n'
            + 'SELECT OID, n FROM DocTrash;\n'
            + 'DELETE FROM DocTrash WHERE OID = @1;\n'
            + 'SELECT OID, n FROM DocTrash;',
          desc: '删除对象实例，返回 DELETED <数量>；不带 WHERE 时清空该类全部实例。',
          note: '对象不存在不会报错，只返回 DELETED 0；CALL 不存在的 OID 才会报错。'
        },
        {
          id: 'where', title: 'WHERE 条件',
          syntax: '<字段|OID> = | != | < | <= | > | >= <字面量|@oid> | <字段> IS [NOT] NULL | AND / OR 组合',
          example: 'CREATE OR REPLACE CLASS DocRange (n int DEFAULT 0);\n'
            + 'INSERT INTO DocRange (n) VALUES (1);\n'
            + 'INSERT INTO DocRange (n) VALUES (3);\n'
            + 'INSERT INTO DocRange (n) VALUES (5);\n'
            + 'SELECT OID, n FROM DocRange WHERE n >= 3 AND n <= 5;\n'
            + 'SELECT OID, n FROM DocRange WHERE OID = @1;',
          desc: 'SELECT / UPDATE / DELETE 共用的行过滤条件，比较符两侧可以是字段、OID、数字、字符串、字符、true/false/null 或 @oid。'
        }
      ]
    },
    {
      id: 'exec', name: '执行 · CALL / RUN', items: [
        {
          id: 'call', title: 'CALL',
          syntax: 'CALL @<oid>.<方法名>(<字面量>, ...);',
          example: 'CREATE OR REPLACE CLASS DocAdder FROM SOURCE $$public class DocAdder {\n'
            + '  private int n;\n'
            + '  public DocAdder(int n) { this.n = n; }\n'
            + '  public int add(int d) { this.n = this.n + d; return this.n; }\n'
            + '}$$;\n'
            + 'INSERT INTO DocAdder (n) VALUES (10) RETURN OID;\n'
            + 'CALL @1.add(5);\n'
            + 'SELECT OID, n FROM DocAdder;',
          desc: '调用指定对象的方法，复用当前 Catalog 渲染出的 Z 程序真实执行，方法对字段的修改会保留。',
          note: 'OID 不存在时返回「对象不存在」错误；这是变更命令，会写入 WAL。'
        },
        {
          id: 'run-source', title: 'RUN SOURCE',
          syntax: 'RUN SOURCE $$<完整 Z 程序>$$;',
          example: 'RUN SOURCE $$public static void main() {\n'
            + '  print(6 * 7);\n'
            + '}$$;',
          desc: '解析、类型检查并执行一段完整 Z 程序，必须有 static void main()，输出与返回值进入 SQL 结果。'
        },
        {
          id: 'run-class', title: 'RUN CLASS',
          syntax: 'RUN CLASS <类名> [CALL <方法名>(<字面量>, ...)];',
          example: 'CREATE OR REPLACE CLASS DocRunner FROM SOURCE $$public class DocRunner {\n'
            + '  private int n;\n'
            + '  public DocRunner(int n) { this.n = n; }\n'
            + '  public int next() { this.n = this.n + 1; return this.n; }\n'
            + '}$$;\n'
            + 'INSERT INTO DocRunner (n) VALUES (1);\n'
            + 'INSERT INTO DocRunner (n) VALUES (10);\n'
            + 'RUN CLASS DocRunner CALL next;\n'
            + 'SELECT OID, n FROM DocRunner;',
          desc: '对类的全部实例依次执行方法；不带 CALL 时运行第一个方法。每个实例一行 OK/ERROR。',
          note: '没有实例时先 INSERT；只有字段没有方法的类无法 RUN。'
        }
      ]
    },
    {
      id: 'inspect', name: '观测 · DESCRIBE / SHOW', items: [
        {
          id: 'describe-class', title: 'DESCRIBE CLASS',
          syntax: 'DESCRIBE CLASS <类名>;',
          example: 'CREATE OR REPLACE CLASS DocShape (w int DEFAULT 1, h int DEFAULT 2);\n'
            + 'DESCRIBE CLASS DocShape;',
          desc: '查看类的版本、字段名/类型/槽位/默认值、方法签名与实例数。'
        },
        {
          id: 'show-classes', title: 'SHOW CLASSES',
          syntax: 'SHOW CLASSES;',
          example: 'CREATE OR REPLACE CLASS DocA (n int DEFAULT 0);\n'
            + 'CREATE OR REPLACE CLASS DocB (n int DEFAULT 0);\n'
            + 'SHOW CLASSES;',
          desc: '列出当前 Catalog 的类名、版本、字段数与方法数。'
        },
        {
          id: 'show-commands', title: 'SHOW COMMANDS',
          syntax: 'SHOW COMMANDS;',
          example: 'CREATE OR REPLACE CLASS DocLog (n int DEFAULT 0);\n'
            + 'INSERT INTO DocLog (n) VALUES (1);\n'
            + 'SHOW COMMANDS;',
          desc: '列出 WAL 中已持久化的变更命令（seq / schemaVersion / normalized）。',
          note: '返回的是命令历史，不是 SQL 帮助文本。'
        },
        {
          id: 'show-status', title: 'SHOW STATUS',
          syntax: 'SHOW STATUS;',
          example: 'CREATE OR REPLACE CLASS DocStatus (n int DEFAULT 0);\n'
            + 'SHOW STATUS;',
          desc: '查看运行目录、类数、对象数、日志序号与事务状态。'
        }
      ]
    },
    {
      id: 'txn', name: '事务与持久化', items: [
        {
          id: 'begin-commit', title: 'BEGIN / COMMIT',
          syntax: 'BEGIN; <变更命令...> COMMIT;',
          example: 'CREATE OR REPLACE CLASS DocTx (n int DEFAULT 0);\n'
            + 'BEGIN;\n'
            + 'INSERT INTO DocTx (n) VALUES (1);\n'
            + 'INSERT INTO DocTx (n) VALUES (2);\n'
            + 'COMMIT;\n'
            + 'SELECT OID, n FROM DocTx;',
          desc: 'BEGIN 后在事务副本上执行变更，COMMIT 成功才写 WAL 并发布新版本。'
        },
        {
          id: 'rollback', title: 'ROLLBACK',
          syntax: 'BEGIN; <变更命令...> ROLLBACK;',
          example: 'CREATE OR REPLACE CLASS DocRollback (n int DEFAULT 0);\n'
            + 'BEGIN;\n'
            + 'INSERT INTO DocRollback (n) VALUES (1);\n'
            + 'ROLLBACK;\n'
            + 'SELECT OID, n FROM DocRollback;',
          desc: '丢弃事务副本中的全部变更， catalog 与对象库回到 BEGIN 之前。'
        },
        {
          id: 'checkpoint', title: 'CHECKPOINT',
          syntax: 'CHECKPOINT;',
          example: 'CREATE OR REPLACE CLASS DocSnap (n int DEFAULT 0);\n'
            + 'INSERT INTO DocSnap (n) VALUES (1);\n'
            + 'CHECKPOINT;\n'
            + 'SHOW STATUS;',
          desc: '把当前 catalog 与对象库写成快照，之后重启从快照 + 增量 WAL 恢复。'
        },
        {
          id: 'exit', title: 'EXIT',
          syntax: 'EXIT;',
          example: 'SHOW CLASSES;\nEXIT;',
          desc: '结束当前命令序列。在 Web SQL 面板中只返回 OK，不会断开会话或页面。'
        }
      ]
    }
  ];

  /**
   * 多步交互剧本：每一步是一条真实的 Z 语句或 SQL 命令，逐条走 /api/shell。
   * @LAST 是占位符，运行时由前一条 INSERT ... RETURN OID 返回的实际 OID 替换。
   */
  var SHELL_SCENARIOS = [
    {
      id: 'z-vars', title: 'Z 变量与表达式',
      desc: '体验变量跨输入保留、裸变量/表达式回显，历史语句不重放。',
      steps: [
        'int x = 10;',
        'x',
        'x = x + 5;',
        'x;',
        'x * 2;'
      ]
    },
    {
      id: 'sql-z-bridge', title: 'SQL 建类 ↔ Z 对象',
      desc: 'SQL 建类后 Z 直接 new，Z 对象立刻能被 SQL SELECT 查询。',
      steps: [
        'CREATE OR REPLACE CLASS ScCounter (value int DEFAULT 0);',
        'int x = 15;',
        'ScCounter c = new ScCounter(x);',
        'c.value;',
        'SELECT OID, value FROM ScCounter;'
      ]
    },
    {
      id: 'hot-method', title: '运行中加方法',
      desc: 'ALTER CLASS ADD METHOD 热更新类，Z 侧直接调用新方法。',
      steps: [
        'CREATE OR REPLACE CLASS ScCounter (value int DEFAULT 0);',
        'ALTER CLASS ScCounter ADD METHOD inc AS $$public int inc() { this.value = this.value + 1; return this.value; }$$;',
        'ScCounter c = new ScCounter(10);',
        'c.inc();',
        'SELECT OID, value FROM ScCounter;'
      ]
    },
    {
      id: 'oid-bind', title: '@OID 操作 SQL 对象',
      desc: '用 INSERT 返回的实际 OID 绑定对象，Z 直接调用其方法并改字段。',
      steps: [
        'CREATE OR REPLACE CLASS ScCounter (value int DEFAULT 0);',
        'ALTER CLASS ScCounter ADD METHOD inc AS $$public int inc() { this.value = this.value + 1; return this.value; }$$;',
        'INSERT INTO ScCounter (value) VALUES (20) RETURN OID;',
        '@LAST.inc();',
        '@LAST.value;',
        'SELECT OID, value FROM ScCounter;'
      ]
    },
    {
      id: 'tx-rollback', title: '事务与回滚',
      desc: 'BEGIN 后插入再 ROLLBACK，查询确认事务内对象未落库。',
      steps: [
        'CREATE OR REPLACE CLASS ScTick (tick int DEFAULT 0);',
        'INSERT INTO ScTick (tick) VALUES (1);',
        'BEGIN;',
        'INSERT INTO ScTick (tick) VALUES (99);',
        'ROLLBACK;',
        'SELECT OID, tick FROM ScTick;'
      ]
    },
    {
      id: 'from-source', title: '源码建类 + CALL',
      desc: '从完整 class 源码热建类，INSERT 后按实际 OID CALL 方法。',
      steps: [
        'CREATE OR REPLACE CLASS ScTick FROM SOURCE $$public class ScTick { private int tick = 0; public ScTick(int tick) { this.tick = tick; } public int step() { this.tick = this.tick + 1; return this.tick; } }$$;',
        'INSERT INTO ScTick (tick) VALUES (5) RETURN OID;',
        'CALL @LAST.step();',
        'SELECT OID, tick FROM ScTick;'
      ]
    }
  ];

  var ALL_COMMANDS = [];
  CATEGORIES.forEach(function (cat) {
    cat.items.forEach(function (item) { ALL_COMMANDS.push(item); });
  });

  App.register('sqlDoc', {
    init: function () {
      renderCategories();
      renderList('all');
      var copyAll = App.$('sqlDocCopyAllBtn');
      if (copyAll) {
        copyAll.onclick = function () {
          copy(copyAll, ALL_COMMANDS.map(function (item) { return item.example; }).join('\n\n'),
            '已复制全部示例');
        };
      }
      renderScenarios();
      bindConsole();
      bindSplitter();
      updateHintCount();
      App.on('status', collectStatusHints);
    }
  });

  function renderCategories() {
    var host = App.$('sqlDocCats');
    if (!host) return;
    host.innerHTML = '';
    host.appendChild(makeCatButton('all', '全部（' + ALL_COMMANDS.length + '）'));
    CATEGORIES.forEach(function (cat) {
      host.appendChild(makeCatButton(cat.id, cat.name + '（' + cat.items.length + '）'));
    });
  }

  function makeCatButton(id, label) {
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'doc-cat' + (id === activeCategory ? ' active' : '');
    btn.textContent = label;
    btn.onclick = function () {
      activeCategory = id;
      renderCategories();
      renderList(id);
    };
    return btn;
  }

  function renderList(categoryId) {
    var host = App.$('sqlDocList');
    var summary = App.$('sqlDocSummary');
    if (!host) return;
    var items = categoryId === 'all' ? ALL_COMMANDS : commandsOf(categoryId);
    if (summary) summary.textContent = '命令 ' + items.length + ' 条 · 分类 ' + CATEGORIES.length + ' 个';
    host.innerHTML = '';
    if (!items.length) {
      var empty = document.createElement('div');
      empty.className = 'muted empty';
      empty.textContent = '没有匹配的命令';
      host.appendChild(empty);
      return;
    }
    items.forEach(function (item) { host.appendChild(makeCard(item, categoryId)); });
  }

  function commandsOf(categoryId) {
    for (var i = 0; i < CATEGORIES.length; i++) {
      if (CATEGORIES[i].id === categoryId) return CATEGORIES[i].items;
    }
    return [];
  }

  function makeCard(item, categoryId) {
    var cat = categoryId === 'all' ? categoryOf(item.id) : categoryById(categoryId);
    var card = document.createElement('div');
    card.className = 'doc-card';

    var head = document.createElement('div');
    head.className = 'doc-card-head';
    var title = document.createElement('span');
    title.className = 'doc-title';
    title.textContent = item.title;
    head.appendChild(title);
    var tag = document.createElement('span');
    tag.className = 'doc-tag';
    tag.textContent = cat ? cat.name : 'SQL';
    head.appendChild(tag);
    card.appendChild(head);

    var syntax = document.createElement('pre');
    syntax.className = 'doc-syntax';
    syntax.title = '点击复制语法';
    syntax.textContent = item.syntax;
    syntax.onclick = function () { copy(syntax, item.syntax, '已复制语法'); };
    card.appendChild(syntax);

    var desc = document.createElement('div');
    desc.className = 'doc-desc';
    desc.textContent = item.desc;
    card.appendChild(desc);

    if (item.note) {
      var note = document.createElement('div');
      note.className = 'doc-note';
      note.textContent = '注意：' + item.note;
      card.appendChild(note);
    }

    var label = document.createElement('div');
    label.className = 'doc-tag';
    label.textContent = '完整示例（可整段复制到 SQL 执行）';
    card.appendChild(label);

    var example = document.createElement('pre');
    example.className = 'doc-example';
    example.title = '点击复制完整示例';
    example.textContent = item.example;
    example.onclick = function () { copy(example, item.example, '已复制示例'); };
    card.appendChild(example);

    var actions = document.createElement('div');
    actions.className = 'doc-actions';
    actions.appendChild(makeCopyButton('复制语法', item.syntax, '已复制语法'));
    actions.appendChild(makeCopyButton('复制示例', item.example, '已复制示例'));
    actions.appendChild(makeCopyButton('填入 SQL 执行', item.example, '已填入 SQL 执行', true));
    actions.appendChild(makeConsoleButton(item.syntax));
    card.appendChild(actions);
    return card;
  }

  function makeCopyButton(label, text, message, fillEditor) {
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'btn ghost mini';
    btn.textContent = label;
    btn.onclick = function () {
      if (fillEditor) {
        var editor = App.$('runtimeSqlCode');
        if (editor) editor.value = text;
        flash(btn, message);
        return;
      }
      copy(btn, text, message);
    };
    return btn;
  }

  function copy(anchor, text, message) {
    App.copyText(text, function (ok) { flash(anchor, ok ? message : '复制失败'); });
  }

  function flash(anchor, message) {
    var old = anchor.textContent;
    anchor.textContent = message;
    setTimeout(function () { anchor.textContent = old; }, 1200);
  }

  function categoryOf(itemId) {
    for (var i = 0; i < CATEGORIES.length; i++) {
      if (CATEGORIES[i].items.some(function (item) { return item.id === itemId; })) return CATEGORIES[i];
    }
    return null;
  }

  function categoryById(id) {
    for (var i = 0; i < CATEGORIES.length; i++) {
      if (CATEGORIES[i].id === id) return CATEGORIES[i];
    }
    return null;
  }

  function makeConsoleButton(text) {
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'btn ghost mini';
    btn.textContent = '填入控制台';
    btn.onclick = function () {
      var input = App.$('sqlConsoleInput');
      if (input) input.value = text;
      flash(btn, '已填入控制台');
    };
    return btn;
  }

  // ---------- 左侧控制台：单条执行 / help / 提示补全 ----------
  function bindConsole() {
    var input = App.$('sqlConsoleInput');
    if (!input) return;
    input.addEventListener('input', refreshHints);
    input.addEventListener('keydown', function (e) {
      var key = e.key;
      if (key === 'Escape') { hideHints(); return; }
      if (key === 'ArrowDown' && currentHints.length) {
        e.preventDefault();
        hintSelected = true;
        hintIndex = (hintIndex + 1) % currentHints.length;
        renderHints();
        return;
      }
      if (key === 'ArrowUp' && currentHints.length) {
        e.preventDefault();
        hintSelected = true;
        hintIndex = (hintIndex - 1 + currentHints.length) % currentHints.length;
        renderHints();
        return;
      }
      if (key === 'Tab' && currentHints.length && hintIndex >= 0) {
        e.preventDefault();
        applyHint(hintIndex);
        return;
      }
      if (key === 'Enter') {
        e.preventDefault();
        if (!e.ctrlKey && hintSelected && currentHints.length && hintIndex >= 0) {
          applyHint(hintIndex);
        } else {
          executeConsole();
        }
      }
    });

    var run = App.$('sqlConsoleRunBtn');
    if (run) run.onclick = executeConsole;
    var help = App.$('sqlConsoleHelpBtn');
    if (help) help.onclick = function () { consoleCommand('help'); };
    var clear = App.$('sqlConsoleClearBtn');
    if (clear) clear.onclick = function () {
      var out = App.$('sqlConsoleOutput');
      if (out) out.innerHTML = '';
    };
  }

  /** 从运行态 status 收集真实的类、字段、方法、对象数据作为提示词。 */
  function collectStatusHints(status) {
    var sql = status && status.sqlEngine ? status.sqlEngine : {};
    var classes = Array.isArray(sql.classes) ? sql.classes : [];
    var next = { classes: [], fields: [], methods: [], objects: [] };
    classes.forEach(function (c) {
      if (!c || !c.name) return;
      next.classes.push({ value: c.name, kind: '类', detail: 'v' + (c.version || 0) + ' · ' + (c.instances || 0) + ' 实例' });
      (c.fields || []).forEach(function (f) {
        if (f && f.name) next.fields.push({ value: f.name, kind: '字段', detail: (f.type || '?') + ' · ' + c.name });
      });
      (c.methods || []).forEach(function (m) {
        if (m && m.name) next.methods.push({ value: m.name, kind: '方法', detail: (m.descriptor || '') + ' · ' + c.name });
      });
      (c.objects || []).forEach(function (o) {
        var oid = o && (o.oid != null ? o.oid : o.id);
        if (oid != null) next.objects.push({ value: '@' + String(oid).replace(/^@/, ''), kind: '数据', detail: c.name });
      });
    });
    hintData = next;
    updateHintCount();
    refreshHints();
  }

  function updateHintCount() {
    var badge = App.$('sqlConsoleHintCount');
    if (!badge) return;
    var total = SQL_KEYWORDS.length + hintData.classes.length + hintData.fields.length
      + hintData.methods.length + hintData.objects.length;
    badge.textContent = '提示 ' + total;
  }

  function allHints() {
    return SQL_KEYWORDS.map(function (k) { return { value: k, kind: '关键字', detail: '' }; })
      .concat(hintData.classes, hintData.fields, hintData.methods, hintData.objects);
  }

  /** 当前光标处的词与上下文，用于判断应优先提示类 / 字段 / 方法 / 数据。 */
  function tokenContext(input) {
    var value = input.value || '';
    var pos = typeof input.selectionStart === 'number' ? input.selectionStart : value.length;
    var start = pos;
    while (start > 0 && /[A-Za-z0-9_@$]/.test(value.charAt(start - 1))) start--;
    var token = value.substring(start, pos);
    var before = value.substring(0, start);
    var word = /([A-Za-z_]+)\s*$/.exec(before);
    var prev = word ? word[1].toUpperCase() : '';
    var context = null;
    if (/\.\s*$/.test(before)) context = 'method';
    else if (token.charAt(0) === '@') context = 'data';
    else if (prev === 'FROM' || prev === 'INTO' || prev === 'CLASS' || prev === 'UPDATE'
      || prev === 'ALTER' || prev === 'DESCRIBE' || prev === 'RUN') context = 'class';
    else if (prev === 'SELECT' || prev === 'SET' || prev === 'WHERE' || prev === 'FIELD'
      || prev === 'ADD' || prev === 'MODIFY' || prev === 'DROP') context = 'field';
    return { start: start, end: pos, token: token, context: context };
  }

  function refreshHints() {
    var input = App.$('sqlConsoleInput');
    if (!input) return;
    if (!String(input.value || '').trim()) { hideHints(); return; }
    var ctx = tokenContext(input);
    var needle = ctx.token.toUpperCase();
    var kindOrder = { '关键字': 0, '类': 1, '字段': 2, '数据': 3, '方法': 4 };
    var contextKind = { class: '类', field: '字段', method: '方法', data: '数据' };
    var preferred = contextKind[ctx.context];
    var matches = allHints().filter(function (h) {
      return !needle || h.value.toUpperCase().indexOf(needle) === 0;
    });
    matches.sort(function (a, b) {
      var ap = preferred && a.kind === preferred ? 0 : 1;
      var bp = preferred && b.kind === preferred ? 0 : 1;
      if (ap !== bp) return ap - bp;
      var ao = kindOrder[a.kind] == null ? 9 : kindOrder[a.kind];
      var bo = kindOrder[b.kind] == null ? 9 : kindOrder[b.kind];
      if (ao !== bo) return ao - bo;
      return String(a.value).localeCompare(String(b.value));
    });
    currentHints = matches.slice(0, 12).map(function (h) {
      return { value: h.value, kind: h.kind, detail: h.detail, start: ctx.start, end: ctx.end };
    });
    hintIndex = currentHints.length ? 0 : -1;
    hintSelected = false;
    renderHints();
  }

  function renderHints() {
    var host = App.$('sqlConsoleHints');
    if (!host) return;
    host.innerHTML = '';
    if (!currentHints.length) { host.hidden = true; return; }
    currentHints.forEach(function (h, i) {
      var row = document.createElement('div');
      row.className = 'sql-console-hint' + (i === hintIndex ? ' active' : '');
      var name = document.createElement('b');
      name.textContent = h.value;
      var kind = document.createElement('span');
      kind.className = 'hint-kind';
      kind.textContent = h.kind;
      var detail = document.createElement('span');
      detail.className = 'hint-detail';
      detail.textContent = h.detail || '';
      row.appendChild(name);
      row.appendChild(kind);
      row.appendChild(detail);
      row.onclick = function () { applyHint(i); };
      host.appendChild(row);
    });
    host.hidden = false;
  }

  function hideHints() {
    currentHints = [];
    hintIndex = -1;
    hintSelected = false;
    renderHints();
  }

  function applyHint(index) {
    var input = App.$('sqlConsoleInput');
    var hint = currentHints[index];
    if (!input || !hint) return;
    var value = input.value || '';
    var suffix = hint.kind === '关键字' ? ' ' : '';
    input.value = value.substring(0, hint.start) + hint.value + suffix + value.substring(hint.end);
    hideHints();
    if (typeof input.focus === 'function') input.focus();
    if (typeof input.setSelectionRange === 'function') {
      var pos = hint.start + hint.value.length + suffix.length;
      input.setSelectionRange(pos, pos);
    }
  }

  function appendEntry(kind, text) {
    var out = App.$('sqlConsoleOutput');
    if (!out) return null;
    var row = document.createElement('div');
    row.className = 'sql-console-entry ' + kind;
    row.textContent = text || '';
    out.appendChild(row);
    if (typeof out.scrollHeight === 'number') out.scrollTop = out.scrollHeight;
    return row;
  }

  var scenarioRunning = false;

  /** 把多步剧本渲染成控制台上方的一键按钮。 */
  function renderScenarios() {
    var host = App.$('sqlConsoleScenarios');
    if (!host) return;
    SHELL_SCENARIOS.forEach(function (sc) {
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'btn ghost mini sql-console-scenario-btn';
      btn.textContent = sc.title;
      btn.title = sc.desc + '（' + sc.steps.length + ' 步）';
      btn.onclick = function () { runScenario(sc, btn); };
      host.appendChild(btn);
    });
  }

  /** 从 /api/shell 的结果集中提取最近一次 INSERT ... RETURN OID 的真实 OID。 */
  function extractOid(results) {
    if (!Array.isArray(results)) return null;
    for (var i = 0; i < results.length; i++) {
      var rows = results[i] && results[i].rows;
      if (Array.isArray(rows)) {
        for (var j = 0; j < rows.length; j++) {
          var keys = Object.keys(rows[j] || {});
          for (var k = 0; k < keys.length; k++) {
            if (keys[k].toUpperCase() === 'OID') {
              var m = /@?(\d+)/.exec(String(rows[j][keys[k]]));
              if (m) return '@' + m[1];
            }
          }
        }
      }
      var text = String((results[i] && (results[i].message || results[i].status)) || '');
      var hit = /@(\d+)/.exec(text);
      if (hit) return '@' + hit[1];
    }
    return null;
  }

  /** 串行执行剧本每一步，@LAST 动态替换为上一个 INSERT 返回的实际 OID，任一步失败即中止。 */
  function runScenario(scenario, btn) {
    if (scenarioRunning) {
      appendEntry('error', '[ERR] 示例正在执行，请等待当前剧本完成');
      return;
    }
    scenarioRunning = true;
    if (btn) btn.classList.add('running');
    appendEntry('info', '▶ 交互示例：' + scenario.title + '（' + scenario.steps.length + ' 步）\n' + scenario.desc);
    var lastOid = null;
    var index = 0;
    function finish() {
      scenarioRunning = false;
      if (btn) btn.classList.remove('running');
    }
    function next() {
      if (index >= scenario.steps.length) {
        finish();
        appendEntry('info', '✓ 示例完成：' + scenario.title);
        if (App.refreshStatus) App.refreshStatus();
        return;
      }
      var raw = scenario.steps[index++];
      if (raw.indexOf('@LAST') >= 0 && !lastOid) {
        appendEntry('error', '[ERR] ' + raw + '\n  需要先执行 INSERT ... RETURN OID 获得 @LAST');
        finish();
        return;
      }
      var command = raw.replace(/@LAST/g, lastOid || '@LAST');
      submitCommand(command, function (data, ok) {
        var oid = extractOid(data && data.shell ? data.shell.results : null);
        if (oid) lastOid = oid;
        if (!ok) {
          appendEntry('error', '[示例已中止] 第 ' + index + ' 步执行失败');
          finish();
          return;
        }
        next();
      });
    }
    next();
  }

  /** 提交单条命令到 /api/shell 并渲染结果，done 回传是否成功。 */
  function submitCommand(command, done) {
    appendEntry('command', '> ' + command);
    App.api('/api/shell', { sessionId: App.sessionId, input: command }, function (data) {
      var failed = !data || data.ok === false;
      var shell = !failed ? (data.shell || {}) : {};
      var results = shell.results || [];
      if (!failed) {
        failed = results.some(function (r) { return r && r.ok === false; });
      }
      if (failed) {
        appendEntry('error', '[ERR] ' + ((data && (data.error || data.message)) || '执行失败'));
      } else {
        var queries = App.queryRows ? App.queryRows(results) : [];
        if (queries.length && App.queryTablesHtml) {
          var box = appendEntry('result', '');
          if (box) box.innerHTML = App.queryTablesHtml(results);
        } else if (shell.output && shell.output.length) {
          appendEntry('info', shell.output.join('\n'));
        } else {
          appendEntry('info', App.formatSqlResults ? App.formatSqlResults(results) : 'OK');
        }
      }
      if (done) done(data, !failed);
    });
  }

  /** 控制台只提交一条命令；help 本地处理，其余走 /api/shell（Z 与 SQL 一体）。 */
  function consoleCommand(raw) {
    var command = String(raw || '').trim();
    if (!command) return;
    hideHints();
    var input = App.$('sqlConsoleInput');
    if (input) input.value = '';
    if (/^help(\s|$)/i.test(command)) {
      appendEntry('command', '> ' + command);
      showHelp(command.replace(/^help\s*/i, ''));
      return;
    }
    submitCommand(command);
  }

  function executeConsole() {
    var input = App.$('sqlConsoleInput');
    consoleCommand(input ? input.value : '');
  }

  function showHelp(topic) {
    var key = String(topic || '').trim().toLowerCase();
    if (key === 'examples' || key === '示例' || key === '交互示例') {
      appendEntry('info', SHELL_SCENARIOS.map(function (sc, i) {
        return (i + 1) + '. ' + sc.title + '（' + sc.steps.length + ' 步）— ' + sc.desc;
      }).join('\n') + '\n点击控制台上方「交互示例」按钮可一键逐条运行。');
      return;
    }
    if (!key) {
      appendEntry('info', 'help             显示本帮助\n'
        + 'help examples     列出全部多步交互示例\n'
        + 'help <命令名>     查看某条命令的语法与示例\n'
        + 'Z 语句             可直接输入 int x = 1; / x + 2; 与 SQL 混用\n'
        + '输入时自动提示    关键字 / 类 / 字段 / 对象数据 / 方法\n'
        + 'Tab              采纳当前提示；↑/↓ 切换提示\n'
        + 'Enter            执行当前命令；Ctrl+Enter 直接执行\n'
        + '交互示例          控制台上方按钮可一键运行 ' + SHELL_SCENARIOS.length + ' 组多步 Z + SQL 剧本\n'
        + '右侧手册          全部 ' + ALL_COMMANDS.length + ' 条命令，每条可复制或填入控制台');
      return;
    }
    var found = ALL_COMMANDS.filter(function (item) {
      return item.title.toLowerCase().indexOf(key) >= 0
        || item.id.toLowerCase().indexOf(key) >= 0
        || item.syntax.toLowerCase().indexOf(key) >= 0;
    });
    if (!found.length) {
      appendEntry('info', '没有匹配「' + topic + '」的命令；输入 help 查看全部。');
      return;
    }
    found.forEach(function (item) {
      appendEntry('info', item.title + '\n  语法: ' + item.syntax + '\n  说明: ' + item.desc
        + (item.example ? '\n  示例: ' + item.example.split('\n')[0] : ''));
    });
  }

  /** 中间分隔条拖动，实时改变左侧控制台宽度。 */
  function bindSplitter() {
    var splitter = App.$('sqlDocSplitter');
    var workbench = App.$('sqlDocWorkbench');
    var pane = App.$('sqlConsolePane');
    if (!splitter || !workbench || !pane) return;
    var dragging = false;
    var saved = null;
    try {
      saved = window.localStorage && window.localStorage.getItem('zlang.sqlDocWidth');
    } catch (e) { saved = null; }
    if (saved) applyWidth(parseInt(saved, 10));

    function applyWidth(width) {
      if (!isFinite(width)) return;
      var rect = workbench.getBoundingClientRect ? workbench.getBoundingClientRect() : { left: 0, width: 900 };
      var min = 260;
      var max = Math.max(min, (rect.width || 900) - 320);
      var px = Math.min(max, Math.max(min, width));
      pane.style.width = px + 'px';
      pane.style.flexBasis = px + 'px';
    }

    splitter.onmousedown = function (e) {
      dragging = true;
      splitter.classList.add('dragging');
      if (document.body) document.body.classList.add('sql-doc-resizing');
      if (e && typeof e.preventDefault === 'function') e.preventDefault();
    };
    document.addEventListener('mousemove', function (e) {
      if (!dragging || !e || typeof e.clientX !== 'number') return;
      var rect = workbench.getBoundingClientRect ? workbench.getBoundingClientRect() : { left: 0, width: 900 };
      applyWidth(e.clientX - (rect.left || 0) - 12);
    });
    document.addEventListener('mouseup', function () {
      if (!dragging) return;
      dragging = false;
      splitter.classList.remove('dragging');
      if (document.body) document.body.classList.remove('sql-doc-resizing');
      try {
        if (window.localStorage) window.localStorage.setItem('zlang.sqlDocWidth', String(pane.style.width || ''));
      } catch (e) { /* 忽略存储不可用 */ }
    });
  }
})();
