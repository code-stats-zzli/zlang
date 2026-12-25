'use strict';

/**
 * 关系图交互的 DOM 级验证：不依赖浏览器或第三方测试库。
 * 1) 静态检查 index.html 中的 id 覆盖所有前端 JS 引用；
 * 2) 用最小 DOM shim 加载 graph-tab.js，驱动按钮、滚轮、拖动、全屏与重绘。
 */
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const assert = require('assert');

const root = path.resolve(__dirname, '..');
const staticDir = path.join(root, 'zlang-web', 'src', 'main', 'resources', 'static');
const jsDir = path.join(staticDir, 'js');
const html = fs.readFileSync(path.join(staticDir, 'index.html'), 'utf8');
const cssText = fs.readFileSync(path.join(staticDir, 'style.css'), 'utf8');

let checks = 0;
function ok(condition, message) {
  assert.ok(condition, message);
  checks += 1;
}

// ---------- 1. DOM id 引用检查 ----------
const htmlIds = new Set();
html.replace(/id="([^"]+)"/g, function (match, id) { htmlIds.add(id); return match; });
const scriptFiles = fs.readdirSync(jsDir).filter(function (f) { return f.endsWith('.js'); }).concat(['app.js']);
const scriptCodes = {};
const dynamicIds = new Set();
scriptFiles.forEach(function (f) {
  const full = f === 'app.js' ? path.join(staticDir, f) : path.join(jsDir, f);
  const code = fs.readFileSync(full, 'utf8');
  scriptCodes[f] = code;
  let dyn;
  const dynRe = /id:\s*'([^']+)'/g;
  while ((dyn = dynRe.exec(code))) dynamicIds.add(dyn[1]);
  const htmlStringRe = /id="([^"]+)"/g;
  while ((dyn = htmlStringRe.exec(code))) dynamicIds.add(dyn[1]);
});
scriptFiles.forEach(function (f) {
  const re = /(?:App\.\$\(|getElementById\()'([^']+)'\)/g;
  let m;
  while ((m = re.exec(scriptCodes[f]))) {
    ok(htmlIds.has(m[1]) || dynamicIds.has(m[1]),
      f + ' 引用了 index.html 中不存在的 id: ' + m[1]);
  }
});

// 新增运行控制与代码页结构的静态契约
['runTargetSelect', 'runMainClass', 'runProjectBtn', 'interactiveBtn', 'stopProcessBtn',
  'processCmdInput', 'codeWorkspaceTree', 'codeFileView',
  'codeRunBtn', 'codeMainBadge', 'runState',
  'sqlDocCats', 'sqlDocList', 'sqlDocSummary', 'sqlDocCopyAllBtn', 'runtimeSqlCode',
  'queryResultPanel', 'sqlResultTable', 'workspaceBadge', 'classListPanel', 'classTree', 'classSummary']
  .forEach(function (id) { ok(htmlIds.has(id), 'index.html 缺少控件: ' + id); });
ok(html.indexOf('▶ 循环运行') < 0 && html.indexOf('单次运行') < 0,
  '运行按钮应统一为「运行」，不再出现循环运行/单次运行');
ok(html.indexOf('id="liveLoopBtn"') < 0 && html.indexOf('id="loopState"') < 0,
  '循环运行控件应全部移除');
ok(html.indexOf('data-logtab="results"') >= 0, '底部应有查询结果页签');
ok(html.indexOf('data-logtab="executions"') < 0, '执行记录应与运行日志合并，不再单独成页签');
ok(html.indexOf('data-logtab="classes"') >= 0, '底部最右侧应为类列表页签');
ok(html.indexOf('data-logtab="loop"') < 0, '循环实例不应再单独占底部页签');
ok(html.indexOf('id="loopLog"') < 0, '循环实例日志面板应移除');
const leftAside = /<aside class="runtime-left">([\s\S]*?)<\/aside>/.exec(html);
ok(!!leftAside && leftAside[1].indexOf('id="codeWorkspaceTree"') >= 0,
  '工作目录源码树应默认显示在左侧类列表位置');
ok(!!leftAside && leftAside[1].indexOf('id="classTree"') < 0,
  '左侧不应再保留整块类列表');
const codeStart = html.search(/<div class="toplevel-panel active" data-toptab="code">/);
ok(codeStart >= 0, '运行态代码页应位于第一位且默认激活');
const codeSection = html.slice(codeStart, html.indexOf('<div class="toplevel-panel" data-toptab="graph">'));
ok(codeSection.indexOf('id="codeWorkspaceTree"') < 0, '代码页内不应再重复渲染左侧目录树');
ok(codeSection.indexOf('id="codeFileView"') >= 0, '代码页应保留 zedit 编辑区');
ok(html.indexOf('<sw-tree id="codeWorkspaceTree"') >= 0, '工作目录树应使用 zedit sw-tree 组件');
const classPanel = /<div class="log-panel class-list-panel" data-logtab="classes" id="classListPanel">([\s\S]*?)<\/div>\s*<\/div>/;
ok(classPanel.test(html), '底部类列表面板应存在');
ok(html.indexOf('data-toptab="sqldoc"') >= 0, '关系图之后应有 SQL命令页签');
ok(html.indexOf('js/sql-doc-tab.js') >= 0, '应加载 SQL 命令手册脚本');
// 运行态顶部提示改为悬浮图标：不再常驻长文本，头部单行不换行
ok(html.indexOf('<p class="hint">左：工作目录源码树') < 0, '运行态布局说明不应再常驻占空间');
ok(html.indexOf('class="hint-icon"') >= 0 && html.indexOf('class="hint-bubble"') >= 0,
  '布局说明应挂在悬浮提示图标上');
ok(cssText.indexOf('flex-wrap: nowrap; white-space: nowrap; margin-bottom: 12px;') >= 0
  && cssText.indexOf('.hint-icon:hover .hint-bubble') >= 0,
  'CSS 应保证运行态头部单行且提示悬浮显示');
const runtimeCode = scriptCodes['runtime-tab.js'];
[
  "'/api/workspace/run-targets'", "'/api/workspace/run'", "'/api/workspace/run-source'",
  "'/api/workspace/stop'", "'/api/workspace/send'", "'/api/workspace/interactive'",
  'runStateOf', 'stopActiveProcesses', 'sendProcessCommand', 'startInteractive', 'status.processes',
  'path: target.id', "scope: 'workspace'",
  'codeWorkspaceTree', 'runSelectedProject', 'runEditorSource', 'decorateCodeLens',
  'loadRunTargets', 'option.title = t.title || t.id', 'f.className || baseName(f.path)',
  "'queryResultPanel'", 'App.queryRows(results).length', '执行记录（与运行日志合并）',
  "activateTopTab('class')", "App.$('classTree')", "App.$('workspaceBadge')",
  "active.id === 'classListPanel'"
].forEach(function (token) {
  ok(runtimeCode.indexOf(token) >= 0, 'runtime-tab.js 缺少运行/代码页/查询结果契约: ' + token);
});
ok(runtimeCode.indexOf("'/api/live/start'") < 0 && runtimeCode.indexOf("'/api/live/stop'") < 0,
  '前端不应再调用循环运行接口');
ok(runtimeCode.indexOf('loopLogLines()') < 0 && runtimeCode.indexOf('循环实例（与运行日志合并）') < 0,
  '循环实例日志应移除');
ok(runtimeCode.indexOf('请从底部「类列表」选择一个类') >= 0, '类面板空提示应指向底部类列表');
['sensor.z', 'reading.z', 'dashboard.z', 'main.z'].forEach(function (name) {
  const file = path.join(root, 'demos', 'live-graph', name);
  ok(fs.existsSync(file), '实时对象示例应包含 ' + name);
});
const liveMain = fs.readFileSync(path.join(root, 'demos', 'live-graph', 'main.z'), 'utf8');
['new Sensor', 'new Reading', 'new Dashboard'].forEach(function (token) {
  ok(liveMain.indexOf(token) >= 0, '实时对象示例 main 应真实分配多个类对象: ' + token);
});
const controllerCode = fs.readFileSync(path.join(root, 'zlang-web', 'src', 'main', 'java', 'z', 'web', 'ZDemoController.java'), 'utf8');
ok(controllerCode.indexOf('runWorkspaceFile') >= 0, '运行项目应走真实 .z 文件');
ok(controllerCode.indexOf('runEditorSource') >= 0, '应支持运行编辑器当前源码');
ok(controllerCode.indexOf('workspaceRunTargets') >= 0, '应返回工作目录运行主类候选');
ok(controllerCode.indexOf('stopProcess') >= 0, '应支持停止常驻服务进程');
ok(controllerCode.indexOf('startInteractive') >= 0, '应支持纯交互式进程');
ok(controllerCode.indexOf('sendCommand') >= 0, '应支持向存活进程发送交互命令');
ok(controllerCode.indexOf('/api/live/start') < 0 && controllerCode.indexOf('/api/live/stop') < 0,
  '后端不应再暴露循环运行接口');

// ---------- 2. 最小 DOM shim ----------
class ClassList {
  constructor() { this.items = new Set(); }
  add() { Array.prototype.forEach.call(arguments, (n) => this.items.add(n)); }
  remove() { Array.prototype.forEach.call(arguments, (n) => this.items.delete(n)); }
  contains(name) { return this.items.has(name); }
  toggle(name, force) {
    const on = force === undefined ? !this.items.has(name) : !!force;
    if (on) this.items.add(name); else this.items.delete(name);
    return on;
  }
}

class El {
  constructor(tag, id) {
    this.tagName = tag;
    this.id = id || '';
    this.attrs = {};
    this.children = [];
    this.listeners = {};
    this.classList = new ClassList();
    this.style = {};
    this.textContent = '';
    this.hidden = false;
    this.onclick = null;
    this.clientWidth = 0;
    this.clientHeight = 0;
    this._html = '';
  }
  setAttribute(key, value) {
    this.attrs[key] = String(value);
    if (key === 'id') {
      this.id = String(value);
      documentIds.set(this.id, this);
    }
  }
  getAttribute(key) { return this.attrs[key] == null ? null : this.attrs[key]; }
  appendChild(child) { this.children.push(child); child.parentNode = this; return child; }
  removeChild(child) { const i = this.children.indexOf(child); if (i >= 0) this.children.splice(i, 1); }
  querySelectorAll() { return []; }
  addEventListener(type, fn) { (this.listeners[type] = this.listeners[type] || []).push(fn); }
  dispatch(type, ev) {
    const event = Object.assign({ type: type, preventDefault: function () {}, stopPropagation: function () {} }, ev || {});
    (this.listeners[type] || []).forEach(function (fn) { fn(event); });
    if (type === 'click' && typeof this.onclick === 'function') this.onclick(event);
  }
  getBoundingClientRect() { return { left: 0, top: 0, width: 640, height: 420, right: 640, bottom: 420 }; }
  set innerHTML(value) { if (value === '') this.children = []; this._html = String(value); }
  get innerHTML() { return this._html; }
}

const documentIds = new Map();
const docListeners = {};
htmlIds.forEach(function (id) { documentIds.set(id, new El('div', id)); });

function dispatchDoc(type, ev) {
  const event = Object.assign({ type: type, preventDefault: function () {} }, ev || {});
  (docListeners[type] || []).forEach(function (fn) { fn(event); });
}

const document = {
  getElementById: function (id) { return documentIds.get(id) || null; },
  createElement: function (tag) { return new El(tag); },
  createElementNS: function (ns, tag) { return new El(tag); },
  addEventListener: function (type, fn) { (docListeners[type] = docListeners[type] || []).push(fn); }
};

const sampleGraph = {
  nodes: [
    { id: 'c1', kind: 'class', name: 'A', label: 'A', fields: ['x'], methods: ['inc'], instances: 1, version: 1, ddl: 'CREATE CLASS A;' },
    { id: 'c2', kind: 'class', name: 'B', label: 'B', fields: [], methods: [], instances: 1, version: 1, ddl: '' },
    { id: 'o1', kind: 'object', label: '@1', className: 'A', values: { x: '1' } }
  ],
  edges: [
    { id: 'e1', kind: 'type', from: 'c1', to: 'c2', label: 'ref' },
    { id: 'e2', kind: 'own', from: 'c1', to: 'o1' },
    { id: 'e3', kind: 'heap', from: 'o1', to: 'o1', label: 'self' }
  ]
};

const copied = [];
const timers = [];
const App = {
  sessionId: 'test-session',
  modules: {},
  hooks: {},
  register: function (name, module) { this.modules[name] = module; },
  on: function (event, fn) { (this.hooks[event] = this.hooks[event] || []).push(fn); },
  emit: function (event, value) { (this.hooks[event] || []).forEach(function (fn) { fn(value); }); },
  api: function (path, body, cb) { cb({ ok: true, graph: sampleGraph }); },
  $: function (id) { return document.getElementById(id); },
  copyText: function (text, cb) { copied.push(text); cb(true); },
  escapeHtml: function (s) { return String(s == null ? '' : s); },
  formatTime: function () { return '00:00:00'; }
};
const windowListeners = {};
const window = {
  ZApp: App,
  innerWidth: 1280,
  innerHeight: 800,
  getComputedStyle: function () { return { flexDirection: 'row' }; },
  addEventListener: function (type, fn) { (windowListeners[type] = windowListeners[type] || []).push(fn); }
};
function dispatchWindow(type) {
  (windowListeners[type] || []).forEach(function (fn) { fn({ type: type }); });
}

// 用真实 common.js 提供查询表格渲染；保留本脚本的 API / 剪贴板桩。
const testApi = App.api;
const testCopy = App.copyText;
vm.runInNewContext(fs.readFileSync(path.join(jsDir, 'common.js'), 'utf8'), {
  window: window, document: document, console: console, Date: Date,
  setTimeout: function () {}, setInterval: function () {},
  navigator: {}, fetch: function () { return Promise.reject(new Error('unused in DOM check')); }
});
App.sessionId = 'test-session';
App.api = testApi;
App.copyText = testCopy;
const sampleRows = [{ command: 'SELECT OID, n FROM T;', status: 'SELECT', ok: true,
  rows: [{ OID: '@1', n: '7' }, { OID: '@2', n: '9' }] }];
const queryHtml = App.queryTablesHtml(sampleRows);
ok(queryHtml.indexOf('<th>OID</th>') >= 0 && queryHtml.indexOf('<td>@2</td>') >= 0,
  '查询表格应渲染列名与全部返回行');
App.renderQueryTables('queryResultPanel', sampleRows);
ok(App.$('queryResultPanel').innerHTML.indexOf('<table>') >= 0, '查询结果页签应渲染表格');

const code = fs.readFileSync(path.join(jsDir, 'graph-tab.js'), 'utf8');
vm.runInNewContext(code, { window: window, document: document, console: console, Date: Date });

// ---------- 3. 交互断言 ----------
const stage = App.$('graphStage');
stage.clientWidth = 900;
stage.clientHeight = 520;

App.modules.graph.init();
ok(App.$('graphZoomLabel').textContent === '100%', '初始比例标签应为 100%');
App.emit('session', App.sessionId);

let viewport = App.$('graphViewport');
ok(!!viewport, '渲染后应生成 graphViewport');
ok(App.$('graphCanvas').getAttribute('viewBox') === '0 0 900 520', 'viewBox 应匹配舞台尺寸');
ok(viewport.getAttribute('transform') === 'translate(0,0) scale(1)', '初始变换应为原点和 1 倍');
const node = viewport.children.find(function (el) {
  return el.getAttribute('class') && el.getAttribute('class').indexOf('graph-node-class') >= 0;
});
ok(!!node, '应渲染类节点');
node.dispatch('mouseenter', { clientX: 100, clientY: 100 });
ok(App.$('graphTip').hidden === false, '悬浮节点应显示详情');
node.dispatch('mouseleave', {});
ok(App.$('graphTip').hidden === true, '移出节点应隐藏详情');

App.$('graphZoomInBtn').dispatch('click');
ok(App.$('graphZoomLabel').textContent === '120%', '放大按钮应更新比例');
ok(viewport.getAttribute('transform').indexOf('scale(1.2)') >= 0, '放大按钮应更新变换');
App.$('graphZoomOutBtn').dispatch('click');
ok(App.$('graphZoomLabel').textContent === '100%', '缩小按钮应回到 100%');

stage.dispatch('wheel', { deltaY: -100, clientX: 300, clientY: 200 });
ok(App.$('graphZoomLabel').textContent === '112%', '向上滚轮应放大到 112%');

function translateOf(transform) {
  const m = /translate\(([-\d.]+),([-\d.]+)\)/.exec(transform || '');
  return { x: Number(m[1]), y: Number(m[2]) };
}
const beforeDrag = translateOf(viewport.getAttribute('transform'));
stage.dispatch('mousedown', { button: 0, clientX: 100, clientY: 100 });
ok(stage.classList.contains('dragging'), '按下画布应进入拖动状态');
dispatchDoc('mousemove', { clientX: 150, clientY: 130 });
const afterDrag = translateOf(viewport.getAttribute('transform'));
ok(Math.abs(afterDrag.x - (beforeDrag.x + 50)) < 0.01, '水平拖动应平移 50px');
ok(Math.abs(afterDrag.y - (beforeDrag.y + 30)) < 0.01, '垂直拖动应平移 30px');
dispatchDoc('mouseup', {});
ok(!stage.classList.contains('dragging'), '松开后应退出拖动状态');
const settled = viewport.getAttribute('transform');
dispatchDoc('mousemove', { clientX: 500, clientY: 500 });
ok(viewport.getAttribute('transform') === settled, '松开后画布不应继续跟随鼠标');

App.$('graphFullscreenBtn').dispatch('click');
ok(stage.classList.contains('fullscreen'), '全屏按钮应切换全屏样式');
ok(App.$('graphFullscreenBtn').textContent === '退出全屏', '全屏时按钮文案应切换');
stage.clientWidth = 1280;
stage.clientHeight = 760;
dispatchWindow('resize');
ok(App.$('graphCanvas').getAttribute('viewBox') === '0 0 1280 760', '全屏/窗口变化后 viewBox 应同步');
dispatchDoc('keydown', { key: 'Escape' });
ok(!stage.classList.contains('fullscreen'), 'Esc 应退出全屏');

const keptZoom = App.$('graphZoomLabel').textContent;
App.$('graphRefreshBtn').dispatch('click');
ok(App.$('graphViewport') !== viewport, '重新渲染应替换 viewport');
ok(App.$('graphZoomLabel').textContent === keptZoom, '重新渲染应保留缩放比例');

App.$('graphZoomResetBtn').dispatch('click');
ok(App.$('graphZoomLabel').textContent === '100%', '复位按钮应回到 100%');
ok(App.$('graphViewport').getAttribute('transform') === 'translate(0,0) scale(1)', '复位按钮应清除平移和缩放');

const nodeView = App.$('graphViewport').children.find(function (el) {
  return el.getAttribute('class') && el.getAttribute('class').indexOf('graph-node-class') >= 0;
});
const edgeView = App.$('graphViewport').children.find(function (el) {
  return el.getAttribute('class') && el.getAttribute('class').indexOf('graph-edge') >= 0;
});
const edgeBefore = edgeView.getAttribute('d');
nodeView.dispatch('mousedown', { button: 0, clientX: 200, clientY: 200 });
dispatchDoc('mousemove', { clientX: 230, clientY: 220 });
ok(nodeView.getAttribute('transform') === 'translate(30,20)', '单个类节点应独立平移 30,20');
ok(edgeView.getAttribute('d') !== edgeBefore, '类节点拖动后相连边应实时重连');
dispatchDoc('mouseup', {});
dispatchDoc('mousemove', { clientX: 600, clientY: 600 });
ok(nodeView.getAttribute('transform') === 'translate(30,20)', '松开节点后不应继续跟随鼠标');

App.$('graphFullscreenBtn').dispatch('click');
App.emit('tab', 'source');
ok(!stage.classList.contains('fullscreen'), '离开运行态应自动退出全屏');

// ---------- 4. SQL 命令手册：分类、复制语法/完整示例 ----------
vm.runInNewContext(fs.readFileSync(path.join(jsDir, 'repl-console.js'), 'utf8'), {
  window: window, document: document, console: console, Date: Date,
  setTimeout: function () {}
});
const docCode = fs.readFileSync(path.join(jsDir, 'sql-doc-tab.js'), 'utf8');
vm.runInNewContext(docCode, {
  window: window, document: document, console: console, Date: Date,
  setTimeout: function (fn) { timers.push(fn); }
});
App.modules.sqlDoc.init();
const docList = App.$('sqlDocList');
const docCats = App.$('sqlDocCats');
ok(docList.children.length === 25, 'SQL 手册应列出全部 25 条已实现命令');
ok(String(App.$('sqlDocSummary').textContent).indexOf('命令 25 条') >= 0, '应显示命令总数');
ok(docCats.children.length === 6, '分类按钮应为全部 + 5 个分类');
const createCard = docList.children.find(function (card) {
  const head = card.children.find(function (el) { return el.className === 'doc-card-head'; });
  return head && head.children.some(function (el) {
    return el.className === 'doc-title' && el.textContent === 'CREATE CLASS';
  });
});
ok(!!createCard, '应包含 CREATE CLASS 命令卡片');
const examplePre = createCard.children.find(function (el) { return el.className === 'doc-example'; });
ok(examplePre.textContent.indexOf('CREATE OR REPLACE CLASS DocCounter') === 0, '每条命令应有完整可运行示例');
const cardActions = createCard.children.find(function (el) { return el.className === 'doc-actions'; });
const syntaxBtn = cardActions.children.find(function (b) { return b.textContent === '复制语法'; });
const exampleBtn = cardActions.children.find(function (b) { return b.textContent === '复制示例'; });
const fillBtn = cardActions.children.find(function (b) { return b.textContent === '填入 SQL 执行'; });
syntaxBtn.onclick();
ok(copied[copied.length - 1].indexOf('CREATE [OR REPLACE] CLASS') === 0, '复制语法应复制语法行');
exampleBtn.onclick();
ok(copied[copied.length - 1] === examplePre.textContent, '复制示例应复制整段完整示例');
ok(exampleBtn.textContent === '已复制示例', '复制后按钮应给出反馈');
fillBtn.onclick();
ok(App.$('runtimeSqlCode').value === examplePre.textContent, '填入 SQL 执行应写入完整示例');
const ddlCat = docCats.children.find(function (b) { return String(b.textContent).indexOf('DDL') === 0; });
ddlCat.onclick();
ok(docList.children.length === 9, '点击 DDL 分类应只显示该类命令');
App.$('sqlDocCopyAllBtn').onclick();
ok(copied[copied.length - 1].indexOf('CREATE OR REPLACE CLASS DocCounter') >= 0, '复制全部示例应包含全部示例');

// ---------- 5. SQL命令两栏：控制台 / 拖动分隔条 / help / 提示补全 ----------
const sqlDocSection = html.slice(html.indexOf('<div class="toplevel-panel" data-toptab="sqldoc">'),
  html.indexOf('</section>\n      </div>\n\n      <div class="log-dock"'));
['sqlDocWorkbench', 'sqlConsolePane', 'sqlDocPane', 'sqlDocSplitter', 'sqlConsoleOutput',
  'sqlConsoleInput', 'sqlConsoleRunBtn', 'sqlConsoleHints', 'sqlConsoleHintCount',
  'sqlConsoleHelpBtn', 'sqlConsoleClearBtn'].forEach(function (id) {
  ok(sqlDocSection.indexOf('id="' + id + '"') >= 0, 'SQL命令两栏缺少控件: ' + id);
});
ok(sqlDocSection.indexOf('class="sql-console-pane"') >= 0
  && sqlDocSection.indexOf('class="sql-doc-pane"') >= 0,
  'SQL命令页应同时包含控制台栏与手册栏');
ok(docCode.indexOf('SQL_KEYWORDS') >= 0 && docCode.indexOf("App.on('status', collectStatusHints)") >= 0,
  'SQL 控制台应从运行态状态收集提示词');
ok(cssText.indexOf('.sql-doc-splitter') >= 0 && cssText.indexOf('cursor: col-resize') >= 0,
  'CSS 应提供两栏分隔条与拖动光标');
ok(cssText.indexOf('.sql-console-hints') >= 0, 'CSS 应提供补全提示下拉样式');

// 运行态类元数据进入提示词池
App.emit('status', { sqlEngine: { classes: [
  { name: 'Sensor', version: 2, instances: 3,
    fields: [{ name: 'value', type: 'int', 'default': '0' }],
    methods: [{ name: 'step', descriptor: '()int' }],
    objects: [{ oid: '@1' }, { oid: '@2' }, { oid: '@3' }] }
] } });
ok(String(App.$('sqlConsoleHintCount').textContent).indexOf('提示 ') === 0,
  '状态刷新后应显示提示词总数');

const consoleInput = App.$('sqlConsoleInput');
const hintsHost = App.$('sqlConsoleHints');
// FROM 之后优先提示真实类名
consoleInput.value = 'SELECT * FROM ';
consoleInput.dispatch('input');
ok(hintsHost.hidden === false && hintsHost.children.length > 0, '输入 FROM 后应弹出提示列表');
ok(hintsHost.children[0].children[0].textContent === 'Sensor', 'FROM 后首个提示应为运行态类名');
ok(hintsHost.children[0].children[1].textContent === '类', '提示应标注词类型');
// Tab 采纳提示
consoleInput.dispatch('keydown', { key: 'Tab' });
ok(consoleInput.value === 'SELECT * FROM Sensor', 'Tab 应把当前提示补进命令');
ok(hintsHost.hidden === true, '采纳后应关闭提示');
// SELECT 之后优先提示字段
consoleInput.value = 'SELECT val';
consoleInput.dispatch('input');
ok(hintsHost.children.length > 0 && hintsHost.children[0].children[0].textContent === 'value',
  'SELECT 后应优先提示真实字段名');
// @ 之后提示对象数据
consoleInput.value = 'CALL @';
consoleInput.dispatch('input');
ok(hintsHost.children.some(function (row) { return row.children[0].textContent === '@1'; }),
  '@ 之后应提示真实对象 OID');
// 点号之后提示类方法
consoleInput.value = 'CALL @1.';
consoleInput.dispatch('input');
ok(hintsHost.children.some(function (row) { return row.children[0].textContent === 'step'; }),
  '点号之后应提示真实类方法');
consoleInput.dispatch('keydown', { key: 'Escape' });
ok(hintsHost.hidden === true, 'Esc 应关闭提示');

// help 本地命令
const outBefore = App.$('sqlConsoleOutput').children.length;
consoleInput.value = 'help';
consoleInput.dispatch('keydown', { key: 'Enter' });
let out = App.$('sqlConsoleOutput').children;
ok(out.length >= outBefore + 2 && out[outBefore].textContent === '> help',
  'help 应回显命令并输出帮助内容');
ok(out[outBefore + 1].textContent.indexOf('显示本帮助') >= 0, 'help 应列出可用命令');
consoleInput.value = 'help SELECT';
consoleInput.dispatch('keydown', { key: 'Enter' });
out = App.$('sqlConsoleOutput').children;
ok(out[out.length - 1].textContent.indexOf('语法:') >= 0
  && out[out.length - 1].textContent.indexOf('SELECT') >= 0,
  'help <命令名> 应给出对应语法');

// 单条命令执行，查询结果以表格回显（统一走 /api/shell）
let executed = null;
App.api = function (path, body, cb) {
  if (path === '/api/shell') executed = body && body.input;
  cb({ ok: true, shell: { output: [], results: sampleRows } });
};
consoleInput.value = 'SELECT OID, n FROM T;';
consoleInput.dispatch('keydown', { key: 'Enter' });
ok(executed === 'SELECT OID, n FROM T;', '回车应把当前单条命令提交给 SQL 接口');
out = App.$('sqlConsoleOutput').children;
const lastRow = out[out.length - 1];
ok(lastRow.children.some(function (c) { return c.tagName === 'sw-table' || c.innerHTML.indexOf('<table>') >= 0; }),
  '查询类命令应在控制台渲染结果表格（sw-table）');
ok(consoleInput.value === '', '执行后应清空命令输入');

// 分隔条拖动改变宽度
const splitter = App.$('sqlDocSplitter');
const consolePane = App.$('sqlConsolePane');
splitter.onmousedown({ preventDefault: function () {} });
ok(splitter.classList.contains('dragging'), '按下分隔条应进入拖动状态');
dispatchDoc('mousemove', { clientX: 400 });
ok(consolePane.style.width === '320px', '拖动应实时改变控制台栏宽度（受最小宽度约束）');
dispatchDoc('mouseup', {});
ok(!splitter.classList.contains('dragging'), '松开分隔条应退出拖动状态');
App.$('sqlConsoleClearBtn').onclick();
ok(App.$('sqlConsoleOutput').children.length === 0, '清屏应清空控制台输出');

// 内置 String 类可在关系图折叠
ok(html.indexOf('id="graphHideBuiltin"') >= 0, '关系图工具栏应有隐藏 String 开关');
ok(cssText.indexOf('.graph-toggle') >= 0, '隐藏 String 开关应有样式');
ok(code.indexOf('n.builtin') >= 0 && code.indexOf('visibleIds') >= 0,
  '关系图应根据 builtin 标记过滤 String 节点与关联边');

// Z 语言语法高亮插件：分词无损、marks 合法、覆盖主要语法类别
const hlWindow = {};
vm.runInNewContext(scriptCodes['z-highlight.js'], { window: hlWindow });
const hlSample = 'public class Demo { // hi\n  int x = 42;\n  String s = "Z";\n}';
const hlDoc = JSON.parse(hlWindow.ZHighlight.toZeditDoc(hlSample));
const hlRestored = hlDoc.children.map(function (p) {
  return p.children.map(function (t) { return t.text; }).join('');
}).join('\n');
ok(hlRestored === hlSample, '高亮文档文本应与原文逐字节一致');
const allowedMarks = new Set(['bold', 'italic', 'strike', 'code', 'link']);
ok(hlDoc.children.every(function (p) {
  return p.children.every(function (t) {
    return t.marks.every(function (m) { return allowedMarks.has(m.type); });
  });
}), '高亮 marks 必须全部是 zedit 允许的类型');
const hlHtml = hlWindow.ZHighlight.highlightHtml(hlSample);
ok(hlHtml.indexOf('zh-kw') >= 0 && hlHtml.indexOf('zh-com') >= 0
  && hlHtml.indexOf('zh-str') >= 0 && hlHtml.indexOf('zh-num') >= 0,
  'HTML 高亮应覆盖关键字、注释、字符串与数字');
ok(html.indexOf('js/z-highlight.js') >= 0 && scriptCodes['zedit-editor.js'].indexOf('ZHighlight') >= 0,
  '首页应加载高亮插件并由 zedit 适配器接入');
ok(cssText.indexOf('.mark-bold') >= 0 && cssText.indexOf('.mark-code') >= 0
  && cssText.indexOf('.mark-italic') >= 0,
  '高亮样式应匹配 zedit 的 .mark-* 渲染类');

console.log('graph interaction checks: ' + checks + '/' + checks + ' passed');
process.exit(0);
