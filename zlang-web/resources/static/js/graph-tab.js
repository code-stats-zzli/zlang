(function () {
  'use strict';
  var App = window.ZApp;
  var NS = 'http://www.w3.org/2000/svg';
  var graphData = null;
  var loading = false;
  var scale = 1;
  var panX = 0;
  var panY = 0;
  var MIN_SCALE = 0.35;
  var MAX_SCALE = 4;
  var drag = null;
  var nodeDrag = null;
  var nodeOffsets = {};
  var graphLayout = null;
  var edgeViews = [];

  App.register('graph', {
    init: function () {
      bindClick('graphRefreshBtn', function () { loadGraph(); });
      var hideBuiltin = App.$('graphHideBuiltin');
      if (hideBuiltin) hideBuiltin.onchange = function () { render(); };
      bindClick('graphZoomInBtn', function () { zoomBy(1.2); });
      bindClick('graphZoomOutBtn', function () { zoomBy(1 / 1.2); });
      bindClick('graphZoomResetBtn', resetView);
      bindClick('graphFullscreenBtn', function () {
        setFullscreen(!isFullscreen(App.$('graphStage')));
      });

      var stage = App.$('graphStage');
      if (stage) {
        stage.addEventListener('mousedown', onDragStart);
        stage.addEventListener('wheel', onWheel, { passive: false });
      }
      document.addEventListener('mousemove', onDragMove);
      document.addEventListener('mouseup', onDragEnd);
      document.addEventListener('keydown', function (e) {
        if ((e.key === 'Escape' || e.keyCode === 27) && isFullscreen(App.$('graphStage'))) {
          setFullscreen(false);
        }
      });
      if (window.addEventListener) window.addEventListener('resize', updateViewBox);

      // 状态轮询时自动重取；主动点「重新渲染」会立即重新拉取并重画。
      App.on('status', function () { loadGraph(); });
      App.on('session', function () { loadGraph(); });
      App.on('tab', function (name) {
        if (name !== 'runtime') setFullscreen(false);
        if (name === 'runtime') loadGraph();
      });
      applyTransform();
    }
  });

  function bindClick(id, fn) {
    var el = App.$(id);
    if (el) el.onclick = fn;
  }

  function loadGraph() {
    if (!App.sessionId || loading) return;
    loading = true;
    var canvas = App.$('graphCanvas');
    if (canvas) canvas.classList.add('rendering');
    App.api('/api/graph?sessionId=' + encodeURIComponent(App.sessionId), null, function (data) {
      loading = false;
      if (canvas) canvas.classList.remove('rendering');
      if (!data.ok) {
        setEmpty('关系图加载失败：' + (data.error || '未知错误'));
        return;
      }
      graphData = data.graph || { nodes: [], edges: [] };
      render();
    });
  }

  function setEmpty(text) {
    var canvas = App.$('graphCanvas');
    var empty = App.$('graphEmpty');
    var summary = App.$('graphSummary');
    if (canvas) canvas.innerHTML = '';
    if (summary) summary.textContent = '类 0 · 对象 0 · 边 0';
    if (empty) { empty.hidden = false; empty.textContent = text; }
  }

  function svg(tag, attrs) {
    var node = document.createElementNS(NS, tag);
    Object.keys(attrs || {}).forEach(function (k) { node.setAttribute(k, attrs[k]); });
    return node;
  }

  function render() {
    var canvas = App.$('graphCanvas');
    var empty = App.$('graphEmpty');
    if (!canvas) return;
    var toggle = App.$('graphHideBuiltin');
    var hideBuiltin = !!(toggle && toggle.checked);
    var nodes = (graphData.nodes || []).filter(function (n) {
      return !(hideBuiltin && n.builtin);
    });
    var visibleIds = {};
    nodes.forEach(function (n) { visibleIds[n.id] = true; });
    var edges = (graphData.edges || []).filter(function (e) {
      return visibleIds[e.from] && visibleIds[e.to];
    });
    var classes = nodes.filter(function (n) { return n.kind === 'class'; });
    var objects = nodes.filter(function (n) { return n.kind === 'object'; });
    var byId = {};
    nodes.forEach(function (n) { byId[n.id] = n; });
    if (!classes.length && !objects.length) {
      setEmpty('暂无运行类，先在「代码」页加载类或在 SQL 页建类。');
      return;
    }
    if (empty) empty.hidden = true;

    var typeEdges = edges.filter(function (e) {
      return e.kind === 'type' && byId[e.from] && byId[e.to];
    });
    var incoming = {};
    typeEdges.forEach(function (e) { incoming[e.to] = (incoming[e.to] || 0) + 1; });

    // 从没有入边的类（入口类）开始按层次展开；纯环图取第一个类作入口。
    var roots = classes.filter(function (c) { return !incoming[c.id]; });
    if (!roots.length && classes.length) roots = [classes[0]];
    var depth = {};
    classes.forEach(function (c) { depth[c.id] = 0; });
    var queue = roots.map(function (c) { return c.id; });
    var visited = {};
    while (queue.length) {
      var id = queue.shift();
      if (visited[id]) continue;
      visited[id] = true;
      typeEdges.forEach(function (e) {
        if (e.from !== id) return;
        depth[e.to] = Math.max(depth[e.to] || 0, (depth[id] || 0) + 1);
        queue.push(e.to);
      });
    }

    var groups = {};
    classes.forEach(function (c) {
      var d = Math.min(depth[c.id] || 0, Math.max(0, classes.length - 1));
      (groups[d] = groups[d] || []).push(c);
    });
    var levels = Object.keys(groups).map(Number).sort(function (a, b) { return a - b; });
    var maxLevel = levels.length ? levels[levels.length - 1] : 0;
    var COL = 196, ROW = 70, NODE_W = 154, NODE_H = 48;
    var pos = {};
    var classBottom = 34;
    levels.forEach(function (d) {
      groups[d].forEach(function (c, i) {
        var x = 30 + d * COL;
        var y = 34 + i * ROW;
        pos[c.id] = { x: x, y: y, w: NODE_W, h: NODE_H,
          cx: x + NODE_W / 2, cy: y + NODE_H / 2, bottom: y + NODE_H };
        classBottom = Math.max(classBottom, y + NODE_H);
      });
    });

    var OBJ_W = 126, OBJ_H = 36, OBJ_GAP = 18;
    var stageWidth = Math.max(680, (maxLevel + 1) * COL + 80);
    var perRow = Math.max(1, Math.floor((stageWidth - 60) / (OBJ_W + OBJ_GAP)));
    objects.forEach(function (o, i) {
      var col = i % perRow;
      var row = Math.floor(i / perRow);
      var x = 30 + col * (OBJ_W + OBJ_GAP);
      var y = classBottom + 86 + row * (OBJ_H + 14);
      pos[o.id] = { x: x, y: y, w: OBJ_W, h: OBJ_H,
        cx: x + OBJ_W / 2, cy: y + OBJ_H / 2, bottom: y + OBJ_H };
    });
    var objectRows = Math.ceil(objects.length / perRow);
    graphLayout = { pos: pos };
    edgeViews = [];
    updateViewBox();
    canvas.innerHTML = '';
    var viewport = svg('g', { id: 'graphViewport' });
    canvas.appendChild(viewport);
    applyTransform();

    var defs = svg('defs');
    var marker = svg('marker', { id: 'graphArrow', viewBox: '0 0 10 10',
      refX: '9', refY: '5', markerWidth: '6', markerHeight: '6', orient: 'auto-start-reverse' });
    marker.appendChild(svg('path', { d: 'M 0 0 L 10 5 L 0 10 z', fill: '#94a3b8' }));
    defs.appendChild(marker);
    viewport.appendChild(defs);

    // 边先画，节点后画，避免遮挡；保存边视图以便节点拖动时实时重连线。
    edges.forEach(function (e) {
      var a = effectivePos(e.from), b = effectivePos(e.to);
      if (!a || !b) return;
      var cls = 'graph-edge ' + (e.kind || 'type');
      var path = svg('path', { d: edgePath(e, a, b), class: cls,
        'marker-end': e.kind === 'own' ? '' : 'url(#graphArrow)' });
      viewport.appendChild(path);
      edgeViews.push({ el: path, edge: e, label: null });
      if (e.label && e.kind !== 'own') {
        var label = svg('text', { x: (a.cx + b.cx) / 2, y: (a.cy + b.cy) / 2 - 5,
          class: 'graph-edge-label', 'text-anchor': 'middle' });
        label.textContent = e.label;
        viewport.appendChild(label);
        edgeViews[edgeViews.length - 1].label = label;
      }
    });

    var rootIds = {};
    roots.forEach(function (c) { rootIds[c.id] = true; });
    classes.forEach(function (c) {
      var p = pos[c.id];
      var off = nodeOffsets[c.id] || { dx: 0, dy: 0 };
      var g = svg('g', { class: 'graph-node graph-node-class' + (rootIds[c.id] ? ' root' : ''),
        'data-id': c.id, 'data-kind': 'class',
        transform: 'translate(' + n(off.dx) + ',' + n(off.dy) + ')' });
      g.addEventListener('mousedown', function (e) { onNodeDragStart(e, c.id, g); });
      g.appendChild(svg('rect', { x: p.x, y: p.y, width: p.w, height: p.h, rx: 8, ry: 8 }));
      var title = svg('text', { x: p.x + 10, y: p.y + 19 });
      title.textContent = (rootIds[c.id] ? '★ ' : '') + c.label;
      g.appendChild(title);
      var sub = svg('text', { x: p.x + 10, y: p.y + 37, class: 'node-sub' });
      sub.textContent = (c.fields || []).length + '字段 / ' + (c.methods || []).length
        + '方法 / ' + (c.instances || 0) + '实例';
      g.appendChild(sub);
      bindTip(g, c);
      viewport.appendChild(g);
    });
    objects.forEach(function (o) {
      var p = pos[o.id];
      var g = svg('g', { class: 'graph-node graph-node-object', 'data-id': o.id, 'data-kind': 'object' });
      g.appendChild(svg('rect', { x: p.x, y: p.y, width: p.w, height: p.h, rx: 7, ry: 7 }));
      var title = svg('text', { x: p.x + 8, y: p.y + 16 });
      title.textContent = o.label + ' · ' + o.className;
      g.appendChild(title);
      var vals = o.values || {};
      var brief = Object.keys(vals).slice(0, 2).map(function (k) { return k + '=' + vals[k]; }).join(' ');
      var sub = svg('text', { x: p.x + 8, y: p.y + 30, class: 'node-sub' });
      sub.textContent = brief || '无字段';
      g.appendChild(sub);
      bindTip(g, o);
      viewport.appendChild(g);
    });

    var summary = App.$('graphSummary');
    if (summary) summary.textContent = '类 ' + classes.length + ' · 对象 ' + objects.length
      + ' · 边 ' + edges.length + ' · 已渲染 ' + App.formatTime(Date.now());
  }

  /** 类节点可单独拖动，偏移量按节点 id 保存，重新渲染后仍生效。 */
  function effectivePos(id) {
    var p = graphLayout && graphLayout.pos ? graphLayout.pos[id] : null;
    if (!p) return null;
    var off = nodeOffsets[id];
    if (!off || (!off.dx && !off.dy)) return p;
    return { x: p.x + off.dx, y: p.y + off.dy, w: p.w, h: p.h,
      cx: p.cx + off.dx, cy: p.cy + off.dy, bottom: p.bottom + off.dy };
  }

  function edgePath(e, a, b) {
    if (e.kind === 'own') {
      return 'M' + a.cx + ',' + a.bottom + ' C' + a.cx + ',' + (a.bottom + 30)
        + ' ' + b.cx + ',' + (b.y - 30) + ' ' + b.cx + ',' + b.y;
    }
    var sx = a.x + a.w, sy = a.cy, tx = b.x, ty = b.cy;
    if (tx > sx + 24) {
      return 'M' + sx + ',' + sy + ' C' + (sx + 46) + ',' + sy + ' ' + (tx - 46) + ',' + ty + ' ' + tx + ',' + ty;
    }
    var bend = Math.max(a.bottom, b.bottom) + 24;
    return 'M' + sx + ',' + sy + ' C' + (sx + 60) + ',' + sy + ' ' + (tx - 60) + ',' + bend + ' ' + tx + ',' + ty;
  }

  function redrawEdges() {
    edgeViews.forEach(function (view) {
      var a = effectivePos(view.edge.from), b = effectivePos(view.edge.to);
      if (!a || !b) return;
      view.el.setAttribute('d', edgePath(view.edge, a, b));
      if (view.label) {
        view.label.setAttribute('x', (a.cx + b.cx) / 2);
        view.label.setAttribute('y', (a.cy + b.cy) / 2 - 5);
      }
    });
  }

  function onNodeDragStart(e, id, el) {
    if (e.button !== undefined && e.button !== 0) return;
    if (e.stopPropagation) e.stopPropagation();
    if (e.preventDefault) e.preventDefault();
    var off = nodeOffsets[id] || (nodeOffsets[id] = { dx: 0, dy: 0 });
    nodeDrag = { id: id, el: el, x: e.clientX || 0, y: e.clientY || 0, dx: off.dx, dy: off.dy };
    el.classList.add('dragging');
    hideTip();
  }

  function viewportNode() { return App.$('graphViewport'); }

  function n(v) { return Math.round(v * 100) / 100; }

  /** viewBox 始终跟随舞台像素尺寸，保证拖动/缩放的鼠标坐标与图坐标一一对应。 */
  function updateViewBox() {
    var canvas = App.$('graphCanvas');
    var stage = App.$('graphStage');
    if (!canvas || !stage) return;
    var viewW = Math.max(640, stage.clientWidth || 0);
    var viewH = Math.max(260, stage.clientHeight || 0);
    canvas.setAttribute('viewBox', '0 0 ' + viewW + ' ' + viewH);
  }

  function applyTransform() {
    var g = viewportNode();
    if (g) g.setAttribute('transform',
      'translate(' + n(panX) + ',' + n(panY) + ') scale(' + n(scale) + ')');
    var label = App.$('graphZoomLabel');
    if (label) label.textContent = Math.round(scale * 100) + '%';
  }

  /** 以鼠标位置（或画布中心）为锚点缩放，保证放大后指针仍指向同一处。 */
  function zoomBy(factor, clientX, clientY) {
    var stage = App.$('graphStage');
    var rect = stage && stage.getBoundingClientRect ? stage.getBoundingClientRect() : null;
    var cx = clientX == null ? ((rect && rect.width) || 640) / 2 : clientX - (rect ? (rect.left || 0) : 0);
    var cy = clientY == null ? ((rect && rect.height) || 420) / 2 : clientY - (rect ? (rect.top || 0) : 0);
    var next = Math.min(MAX_SCALE, Math.max(MIN_SCALE, scale * factor));
    if (n(next) === n(scale)) return;
    var wx = (cx - panX) / scale;
    var wy = (cy - panY) / scale;
    panX = cx - wx * next;
    panY = cy - wy * next;
    scale = next;
    applyTransform();
  }

  function resetView() {
    scale = 1;
    panX = 0;
    panY = 0;
    applyTransform();
  }

  function isFullscreen(stage) {
    return !!stage && !!stage.classList && stage.classList.contains('fullscreen');
  }

  function setFullscreen(on) {
    var stage = App.$('graphStage');
    var btn = App.$('graphFullscreenBtn');
    if (!stage) return;
    stage.classList.toggle('fullscreen', !!on);
    if (btn) btn.textContent = on ? '退出全屏' : '全屏';
    updateViewBox();
    hideTip();
  }

  function onDragStart(e) {
    if (e.button !== undefined && e.button !== 0) return;
    drag = { x: e.clientX || 0, y: e.clientY || 0, panX: panX, panY: panY };
    var stage = App.$('graphStage');
    if (stage) stage.classList.add('dragging');
    hideTip();
    if (e.preventDefault) e.preventDefault();
  }

  function onDragMove(e) {
    if (nodeDrag) {
      var dx = nodeDrag.dx + (((e.clientX || 0) - nodeDrag.x) / scale);
      var dy = nodeDrag.dy + (((e.clientY || 0) - nodeDrag.y) / scale);
      nodeOffsets[nodeDrag.id] = { dx: dx, dy: dy };
      nodeDrag.el.setAttribute('transform', 'translate(' + n(dx) + ',' + n(dy) + ')');
      redrawEdges();
      return;
    }
    if (!drag) return;
    panX = drag.panX + ((e.clientX || 0) - drag.x);
    panY = drag.panY + ((e.clientY || 0) - drag.y);
    applyTransform();
  }

  function onDragEnd() {
    if (nodeDrag) {
      nodeDrag.el.classList.remove('dragging');
      nodeDrag = null;
      return;
    }
    if (!drag) return;
    drag = null;
    var stage = App.$('graphStage');
    if (stage) stage.classList.remove('dragging');
  }

  function onWheel(e) {
    if (e.deltaY === undefined && e.wheelDelta === undefined) return;
    if (e.preventDefault) e.preventDefault();
    var delta = e.deltaY != null ? e.deltaY : -e.wheelDelta;
    zoomBy(delta < 0 ? 1.12 : 1 / 1.12, e.clientX, e.clientY);
  }

  function bindTip(node, data) {
    node.addEventListener('mouseenter', function (e) { showTip(data, e); });
    node.addEventListener('mousemove', moveTip);
    node.addEventListener('mouseleave', hideTip);
  }

  function showTip(data, e) {
    var tip = App.$('graphTip');
    if (!tip) return;
    var html = '';
    if (data.kind === 'class') {
      html += '<b>class ' + App.escapeHtml(data.name) + '</b> v' + App.escapeHtml(String(data.version || 1)) + '<br>';
      html += '<div class="tip-row">字段 ' + (data.fields || []).length
        + ' · 方法 ' + (data.methods || []).length + ' · 堆实例 ' + (data.instances || 0) + '</div>';
      html += '<div>字段：' + ((data.fields || []).map(App.escapeHtml).join('，') || '无') + '</div>';
      html += '<div>方法：' + ((data.methods || []).map(App.escapeHtml).join('，') || '无') + '</div>';
      html += '<pre>' + App.escapeHtml(String(data.ddl || '').slice(0, 800)) + '</pre>';
    } else {
      html += '<b>' + App.escapeHtml(data.label) + ' · ' + App.escapeHtml(data.className) + '</b><br>';
      var vals = data.values || {};
      html += '<div>字段：</div><pre>' + App.escapeHtml(Object.keys(vals)
        .map(function (k) { return k + ' = ' + vals[k]; }).join('\n') || '无') + '</pre>';
      var refs = (graphData.edges || []).filter(function (x) {
        return x.kind === 'heap' && (x.from === data.id || x.to === data.id);
      });
      html += '<div>引用边：' + App.escapeHtml(refs.map(function (x) {
        return (x.from === data.id ? '→ ' + x.to + ' (' + x.label + ')' : '← ' + x.from + ' (' + x.label + ')');
      }).join('，') || '无') + '</div>';
    }
    tip.innerHTML = html;
    tip.hidden = false;
    moveTip(e);
  }

  function moveTip(e) {
    var tip = App.$('graphTip');
    if (!tip || tip.hidden) return;
    var left = (e.clientX || 0) + 16;
    var top = (e.clientY || 0) + 16;
    var rect = tip.getBoundingClientRect();
    if (left + rect.width > window.innerWidth - 8) left = Math.max(8, window.innerWidth - rect.width - 8);
    if (top + rect.height > window.innerHeight - 8) top = Math.max(8, window.innerHeight - rect.height - 8);
    tip.style.left = left + 'px';
    tip.style.top = top + 'px';
  }

  function hideTip() {
    var tip = App.$('graphTip');
    if (tip) tip.hidden = true;
  }
})();
