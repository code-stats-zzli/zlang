(function () {
  'use strict';
  var App = window.ZApp;

  var SQL_ADD_CLASS = [
    'CREATE OR REPLACE CLASS ShopTax FROM SOURCE $$',
    'public class ShopTax {',
    '  public static int rate(int total) { return total * 6 / 100; }',
    '  public static String invoice(int level) {',
    '    return "TAX:" + rate(ShopService.total(level)) + " | " + ShopService.receipt(level);',
    '  }',
    '}$$;'
  ].join('\n');

  var SQL_MODIFY_CLASS = [
    'BEGIN;',
    'CREATE OR REPLACE CLASS ShopRule FROM SOURCE $$',
    'public class ShopRule {',
    '  public static String currency() { return "USD"; }',
    '  public static int discount(int subtotal, int level) { return subtotal / 2; }',
    '}$$;'
  ].join('\n');

  var SQL_ROLLBACK = 'ROLLBACK;';
  var CALL_ENTRY = { 'class': 'ShopApp', 'method': 'summary', 'args': [2] };
  var CALL_TOTAL = { 'class': 'ShopService', 'method': 'total', 'args': [2] };
  var CALL_NEW = { 'class': 'ShopTax', 'method': 'invoice', 'args': [2] };

  var state = { classes: [], byName: {}, jarNames: [], selected: 'ShopOrder', source: '' };

  function show(value) {
    return JSON.stringify(value, null, 2);
  }

  function request(path, body) {
    var opt = (body === null || body === undefined) ? {} : {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    };
    return fetch(path, opt).then(function (r) { return r.json(); })
      .catch(function (e) { return { ok: false, error: String(e) }; });
  }

  function arrayBufferToBase64(buf) {
    var bytes = new Uint8Array(buf), binary = '';
    for (var i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
    return window.btoa(binary);
  }

  function safeBody(body) {
    if (body && typeof body.jarBase64 === 'string') {
      var copy = {};
      Object.keys(body).forEach(function (k) { copy[k] = body[k]; });
      copy.jarBase64 = '<' + body.jarBase64.length + ' chars base64>';
      return copy;
    }
    return body;
  }

  function clearFlow() {
    var host = App.$('jarFlow');
    if (!host) return;
    host.innerHTML = '<div class="muted empty">点击「▶ 一键完整演示」或右侧「执行修改 → 再请求」查看真实 HTTP 链路。</div>';
    host.setAttribute('data-empty', '1');
  }

  function logStep(title, method, path, body, res) {
    var host = App.$('jarFlow');
    if (!host) return;
    if (host.getAttribute('data-empty') === '1') {
      host.innerHTML = '';
      host.setAttribute('data-empty', '0');
    }
    var ok = !!(res && res.ok);
    var div = document.createElement('div');
    div.className = 'embed-step ' + (ok ? 'ok' : 'err');
    var html = '<div class="embed-step-head"><b>' + App.escapeHtml(title) + '</b>'
      + '<span class="embed-step-api">' + App.escapeHtml(method + ' ' + path) + '</span>'
      + '<span class="badge ' + (ok ? 'on' : 'err') + '">' + (ok ? 'OK' : 'ERR') + '</span></div>';
    if (body !== null && body !== undefined) {
      html += '<pre class="embed-step-body">' + App.escapeHtml('请求: ' + show(safeBody(body))) + '</pre>';
    }
    html += '<pre class="embed-step-body">' + App.escapeHtml('响应: ' + show(res)) + '</pre>';
    div.innerHTML = html;
    host.appendChild(div);
    host.scrollTop = host.scrollHeight;
  }

  /* ===== 下拉切换：左执行 SQL / 源码，右持有树 / 请求 API ===== */
  function switchLeft(mode) {
    App.$('jarLeftMode').value = mode;
    document.querySelectorAll('.jar-pane-body[data-left]').forEach(function (el) {
      el.hidden = el.getAttribute('data-left') !== mode;
    });
    App.$('jarLeftBadge').textContent = mode === 'sql'
      ? 'POST /embed/sql' : 'POST /embed/load · /embed/sql';
  }

  function switchRight(view) {
    App.$('jarRightMode').value = view;
    document.querySelectorAll('.jar-pane-body[data-right]').forEach(function (el) {
      el.hidden = el.getAttribute('data-right') !== view;
    });
    App.$('jarRightBadge').textContent = view === 'tree'
      ? 'GET /embed/tree · /embed/source' : 'POST /embed/call · /embed/sql';
  }

  /* ===== 右侧：全部类清单与选择 ===== */
  function renderClassList() {
    var host = App.$('jarClassList');
    if (!host) return;
    var kw = (App.$('jarClassFilter').value || '').trim().toLowerCase();
    var origin = App.$('jarOriginFilter').value;
    var rows = state.classes.filter(function (c) {
      if (origin !== 'all' && c.origin !== origin) return false;
      return !kw || String(c.name).toLowerCase().indexOf(kw) >= 0;
    });
    if (!rows.length) {
      host.innerHTML = '<div class="muted empty">没有匹配的类</div>';
      return;
    }
    host.innerHTML = rows.map(function (c) {
      var active = c.name === state.selected ? ' active' : '';
      return '<button type="button" class="jar-class-row' + active + '" data-cls="' + App.escapeHtml(c.name) + '">'
        + '<span class="jar-origin ' + App.escapeHtml(c.origin) + '">' + App.escapeHtml(c.origin) + '</span>'
        + '<span class="jar-cls-name">' + App.escapeHtml(c.name) + '</span>'
        + '<span class="jar-cls-ver">v' + c.version + '</span>'
        + '</button>';
    }).join('');
  }

  function loadClasses(preferred) {
    return request('/embed/classes').then(function (res) {
      if (!res.ok) {
        App.$('jarClassCount').textContent = 'GET /embed/classes 失败';
        return res;
      }
      state.classes = res.classes || [];
      state.byName = {};
      state.classes.forEach(function (c) { state.byName[c.name] = c; });
      App.$('jarClassCount').textContent = '共 ' + res.total + ' 类 · jar ' + res.jar;
      var target = preferred || (state.byName[state.selected] ? state.selected : null);
      if (!target) {
        target = state.jarNames.indexOf('ShopOrder') >= 0 ? 'ShopOrder'
          : (state.jarNames[0] || (state.classes[0] && state.classes[0].name) || '');
      }
      if (target) selectClass(target);
      else renderClassList();
      return res;
    });
  }

  function suggestArgs(sig) {
    var open = String(sig).indexOf('('), close = String(sig).lastIndexOf(')');
    if (open < 0 || close <= open) return [];
    var params = String(sig).slice(open + 1, close).trim();
    if (!params) return [];
    return params.split(',').map(function (p) {
      var t = p.trim().toLowerCase();
      if (t.indexOf('string') >= 0) return 'Z';
      if (t.indexOf('boolean') >= 0) return true;
      return 2;
    });
  }

  function preferredMethod(meta) {
    var list = (meta && meta.staticMethods) || [];
    if (!list.length) return '';
    var prefer = ['summary(', 'total(', 'invoice(', 'discount('];
    for (var i = 0; i < prefer.length; i++) {
      for (var j = 0; j < list.length; j++) {
        if (list[j].indexOf(prefer[i]) === 0) return list[j];
      }
    }
    return list[0];
  }

  function updateCallMethods() {
    var meta = state.byName[state.selected] || {};
    var list = meta.staticMethods || [];
    var sel = App.$('jarCallMethod');
    sel.innerHTML = '';
    if (!list.length) {
      var opt = document.createElement('option');
      opt.value = '';
      opt.textContent = '（无静态方法，可先执行修改注入 zProbe）';
      sel.appendChild(opt);
      App.$('jarCallArgs').value = '[]';
      return;
    }
    list.forEach(function (sig) {
      var name = sig.substring(0, sig.indexOf('('));
      var o = document.createElement('option');
      o.value = name;
      o.textContent = sig;
      sel.appendChild(o);
    });
    var pick = preferredMethod(meta);
    var pickName = pick.substring(0, pick.indexOf('('));
    sel.value = pickName;
    App.$('jarCallArgs').value = JSON.stringify(suggestArgs(pick));
  }

  function buildPatchSql(name, source) {
    var src = (source || '').trim();
    if (src.indexOf('class ' + name) < 0) {
      src = 'public class ' + name + ' {\n}\n';
    }
    src = src.replace(/\s*public static String zProbe\(\)\s*\{[^}]*\}/g, '');
    var idx = src.lastIndexOf('}');
    if (idx < 0) {
      src = 'public class ' + name + ' {\n}\n';
      idx = src.lastIndexOf('}');
    }
    var patched = src.slice(0, idx)
      + '  public static String zProbe() { return "PATCHED:' + name + '"; }\n}\n';
    return 'BEGIN;\nCREATE OR REPLACE CLASS ' + name + ' FROM SOURCE $$\n' + patched + '$$;';
  }

  function selectedPatchSql() {
    return buildPatchSql(state.selected, state.source);
  }

  function curlPost(path, obj) {
    if (path === '/embed/jar') {
      return 'curl -s -X POST $BASE/embed/jar -H "Content-Type: application/json" \\\n'
        + '  -d "{\\"jarBase64\\":\\"$JAR_B64\\"}"';
    }
    var json = JSON.stringify(obj).replace(/'/g, "'\\''");
    return "curl -s -X POST $BASE" + path + " -H 'Content-Type: application/json' \\\n"
      + "  -d '" + json + "'";
  }

  function updateCurlDoc() {
    var cls = state.selected || 'ShopOrder';
    var meta = state.byName[cls] || {};
    var sig = preferredMethod(meta);
    var method = sig ? sig.substring(0, sig.indexOf('(')) : 'zProbe';
    var args = sig ? suggestArgs(sig) : [];
    var call = { 'class': cls, 'method': method, 'args': args };
    var probe = { 'class': cls, 'method': 'zProbe', 'args': [] };
    var parts = [
      '# 选中类 ' + cls + ' 的 API 请求示例（BASE=http://localhost:8080）',
      'BASE=http://localhost:8080',
      'JAR_B64=$(base64 -w0 examples/j8/j8-shop.jar)',
      '',
      '# 0. 导入多类 Java 8 jar（字节码 → Z AST）',
      curlPost('/embed/jar', { jarBase64: '$JAR_B64' }),
      '',
      '# 1. 查看所有类 / 选中类 Z 源码',
      "curl -s '$BASE/embed/classes'",
      "curl -s '$BASE/embed/source?class=" + cls + "'",
      '',
      '# 2. 选中类持有目录树（字段为主，methods=true 展开方法实现）',
      "curl -s '$BASE/embed/tree?class=" + cls + "&depth=6&methods=true'",
      '',
      '# 3. 用 Z 指令调用选中类静态方法',
      curlPost('/embed/call', call),
      '',
      '# 4. 事务内修改选中类（注入 zProbe()）',
      curlPost('/embed/sql', { sql: selectedPatchSql() }),
      '',
      '# 5. 修改后再请求：调用 zProbe()、刷新源码与持有树',
      curlPost('/embed/call', probe),
      "curl -s '$BASE/embed/source?class=" + cls + "'",
      "curl -s '$BASE/embed/tree?class=" + cls + "&depth=6&methods=true'",
      '',
      '# 6. 回滚后再请求，恢复修改前逻辑',
      curlPost('/embed/sql', { sql: SQL_ROLLBACK }),
      curlPost('/embed/call', probe)
    ];
    App.$('jarCurlDoc').textContent = parts.join('\n');
  }

  function loadSource(className) {
    var cls = (className || state.selected || 'ShopOrder').trim();
    return request('/embed/source?class=' + encodeURIComponent(cls)).then(function (res) {
      if (res.ok) {
        state.source = res.source || '';
        App.$('jarSource').textContent = state.source;
      } else {
        state.source = '';
        App.$('jarSource').textContent = show(res);
      }
      return res;
    });
  }

  function loadTree(className, methods) {
    var cls = (className || state.selected || 'ShopOrder').trim();
    var path = '/embed/tree?class=' + encodeURIComponent(cls)
      + '&depth=6&methods=' + (methods ? 'true' : 'false');
    return request(path).then(function (res) {
      App.$('jarTree').textContent = res.ok
        ? (App.renderHoldingTree ? App.renderHoldingTree(res.tree) : show(res.tree))
        : show(res);
      return res;
    });
  }

  function selectClass(name) {
    state.selected = name;
    App.$('jarSelectedClass').textContent = name;
    App.$('jarLoadClass').value = name;
    var meta = state.byName[name];
    App.$('jarSelectedBadge').textContent = (meta ? meta.origin : 'class')
      + ' · v' + (meta ? meta.version : 0) + ' · 字段 ' + (meta ? meta.fields : 0)
      + ' · 方法 ' + (meta ? meta.methods : 0);
    renderClassList();
    updateCallMethods();
    updateCurlDoc();
    return Promise.all([loadSource(name), loadTree(name, App.$('jarTreeMethods').checked)])
      .then(function (r) { updateCurlDoc(); return r; });
  }

  function refreshSelected() {
    return Promise.all([
      loadSource(state.selected),
      loadTree(state.selected, App.$('jarTreeMethods').checked)
    ]).then(function () { updateCurlDoc(); });
  }

  function copyText(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      return navigator.clipboard.writeText(text);
    }
    var ta = document.createElement('textarea');
    ta.value = text;
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.select();
    document.execCommand('copy');
    document.body.removeChild(ta);
    return Promise.resolve();
  }

  function renderImport(res, jarName) {
    App.$('jarImportResult').textContent = show(res);
    var imp = res && res.import;
    if (!imp) return Promise.resolve(res);
    var cov = imp.coverage || {};
    state.jarNames = imp.classes || [];
    App.$('jarImportBadge').textContent = 'mainClass: ' + imp.mainClass
      + ' · 类 ' + state.jarNames.length
      + ' · 事务安全: ' + (cov.transactionSafe === false ? '否' : '是');
    App.$('jarImportResult').setAttribute('data-jar', jarName || '');
    return loadClasses(imp.mainClass || state.jarNames[0]);
  }

  function importSample(url, title) {
    return fetch(url).then(function (r) {
      if (!r.ok) throw new Error('读取示例 jar 失败: HTTP ' + r.status);
      return r.arrayBuffer();
    }).then(function (buf) {
      var b64 = arrayBufferToBase64(buf);
      var display = { jarBase64: '<' + buf.byteLength + ' bytes / ' + b64.length + ' chars>' };
      return request('/embed/jar', { jarBase64: b64 }).then(function (res) {
        logStep(title || '导入 ' + url, 'POST', '/embed/jar', display, res);
        if (!res.ok) throw new Error('导入失败: ' + res.error);
        return renderImport(res, url);
      });
    });
  }

  function importLocalFile(file) {
    var reader = new FileReader();
    return new Promise(function (resolve, reject) {
      reader.onload = function () {
        var b64 = arrayBufferToBase64(reader.result);
        var display = { jarBase64: '<' + file.name + ' / ' + file.size + ' bytes>' };
        request('/embed/jar', { jarBase64: b64 }).then(function (res) {
          logStep('上传本地 jar: ' + file.name, 'POST', '/embed/jar', display, res);
          if (!res.ok) reject(new Error(res.error || '导入失败'));
          else renderImport(res, file.name).then(resolve, reject);
        }).catch(reject);
      };
      reader.onerror = function () { reject(new Error('读取文件失败')); };
      reader.readAsArrayBuffer(file);
    });
  }

  /* ===== 左侧：执行 SQL ===== */
  function runSql() {
    var sql = App.$('jarSql').value;
    var req = { sql: sql };
    return request('/embed/sql', req).then(function (res) {
      App.$('jarSqlResult').textContent = show(res);
      logStep('执行 SQL', 'POST', '/embed/sql', req, res);
      if (!res.ok) return res;
      if (sql.indexOf('ShopTax') >= 0) {
        return request('/embed/call', CALL_NEW).then(function (callRes) {
          App.$('jarSqlResult').textContent += '\n\n' + show(callRes);
          logStep('调用新增类 ShopTax.invoice(2)', 'POST', '/embed/call', CALL_NEW, callRes);
          return loadClasses().then(function () { return refreshSelected(); });
        });
      }
      return loadClasses().then(function () { return refreshSelected(); });
    });
  }

  function callEntry() {
    return request('/embed/call', CALL_ENTRY).then(function (res) {
      App.$('jarSqlResult').textContent = show(res);
      logStep('调用导入入口 ShopApp.summary(2)', 'POST', '/embed/call', CALL_ENTRY, res);
      return res;
    });
  }

  /* ===== 左侧：执行源码 ===== */
  function loadZSource() {
    var req = { source: App.$('jarLoadSource').value };
    return request('/embed/load', req).then(function (res) {
      App.$('jarLoadResult').textContent = show(res);
      logStep('加载 Z 源码', 'POST', '/embed/load', { source: '<' + req.source.length + ' chars>' }, res);
      if (res.ok) loadClasses();
      return res;
    });
  }

  function loadSourceAsSql() {
    var cls = (App.$('jarLoadClass').value || '').trim();
    var src = App.$('jarLoadSource').value;
    if (!cls) {
      App.$('jarLoadResult').textContent = show({ ok: false, error: '请先填写目标类名' });
      return Promise.resolve();
    }
    var sql = 'BEGIN;\nCREATE OR REPLACE CLASS ' + cls + ' FROM SOURCE $$\n' + src + '\n$$;';
    var req = { sql: sql };
    return request('/embed/sql', req).then(function (res) {
      App.$('jarLoadResult').textContent = show(res);
      logStep('按源码改类执行', 'POST', '/embed/sql', req, res);
      if (res.ok) return loadClasses(cls).then(function () { return selectClass(cls); });
      return res;
    });
  }

  /* ===== 右侧：API 视图 ===== */
  function runCall() {
    var cls = state.selected;
    var method = App.$('jarCallMethod').value;
    var args;
    try {
      args = JSON.parse(App.$('jarCallArgs').value || '[]');
    } catch (e) {
      App.$('jarApiResult').textContent = show({ ok: false, error: '参数 JSON 非法: ' + e });
      return Promise.resolve();
    }
    if (!method) {
      App.$('jarApiResult').textContent = show({ ok: false, error: '该类没有静态方法，请先执行修改注入 zProbe()' });
      return Promise.resolve();
    }
    var req = { 'class': cls, 'method': method, 'args': args };
    return request('/embed/call', req).then(function (res) {
      App.$('jarApiResult').textContent = show(res);
      logStep('调用 ' + cls + '.' + method, 'POST', '/embed/call', req, res);
      return res;
    });
  }

  function runPatchAndVerify() {
    var btn = App.$('jarRunPatchBtn');
    var cls = state.selected;
    btn.disabled = true;
    var chain = loadSource(cls).then(function (src) {
      if (!src.ok) throw new Error('读取源码失败: ' + src.error);
      var req = { sql: buildPatchSql(cls, state.source) };
      return request('/embed/sql', req).then(function (res) {
        logStep('事务内修改 ' + cls + '（注入 zProbe）', 'POST', '/embed/sql', req, res);
        if (!res.ok) throw new Error('修改类失败: ' + res.error);
        return res;
      });
    });

    function step(title, method, path, body, onRes) {
      chain = chain.then(function () {
        return request(path, body).then(function (res) {
          logStep(title, method, path, body, res);
          if (onRes) onRes(res);
          return res;
        });
      });
    }
    var probe = { 'class': cls, 'method': 'zProbe', 'args': [] };
    step('修改后请求：调用 ' + cls + '.zProbe()', 'POST', '/embed/call', probe, function (res) {
      App.$('jarApiResult').textContent = show(res);
    });
    step('修改后请求：刷新 ' + cls + ' 源码', 'GET', '/embed/source?class=' + encodeURIComponent(cls), null, function (res) {
      if (res.ok) App.$('jarSource').textContent = res.source;
    });
    step('修改后请求：刷新 ' + cls + ' 持有树', 'GET',
      '/embed/tree?class=' + encodeURIComponent(cls) + '&depth=6&methods=true', null, function (res) {
        if (res.ok && App.renderHoldingTree) App.$('jarTree').textContent = App.renderHoldingTree(res.tree);
      });
    return chain.then(function () { return loadClasses(cls); })
      .catch(function (e) {
        logStep('修改 → 再请求中断', '', '', null, { ok: false, error: String(e) });
        App.$('jarApiResult').textContent = show({ ok: false, error: String(e) });
      }).then(function () { btn.disabled = false; });
  }

  function runRollbackAndVerify() {
    var btn = App.$('jarRunRollbackBtn');
    var cls = state.selected;
    btn.disabled = true;
    var chain = request('/embed/sql', { sql: SQL_ROLLBACK }).then(function (res) {
      logStep('事务回滚', 'POST', '/embed/sql', { sql: SQL_ROLLBACK }, res);
      if (!res.ok) throw new Error('回滚失败: ' + res.error);
      return res;
    });
    var probe = { 'class': cls, 'method': 'zProbe', 'args': [] };
    chain = chain.then(function () {
      return request('/embed/call', probe).then(function (res) {
        logStep('回滚后请求：' + cls + '.zProbe()（应不存在）', 'POST', '/embed/call', probe, res);
        App.$('jarApiResult').textContent = show({ ok: res.ok, result: res.result, error: res.error });
      });
    });
    chain = chain.then(function () { return refreshSelected(); });
    chain = chain.then(function () { return loadClasses(cls); });
    return chain.catch(function (e) {
      logStep('回滚 → 再请求中断', '', '', null, { ok: false, error: String(e) });
    }).then(function () { btn.disabled = false; });
  }

  /* ===== 一键完整演示 ===== */
  function runDemo() {
    var btn = App.$('jarRunDemoBtn');
    btn.disabled = true;
    btn.textContent = '演示中…';
    clearFlow();
    switchLeft('sql');
    switchRight('tree');

    var chain = Promise.resolve();
    function step(title, method, path, body, onResult) {
      chain = chain.then(function () {
        return request(path, body).then(function (res) {
          logStep(title, method, path, body, res);
          if (onResult) onResult(res);
          if (!res.ok) throw new Error(title + ' 执行失败: ' + (res.error || ''));
          return res;
        });
      });
    }

    chain = chain.then(function () {
      return request('/embed/info').then(function (res) {
        logStep('0. 查看内嵌运行时（核心 zlang-core / Spring 边界）', 'GET', '/embed/info', null, res);
        if (!res.ok) throw new Error('读取运行时状态失败');
      });
    });
    chain = chain.then(function () {
      return fetch('/j8-shop.jar').then(function (r) {
        if (!r.ok) throw new Error('读取 /j8-shop.jar 失败: HTTP ' + r.status);
        return r.arrayBuffer();
      }).then(function (buf) {
        var b64 = arrayBufferToBase64(buf);
        var display = { jarBase64: '<' + buf.byteLength + ' bytes / ' + b64.length + ' chars>' };
        return request('/embed/jar', { jarBase64: b64 }).then(function (res) {
          logStep('1. 导入多类 Java 8 jar（字节码 → Z AST）', 'POST', '/embed/jar', display, res);
          if (!res.ok) throw new Error('导入失败: ' + res.error);
          return renderImport(res, '/j8-shop.jar');
        });
      });
    });

    step('2. 查看所有类清单（jar / SQL / 标准库）', 'GET', '/embed/classes', null, function (res) {
      if (res.ok) App.$('jarClassCount').textContent = '共 ' + res.total + ' 类 · jar ' + res.jar;
    });
    step('3. 查看导入类 Z 源码', 'GET', '/embed/source?class=ShopApp', null, function (res) {
      if (res.ok) App.$('jarSource').textContent = res.source;
    });
    step('4. 用 Z 指令调用导入入口 ShopApp.summary(2)', 'POST', '/embed/call', CALL_ENTRY, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('5. 调用导入业务类 ShopService.total(2)', 'POST', '/embed/call', CALL_TOTAL);
    step('6. 依据 AST 生成 ShopOrder 持有树', 'GET',
      '/embed/tree?class=ShopOrder&depth=6&methods=true', null, function (res) {
        if (res.ok && App.renderHoldingTree) {
          App.$('jarTree').textContent = App.renderHoldingTree(res.tree);
          state.selected = 'ShopOrder';
          App.$('jarSelectedClass').textContent = 'ShopOrder';
          App.$('jarSelectedBadge').textContent = 'jar · v0 · 字段 2 · 方法 3';
          App.$('jarLoadClass').value = 'ShopOrder';
          renderClassList();
          updateCallMethods();
          updateCurlDoc();
        }
      });
    step('7. SQL 新增类 ShopTax（不在 jar 内）', 'POST', '/embed/sql', { sql: SQL_ADD_CLASS }, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('8. 调用新增类 ShopTax.invoice(2)', 'POST', '/embed/call', CALL_NEW, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('9. 事务内 SQL 修改导入类 ShopRule', 'POST', '/embed/sql', { sql: SQL_MODIFY_CLASS }, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('10. 同一入口调用验证修改生效', 'POST', '/embed/call', CALL_ENTRY, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('11. 新增类同步看到修改后的导入类', 'POST', '/embed/call', CALL_NEW, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('12. 事务回滚', 'POST', '/embed/sql', { sql: SQL_ROLLBACK }, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('13. 回滚后入口恢复原逻辑', 'POST', '/embed/call', CALL_ENTRY, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('14. 新增类同步恢复（ShopTax 保留）', 'POST', '/embed/call', CALL_NEW, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });

    chain.then(function () { return loadClasses('ShopOrder'); })
      .then(function () { return refreshSelected(); })
      .catch(function (e) {
        logStep('导入流程中断', '', '', null, { ok: false, error: String(e) });
      }).then(function () {
        btn.disabled = false;
        btn.textContent = '▶ 一键完整演示';
      });
  }

  App.register('jar', {
    init: function () {
      App.$('jarSql').value = SQL_ADD_CLASS;
      App.$('jarLoadSource').value = [
        'public static int zAdd(int a, int b) { return a * 10 + b; }',
        '',
        'public class ZLoaded {',
        '  public static String tag() { return "ZLOADED"; }',
        '}'
      ].join('\n');
      switchLeft('sql');
      switchRight('tree');

      App.$('jarRunDemoBtn').onclick = runDemo;
      App.$('jarLeftMode').onchange = function () { switchLeft(this.value); };
      App.$('jarRightMode').onchange = function () { switchRight(this.value); };
      App.$('jarImportBtn').onclick = function () {
        importSample(App.$('jarSampleSelect').value).catch(function (e) {
          App.$('jarImportResult').textContent = show({ ok: false, error: String(e) });
        });
      };
      App.$('jarFileInput').onchange = function (e) {
        var file = e.target.files && e.target.files[0];
        if (file) importLocalFile(file).catch(function (err) {
          App.$('jarImportResult').textContent = show({ ok: false, error: String(err) });
        });
      };
      App.$('jarSqlRunBtn').onclick = runSql;
      App.$('jarCallBtn').onclick = callEntry;
      App.$('jarLoadEditorBtn').onclick = function () {
        App.$('jarLoadSource').value = state.source || '';
        App.$('jarLoadResult').textContent = show({ ok: true, hint: '已载入 ' + state.selected + ' 的当前 Z 源码，可编辑后加载或按源码改类' });
      };
      App.$('jarLoadSourceBtn').onclick = loadZSource;
      App.$('jarLoadAsSqlBtn').onclick = loadSourceAsSql;

      App.$('jarClassList').onclick = function (e) {
        var row = e.target.closest ? e.target.closest('.jar-class-row') : null;
        if (row && row.getAttribute('data-cls')) selectClass(row.getAttribute('data-cls'));
      };
      App.$('jarClassFilter').oninput = renderClassList;
      App.$('jarOriginFilter').onchange = renderClassList;
      App.$('jarRefreshClassesBtn').onclick = function () { loadClasses(); };
      App.$('jarTreeMethods').onchange = function () { loadTree(state.selected, this.checked); };
      App.$('jarRefreshSelectedBtn').onclick = refreshSelected;
      App.$('jarRunCallBtn').onclick = runCall;
      App.$('jarRunPatchBtn').onclick = runPatchAndVerify;
      App.$('jarRunRollbackBtn').onclick = runRollbackAndVerify;
      App.$('jarClearFlowBtn').onclick = clearFlow;
      App.$('jarCopyCurlBtn').onclick = function () { copyText(App.$('jarCurlDoc').textContent); };
      App.$('jarCopyCurlInlineBtn').onclick = function () { copyText(App.$('jarCurlDoc').textContent); };
      App.$('jarCallMethod').onchange = function () {
        var val = this.value;
        var meta = state.byName[state.selected] || {};
        var sig = (meta.staticMethods || []).filter(function (s) {
          return s.substring(0, s.indexOf('(')) === val;
        })[0];
        App.$('jarCallArgs').value = JSON.stringify(sig ? suggestArgs(sig) : []);
        updateCurlDoc();
      };
      document.querySelectorAll('[data-jarsql]').forEach(function (b) {
        b.onclick = function () {
          var key = b.getAttribute('data-jarsql');
          if (key === 'add') App.$('jarSql').value = SQL_ADD_CLASS;
          else if (key === 'modify') App.$('jarSql').value = SQL_MODIFY_CLASS;
          else if (key === 'rollback') App.$('jarSql').value = SQL_ROLLBACK;
          else if (key === 'entry') App.$('jarSql').value = 'CALL @1.hello("Z");';
          else if (key === 'empty') App.$('jarSql').value = '';
        };
      });
      App.on('tab', function (name) { if (name === 'jar') loadClasses(); });
      loadClasses();
    }
  });
})();
