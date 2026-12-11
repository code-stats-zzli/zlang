(function () {
  'use strict';
  var App = window.ZApp;

  var selectedClass = null;
  var currentStatus = null;
  var lastLoop = null;
  var lastSource = {};
  var lastSql = {};
  var activeLogTab = 'logs';
  var logCleared = false;
  var treeState = { source: {}, classes: {} };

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

      // 中心分页：数据属性 / SQL 执行
      var centerTabs = document.querySelectorAll('#centerTabs .subtab');
      centerTabs.forEach(function (tab) {
        tab.addEventListener('click', function () {
          centerTabs.forEach(function (t) { t.classList.remove('active'); });
          tab.classList.add('active');
          document.querySelectorAll('#runtimeShell .subpanel').forEach(function (p) {
            p.classList.toggle('active', p.dataset.subtab === tab.dataset.subtab);
          });
        });
      });

      // 日志分页：运行日志 / 执行记录 / 源码输出 / 循环实例
      var logTabs = document.querySelectorAll('#logTabs .logtab');
      logTabs.forEach(function (tab) {
        tab.addEventListener('click', function () {
          logTabs.forEach(function (t) { t.classList.remove('active'); });
          tab.classList.add('active');
          activeLogTab = tab.dataset.logtab;
          logCleared = false;
          renderLogs(currentStatus ? currentStatus.logs || [] : []);
        });
      });

      App.$('refreshRuntimeBtn').onclick = function () { logCleared = false; App.refreshStatus(); };
      App.$('clearLogBtn').onclick = function () {
        logCleared = true;
        App.$('runtimeLog').textContent = '// 视图已清空，等待下一次刷新';
      };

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
        App.api(path, { sessionId: App.sessionId }, function (data) {
          if (!data.ok) App.$('loopState').textContent = data.error || '操作失败';
          App.refreshStatus();
        });
      };

      App.$('editClassBtn').onclick = function () {
        var cls = findSelectedClass();
        if (cls) openClassEditor(cls);
      };

      App.$('copyDdlBtn').onclick = function () {
        var cls = findSelectedClass();
        if (!cls) return;
        var btn = App.$('copyDdlBtn');
        App.copyText(cls.ddl || '', function (ok) {
          var old = btn.textContent;
          btn.textContent = ok ? '已复制 ✓' : '复制失败';
          setTimeout(function () { btn.textContent = old; }, 1500);
        });
      };

      bindDock();
    }
  });

  // ---------- 日志窗口：上下拖动 + 下方/右方切换 ----------
  function bindDock() {
    var shell = App.$('runtimeShell');
    var handle = App.$('dockHandle');
    var toggle = App.$('dockToggleBtn');
    var dragging = false;
    var start = 0;
    var startSize = 0;
    var vertical = true;

    function currentVertical() { return !shell.classList.contains('dock-right'); }

    handle.addEventListener('mousedown', function (e) {
      dragging = true;
      vertical = currentVertical();
      start = vertical ? e.clientY : e.clientX;
      var rect = App.$('logDock').getBoundingClientRect();
      startSize = vertical ? rect.height : rect.width;
      e.preventDefault();
    });
    window.addEventListener('mousemove', function (e) {
      if (!dragging) return;
      var pos = vertical ? e.clientY : e.clientX;
      var delta = start - pos; // 向上/向左拖 => 日志区变大
      var size = Math.max(140, startSize + delta);
      var max = vertical ? window.innerHeight * 0.7 : window.innerWidth * 0.6;
      if (size > max) size = max;
      if (vertical) shell.style.setProperty('--dock-height', Math.round(size) + 'px');
      else shell.style.setProperty('--dock-width', Math.round(size) + 'px');
    });
    window.addEventListener('mouseup', function () { dragging = false; });

    toggle.onclick = function () {
      var toRight = !shell.classList.contains('dock-right');
      shell.classList.toggle('dock-right', toRight);
      shell.classList.toggle('dock-bottom', !toRight);
      toggle.textContent = toRight ? '停靠：右方' : '停靠：下方';
      if (toRight) shell.style.setProperty('--dock-width', '320px');
      else shell.style.setProperty('--dock-height', '220px');
    };
    shell.classList.add('dock-bottom');
  }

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
    App.$('classSummary').textContent = '类 ' + (lastSql.classCount || 0) + ' · 对象 ' + (lastSql.objectCount || 0);

    var sourceFiles = lastSource.sourceFiles || [];
    var classNames = lastSource.classNames || [];
    App.$('sourceFileSummary').textContent = '文件 ' + sourceFiles.length + ' · 类 ' + classNames.length;

    renderSourceTree(status.directories || {}, sourceFiles, classNames);
    renderClassTree();
    renderClassDetail(findSelectedClass());
    renderLoop(lastLoop);
    renderLogs(status.logs || []);
  }

  // ---------- 源码目录树（可展开）：文件 + 从源码加载的类 ----------
  function renderSourceTree(dirs, sourceFiles, classNames) {
    var root = dirs.source;
    var children = [];
    if (root && root.children && root.children.length) {
      root.children.forEach(function (c) {
        children.push({
          key: 'file:' + c.name,
          label: c.name,
          meta: c.type === 'dir' ? '目录' : '源码',
          leaf: c.type !== 'dir',
          kind: c.type === 'dir' ? 'dir' : 'source',
          children: []
        });
      });
    } else {
      sourceFiles.forEach(function (name) {
        children.push({ key: 'file:' + name, label: name, meta: '源码', leaf: true, kind: 'source', children: [] });
      });
    }
    var classChildren = classNames.map(function (name) {
      return { key: 'sclass:' + name, label: name, meta: '类', leaf: true, kind: 'class', children: [] };
    });
    children.push({
      key: 'group:classes', label: '源码类', meta: String(classChildren.length),
      leaf: false, kind: 'group', children: classChildren
    });
    var fnChildren = (lastSource.functionNames || []).map(function (name) {
      return { key: 'sfunc:' + name, label: name + '()', meta: '函数', leaf: true, kind: 'source', children: [] };
    });
    children.push({
      key: 'group:functions', label: '顶层函数', meta: String(fnChildren.length),
      leaf: false, kind: 'group', children: fnChildren
    });
    renderTree(App.$('sourceTree'), children, 'source', null);
  }

  // ---------- 类列表树（可展开）：类 > 字段 / 方法 / 实例 / 引用 ----------
  function renderClassTree() {
    var classes = lastSql.classes || [];
    if (!selectedClass || !classes.some(function (c) { return c.name === selectedClass; })) {
      selectedClass = classes.length ? classes[0].name : null;
    }
    var nodes = classes.map(function (c) {
      var fields = (c.fields || []).map(function (f) {
        return { key: 'f:' + c.name + ':' + f.name, label: f.name + ' : ' + f.type,
          meta: '=' + f.default, leaf: true, kind: 'field', children: [] };
      });
      var methods = (c.methods || []).map(function (m) {
        return { key: 'm:' + c.name + ':' + m.name, label: m.name + '()',
          meta: m.descriptor || '', leaf: true, kind: 'method', children: [] };
      });
      var objects = (c.objects || []).map(function (o) {
        var vals = o.values || {};
        var text = Object.keys(vals).map(function (k) { return k + '=' + vals[k]; }).join(', ');
        return { key: 'o:' + o.oid, label: o.oid, meta: text, leaf: true, kind: 'object', children: [] };
      });
      var refs = c.references || {};
      var refLines = [];
      (refs.typeOut || []).forEach(function (r) { refLines.push(r.field + ' → ' + r.target); });
      (refs.typeIn || []).forEach(function (r) { refLines.push(r.class + '.' + r.field + ' → ' + c.name); });
      (refs.objectRefs || []).forEach(function (r) { refLines.push(r.oid + '.' + r.field + ' → ' + r.target); });
      var refNodes = refLines.map(function (line, i) {
        return { key: 'r:' + c.name + ':' + i, label: line, meta: '', leaf: true, kind: 'ref', children: [] };
      });
      return {
        key: 'c:' + c.name,
        label: c.name,
        meta: 'v' + c.version + ' · ' + c.instances + ' 实例',
        leaf: false,
        kind: 'class',
        selected: c.name === selectedClass,
        children: [
          { key: 'g-f:' + c.name, label: '字段', meta: String(c.fields.length), leaf: false, kind: 'group', children: fields },
          { key: 'g-m:' + c.name, label: '方法', meta: String(c.methods.length), leaf: false, kind: 'group', children: methods },
          { key: 'g-o:' + c.name, label: '实例数据', meta: String(c.instances), leaf: false, kind: 'group', children: objects },
          { key: 'g-r:' + c.name, label: '引用关系', meta: String(refLines.length), leaf: false, kind: 'group', children: refNodes }
        ]
      };
    });
    renderTree(App.$('classTree'), nodes, 'classes', function (name) {
      selectedClass = name;
      renderClassTree();
      renderClassDetail(findSelectedClass());
    });
  }

  function renderTree(container, nodes, stateKey, onSelect) {
    if (!container) return;
    container.innerHTML = '';
    if (!nodes.length) {
      var empty = document.createElement('div');
      empty.className = 'muted';
      empty.textContent = stateKey === 'classes' ? '暂无运行类' : '暂无已加载源码';
      container.appendChild(empty);
      return;
    }
    nodes.forEach(function (node) { container.appendChild(buildTreeNode(node, 0, stateKey, onSelect)); });
  }

  function buildTreeNode(node, depth, stateKey, onSelect) {
    var row = document.createElement('div');
    row.className = 'tree-node';
    row.style.paddingLeft = (depth * 14) + 'px';

    var caret = document.createElement('span');
    caret.className = 'tree-caret';
    if (node.leaf) {
      caret.textContent = '·';
      caret.classList.add('leaf');
    } else {
      var expanded = !!treeState[stateKey][node.key];
      caret.textContent = expanded ? '▾' : '▸';
      caret.setAttribute('role', 'button');
      caret.onclick = function () {
        treeState[stateKey][node.key] = !treeState[stateKey][node.key];
        renderClassTreeIfNeeded();
        refreshSelf();
      };
      function refreshSelf() {
        var parent = row.parentNode;
        if (!parent) return;
        var sibling = row.nextSibling;
        var childrenNode = sibling && sibling.classList && sibling.classList.contains('tree-children') ? sibling : null;
        var isExpanded = !!treeState[stateKey][node.key];
        caret.textContent = isExpanded ? '▾' : '▸';
        if (childrenNode) childrenNode.style.display = isExpanded ? '' : 'none';
      }
    }
    row.appendChild(caret);

    var label = document.createElement('span');
    label.className = 'tree-label kind-' + node.kind + (node.selected ? ' selected' : '');
    label.textContent = node.label;
    label.title = node.label;
    if (node.kind === 'class' && onSelect) {
      label.setAttribute('role', 'button');
      label.onclick = function () { onSelect(node.label); };
      label.ondblclick = function () {
        var cls = findSelectedClass();
        if (cls) openClassEditor(cls);
      };
    }
    row.appendChild(label);

    if (node.meta) {
      var meta = document.createElement('span');
      meta.className = 'tree-meta';
      meta.textContent = node.meta;
      row.appendChild(meta);
    }

    var frag = document.createDocumentFragment();
    frag.appendChild(row);
    if (!node.leaf && node.children && node.children.length) {
      var kids = document.createElement('div');
      kids.className = 'tree-children';
      kids.style.display = treeState[stateKey][node.key] ? '' : 'none';
      node.children.forEach(function (child) { kids.appendChild(buildTreeNode(child, depth + 1, stateKey, onSelect)); });
      frag.appendChild(kids);
    }
    return frag;
  }

  function renderClassTreeIfNeeded() { /* 树自身局部刷新，无需重建整棵树 */ }

  function findSelectedClass() {
    var classes = lastSql.classes || [];
    for (var i = 0; i < classes.length; i++) {
      if (classes[i].name === selectedClass) return classes[i];
    }
    return null;
  }

  function renderClassDetail(cls) {
    var edit = App.$('editClassBtn');
    var copy = App.$('copyDdlBtn');
    if (!cls) {
      App.$('classDetail').innerHTML = '<div class="muted empty">请从左侧「类列表」选择一个类，查看字段、方法、实例数据、引用关系与 DDL。</div>';
      edit.disabled = true;
      copy.disabled = true;
      return;
    }
    edit.disabled = false;
    copy.disabled = false;
    App.$('detailTitle').textContent = cls.name + ' · 数据属性 / DDL';

    var refs = cls.references || {};
    var html = '<div class="detail-head"><b>' + App.escapeHtml(cls.name) + '</b>'
      + '<span class="badge on">v' + App.escapeHtml(cls.version) + '</span>'
      + '<span class="badge">实例 ' + cls.instances + '</span>'
      + '<span class="badge">字段 ' + cls.fieldCount + '</span>'
      + '<span class="badge">方法 ' + cls.methodCount + '</span></div>';

    html += '<h4>实例数据</h4>';
    var objectRows = (cls.objects || []).map(function (o) {
      var values = o.values || {};
      var cols = Object.keys(values).map(function (k) { return k + ' = ' + values[k]; });
      return ['@' + o.oid, cols.join(' · ')];
    });
    html += table(['OID', '字段值'], objectRows, '暂无实例');
    if (cls.truncated) html += '<div class="muted">实例较多，仅显示前 50 个。</div>';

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

    html += '<h4>引用关系</h4>';
    html += '<div class="ref-grid">'
      + refBlock('类型引用（出）', (refs.typeOut || []).map(function (r) { return r.field + ' → ' + r.target; }))
      + refBlock('类型引用（入）', (refs.typeIn || []).map(function (r) { return r.class + '.' + r.field + ' → ' + cls.name; }))
      + refBlock('实例引用', (refs.objectRefs || []).map(function (r) { return r.oid + '.' + r.field + ' → ' + r.target + ' (' + r.targetClass + ')'; }))
      + '</div>';

    html += '<h4>DDL（可复制，可直接应用到下方弹窗）</h4>'
      + '<div class="ddl-box" id="classDdlBox">' + App.escapeHtml(cls.ddl || '') + '</div>';

    App.$('classDetail').innerHTML = html;
    var box = App.$('classDdlBox');
    if (box) {
      box.style.cursor = 'copy';
      box.title = '点击复制 DDL';
      box.onclick = function () {
        App.copyText(cls.ddl || '', function (ok) {
          var old = box.textContent;
          box.textContent = ok ? '✓ 已复制 DDL 到剪贴板' : '复制失败，请手动选择文本';
          setTimeout(function () { box.textContent = old; }, 1200);
        });
      };
    }
  }

  function table(heads, rows, emptyText) {
    if (!rows.length) return '<div class="muted">' + App.escapeHtml(emptyText) + '</div>';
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
  }

  function renderLogs(logs) {
    if (logCleared) return;
    var out = App.$('runtimeLog');
    var lines = [];
    if (activeLogTab === 'logs') {
      lines = (logs || []).map(function (l) {
        return '[' + App.formatTime(l.at) + '] [' + (l.kind || 'info') + '] ' + (l.message || '');
      });
      if (!lines.length) lines = ['// 暂无运行日志'];
    } else if (activeLogTab === 'executions') {
      var execs = (currentStatus && currentStatus.executions) || [];
      lines = execs.map(function (e) {
        return '[' + App.formatTime(e.at) + '] [' + (e.ok ? 'OK' : 'ERR') + '] [' + (e.kind || 'exec') + '] '
          + (e.command || '') + (e.detail ? '  →  ' + e.detail : '');
      });
      if (!lines.length) lines = ['// 暂无执行记录'];
    } else if (activeLogTab === 'output') {
      lines = ((lastSource && lastSource.output) || []).slice();
      if (!lines.length) lines = ['// 暂无源码输出'];
    } else if (activeLogTab === 'loop') {
      lines = [
        '循环实例 · TickCounter.step()',
        '状态: ' + (lastLoop.running ? '执行中' : (lastLoop.cycles ? '已停止' : '未启动')),
        '次数: ' + (lastLoop.cycles || 0) + ' / 到 ' + (lastLoop.resetAt || 100) + ' 后归零',
        '当前 tick: ' + (lastLoop.current == null ? '-' : lastLoop.current),
        '目标对象: ' + (lastLoop.oid || '-') + '  间隔: 2s',
        '最近消息: ' + (lastLoop.lastMessage || '-')
      ];
      if (lastLoop.error) lines.push('错误: ' + lastLoop.error);
    }
    out.textContent = lines.join('\n');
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
