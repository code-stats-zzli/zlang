(function () {
  'use strict';

  var sessionId = null;
  var examples = [];
  var $ = function (id) { return document.getElementById(id); };

  // 内置源码/SQL 示例（后端 /api/examples 返回时会覆盖）
  var FALLBACK_SOURCE_EXAMPLES = [
    { id: 'src-basic', title: '算术与函数', code:
'public static int add(int a, int b) {\n' +
'  return a + b;\n' +
'}\n' +
'public static void main() {\n' +
'  int a = 3;\n' +
'  int b = 4;\n' +
'  print(a + b * 2);   // 11\n' +
'  print(add(a, b));   // 7\n' +
'}\n' },
    { id: 'src-loop', title: '循环求和', code:
'public static void main() {\n' +
'  int sum = 0;\n' +
'  for (int i = 1; i <= 10; i++) {\n' +
'    sum = sum + i;\n' +
'  }\n' +
'  print(sum);   // 55\n' +
'}\n' },
    { id: 'src-class', title: '类与对象', code:
'public class Counter {\n' +
'  private int value;\n' +
'  public Counter(int value) { this.value = value; }\n' +
'  public int inc() { this.value = this.value + 1; return this.value; }\n' +
'}\n' +
'public static void main() {\n' +
'  Counter c = new Counter(10);\n' +
'  print(c.inc());\n' +
'}\n' }
  ];

  var FALLBACK_SQL_EXAMPLES = [
    { id: 'sql-counter', title: '建类/改方法/CALL', code:
'CREATE OR REPLACE CLASS Counter (value int DEFAULT 0);\n' +
'INSERT INTO Counter (value) VALUES (10);\n' +
'ALTER CLASS Counter ADD METHOD doubleValue AS $$public int doubleValue() { return this.value * 2; }$$;\n' +
'SELECT OID, value FROM Counter;\n' +
'CALL @1.doubleValue();' },
    { id: 'sql-run', title: '批量 RUN 与事务', code:
'CREATE OR REPLACE CLASS Acc (total int DEFAULT 0);\n' +
'INSERT INTO Acc (total) VALUES (5);\n' +
'ALTER CLASS Acc ADD METHOD bump AS $$public int bump(int x) { this.total = this.total + x; return this.total; }$$;\n' +
'RUN CLASS Acc CALL bump(3);\n' +
'SELECT OID, total FROM Acc;' }
  ];

  function api(path, body, cb) {
    var opt = body ? {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
    } : {};
    fetch(path, opt).then(function (r) { return r.json(); })
      .then(function (data) { cb(data); })
      .catch(function (e) { cb({ ok: false, error: String(e) }); });
  }

  function init() {
    bindTabs();
    bindButtons();
    fillSelect($('sourceExample'), FALLBACK_SOURCE_EXAMPLES, function (item) { return item.code; });
    fillSelect($('sqlExample'), FALLBACK_SQL_EXAMPLES, function (item) { return item.code; });
    api('/api/session', {}, function (data) {
      if (data.ok) { sessionId = data.sessionId; setStatus(true); }
      else setStatus(false, data.error);
    });
    api('/api/examples', null, function (data) {
      if (data.ok && data.examples && data.examples.length) {
        examples = data.examples;
        renderExampleList();
      }
    });
  }

  function setStatus(online, err) {
    $('statusDot').classList.toggle('on', !!online);
    $('statusText').textContent = online ? '引擎已连接 · 会话 ' + (sessionId || '') : ('连接失败' + (err ? ': ' + err : ''));
  }

  function bindTabs() {
    var tabs = document.querySelectorAll('.tab');
    tabs.forEach(function (t) {
      t.addEventListener('click', function () {
        tabs.forEach(function (x) { x.classList.remove('active'); });
        document.querySelectorAll('.panel').forEach(function (p) { p.classList.remove('active'); });
        t.classList.add('active');
        $('panel-' + t.dataset.tab).classList.add('active');
      });
    });
  }

  function bindButtons() {
    $('newSessionBtn').onclick = function () {
      api('/api/session', {}, function (data) {
        if (data.ok) { sessionId = data.sessionId; setStatus(true); $('sqlOut').textContent = '// 新会话 ' + sessionId; }
      });
    };
    $('runSourceBtn').onclick = function () {
      $('sourceOut').textContent = '执行中…';
      api('/api/source/run', { sessionId: sessionId, source: $('sourceCode').value }, function (data) {
        $('sourceOut').textContent = format(data.ok ? data.result : data);
      });
    };
    $('runSqlBtn').onclick = function () {
      $('sqlOut').textContent = '执行中…';
      api('/api/sql', { sessionId: sessionId, sql: $('sqlCode').value }, function (data) {
        $('sqlOut').textContent = data.ok ? formatSqlResults(data.results) : format(data);
      });
    };
    $('clearSourceOut').onclick = function () { $('sourceOut').textContent = ''; };
    $('clearSqlOut').onclick = function () { $('sqlOut').textContent = ''; };
    $('runDemoBtn').onclick = function () {
      var sel = document.querySelector('.example-item.active');
      if (!sel) { $('demoResult').textContent = '请先从左侧选择一个示例'; return; }
      $('demoResult').textContent = '执行中…';
      api('/api/demo', { sessionId: sessionId, id: sel.dataset.id }, function (data) {
        $('demoResult').textContent = data.ok ? formatDemo(data.result) : format(data);
      });
    };
  }

  function fillSelect(sel, items, getCode) {
    items.forEach(function (item, i) {
      var o = document.createElement('option');
      o.value = String(i); o.textContent = item.title;
      sel.appendChild(o);
    });
    if (items.length) {
      sel._value = getCode(items[0]);
      var target = sel.id === 'sourceExample' ? 'sourceCode' : 'sqlCode';
      $(target).value = getCode(items[0]);
    }
    sel.addEventListener('change', function () {
      var code = getCode(items[Number(sel.value)]);
      var target = sel.id === 'sourceExample' ? 'sourceCode' : 'sqlCode';
      $(target).value = code;
    });
  }

  function renderExampleList() {
    var list = $('exampleList');
    list.innerHTML = '';
    examples.forEach(function (ex, i) {
      var d = document.createElement('div');
      d.className = 'example-item' + (i === 0 ? ' active' : '');
      d.dataset.id = ex.id;
      d.innerHTML = '<b>' + escapeHtml(ex.title) + '</b><span>' + escapeHtml(ex.kind) + '</span>';
      d.onclick = function () {
        document.querySelectorAll('.example-item').forEach(function (x) { x.classList.remove('active'); });
        d.classList.add('active');
        $('demoTitle').textContent = ex.title;
        $('demoContent').textContent = ex.content;
        $('demoResult').textContent = '// 点击「一键运行」查看结果';
      };
      list.appendChild(d);
    });
    if (examples.length) {
      $('demoTitle').textContent = examples[0].title;
      $('demoContent').textContent = examples[0].content;
    }
  }

  function formatSqlResults(results) {
    if (!Array.isArray(results)) return format(results);
    return results.map(function (r) {
      var head = (r.ok ? '[OK] ' : '[ERR] ') + (r.status || '') + '  ' + (r.command || '');
      var lines = [head];
      if (r.message) lines.push('  ' + r.message);
      if (r.error) lines.push('  错误: ' + r.error);
      if (r.rows && r.rows.length) {
        r.rows.forEach(function (row) { lines.push('  ' + JSON.stringify(row)); });
      }
      return lines.join('\n');
    }).join('\n');
  }

  function formatDemo(result) {
    if (!result) return '';
    var out = '示例: ' + (result.title || result.id) + '  [' + (result.kind || '') + ']\n\n';
    if (Array.isArray(result.results)) {
      result.results.forEach(function (r) {
        if (r && r.ok !== undefined && r.command !== undefined) {
          out += '> ' + r.command + '\n' + normalizeResult(r) + '\n\n';
        } else {
          out += normalizeResult(r) + '\n\n';
        }
      });
    }
    return out;
  }

  function normalizeResult(r) {
    if (!r) return '';
    if (Array.isArray(r.output)) return '输出: ' + r.output.join(' | ') + (r.return ? '  返回: ' + r.return : '');
    if (r.rows && r.rows.length) return r.rows.map(function (row) { return JSON.stringify(row); }).join('\n');
    return r.message || r.error || JSON.stringify(r);
  }

  function format(x) {
    if (x == null) return '';
    if (typeof x === 'string') return x;
    return JSON.stringify(x, null, 2);
  }

  function escapeHtml(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  document.addEventListener('DOMContentLoaded', init);
})();
