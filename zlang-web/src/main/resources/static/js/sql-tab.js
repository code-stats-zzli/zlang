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

  App.register('sql', {
    init: function () {
      var replOut = App.$('sqlReplOutput');
      var commandEditor = App.ZEdit.mount('sqlReplEditor', {
        hintsHost: 'sqlReplHints',
        countBadge: 'sqlReplCompletionCount',
        completions: true,
        placeholder: '输入 Z 语句或 SQL 命令，Ctrl+Enter 执行',
        execute: function () { runLines(commandEditor.getValue(), replOut); }
      });
      var batchEditor = App.ZEdit.mount('sqlBatchEditor', {
        hintsHost: 'sqlBatchHints',
        completions: true,
        placeholder: '输入批量 Z 源码或 SQL 脚本'
      });

      App.Repl.bindGroupFilter(App.$('sqlReplGroup'), App.$('sqlReplScenarios'), replOut);
      App.$('sqlReplRunBtn').onclick = function () { runLines(commandEditor.getValue(), replOut); };
      App.$('sqlReplClearEditorBtn').onclick = function () { commandEditor.setValue(''); commandEditor.focus(); };
      App.$('sqlReplHelpBtn').onclick = function () { App.Repl.submit('help', replOut); };
      App.$('sqlReplClearBtn').onclick = function () {
        replOut.innerHTML = '<div class="sql-console-entry welcome">'
          + 'Z + SQL 交互终端：在左侧窗口编辑命令，Ctrl+Enter 或点「执行」直接出结果。'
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

      App.$('runSqlBtn').onclick = function () {
        var out = App.$('sqlOut');
        out.textContent = '执行中…';
        runLines(batchEditor.getValue(), null, function (results) {
          var queries = App.queryRows(results);
          out.textContent = queries.length ? '共 ' + queries.length + ' 条查询，结果见下方表格'
            : App.formatSqlResults(results);
          App.renderQueryTables('sqlResultTable', results);
          App.refreshStatus();
        });
      };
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
