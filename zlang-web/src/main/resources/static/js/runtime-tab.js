(function () {
  'use strict';
  var App = window.ZApp;

  var selectedClass = null;
  var currentStatus = null;
  var lastLoop = null;
  var lastSource = {};
  var lastSql = {};

  var FALLBACK_DIRS = [
    { id: 'v2-directory', title: '多文件目录 · Java 语法' },
    { id: 'dynamic-render', title: '动态渲染 · 热重载演示' }
  ];

  var RUNTIME_SQL_EXAMPLES = [
    { id: 'rt-loop', title: '循环实例 · TickCounter', code:
'CREATE OR REPLACE CLASS TickCounter FROM SOURCE $$public class TickCounter {\n' +
'  private int tick = 0;\n' +
'  public TickCounter(int tick) { this.tick = tick; }\n' +
'  public int step() {\n' +
'    this.tick = this.tick + 1;\n' +
'    if (this.tick > 100) { this.tick = 0; }\n' +
'    return this.tick;\n' +
'  }\n' +
'  public int reset() { this.tick = 0; return this.tick; }\n' +
'}$$;\n' +
'INSERT INTO TickCounter (tick) VALUES (0);\n' +
'RUN CLASS TickCounter CALL step();\n' +
'SELECT OID, tick FROM TickCounter;' },
    { id: 'rt-live-alter', title: '运行中新增/修改类', code:
'CREATE OR REPLACE CLASS LiveNote (n int DEFAULT 0);\n' +
'INSERT INTO LiveNote (n) VALUES (1);\n' +
'ALTER CLASS LiveNote ADD FIELD level int DEFAULT 0;\n' +
'UPDATE LiveNote SET level = 7;\n' +
'SELECT OID, n, level FROM LiveNote;' },
    { id: 'rt-refs', title: '引用关系 · Node / Edge', code:
'CREATE OR REPLACE CLASS Node (id int DEFAULT 0);\n' +
'CREATE OR REPLACE CLASS Edge (fromNode Node, toNode Node, weight int DEFAULT 1);\n' +
'INSERT INTO Node (id) VALUES (1);\n' +
'INSERT INTO Node (id) VALUES (2);\n' +
'INSERT INTO Edge (fromNode, toNode, weight) VALUES (@1, @2, 7);\n' +
'SELECT OID, fromNode, toNode, weight FROM Edge;' }
  ];

  var TYPES = ['byte', 'short', 'int', 'long', 'float', 'double', 'char', 'boolean'];

  App.register('runtime', {
    init: function () {
      App.fillSelect(App.$('runtimeSqlExample'), RUNTIME_SQL_EXAMPLES,
        function (item) { return item.code; }, 'runtimeSqlCode');
      fillDirSelect(FALLBACK_DIRS);

      App.on('directories', fillDirSelect);
      App.on('status', renderStatus);

      App.$('refreshRuntimeBtn').onclick = function () { App.refreshStatus(); };
      App.$('loadDirBtn').onclick = function () {
        var dir = App.$('runtimeDirSelect').value;
        if (!dir) { App.$('dirRunOut').textContent = '请先选择目录'; return; }
        App.$('dirRunOut').textContent = '加载并运行中…';
        App.api('/api/source/directory', { sessionId: App.sessionId, dir: dir }, function (data) {
          App.$('dirRunOut').textContent = data.ok ? App.formatDirectoryResult(data.result) : App.format(data);
          App.refreshStatus();
        });
      };

      App.$('runRuntimeSqlBtn').onclick = function () {
        var out = App.$('runtimeSqlOut');
        out.textContent = '执行中…';
        App.runSql(App.$('runtimeSqlCode').value, function (data) {
          out.textContent = data.ok ? App.formatSqlResults(data.results) : App.format(data);
          App.refreshStatus();
        });
      };

      App.$('liveLoopBtn').onclick = function () {
        var running = lastLoop && lastLoop.running;
        var path = running ? '/api/live/stop' : '/api/live/start';
        App.$('loopDetail').textContent = running ? '正在停止…' : '正在启动…';
        App.api(path, { sessionId: App.sessionId }, function (data) {
          if (!data.ok) App.$('loopDetail').textContent = App.format(data);
          App.refreshStatus();
        });
      };

      App.$('editClassBtn').onclick = function () {
        var cls = findSelectedClass();
        if (cls) openClassEditor(cls);
      };
    }
  });

  function fillDirSelect(items) {
    var sel = App.$('runtimeDirSelect');
    if (!sel || !items) return;
    var current = sel.value;
    sel.innerHTML = '';
    items.forEach(function (item) {
      var option = document.createElement('option');
      option.value = item.id;
      option.textContent = item.title;
      sel.appendChild(option);
    });
    if (current) sel.value = current;
  }

  function renderStatus(status) {
    currentStatus = status;
    lastSource = status.sourceEngine || {};
    lastSql = status.sqlEngine || {};
    lastLoop = status.liveLoop || {};

    App.$('runtimeClock').textContent = status.at ? App.formatTime(status.at) : '--:--:--';
    App.$('statusText').textContent = '会话 ' + (App.sessionId || '') + ' · 类 ' + lastSql.classCount
      + ' · 对象 ' + lastSql.objectCount + ' · ' + (lastSource.lastRun || '未运行');
    App.$('statusSummary').textContent = lastLoop.running
      ? '循环执行中 · 第 ' + lastLoop.cycles + ' 次'
      : (lastLoop.cycles ? '循环已停止 · ' + lastLoop.cycles + ' 次' : '循环未启动');
    App.$('statusSummary').className = 'badge' + (lastLoop.running ? ' on' : '');
    App.$('classSummary').textContent = '类 ' + (lastSql.classCount || 0)
      + ' · 对象 ' + (lastSql.objectCount || 0);

    renderDirTree(status.directories || {});
    renderClassList();
    renderLoop(lastLoop);
    renderLogs(status.logs || []);
  }

  function renderDirTree(dirs) {
    var lines = [];
    appendTreeRoot('源码加载', dirs.source, lines, 40);
    appendTreeRoot('运行目录', dirs.runtime, lines, 40);
    App.$('dirTree').textContent = lines.length ? lines.join('\n') : '// 暂无目录结构';
  }

  function appendTreeRoot(label, root, lines, cap) {
    if (!root) return;
    lines.push('[' + label + '] ' + (root.name || '') + '  ' + (root.path || ''));
    appendTreeRows(root.children || [], 1, lines, cap);
    if (root.error) lines.push('  ! ' + root.error);
    if (root.truncated) lines.push('  ... 仅显示部分');
  }

  function appendTreeRows(children, depth, lines, cap) {
    var shown = Math.min(children.length, cap);
    for (var i = 0; i < shown; i++) {
      var child = children[i];
      var tag = child.type === 'dir' ? '[D]' : (child.type === 'source' ? '[S]' : '[F]');
      var size = child.size ? ' ' + child.size + 'B' : '';
      lines.push('  '.repeat(depth) + tag + ' ' + child.name + size);
    }
    if (children.length > shown) lines.push('  '.repeat(depth) + '... 共 ' + children.length + ' 项');
  }

  function renderClassList() {
    var classes = lastSql.classes || [];
    if (!selectedClass || !classes.some(function (c) { return c.name === selectedClass; })) {
      selectedClass = classes.length ? classes[0].name : null;
    }

    var sourceClasses = lastSource.classNames || [];
    var html = '<div class="muted">源码类 ' + sourceClasses.length + ' · 函数 '
      + (lastSource.functionNames || []).length + '</div><div class="chip-row">';
    sourceClasses.forEach(function (name) {
      html += '<span class="chip">[源码] ' + App.escapeHtml(name) + '</span>';
    });
    html += '</div><div class="muted" style="margin-top:10px">SQL 运行类 · 点击查看详情</div>';

    if (!classes.length) {
      html += '<div class="muted empty">暂无运行类，可执行下方 SQL 或启动循环实例。</div>';
    }
    classes.forEach(function (c) {
      var active = c.name === selectedClass ? ' active' : '';
      html += '<button type="button" class="runtime-class-item' + active + '" data-class="' + App.escapeHtml(c.name) + '">'
        + '<b>' + App.escapeHtml(c.name) + '</b>'
        + '<span>v' + App.escapeHtml(c.version) + ' · ' + c.instances + ' 实例 · '
        + c.fieldCount + ' 字段 / ' + c.methodCount + ' 方法</span></button>';
    });

    var container = App.$('runtimeClassList');
    container.innerHTML = html;
    container.onclick = function (e) {
      var button = e.target.closest('[data-class]');
      if (!button) return;
      selectedClass = button.dataset.class;
      renderClassList();
      renderClassDetail(findSelectedClass());
    };
    renderClassDetail(findSelectedClass());
  }

  function findSelectedClass() {
    var classes = lastSql.classes || [];
    for (var i = 0; i < classes.length; i++) {
      if (classes[i].name === selectedClass) return classes[i];
    }
    return null;
  }

  function renderClassDetail(cls) {
    var edit = App.$('editClassBtn');
    if (!cls) {
      App.$('classDetail').innerHTML = '<div class="muted empty">请选择左侧运行类，查看字段、方法、实例数据与引用关系。</div>';
      edit.disabled = true;
      return;
    }
    edit.disabled = false;
    var refs = cls.references || {};
    var html = '<div class="detail-head"><b>' + App.escapeHtml(cls.name) + '</b>'
      + '<span class="badge on">v' + App.escapeHtml(cls.version) + '</span>'
      + '<span class="badge">实例 ' + cls.instances + '</span>'
      + '<span class="badge">字段 ' + cls.fieldCount + '</span>'
      + '<span class="badge">方法 ' + cls.methodCount + '</span></div>';

    html += '<h4>字段</h4>';
    html += table(['字段', '类型', '默认值', '槽位', '引用'], (cls.fields || []).map(function (f) {
      return [f.name, f.type, f.default, f.slot, f.reference || '-'];
    }), '暂无字段');

    html += '<h4>方法</h4>';
    if (!(cls.methods || []).length) {
      html += '<div class="muted">暂无方法</div>';
    } else {
      cls.methods.forEach(function (m) {
        html += '<div class="method-item"><b>' + App.escapeHtml(m.name) + '</b>'
          + '<span class="badge">' + App.escapeHtml(m.descriptor || '') + '</span>'
          + '<pre class="method-src">' + App.escapeHtml(m.source || '') + '</pre></div>';
      });
    }

    html += '<h4>实例数据</h4>';
    var objectRows = (cls.objects || []).map(function (o) {
      var values = o.values || {};
      return ['@' + o.oid].concat(Object.keys(values).map(function (k) {
        return k + ' = ' + values[k];
      }));
    });
    html += table(['OID', '字段值'], objectRows, '暂无实例');
    if (cls.truncated) html += '<div class="muted">实例较多，仅显示前 50 个。</div>';

    html += '<h4>引用关系</h4>';
    html += '<div class="ref-grid">'
      + refBlock('类型引用（出）', (refs.typeOut || []).map(function (r) { return r.field + ' → ' + r.target; }))
      + refBlock('类型引用（入）', (refs.typeIn || []).map(function (r) { return r.class + '.' + r.field + ' → ' + cls.name; }))
      + refBlock('实例引用', (refs.objectRefs || []).map(function (r) { return r.oid + '.' + r.field + ' → ' + r.target + ' (' + r.targetClass + ')'; }))
      + '</div>';
    App.$('classDetail').innerHTML = html;
  }

  function table(heads, rows, empty) {
    if (!rows.length) return '<div class="muted">' + App.escapeHtml(empty) + '</div>';
    var html = '<div class="table-wrap"><table><thead><tr>';
    heads.forEach(function (h) { html += '<th>' + App.escapeHtml(h) + '</th>'; });
    html += '</tr></thead><tbody>';
    rows.forEach(function (row) {
      html += '<tr>';
      row.forEach(function (cell) { html += '<td>' + App.escapeHtml(cell) + '</td>'; });
      html += '</tr>';
    });
    return html + '</tbody></table></div>';
  }

  function refBlock(title, items) {
    var body = items.length ? items.map(App.escapeHtml).join('<br>') : '<span class="muted">无</span>';
    return '<div class="ref-block"><b>' + App.escapeHtml(title) + '</b><div>' + body + '</div></div>';
  }

  function renderLoop(loop) {
    var btn = App.$('liveLoopBtn');
    if (loop.running) {
      btn.textContent = '⏸ 执行中 · 点击停止';
      btn.className = 'btn danger';
    } else {
      btn.textContent = '▶ 执行循环实例';
      btn.className = 'btn primary';
    }
    App.$('loopState').textContent = loop.running
      ? '第 ' + loop.cycles + ' 次 · tick ' + loop.current
      : (loop.cycles ? '已停止 · ' + loop.cycles + ' 次' : '未启动');
    App.$('loopDetail').textContent = (loop.lastMessage || '未启动')
      + '\n目标 ' + (loop.oid || '-') + ' · 间隔 2s · 到 ' + (loop.resetAt || 100) + ' 后归零'
      + (loop.error ? '\n错误: ' + loop.error : '');
  }

  function renderLogs(logs) {
    var lines = logs.map(function (l) {
      return '[' + App.formatTime(l.at) + '] [' + (l.kind || 'info') + '] ' + (l.message || '');
    });
    var out = App.$('runtimeLog');
    out.textContent = lines.length ? lines.join('\n') : '// 暂无运行日志';
    out.scrollTop = out.scrollHeight;
  }

  function openClassEditor(cls) {
    var content = document.createElement('div');
    content.className = 'modal-grid';
    var typeOptions = TYPES.concat(classNames().filter(function (n) { return TYPES.indexOf(n) < 0; }));
    content.innerHTML = ''
      + '<label>可执行 DDL（改完点「应用 DDL」）'
      + '<textarea id="classDdlText" class="modal-code">' + App.escapeHtml(cls.ddl || '') + '</textarea></label>'
      + '<label>渲染源码（只读）<textarea id="classSourceText" class="modal-code" readonly>'
      + App.escapeHtml(cls.source || '') + '</textarea></label>'
      + '<div class="form-row">'
      + '<label>新增字段<input id="newFieldName" type="text" placeholder="字段名"></label>'
      + '<label>类型<select id="newFieldType">' + options(typeOptions) + '</select></label>'
      + '<label>默认值<input id="newFieldDefault" type="text" placeholder="0 / true / 留空"></label>'
      + '</div>'
      + '<div class="form-row">'
      + '<label>修改字段<select id="modifyFieldName">' + options((cls.fields || []).map(function (f) { return f.name; })) + '</select></label>'
      + '<label>新类型<select id="modifyFieldType">' + options(typeOptions) + '</select></label>'
      + '</div>'
      + '<label>新增方法名<input id="newMethodName" type="text" placeholder="例如 mark"></label>'
      + '<label>方法源码<textarea id="newMethodSource" class="modal-code">public int mark() { return 1; }</textarea></label>'
      + '<div class="modal-actions-inline"><b>已有字段</b>'
      + (cls.fields || []).map(function (f) {
          return '<button type="button" class="btn ghost mini" data-drop-field="' + App.escapeHtml(f.name) + '">删除 ' + App.escapeHtml(f.name) + '</button>';
        }).join('') + '</div>'
      + '<div class="modal-actions-inline"><b>已有方法</b>'
      + (cls.methods || []).map(function (m) {
          return '<button type="button" class="btn ghost mini" data-drop-method="' + App.escapeHtml(m.name) + '">删除 ' + App.escapeHtml(m.name) + '</button>';
        }).join('') + '</div>'
      + '<pre id="classModalResult" class="mini-out">// 等待操作</pre>';

    content.querySelectorAll('[data-drop-field]').forEach(function (button) {
      button.onclick = function () {
        applySql('ALTER CLASS ' + cls.name + ' DROP FIELD ' + button.dataset.dropField + ';', '字段已删除');
      };
    });
    content.querySelectorAll('[data-drop-method]').forEach(function (button) {
      button.onclick = function () {
        applySql('ALTER CLASS ' + cls.name + ' DROP METHOD ' + button.dataset.dropMethod + ';', '方法已删除');
      };
    });

    App.openModal('编辑类 · ' + cls.name, content, [
      { label: '应用 DDL', primary: true, onClick: function () {
        applySql(App.$('classDdlText').value, 'DDL 已应用');
      } },
      { label: '新增字段', onClick: function () {
        var name = App.$('newFieldName').value.trim();
        if (!name) return modalError('请填写字段名');
        var type = App.$('newFieldType').value;
        var def = App.$('newFieldDefault').value.trim();
        var sql = 'ALTER CLASS ' + cls.name + ' ADD FIELD ' + name + ' ' + type
          + (def ? ' DEFAULT ' + def : '') + ';';
        applySql(sql, '字段已新增');
      } },
      { label: '修改字段类型', onClick: function () {
        var field = cls.fields.filter(function (f) { return f.name === App.$('modifyFieldName').value; })[0];
        if (!field) return modalError('请选择字段');
        var next = App.$('modifyFieldType').value;
        var sql = 'ALTER CLASS ' + cls.name + ' MODIFY FIELD ' + field.name
          + ' FROM ' + field.type + ' TO ' + next + ';';
        applySql(sql, '字段类型已修改');
      } },
      { label: '新增方法', onClick: function () {
        var name = App.$('newMethodName').value.trim();
        var source = App.$('newMethodSource').value.trim();
        if (!name || !source) return modalError('请填写方法名与方法源码');
        var sql = 'ALTER CLASS ' + cls.name + ' ADD METHOD ' + name + ' AS $$' + source + '$$;';
        applySql(sql, '方法已新增');
      } },
      { label: '关闭', onClick: App.closeModal }
    ]);
  }

  function applySql(sql, success) {
    var out = App.$('classModalResult');
    if (out) out.textContent = '执行中…';
    App.runSql(sql, function (data) {
      var message = data.ok ? success + '\n' + App.formatSqlResults(data.results) : App.format(data);
      if (out) out.textContent = message;
      App.refreshStatus();
    });
  }

  function modalError(message) {
    var out = App.$('classModalResult');
    if (out) out.textContent = message;
  }

  function classNames() {
    return (lastSql.classes || []).map(function (c) { return c.name; });
  }

  function options(items) {
    return items.map(function (item) {
      return '<option value="' + App.escapeHtml(item) + '">' + App.escapeHtml(item) + '</option>';
    }).join('');
  }
})();
