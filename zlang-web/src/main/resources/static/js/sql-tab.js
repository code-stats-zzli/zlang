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
'SELECT OID, total FROM Acc;' }
  ];

  App.register('sql', {
    init: function () {
      App.fillSelect(App.$('sqlExample'), SQL_EXAMPLES, function (item) { return item.code; }, 'sqlCode');

      var replOut = App.$('sqlReplOutput');
      var replInput = App.$('sqlReplInput');
      App.Repl.bindGroupFilter(App.$('sqlReplGroup'), App.$('sqlReplScenarios'), replOut);
      function runRepl() {
        var command = String(replInput.value || '').trim();
        if (!command) return;
        replInput.value = '';
        App.Repl.submit(command, replOut, function (data) {
          if (!data || !data.shell) return;
          var sql = data.shell.results || [];
          var out = App.$('sqlOut');
          if (sql.length) {
            var queries = App.queryRows(sql);
            out.textContent = !data.ok ? App.format(data)
              : (queries.length ? '共 ' + queries.length + ' 条查询，结果见下方表格' : App.formatSqlResults(sql));
            App.renderQueryTables('sqlResultTable', sql);
          } else {
            out.textContent = (data.shell.output || []).join('\n');
          }
        });
      }
      App.$('sqlReplRunBtn').onclick = runRepl;
      replInput.addEventListener('keydown', function (e) {
        if (e.key === 'Enter') { e.preventDefault(); runRepl(); }
      });

      App.on('examples', function (examples) {
        var filtered = examples.filter(function (e) { return e.kind === 'sql'; });
        if (filtered.length) {
          App.fillSelect(App.$('sqlExample'), filtered, function (e) { return e.content; }, 'sqlCode');
        }
      });

      App.$('runSqlBtn').onclick = function () {
        var out = App.$('sqlOut');
        out.textContent = '执行中…';
        App.runSql(App.$('sqlCode').value, function (data) {
          var queries = App.queryRows(data.results);
          out.textContent = !data.ok ? App.format(data)
            : (queries.length ? '共 ' + queries.length + ' 条查询，结果见下方表格' : App.formatSqlResults(data.results));
          App.renderQueryTables('sqlResultTable', data.results);
          App.refreshStatus();
        });
      };

      App.$('clearSqlOut').onclick = function () {
        App.$('sqlOut').textContent = '';
        App.renderQueryTables('sqlResultTable', []);
      };
    }
  });
})();
