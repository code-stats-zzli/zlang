(function () {
  'use strict';

  var App = window.ZApp;

  /**
   * 示例分组：lang 为纯 Z 语言能力，data 为 Z + SQL 数据交互与热更新。
   * 每一步是一条真实的 Z 语句或 SQL 命令，逐条走 /api/shell。
   * @LAST 是占位符，运行时由前一条 INSERT ... RETURN OID 返回的实际 OID 替换。
   */
  var GROUPS = [
    { id: 'all', title: '全部示例' },
    { id: 'lang', title: 'Z 语言' },
    { id: 'data', title: '数据与热更新' }
  ];

  var SCENARIOS = [
    {
      id: 'z-vars', group: 'lang', title: 'Z 变量与表达式',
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
      id: 'oop-inherit', group: 'lang', title: '类与继承多态',
      desc: '声明父类与子类，通过父类引用动态分派到子类方法。',
      steps: [
        'public class ZAnimal { public String name; public ZAnimal(String n) { this.name = n; } public String speak() { return "..."; } }',
        'public class ZDog extends ZAnimal { public ZDog(String n) { super(n); } public String speak() { return "wang"; } }',
        'ZAnimal pet = new ZDog("Rex");',
        'pet.speak();',
        'pet.name;'
      ]
    },
    {
      id: 'generics-collections', group: 'lang', title: '泛型与集合',
      desc: '自定义泛型类，并使用标准库 ArrayList 增删元素。',
      steps: [
        'public class ZBox<T> { public T value; public ZBox(T v) { this.value = v; } public T get() { return this.value; } }',
        'ZBox<String> box = new ZBox<String>("zlang");',
        'box.get();',
        'std.util.ArrayList<String> list = new std.util.ArrayList<String>();',
        'list.add("a");',
        'list.add("b");',
        'list.size();'
      ]
    },
    {
      id: 'lambda', group: 'lang', title: 'Lambda 函数式',
      desc: '用 Lambda 实现 Function 接口并直接调用。',
      steps: [
        'std.util.function.Function<String, Integer> f = (String s) -> s.length();',
        'f.apply("hello");'
      ]
    },
    {
      id: 'exceptions', group: 'lang', title: '异常与 finally',
      desc: '抛出异常、捕获并打印消息，最后执行 finally 块。',
      steps: [
        'public static void risky(int n) { if (n < 0) { throw new IllegalArgumentException("negative"); } print(n * 2); }',
        'risky(4);',
        'try { risky(-1); } catch (Exception e) { print("caught: " + e.getMessage()); } finally { print("done"); }'
      ]
    },
    {
      id: 'locks', group: 'lang', title: '锁与原子计数',
      desc: '用 synchronized 保护原子计数，并演示同一次执行内的可重入锁。',
      steps: [
        'std.concurrent.AtomicInt hits = new std.concurrent.AtomicInt(0);',
        'synchronized (hits) { hits.incrementAndGet(); hits.incrementAndGet(); }',
        'hits.get();',
        'std.concurrent.Mutex m = new std.concurrent.Mutex();',
        'synchronized (m) { print(m.tryLock()); }'
      ]
    },
    {
      id: 'stdlib-date', group: 'lang', title: '标准库日期与 HashMap',
      desc: '调用 std.time.LocalDate 计算日期，并用 HashMap 存取键值。',
      steps: [
        'std.time.LocalDate d = std.time.LocalDate.of(2026, 12, 24);',
        'd.plusDays(7).toString();',
        'std.util.HashMap<String, Integer> map = new std.util.HashMap<String, Integer>();',
        'map.put("a", 1);',
        'map.get("a");'
      ]
    },
    {
      id: 'sql-z-bridge', group: 'data', title: 'SQL 建类 ↔ Z 对象',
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
      id: 'hot-method', group: 'data', title: '运行中加方法',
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
      id: 'oid-bind', group: 'data', title: '@OID 操作 SQL 对象',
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
      id: 'tx-rollback', group: 'data', title: '事务与回滚',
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
      id: 'from-source', group: 'data', title: '源码建类 + CALL',
      desc: '从完整 class 源码热建类，INSERT 后按实际 OID CALL 方法。',
      steps: [
        'CREATE OR REPLACE CLASS ScTick FROM SOURCE $$public class ScTick { private int tick = 0; public ScTick(int tick) { this.tick = tick; } public int step() { this.tick = this.tick + 1; return this.tick; } }$$;',
        'INSERT INTO ScTick (tick) VALUES (5) RETURN OID;',
        'CALL @LAST.step();',
        'SELECT OID, tick FROM ScTick;'
      ]
    }
  ];

  var running = false;

  /** 用 zedit 的 sw-markdown 渲染文本结果，取得统一主题与富内容交互。 */
  function appendMarkdown(host, content) {
    var md = document.createElement('sw-markdown');
    if (typeof customElements !== 'undefined' && customElements.get('sw-markdown')) {
      md.setData({ content: String(content || '').replace(/^>/gm, '›') });
      if (md.flush) md.flush();
    } else {
      md.textContent = content || '';
    }
    host.appendChild(md);
    return md;
  }

  /** 用 zedit 的 sw-table 渲染查询结果（自带复制 CSV / 导出）。 */
  function appendTables(host, results) {
    var sets = App.queryRows ? App.queryRows(results) : [];
    if (!sets.length) return false;
    sets.forEach(function (r, index) {
      var cols = [];
      r.rows.forEach(function (row) {
        Object.keys(row).forEach(function (col) {
          if (cols.indexOf(col) < 0) cols.push(col);
        });
      });
      var head = document.createElement('div');
      head.className = 'query-set-head';
      head.innerHTML = '<b>' + App.escapeHtml((index + 1) + '. ' + (r.status || (r.ok ? 'OK' : 'ERR')))
        + '</b><span class="query-command">' + App.escapeHtml(r.command || '')
        + '</span><span class="badge">' + r.rows.length + ' 行</span>';
      host.appendChild(head);
      var table = document.createElement('sw-table');
      if (typeof customElements !== 'undefined' && customElements.get('sw-table')) {
        table.setData({
          header: cols,
          rows: r.rows.map(function (row) {
            return cols.map(function (col) { return row[col] == null ? '' : String(row[col]); });
          })
        });
      } else {
        table.innerHTML = App.queryTablesHtml ? App.queryTablesHtml([r]) : '';
      }
      host.appendChild(table);
    });
    return true;
  }

  function appendEntry(out, kind, text, results) {
    if (!out) return null;
    var row = document.createElement('div');
    row.className = 'sql-console-entry ' + kind;
    if (kind === 'result') {
      if (!appendTables(row, results)) appendMarkdown(row, text || 'OK');
    } else if (kind === 'info' || kind === 'error') {
      appendMarkdown(row, text);
    } else {
      row.textContent = text || '';
    }
    out.appendChild(row);
    if (typeof out.scrollHeight === 'number') out.scrollTop = out.scrollHeight;
    return row;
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

  /** help 是本地指令，四个终端行为一致，不占用会话状态。 */
  function helpText(topic) {
    var key = String(topic || '').trim().toLowerCase();
    if (key === 'examples' || key === '示例' || key === '交互示例') {
      var lines = [];
      GROUPS.forEach(function (g) {
        if (g.id === 'all') return;
        lines.push('【' + g.title + '】');
        SCENARIOS.forEach(function (sc) {
          if (sc.group === g.id) lines.push('  ' + sc.title + '（' + sc.steps.length + ' 步）— ' + sc.desc);
        });
      });
      return lines.join('\n') + '\n在终端上方按分类点击交互示例按钮可一键逐条运行。';
    }
    return 'help             显示本帮助\n'
      + 'help examples     列出全部 Z 语言与数据交互示例\n'
      + 'Z 语句            可直接输入 int x = 1; / x + 2; 与 SQL 混用，声明与赋值回显 [OK]，表达式回显结果\n'
      + 'SQL 命令          支持 SELECT / INSERT / CREATE CLASS / ALTER CLASS / CALL / RUN / 事务等\n'
      + '交互示例          上方下拉按「Z 语言 / 数据与热更新」筛选，一键运行 ' + SCENARIOS.length + ' 组示例';
  }

  /** 提交单条 Z 或 SQL 命令到 /api/shell 并渲染到指定输出区，done 回传响应与是否成功。 */
  function submit(command, out, done) {
    appendEntry(out, 'command', '> ' + command);
    if (/^help(\s|$)/i.test(String(command || '').trim())) {
      appendEntry(out, 'info', helpText(String(command).trim().replace(/^help\s*/i, '')));
      if (App.refreshStatus) App.refreshStatus();
      if (done) done({ ok: true, shell: { output: [], results: [] } }, true);
      return;
    }
    App.api('/api/shell', { sessionId: App.sessionId, input: command }, function (data) {
      var failed = !data || data.ok === false;
      var shell = !failed ? (data.shell || {}) : {};
      var results = shell.results || [];
      var errLines = (shell.output || []).filter(function (line) { return String(line).indexOf('错误:') === 0; });
      if (!failed) {
        failed = errLines.length > 0 || results.some(function (r) { return r && r.ok === false; });
      }
      if (failed) {
        appendEntry(out, 'error', '[ERR] ' + ((data && (data.error || data.message))
          || errLines.join('\n') || '执行失败'));
      } else {
        var queries = App.queryRows ? App.queryRows(results) : [];
        if (queries.length) {
          appendEntry(out, 'result', '', results);
        } else if (shell.output && shell.output.length) {
          appendEntry(out, 'info', shell.output.join('\n'));
        } else {
          appendEntry(out, 'info', App.formatSqlResults ? App.formatSqlResults(results) : 'OK');
        }
      }
      if (App.refreshStatus) App.refreshStatus();
      if (done) done(data, !failed);
    });
  }

  /** 串行执行剧本每一步，@LAST 动态替换为上一个 INSERT 返回的实际 OID，任一步失败即中止。 */
  function runScenario(scenario, btn, out, done) {
    if (running) {
      appendEntry(out, 'error', '[ERR] 示例正在执行，请等待当前剧本完成');
      return;
    }
    running = true;
    if (btn) btn.classList.add('running');
    appendEntry(out, 'info', '▶ 运行示例：' + scenario.title + '（' + scenario.steps.length + ' 步）\n' + scenario.desc);
    var lastOid = null;
    var index = 0;
    function finish() {
      running = false;
      if (btn) btn.classList.remove('running');
      if (done) done();
    }
    function next() {
      if (index >= scenario.steps.length) {
        finish();
        appendEntry(out, 'info', '✓ 示例完成：' + scenario.title);
        return;
      }
      var raw = scenario.steps[index++];
      if (raw.indexOf('@LAST') >= 0 && !lastOid) {
        appendEntry(out, 'error', '[ERR] ' + raw + '\n  需要先执行 INSERT ... RETURN OID 获得 @LAST');
        finish();
        return;
      }
      var command = raw.replace(/@LAST/g, lastOid || '@LAST');
      submit(command, out, function (data, ok) {
        var oid = extractOid(data && data.shell ? data.shell.results : null);
        if (oid) lastOid = oid;
        if (!ok) {
          appendEntry(out, 'error', '[示例已中止] 第 ' + index + ' 步执行失败');
          finish();
          return;
        }
        next();
      });
    }
    next();
  }

  /** 按分组把多步剧本渲染成按钮；所有面板共用同一 sessionId 与同一会话状态。 */
  function renderScenarios(host, out, group) {
    if (!host) return;
    var old = host.querySelectorAll('button');
    for (var i = 0; i < old.length; i++) host.removeChild(old[i]);
    SCENARIOS.forEach(function (sc) {
      if (group && group !== 'all' && sc.group !== group) return;
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'btn ghost mini sql-console-scenario-btn';
      btn.textContent = sc.title;
      btn.title = sc.desc + '（' + sc.steps.length + ' 步）';
      btn.onclick = function () { runScenario(sc, btn, out); };
      host.appendChild(btn);
    });
  }

  /** 绑定示例分类下拉，切换时只重渲染当前面板的按钮，不改动会话状态。 */
  function bindGroupFilter(select, host, out) {
    if (!select) return;
    select.innerHTML = '';
    GROUPS.forEach(function (g) {
      var opt = document.createElement('option');
      opt.value = g.id;
      opt.textContent = g.title;
      select.appendChild(opt);
    });
    select.onchange = function () { renderScenarios(host, out, select.value); };
    renderScenarios(host, out, select.value);
  }

  App.Repl = {
    groups: GROUPS,
    scenarios: SCENARIOS,
    appendEntry: appendEntry,
    extractOid: extractOid,
    submit: submit,
    runScenario: runScenario,
    renderScenarios: renderScenarios,
    bindGroupFilter: bindGroupFilter
  };
})();
