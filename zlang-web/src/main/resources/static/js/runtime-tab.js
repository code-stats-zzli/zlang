(function () {
  'use strict';
  var App = window.ZApp;

  var selectedClass = null;
  var currentStatus = null;
  var lastSource = {};
  var lastSql = {};
  var lastLoop = null;
  var treeState = { classes: {} };
  var logCleared = false;
  var sourceBrowser = [];
  var modalClassName = null;

  var FALLBACK_BROWSER = [
    { id: 'v2-directory', title: '多文件目录 · Java 语法', files: [] },
    { id: 'dynamic-render', title: '动态渲染 · 热重载演示', files: [] }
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

      // 中栏顶层：类 / SQL；类下四页，SQL 下两页（SQL 执行 / 代码）
      bindToplevelTabs();
      bindSubTabs('#classTabs .subtab', '.toplevel-panel[data-toptab="class"] .subpanel');
      bindSubTabs('#sqlTabs .subtab', '.toplevel-panel[data-toptab="sql"] .subpanel');
      // 底部日志：运行日志 / SQL执行 / 执行记录 / 循环实例
      bindTabs('#logTabs .logtab', '#logDock .log-panel', 'logtab');

      App.on('status', renderStatus);

      App.$('refreshRuntimeBtn').onclick = function () {
        logCleared = false;
        loadSourceBrowser();
        App.refreshStatus();
      };
      App.$('clearLogBtn').onclick = function () {
        logCleared = true;
        var active = document.querySelector('#logDock .log-panel.active');
        if (active && active.tagName === 'PRE') active.textContent = '// 视图已清空，等待下一次刷新';
      };

      // SQL 执行结果只进底部「SQL执行」日志，中栏不再保留结果块
      App.$('runRuntimeSqlBtn').onclick = function () {
        App.runSql(App.$('runtimeSqlCode').value, function () {
          activateLogTab('sqllogs');
          App.refreshStatus();
        });
      };

      // 代码页：目录/单文件查看 + 仅按类完整加载
      App.$('codeDirSelect').onchange = function () { fillCodeFileSelect(); syncFileClass(); };
      App.$('codeFileSelect').onchange = syncFileClass;
      App.$('codeViewBtn').onclick = viewSelectedSource;
      App.$('codeLoadBtn').onclick = loadSelectedSource;
      loadSourceBrowser();

      App.$('liveLoopBtn').onclick = function () {
        var running = lastLoop && lastLoop.running;
        var path = running ? '/api/live/stop' : '/api/live/start';
        App.api(path, { sessionId: App.sessionId }, function (data) {
          if (!data.ok) App.$('loopState').textContent = data.error || '操作失败';
          App.refreshStatus();
        });
      };

      // 当前类 DDL 不再占独立面板，统一由弹窗查看/复制/修改
      App.$('classDdlBtn').onclick = function () {
        var cls = findSelectedClass();
        if (cls) openClassEditor(cls);
      };

      bindDock();
    }
  });

  // ---------- 页签绑定 ----------
  function bindToplevelTabs() {
    var tabs = document.querySelectorAll('#runtimeTopTabs .toplevel-tab');
    tabs.forEach(function (tab) {
      tab.addEventListener('click', function () { activateTopTab(tab.dataset.toptab); });
    });
  }

  function activateTopTab(key) {
    var tabs = document.querySelectorAll('#runtimeTopTabs .toplevel-tab');
    var panels = document.querySelectorAll('#runtimeShell .toplevel-panel');
    tabs.forEach(function (t) { t.classList.toggle('active', t.dataset.toptab === key); });
    panels.forEach(function (p) { p.classList.toggle('active', p.dataset.toptab === key); });
  }

  function bindSubTabs(tabSelector, panelSelector) {
    var tabs = document.querySelectorAll(tabSelector);
    tabs.forEach(function (tab) {
      tab.addEventListener('click', function () { activateSubTab(tabSelector, panelSelector, tab.dataset.subtab); });
    });
  }

  function activateSubTab(tabSelector, panelSelector, key) {
    document.querySelectorAll(tabSelector).forEach(function (t) {
      t.classList.toggle('active', t.dataset.subtab === key);
    });
    document.querySelectorAll(panelSelector).forEach(function (p) {
      p.classList.toggle('active', p.dataset.subtab === key);
    });
  }

  function bindTabs(tabSelector, panelSelector, dataKey) {
    var tabs = document.querySelectorAll(tabSelector);
    var panels = document.querySelectorAll(panelSelector);
    tabs.forEach(function (tab) {
      tab.addEventListener('click', function () {
        tabs.forEach(function (t) { t.classList.remove('active'); });
        tab.classList.add('active');
        panels.forEach(function (p) { p.classList.toggle('active', p.dataset[dataKey] === tab.dataset[dataKey]); });
      });
    });
  }

  // ---------- 日志窗口：上下拖动 + 下方/右方切换 ----------
  function bindDock() {
    var shell = App.$('runtimeShell');
    var handle = App.$('dockHandle');
    var toggle = App.$('dockToggleBtn');
    var dragging = false;
    var start = 0;
    var startSize = 0;
    var vertical = true;

    handle.addEventListener('mousedown', function (e) {
      dragging = true;
      vertical = !shell.classList.contains('dock-right');
      start = vertical ? e.clientY : e.clientX;
      var rect = App.$('logDock').getBoundingClientRect();
      startSize = vertical ? rect.height : rect.width;
      e.preventDefault();
    });
    window.addEventListener('mousemove', function (e) {
      if (!dragging) return;
      var pos = vertical ? e.clientY : e.clientX;
      var size = Math.max(140, startSize + (start - pos));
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

  // ---------- 代码页：白名单目录 + 单文件 ----------
  function loadSourceBrowser() {
    App.api('/api/source/tree', null, function (data) {
      if (data.ok && Array.isArray(data.directories) && data.directories.length) {
        fillCodeDirSelect(data.directories);
      } else {
        fillCodeDirSelect(FALLBACK_BROWSER);
      }
    });
  }

  function fillCodeDirSelect(items) {
    sourceBrowser = items || [];
    var sel = App.$('codeDirSelect');
    if (!sel) return;
    var current = sel.value;
    sel.innerHTML = '';
    sourceBrowser.forEach(function (item) {
      var option = document.createElement('option');
      option.value = item.id;
      option.textContent = item.title;
      sel.appendChild(option);
    });
    if (current && sourceBrowser.some(function (i) { return i.id === current; })) sel.value = current;
    fillCodeFileSelect();
  }

  function currentBrowserDir() {
    var id = App.$('codeDirSelect') ? App.$('codeDirSelect').value : null;
    for (var i = 0; i < sourceBrowser.length; i++) {
      if (sourceBrowser[i].id === id) return sourceBrowser[i];
    }
    return null;
  }

  function selectedSourceFiles() {
    var dir = currentBrowserDir();
    if (!dir) return [];
    var file = App.$('codeFileSelect') ? App.$('codeFileSelect').value : '';
    if (!file) return dir.files || [];
    return (dir.files || []).filter(function (f) { return f.name === file; });
  }

  /** 当前文件（或整个目录）里的完整类名，供「当前类 DDL」入口实时跟随。 */
  function fileClassNames() {
    var text = selectedSourceFiles().map(function (f) { return f.content || ''; }).join('\n');
    var names = [];
    var pattern = /\b(?:public\s+)?class\s+([A-Za-z_$][\w$]*)/g;
    var match;
    while ((match = pattern.exec(text)) !== null) {
      if (names.indexOf(match[1]) < 0) names.push(match[1]);
    }
    return names;
  }

  function findClassByName(name) {
    var classes = lastSql.classes || [];
    for (var i = 0; i < classes.length; i++) {
      if (classes[i].name === name) return classes[i];
    }
    return null;
  }

  /**
   * 文件/目录切换后实时同步「当前类」：选中对应已注册类、刷新 DDL 按钮状态；
   * 若 DDL 弹窗正打开，同步刷新其中的 DDL 文本。
   */
  function syncFileClass(fromStatus) {
    var badge = App.$('codeCurrentClass');
    var btn = App.$('classDdlBtn');
    if (!badge || !btn) return;
    var names = fileClassNames();
    var name = names.length ? names[0] : null;
    var cls = name ? findClassByName(name) : findSelectedClass();
    if (cls && selectedClass !== cls.name) {
      selectedClass = cls.name;
      if (!fromStatus) {
        renderClassTree();
        renderClassPanels(cls);
      }
    }
    if (name) {
      badge.textContent = name + (cls ? ' · 当前类 DDL 已就绪' : ' · 未注册，请先加载并创建类');
    } else {
      badge.textContent = cls ? cls.name + ' · 当前类' : '未选中类';
    }
    btn.disabled = !cls;
    if (modalClassName && cls && modalClassName === cls.name) refreshModalDdl(cls);
  }

  function refreshModalDdl(cls) {
    var backdrop = App.$('modalBackdrop');
    var box = App.$('classDdlText');
    if (!backdrop || backdrop.hidden || !box || document.activeElement === box) return;
    box.value = cls.ddl || '';
    var src = App.$('classSourceText');
    if (src) src.value = cls.source || '';
  }

  function fillCodeFileSelect() {
    var dir = currentBrowserDir();
    var sel = App.$('codeFileSelect');
    if (!sel) return;
    var current = sel.value;
    sel.innerHTML = '';
    var all = document.createElement('option');
    all.value = '';
    all.textContent = '（整个目录）';
    sel.appendChild(all);
    (dir && dir.files ? dir.files : []).forEach(function (f) {
      var option = document.createElement('option');
      option.value = f.name;
      option.textContent = f.name;
      sel.appendChild(option);
    });
    if (current && (current === '' || (dir && dir.files || []).some(function (f) { return f.name === current; }))) {
      sel.value = current;
    }
    App.$('codeFileBadge').textContent = dir ? ((dir.files || []).length + ' 个文件') : '未选择';
    syncFileClass();
  }

  function viewSelectedSource() {
    var files = selectedSourceFiles();
    var file = App.$('codeFileSelect').value;
    var text = files.map(function (f) {
      return '// ===== ' + f.name + ' =====\n' + (f.content || '');
    }).join('\n\n');
    App.$('codeFileView').textContent = text || '// 没有可显示的源码文件';
    App.$('codeFileBadge').textContent = file || ('整个目录 · ' + files.length + ' 文件');
  }

  function loadSelectedSource() {
    var dirId = App.$('codeDirSelect').value;
    var file = App.$('codeFileSelect').value;
    var btn = App.$('codeLoadBtn');
    if (!dirId) { flashButton(btn, '请先选择目录'); return; }
    var label = btn.textContent;
    btn.textContent = '加载中…';
    App.api('/api/source/create-class', { sessionId: App.sessionId, dir: dirId, file: file }, function (data) {
      btn.textContent = label;
      if (!data.ok) { flashButton(btn, '注册失败 · 见 SQL 日志'); return; }
      var created = (data.result && data.result.created) || [];
      if (!created.length) flashButton(btn, '未发现完整类 · 见 SQL 日志');
      // 结果与摘要都由后端写入 SQL 日志，这里只负责同步当前类并刷新
      syncFileClass();
      activateLogTab('sqllogs');
      if (created.length) activateTopTab('class');
      App.refreshStatus();
    });
  }

  /** 按钮上的瞬时反馈，避免在页面里新增常驻日志块。 */
  function flashButton(btn, message) {
    var old = btn.textContent;
    btn.textContent = message;
    setTimeout(function () { btn.textContent = old; }, 1800);
  }

  function activateLogTab(key) {
    document.querySelectorAll('#logTabs .logtab').forEach(function (t) {
      t.classList.toggle('active', t.dataset.logtab === key);
    });
    document.querySelectorAll('#logDock .log-panel').forEach(function (p) {
      p.classList.toggle('active', p.dataset.logtab === key);
    });
  }

  // ---------- 状态刷新 ----------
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

    syncFileClass(true);
    renderClassTree();
    renderClassPanels(findSelectedClass());
    renderLoop(lastLoop);
    renderAllLogs(status);
  }

  // ---------- 类列表树：类 > 字段/方法/实例/引用 ----------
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
      return { key: 'c:' + c.name, label: c.name, meta: c.fieldCount + ' 字段 / ' + c.methodCount + ' 方法',
        leaf: false, kind: 'class', selectClass: c.name,
        children: [
          { key: 'g:fields:' + c.name, label: '字段', meta: String(fields.length), leaf: false, kind: 'group', children: fields },
          { key: 'g:methods:' + c.name, label: '方法', meta: String(methods.length), leaf: false, kind: 'group', children: methods },
          { key: 'g:objects:' + c.name, label: '实例', meta: String(objects.length), leaf: false, kind: 'group', children: objects },
          { key: 'g:refs:' + c.name, label: '引用', meta: String(refNodes.length), leaf: false, kind: 'group', children: refNodes }
        ] };
    });
    var root = document.createDocumentFragment();
    if (!nodes.length) {
      var empty = document.createElement('div');
      empty.className = 'muted';
      empty.textContent = '暂无运行类';
      root.appendChild(empty);
    } else {
      nodes.forEach(function (node) { root.appendChild(buildTreeNode(node, 0)); });
    }
    var host = App.$('classTree');
    host.innerHTML = '';
    host.appendChild(root);
  }

  function buildTreeNode(node, depth) {
    var frag = document.createDocumentFragment();
    var row = document.createElement('div');
    row.className = 'tree-node';
    var caret = document.createElement('span');
    caret.className = 'tree-caret' + (node.leaf ? ' leaf' : '');
    caret.textContent = node.leaf ? '·' : (treeState.classes[node.key] ? '▾' : '▸');
    row.appendChild(caret);
    var label = document.createElement('span');
    label.className = 'tree-label kind-' + (node.kind || 'group');
    if (node.kind === 'class') label.classList.toggle('selected', node.selectClass === selectedClass);
    label.textContent = node.label;
    label.title = node.label + (node.meta ? '  ' + node.meta : '');
    label.onclick = function (e) {
      e.stopPropagation();
      if (node.selectClass) {
        selectedClass = node.selectClass;
        renderClassTree();
        renderClassPanels(findSelectedClass());
      } else if (!node.leaf) {
        treeState.classes[node.key] = !treeState.classes[node.key];
        renderClassTree();
      }
    };
    if (node.selectClass) {
      label.ondblclick = function () {
        selectedClass = node.selectClass;
        openClassEditor(findSelectedClass());
      };
    }
    row.appendChild(label);
    if (node.meta) {
      var meta = document.createElement('span');
      meta.className = 'tree-meta';
      meta.textContent = node.meta;
      row.appendChild(meta);
    }
    frag.appendChild(row);
    if (!node.leaf && node.children && node.children.length) {
      var kids = document.createElement('div');
      kids.className = 'tree-children';
      kids.style.display = treeState.classes[node.key] ? '' : 'none';
      node.children.forEach(function (child) { kids.appendChild(buildTreeNode(child, depth + 1)); });
      frag.appendChild(kids);
      caret.onclick = function (e) {
        e.stopPropagation();
        treeState.classes[node.key] = !treeState.classes[node.key];
        renderClassTree();
      };
    }
    return frag;
  }

  function findSelectedClass() {
    var classes = lastSql.classes || [];
    for (var i = 0; i < classes.length; i++) {
      if (classes[i].name === selectedClass) return classes[i];
    }
    return null;
  }

  // ---------- 类四页；DDL 只在弹窗中查看 ----------
  function renderClassPanels(cls) {
    if (!cls) {
      App.$('dataBadge').textContent = '未选中类';
      App.$('fieldBadge').textContent = '0 个字段';
      App.$('methodBadge').textContent = '0 个方法';
      App.$('refBadge').textContent = '0 条引用';
      App.$('classDetail').innerHTML = '<div class="muted empty">请从左侧「类列表」选择一个类。</div>';
      App.$('fieldsDetail').innerHTML = '<div class="muted empty">未选中类</div>';
      App.$('methodsDetail').innerHTML = '<div class="muted empty">未选中类</div>';
      App.$('refsDetail').innerHTML = '<div class="muted empty">未选中类</div>';
      return;
    }
    App.$('detailTitle').textContent = cls.name + ' · 实例数据';
    App.$('dataBadge').textContent = cls.name + ' · ' + cls.instances + ' 实例';
    App.$('fieldBadge').textContent = cls.fieldCount + ' 个字段';
    App.$('methodBadge').textContent = cls.methodCount + ' 个方法';

    var objectRows = (cls.objects || []).map(function (o) {
      var values = o.values || {};
      return ['@' + o.oid, Object.keys(values).map(function (k) { return k + ' = ' + values[k]; }).join(' · ')];
    });
    var dataHtml = table(['OID', '字段值'], objectRows, '暂无实例');
    if (cls.truncated) dataHtml += '<div class="muted">实例较多，仅显示前 50 个。</div>';
    App.$('classDetail').innerHTML = dataHtml;

    var r = cls.references || {};
    var refCount = (r.typeOut || []).length + (r.typeIn || []).length + (r.objectRefs || []).length;
    App.$('refBadge').textContent = refCount + ' 条引用';
    App.$('fieldsDetail').innerHTML = table(['字段', '类型', '默认值', '槽位', '引用'], (cls.fields || []).map(function (f) {
      return [f.name, f.type, f.default, f.slot, f.reference || '-'];
    }), '暂无字段');

    var methodsHtml = '';
    if (!(cls.methods || []).length) {
      methodsHtml = '<div class="muted">暂无方法</div>';
    } else {
      cls.methods.forEach(function (m) {
        methodsHtml += '<div class="method-item"><b>' + App.escapeHtml(m.name) + '</b>'
          + '<span class="badge">' + App.escapeHtml(m.descriptor || '') + '</span>'
          + '<pre class="method-src">' + App.escapeHtml(m.source || '') + '</pre></div>';
      });
    }
    App.$('methodsDetail').innerHTML = methodsHtml;

    App.$('refsDetail').innerHTML = '<div class="ref-grid">'
      + refBlock('类型引用（出）', (r.typeOut || []).map(function (x) { return x.field + ' → ' + x.target; }))
      + refBlock('类型引用（入）', (r.typeIn || []).map(function (x) { return x.class + '.' + x.field + ' → ' + cls.name; }))
      + refBlock('实例引用', (r.objectRefs || []).map(function (x) { return x.oid + '.' + x.field + ' → ' + x.target + ' (' + x.targetClass + ')'; }))
      + '</div>';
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

  // ---------- 底部四个日志页签 ----------
  function renderAllLogs(status) {
    if (logCleared) return;
    setLog('runtimeLog', (status.logs || []).map(function (l) {
      return '[' + App.formatTime(l.at) + '] [' + (l.kind || 'info') + '] ' + (l.message || '');
    }), '// 暂无运行日志');

    // SQL 层与目录/建类执行信息全部收敛到这里，含返回行与多行摘要
    setLog('sqlLog', (status.sqlLogs || []).map(function (l) {
      var head = '[' + App.formatTime(l.at) + '] [' + (l.ok ? 'OK' : 'ERR') + '] ['
        + (l.status || 'SQL') + '] ' + (l.command || '');
      if (l.detail) head += (l.rows ? '  (' + l.rows + ' 行)' : '') + '\n    ' + indentLines(l.detail);
      if (l.result) head += '\n' + indentLines(l.result);
      return head;
    }), '// 暂无 SQL 执行日志');

    setLog('execLog', (status.executions || []).map(function (e) {
      return '[' + App.formatTime(e.at) + '] [' + (e.ok ? 'OK' : 'ERR') + '] [' + (e.kind || 'exec') + '] '
        + (e.command || '') + (e.detail ? '  →  ' + e.detail : '');
    }), '// 暂无执行记录');

    setLog('loopLog', [
      '循环实例 · TickCounter.step()',
      '状态: ' + (lastLoop.running ? '执行中' : (lastLoop.cycles ? '已停止' : '未启动')),
      '次数: ' + (lastLoop.cycles || 0) + ' / 到 ' + (lastLoop.resetAt || 100) + ' 后归零',
      '当前 tick: ' + (lastLoop.current == null ? '-' : lastLoop.current),
      '目标对象: ' + (lastLoop.oid || '-') + '  间隔: 2s',
      '最近消息: ' + (lastLoop.lastMessage || '-')
    ].concat(lastLoop.error ? ['错误: ' + lastLoop.error] : []), '');
  }

  function indentLines(text) {
    return String(text).replace(/\n/g, '\n    ');
  }

  function setLog(id, lines, emptyText) {
    var out = App.$(id);
    if (!out) return;
    out.textContent = lines.length ? lines.join('\n') : emptyText;
    out.scrollTop = out.scrollHeight;
  }

  // ---------- 类编辑弹窗 ----------
  function openClassEditor(cls) {
    if (!cls) return;
    modalClassName = cls.name;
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
      { label: '复制 DDL → SQL 执行', onClick: function () {
        var box = App.$('classDdlText');
        copyDdlToSql(box ? box.value : cls.ddl);
      } },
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
      { label: '关闭', onClick: function () { modalClassName = null; App.closeModal(); } }
    ]);
  }

  /** 弹窗内把 DDL 填入 SQL 编辑器并切到 SQL 执行页，执行信息仍只进底部日志。 */
  function copyDdlToSql(ddl) {
    App.$('runtimeSqlCode').value = ddl || '';
    activateSubTab('#sqlTabs .subtab', '.toplevel-panel[data-toptab="sql"] .subpanel', 'sqlexec');
    activateTopTab('sql');
    activateLogTab('sqllogs');
    modalClassName = null;
    App.closeModal();
  }

  function applySql(sql, success) {
    var out = App.$('classModalResult');
    if (out) out.textContent = '执行中…';
    App.runSql(sql, function (data) {
      var message = data.ok ? success + ' · 详见底部「SQL执行」日志'
        : (data.error || '执行失败 · 详见底部「SQL执行」日志');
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
