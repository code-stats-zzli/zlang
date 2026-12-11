(function () {
  'use strict';

  var App = window.ZApp;
  var activeCategory = 'all';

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
})();
