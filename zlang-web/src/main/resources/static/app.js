(function () {
  'use strict';

  var sessionId = null;
  var examples = [];
  var runtimeTimer = null;
  var refreshing = false;
  var $ = function (id) { return document.getElementById(id); };

  var FALLBACK_DIRS = [
    { id: 'v2-directory', title: '多文件目录 · Java 语法' },
    { id: 'dynamic-render', title: '动态渲染 · 热重载演示' }
  ];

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
    fillDirSelect(FALLBACK_DIRS);
    api('/api/session', {}, function (data) {
      if (data.ok) { sessionId = data.sessionId; setStatus(true); startRuntimePolling(); }
      else setStatus(false, data.error);
    });
    api('/api/directories', null, function (data) {
      if (data.ok && data.directories && data.directories.length) fillDirSelect(data.directories);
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
        if (data.ok) {
          sessionId = data.sessionId; setStatus(true);
          $('sqlOut').textContent = '// 新会话 ' + sessionId;
          refreshStatus();
        }
      });
    };
    $('runSourceBtn').onclick = function () {
      $('sourceOut').textContent = '执行中…';
      api('/api/source/run', { sessionId: sessionId, source: $('sourceCode').value }, function (data) {
        $('sourceOut').textContent = format(data.ok ? data.result : data);
        refreshStatus();
      });
    };
    $('runSqlBtn').onclick = function () {
      $('sqlOut').textContent = '执行中…';
      api('/api/sql', { sessionId: sessionId, sql: $('sqlCode').value }, function (data) {
        $('sqlOut').textContent = data.ok ? formatSqlResults(data.results) : format(data);
        refreshStatus();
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
        refreshStatus();
      });
    };
    $('refreshRuntimeBtn').onclick = function () { refreshStatus(); };
    $('loadDirBtn').onclick = function () {
      var dir = $('runtimeDirSelect').value;
      if (!dir) { $('dirRunOut').textContent = '请先选择目录'; return; }
      $('dirRunOut').textContent = '加载并运行中…';
      api('/api/source/directory', { sessionId: sessionId, dir: dir }, function (data) {
        $('dirRunOut').textContent = data.ok ? formatDirectoryResult(data.result) : format(data);
        refreshStatus();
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

  function fillDirSelect(items) {
    var sel = $('runtimeDirSelect');
    var current = sel.value;
    sel.innerHTML = '';
    items.forEach(function (item, i) {
      var o = document.createElement('option');
      o.value = item.id; o.textContent = item.title;
      sel.appendChild(o);
    });
    if (current) sel.value = current;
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

  function startRuntimePolling() {
    if (runtimeTimer) clearInterval(runtimeTimer);
    refreshStatus();
    runtimeTimer = setInterval(refreshStatus, 1000);
  }

  function refreshStatus() {
    if (!sessionId || refreshing) return;
    refreshing = true;
    api('/api/status?sessionId=' + encodeURIComponent(sessionId), null, function (data) {
      refreshing = false;
      if (!data.ok) { setStatus(false, data.error); return; }
      renderRuntime(data.status || {});
    });
  }

  function renderRuntime(status) {
    var source = status.sourceEngine || {};
    var sql = status.sqlEngine || {};
    var dirs = status.directories || {};

    $('runtimeClock').textContent = status.at ? formatTime(status.at) : '--:--:--';
    $('statusDot').classList.add('on');
    $('statusText').textContent = '会话 ' + sessionId + ' · 类 ' + (sql.classCount || 0)
      + ' · 对象 ' + (sql.objectCount || 0) + ' · ' + (source.lastRun || '未运行');

    var last = source.lastRun || '未运行';
    $('statusSummary').textContent = last + ' · 重载 ' + (source.reloadCount || 0);
    $('statusSummary').className = 'badge' + (last === 'ERROR' ? ' err' : (last === 'OK' ? ' on' : ''));
    $('classSummary').textContent = '类 ' + (sql.classCount || 0) + ' · 对象 ' + (sql.objectCount || 0);

    renderDirTree(dirs);
    renderRuntimeClasses(source, sql);
    renderRuntimeMetrics(source, sql);
    renderExecutions(status.executions || []);
    $('runtimeOutput').textContent = (source.output || []).length
      ? source.output.join('\n') : '// 暂无输出';
  }

  function renderDirTree(dirs) {
    var lines = [];
    renderTreeRoot('源码加载', dirs.source, lines);
    renderTreeRoot('运行目录', dirs.runtime, lines);
    $('dirTree').textContent = lines.length ? lines.join('\n') : '// 暂无目录结构';
  }

  function renderTreeRoot(label, root, lines) {
    if (!root) return;
    lines.push('[' + label + '] ' + (root.name || '') + '  ' + (root.path || ''));
    appendTreeRows(root.children || [], 1, lines);
    if (root.error) lines.push('  ! ' + root.error);
    if (root.truncated) lines.push('  ... 已截断，仅显示前 150 项');
  }

  function appendTreeRows(children, depth, lines) {
    children.forEach(function (child) {
      var tag = child.type === 'dir' ? '[D]' : (child.type === 'source' ? '[S]' : '[F]');
      var size = child.size ? ' (' + child.size + ' B)' : '';
      lines.push('  '.repeat(depth) + tag + ' ' + child.name + size);
      if (child.children) appendTreeRows(child.children, depth + 1, lines);
    });
  }

  function renderRuntimeClasses(source, sql) {
    var html = '';
    var sourceClasses = source.classNames || [];
    var sourceFunctions = source.functionNames || [];
    html += '<div class="muted">源码引擎 · 类 ' + sourceClasses.length + ' · 函数 ' + sourceFunctions.length + '</div>';
    html += '<div>' + sourceClasses.concat(sourceFunctions).map(function (n) {
      return '<span class="chip">' + escapeHtml(n) + '</span>';
    }).join('') + '</div>';

    var classes = sql.classes || [];
    if (!classes.length) {
      html += '<div class="muted" style="margin-top:14px">SQL 运行类为空，执行一次建类或源码运行后会显示在这里。</div>';
    }
    classes.forEach(function (c) {
      html += '<div class="class-card">'
        + '<div class="class-card-head"><b>' + escapeHtml(c.name) + '</b>'
        + '<span class="badge">v' + escapeHtml(c.version) + ' · ' + escapeHtml(c.methods) + ' 方法</span></div>'
        + '<div class="field-line">字段: ' + (c.fields || []).map(function (f) {
            return escapeHtml(f.name) + ':' + escapeHtml(f.type);
          }).join(', ') + '</div>'
        + '<div class="field-line">实例: ' + escapeHtml(c.instances) + (c.truncated ? '+（已截断）' : '') + '</div>';
      (c.objects || []).forEach(function (o) {
        var values = o.values || {};
        var pairs = Object.keys(values).map(function (k) {
          return escapeHtml(k) + '=' + escapeHtml(values[k]);
        }).join(', ');
        html += '<div class="object-row"><b>' + escapeHtml(o.oid) + '</b> ' + pairs + '</div>';
      });
      html += '</div>';
    });
    $('runtimeClasses').innerHTML = html;
  }

  function renderRuntimeMetrics(source, sql) {
    var metrics = [
      ['源码引擎', source.loaded ? '已加载' : '未加载'],
      ['源码文件', (source.sourceFiles || []).length],
      ['类 / 函数', (source.classNames || []).length + ' / ' + (source.functionNames || []).length],
      ['重载次数', source.reloadCount || 0],
      ['GC 次数', source.gcCount || 0],
      ['存活对象', source.liveObjects || 0],
      ['上次运行', source.lastRun || '-'],
      ['SQL 类 / 对象', (sql.classCount || 0) + ' / ' + (sql.objectCount || 0)],
      ['WAL 序号', sql.logSeq == null ? '-' : sql.logSeq],
      ['运行目录', sql.runtimeDir || '-']
    ];
    $('runtimeMetrics').innerHTML = metrics.map(function (m) {
      return '<div class="metric"><b>' + escapeHtml(m[0]) + '</b><span>' + escapeHtml(m[1]) + '</span></div>';
    }).join('');
  }

  function renderExecutions(items) {
    if (!items.length) { $('runtimeExecutions').textContent = '// 暂无执行记录'; return; }
    $('runtimeExecutions').innerHTML = items.map(function (e) {
      var cls = e.ok ? 'exec-ok' : 'exec-err';
      var detail = e.detail ? String(e.detail).slice(0, 300) : '';
      return '<div class="exec-line ' + cls + '">[' + formatTime(e.at) + '] '
        + escapeHtml(e.kind) + ' ' + (e.ok ? 'OK' : 'ERR') + '  ' + escapeHtml(e.command)
        + (detail ? '\n    ' + escapeHtml(detail) : '') + '</div>';
    }).join('');
  }

  function formatTime(ms) {
    if (!ms) return '--:--:--';
    var d = new Date(ms);
    function two(n) { return n < 10 ? '0' + n : String(n); }
    return two(d.getHours()) + ':' + two(d.getMinutes()) + ':' + two(d.getSeconds());
  }

  function formatDirectoryResult(result) {
    if (!result) return '';
    var loaded = result.loaded || {};
    var executed = result.result || {};
    return '目录: ' + (loaded.directory || '-') + '\n'
      + '文件: ' + (loaded.files || []).join(', ') + '\n'
      + '输出: ' + ((executed.output || []).join(' | ') || '(无)') + '\n'
      + '返回: ' + (executed.return == null ? '-' : executed.return);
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
