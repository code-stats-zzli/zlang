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
['runTargetSelect', 'runMainClass', 'runOnceBtn', 'liveLoopBtn', 'codeWorkspaceTree', 'codeFileView']
  .forEach(function (id) { ok(htmlIds.has(id), 'index.html 缺少控件: ' + id); });
const runtimeCode = scriptCodes['runtime-tab.js'];
[
  "'/api/directories'", "'/api/source/directory'", "'/api/live/start'",
  "scope: 'workspace'", 'codeWorkspaceTree', 'runSelectedOnce', 'loadWorkspaceTree'
].forEach(function (token) {
  ok(runtimeCode.indexOf(token) >= 0, 'runtime-tab.js 缺少运行/代码页契约: ' + token);
});
const controllerCode = fs.readFileSync(path.join(root, 'zlang-web', 'src', 'main', 'java', 'z', 'web', 'ZDemoController.java'), 'utf8');
ok(controllerCode.indexOf('startExampleLoop') >= 0, '示例循环体应走 startExampleLoop');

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

const App = {
  sessionId: 'test-session',
  modules: {},
  hooks: {},
  register: function (name, module) { this.modules[name] = module; },
  on: function (event, fn) { (this.hooks[event] = this.hooks[event] || []).push(fn); },
  emit: function (event, value) { (this.hooks[event] || []).forEach(function (fn) { fn(value); }); },
  api: function (path, body, cb) { cb({ ok: true, graph: sampleGraph }); },
  $: function (id) { return document.getElementById(id); },
  escapeHtml: function (s) { return String(s == null ? '' : s); },
  formatTime: function () { return '00:00:00'; }
};
const windowListeners = {};
const window = {
  ZApp: App,
  innerWidth: 1280,
  innerHeight: 800,
  addEventListener: function (type, fn) { (windowListeners[type] = windowListeners[type] || []).push(fn); }
};
function dispatchWindow(type) {
  (windowListeners[type] || []).forEach(function (fn) { fn({ type: type }); });
}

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

console.log('graph interaction checks: ' + checks + '/' + checks + ' passed');
process.exit(0);
