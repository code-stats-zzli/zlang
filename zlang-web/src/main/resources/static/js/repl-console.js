(function () {
  'use strict';

  var App = window.ZApp;

  /**
   * 多步交互剧本：每一步是一条真实的 Z 语句或 SQL 命令，逐条走 /api/shell。
   * @LAST 是占位符，运行时由前一条 INSERT ... RETURN OID 返回的实际 OID 替换。
   */
  var SCENARIOS = [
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

  var running = false;

  function appendEntry(out, kind, text) {
    if (!out) return null;
    var row = document.createElement('div');
    row.className = 'sql-console-entry ' + kind;
    row.textContent = text || '';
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

  /** 提交单条 Z 或 SQL 命令到 /api/shell 并渲染到指定输出区，done 回传响应与是否成功。 */
  function submit(command, out, done) {
    appendEntry(out, 'command', '> ' + command);
    App.api('/api/shell', { sessionId: App.sessionId, input: command }, function (data) {
      var failed = !data || data.ok === false;
      var shell = !failed ? (data.shell || {}) : {};
      var results = shell.results || [];
      if (!failed) {
        failed = results.some(function (r) { return r && r.ok === false; });
      }
      if (failed) {
        appendEntry(out, 'error', '[ERR] ' + ((data && (data.error || data.message)) || '执行失败'));
      } else {
        var queries = App.queryRows ? App.queryRows(results) : [];
        if (queries.length && App.queryTablesHtml) {
          var box = appendEntry(out, 'result', '');
          if (box) box.innerHTML = App.queryTablesHtml(results);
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
    appendEntry(out, 'info', '▶ 交互示例：' + scenario.title + '（' + scenario.steps.length + ' 步）\n' + scenario.desc);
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

  /** 把多步剧本渲染成按钮；所有面板共用同一 sessionId 与同一会话状态。 */
  function renderScenarios(host, out) {
    if (!host) return;
    SCENARIOS.forEach(function (sc) {
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'btn ghost mini sql-console-scenario-btn';
      btn.textContent = sc.title;
      btn.title = sc.desc + '（' + sc.steps.length + ' 步）';
      btn.onclick = function () { runScenario(sc, btn, out); };
      host.appendChild(btn);
    });
  }

  App.Repl = {
    scenarios: SCENARIOS,
    appendEntry: appendEntry,
    extractOid: extractOid,
    submit: submit,
    runScenario: runScenario,
    renderScenarios: renderScenarios
  };
})();
