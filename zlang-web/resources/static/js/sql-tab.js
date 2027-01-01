(function () {
  'use strict';
  var App = window.ZApp;

  var SQL_EXAMPLES = [
    { id: 'sql-counter', title: '建类/改方法/CALL', code:
'CREATE OR REPLACE CLASS Counter FROM SOURCE $$public class Counter {\n' +
'  private int value = 0;\n' +
'  public Counter(int value) { this.value = value; }\n' +
'  public int doubleValue() { return this.value * 2; }\n' +
'}$$;\n' +
'INSERT INTO Counter (value) VALUES (10);\n' +
'RUN CLASS Counter CALL doubleValue();\n' +
'SELECT OID, value FROM Counter;' },
    { id: 'sql-run', title: '批量 RUN 与事务', code:
'CREATE OR REPLACE CLASS Acc FROM SOURCE $$public class Acc {\n' +
'  private int total = 0;\n' +
'  public Acc(int total) { this.total = total; }\n' +
'  public int bump(int x) { this.total = this.total + x; return this.total; }\n' +
'}$$;\n' +
'INSERT INTO Acc (total) VALUES (5);\n' +
'RUN CLASS Acc CALL bump(3);\n' +
'SELECT OID, total FROM Acc;' },
    { id: 'src-basic', title: '算术与函数', code:
'public static int add(int a, int b) { return a + b; }\n' +
'public static void main() {\n' +
'  int a = 3;\n' +
'  int b = 4;\n' +
'  print(a + b * 2);\n' +
'  print(add(a, b));\n' +
'}' },
    { id: 'src-class', title: '类与对象', code:
'public class Counter {\n' +
'  private int value;\n' +
'  public Counter(int value) { this.value = value; }\n' +
'  public int inc() { this.value = this.value + 1; return this.value; }\n' +
'}\n' +
'public static void main() {\n' +
'  Counter c = new Counter(10);\n' +
'  print(c.inc());\n' +
'}' }
  ];

  /** 按顶层分号拆分命令，保留 $$...$$ 源码块内部的换行与分号。 */
  function splitCommands(text) {
    var src = String(text || '').replace(/\r\n/g, '\n');
    var parts = [];
    var buf = '';
    var inBlock = false;
    for (var i = 0; i < src.length; i++) {
      var ch = src[i];
      if (ch === '$' && src[i + 1] === '$') { inBlock = !inBlock; buf += '$$'; i++; continue; }
      if (!inBlock && ch === ';') { parts.push(buf + ';'); buf = ''; continue; }
      buf += ch;
    }
    if (buf.trim()) parts.push(buf);
    return parts.map(function (s) { return s.trim(); }).filter(function (s) {
      if (!s) return false;
      var first = s.split('\n').map(function (x) { return x.trim(); }).filter(Boolean)[0] || '';
      return first.indexOf('//') !== 0 && first.indexOf('--') !== 0;
    });
  }

  /** 将编辑窗口中的命令串行执行，并支持 @LAST 替换为最近插入的真实 OID。 */
  function runLines(text, out, done) {
    var commands = splitCommands(text);
    var lastOid = null;
    var allResults = [];
    var i = 0;
    function next() {
      if (i >= commands.length) { if (done) done(allResults); return; }
      var command = commands[i++].replace(/@LAST/g, lastOid || '@LAST');
      App.Repl.submit(command, out, function (data) {
        var oid = App.Repl.extractOid(data && data.shell ? data.shell.results : null);
        if (oid) lastOid = oid;
        var results = data && data.shell ? data.shell.results : null;
        if (Array.isArray(results)) allResults = allResults.concat(results);
        next();
      });
    }
    next();
  }

  /** 右侧全局环境：显示当前会话的 REPL 变量与运行态类。 */
  function renderEnv(status) {
    var varsHost = App.$('envVars');
    var classesHost = App.$('envClasses');
    if (!varsHost || !classesHost) return;
    var variables = (status && status.variables) || {};
    var varNames = Object.keys(variables);
    App.$('envVarCount').textContent = String(varNames.length);
    varsHost.innerHTML = '';
    if (!varNames.length) {
      varsHost.innerHTML = '<div class="muted empty">暂无变量，输入 int x = 10; 回车</div>';
    } else {
      varNames.forEach(function (name) {
        var raw = String(variables[name]);
        var split = raw.indexOf(' = ');
        var type = split >= 0 ? raw.slice(0, split) : '';
        var value = split >= 0 ? raw.slice(split + 3) : raw;
        var row = document.createElement('div');
        row.className = 'env-row';
        row.innerHTML = '<b>' + App.escapeHtml(name) + '</b>'
          + '<span class="env-type">' + App.escapeHtml(type) + '</span>'
          + '<code>' + App.escapeHtml(value) + '</code>';
        varsHost.appendChild(row);
      });
    }
    var classes = [];
    var sqlClasses = (status && status.sqlEngine && status.sqlEngine.classes) || [];
    sqlClasses.forEach(function (c) {
      if (c && c.name) {
        classes.push({ name: c.name, detail: (c.instances != null ? c.instances + ' 实例' : 'v' + (c.version || 1)) });
      }
    });
    ((status && status.sourceEngine && status.sourceEngine.classNames) || []).forEach(function (name) {
      if (!classes.some(function (c) { return c.name === name; })) classes.push({ name: name, detail: '源码类' });
    });
    App.$('envClassCount').textContent = String(classes.length);
    classesHost.innerHTML = '';
    if (!classes.length) {
      classesHost.innerHTML = '<div class="muted empty">暂无运行类</div>';
    } else {
      classes.forEach(function (c) {
        var row = document.createElement('div');
        row.className = 'env-row';
        row.innerHTML = '<b>' + App.escapeHtml(c.name) + '</b><span class="env-type">' + App.escapeHtml(c.detail) + '</span>';
        classesHost.appendChild(row);
      });
    }
  }

  App.register('sql', {
    init: function () {
      var replOut = App.$('sqlReplOutput');
      var cmdScreen = App.$('cmdScreen');
      var cmdHistory = [];
      var historyIdx = 0;
      function scrollCmd() { if (cmdScreen) cmdScreen.scrollTop = cmdScreen.scrollHeight; }
      function runBatch() {
        var out = App.$('sqlOut');
        out.textContent = '执行中…';
        runLines(batchEditor.getValue(), null, function (results) {
          var queries = App.queryRows(results);
          out.textContent = queries.length ? '共 ' + queries.length + ' 条查询，结果见下方表格'
            : App.formatSqlResults(results);
          App.renderQueryTables('sqlResultTable', results);
          App.refreshStatus();
        });
      }
      function submitCommand() {
        var text = String(commandEditor.getValue() || '').trim();
        if (!text) return;
        cmdHistory.push(text);
        historyIdx = cmdHistory.length;
        commandEditor.setValue('');
        runLines(text, replOut, scrollCmd);
        scrollCmd();
        App.refreshStatus();
      }
      var commandEditor = App.ZEdit.mount('sqlReplEditor', {
        hintsHost: 'sqlReplHints',
        countBadge: 'sqlReplCompletionCount',
        completions: true,
        enterExecutes: true,
        placeholder: '输入 Z 语句或 SQL 命令，回车执行',
        execute: submitCommand,
        onHistoryUp: function () {
          if (!cmdHistory.length) return;
          historyIdx = Math.max(0, historyIdx - 1);
          commandEditor.setValue(cmdHistory[historyIdx]);
          commandEditor.focus();
        },
        onHistoryDown: function () {
          if (!cmdHistory.length) return;
          historyIdx = Math.min(cmdHistory.length, historyIdx + 1);
          commandEditor.setValue(historyIdx === cmdHistory.length ? '' : cmdHistory[historyIdx]);
          commandEditor.focus();
        }
      });
      var batchEditor = App.ZEdit.mount('sqlBatchEditor', {
        hintsHost: 'sqlBatchHints',
        completions: true,
        enterExecutes: false,
        placeholder: '输入批量 Z 源码或 SQL 脚本（Ctrl+Enter 执行）',
        execute: runBatch
      });

      App.on('status', renderEnv);
      App.$('envRefreshBtn').onclick = function () { App.refreshStatus(); };
      if (cmdScreen && window.MutationObserver) {
        new MutationObserver(scrollCmd).observe(replOut, { childList: true, subtree: true, characterData: true });
      }
      if (cmdScreen) {
        cmdScreen.onclick = function (e) {
          if (!e.target.closest || !e.target.closest('.sql-console-hints')) commandEditor.focus();
        };
      }

      App.Repl.bindGroupFilter(App.$('sqlReplGroup'), App.$('sqlReplScenarios'), replOut);
      App.$('sqlReplRunBtn').onclick = submitCommand;
      App.$('sqlReplClearEditorBtn').onclick = function () { commandEditor.setValue(''); commandEditor.focus(); };
      App.$('sqlReplHelpBtn').onclick = function () { App.Repl.submit('help', replOut); scrollCmd(); };
      App.$('sqlReplClearBtn').onclick = function () {
        replOut.innerHTML = '<div class="sql-console-entry welcome">'
          + 'Z + SQL 命令窗口：输入命令回车执行，命令与结果在同一窗口依次回显。'
          + '</div>';
      };

      var sel = App.$('sqlExample');
      function fillExamples(list) {
        sel.innerHTML = '';
        list.forEach(function (item, i) {
          var opt = document.createElement('option');
          opt.value = String(i);
          opt.textContent = item.title;
          sel.appendChild(opt);
        });
        if (list.length) batchEditor.setValue(list[0].code || list[0].content || '');
        sel.onchange = function () {
          var item = list[Number(sel.value)];
          if (item) batchEditor.setValue(item.code || item.content || '');
        };
      }
      fillExamples(SQL_EXAMPLES);
      App.on('examples', function (examples) {
        var extra = (examples || []).filter(function (e) { return e.kind === 'sql' && e.content; })
          .map(function (e) { return { id: e.id, title: e.title, code: e.content }; });
        if (extra.length) fillExamples(SQL_EXAMPLES.concat(extra));
      });

      App.$('runSqlBtn').onclick = runBatch;
      App.$('clearSqlEditorBtn').onclick = function () { batchEditor.setValue(''); batchEditor.focus(); };
      App.$('clearSqlOut').onclick = function () {
        App.$('sqlOut').textContent = '';
        App.renderQueryTables('sqlResultTable', []);
      };

      var tabs = document.querySelectorAll('#replSubTabs .repl-subtab');
      var panels = document.querySelectorAll('.repl-subpanel');
      tabs.forEach(function (tab) {
        tab.onclick = function () {
          tabs.forEach(function (x) { x.classList.remove('active'); });
          panels.forEach(function (p) { p.classList.remove('active'); });
          tab.classList.add('active');
          var panel = document.querySelector('.repl-subpanel[data-repltab="' + tab.dataset.repltab + '"]');
          if (panel) panel.classList.add('active');
        };
      });
    }
  });
})();
