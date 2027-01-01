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
  var BIZ_ORDER = '/embed/business/order?level=2';
  var BIZ_INVOICE = '/embed/business/invoice?level=2';

  var state = { classes: [], byName: {}, jarNames: [], selected: 'ShopOrder', source: '', lastResult: '' };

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
    host.innerHTML = '<div class="muted empty">点击「▶ 一键完整演示」或右侧「修改 ShopRule → 再请求」查看真实 HTTP 链路。</div>';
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

  function bizPath() {
    var level = App.$('jarBizLevel').value || '2';
    return App.$('jarBizApi').value + encodeURIComponent(level);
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
    var path = bizPath();
    var parts = [
      '# Spring 业务使用场景：导入 jar → 内嵌改类 → 正常业务 API 看结果',
      'BASE=http://localhost:8080',
      'JAR_B64=$(base64 -w0 examples/j8/j8-shop.jar)',
      'BAD_JAR_B64=$(base64 -w0 examples/j8/j8-incompatible.jar)',
      '',
      '# 1. 导入业务 Java 8 jar（字节码 → Z AST，进入内嵌运行时）',
      curlPost('/embed/jar', { jarBase64: '$JAR_B64' }),
      '',
      '# 2. 正常业务请求（改类前）',
      "curl -s '$BASE" + path + "'",
      '',
      '# 3. 内嵌修改 jar 内的 ShopRule 类（事务内静态校验 + 原子替换）',
      curlPost('/embed/sql', { sql: SQL_MODIFY_CLASS }),
      '',
      '# 4. 同一业务请求（改类后，结果立即变化）',
      "curl -s '$BASE" + path + "'",
      '',
      '# 5. 回滚后再请求（恢复原业务逻辑）',
      curlPost('/embed/sql', { sql: SQL_ROLLBACK }),
      "curl -s '$BASE" + path + "'",
      '',
      '# 6. 运行中新增业务类 ShopTax，发票接口自动可用',
      curlPost('/embed/sql', { sql: SQL_ADD_CLASS }),
      "curl -s '$BASE" + BIZ_INVOICE + "'",
      '',
      '# 7. 不兼容 jar 导入错误演示（返回 ok=false，不影响已加载业务类）',
      'curl -s -X POST $BASE/embed/jar -H "Content-Type: application/json" \\\n'
        + '  -d "{\\"jarBase64\\":\\"$BAD_JAR_B64\\"}"',
      "curl -s '$BASE" + BIZ_ORDER + "'"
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
    var meta = state.byName[name];
    App.$('jarSelectedBadge').textContent = (meta ? meta.origin : 'class')
      + ' · v' + (meta ? meta.version : 0) + ' · 字段 ' + (meta ? meta.fields : 0)
      + ' · 方法 ' + (meta ? meta.methods : 0);
    renderClassList();
    return Promise.all([loadSource(name), loadTree(name, App.$('jarTreeMethods').checked)]);
  }

  function refreshSelected() {
    return Promise.all([
      loadSource(state.selected),
      loadTree(state.selected, App.$('jarTreeMethods').checked)
    ]);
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
    var out = App.$('jarImportResult');
    if (res && !res.ok) {
      out.classList.add('jar-import-error');
      out.textContent = '导入失败：' + (res.error || '未知错误')
        + '\n\n该 jar 未进入运行时，已加载的业务类保持不变。\n提示：仅支持 Java 8 及以下（major ≤ 52）字节码与已映射的 java.lang / java.util 子集。';
      App.$('jarImportBadge').textContent = '导入失败 · 已拒绝';
      return Promise.resolve(res);
    }
    out.classList.remove('jar-import-error');
    out.textContent = show(res);
    var imp = res && res.import;
    if (!imp) return Promise.resolve(res);
    var cov = imp.coverage || {};
    state.jarNames = imp.classes || [];
    App.$('jarImportBadge').textContent = 'mainClass: ' + imp.mainClass
      + ' · 类 ' + state.jarNames.length
      + ' · 事务安全: ' + (cov.transactionSafe === false ? '否' : '是');
    out.setAttribute('data-jar', jarName || '');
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
          return renderImport(res, file.name).then(resolve, reject);
        }).catch(reject);
      };
      reader.onerror = function () { reject(new Error('读取文件失败')); };
      reader.readAsArrayBuffer(file);
    });
  }

  /* ===== 左侧：执行 SQL / 加载 Z 源码 ===== */
  function runSql() {
    var sql = App.$('jarSql').value;
    var req = { sql: sql };
    return request('/embed/sql', req).then(function (res) {
      App.$('jarSqlResult').textContent = show(res);
      logStep('执行 SQL', 'POST', '/embed/sql', req, res);
      if (!res.ok) return res;
      if (sql.indexOf('ShopTax') >= 0) {
        return request(BIZ_INVOICE).then(function (bizRes) {
          App.$('jarSqlResult').textContent += '\n\n新增类业务请求（' + BIZ_INVOICE + '）:\n' + show(bizRes);
          logStep('新增类后业务请求：发票', 'GET', BIZ_INVOICE, null, bizRes);
          return loadClasses().then(function () { return refreshSelected(); });
        });
      }
      return loadClasses().then(function () { return refreshSelected(); });
    });
  }

  function callBizApi() {
    var path = bizPath();
    return request(path).then(function (res) {
      state.lastResult = res.ok ? res.result : '';
      App.$('jarApiResult').textContent = '业务请求 ' + path + '\n\n' + show(res);
      logStep('调用业务 API', 'GET', path, null, res);
      return res;
    });
  }

  function loadZSource() {
    var source = App.$('jarSql').value;
    var req = { source: source };
    return request('/embed/load', req).then(function (res) {
      App.$('jarSqlResult').textContent = show(res);
      logStep('加载 Z 源码', 'POST', '/embed/load', { source: '<' + source.length + ' chars>' }, res);
      if (res.ok) loadClasses();
      return res;
    });
  }

  function loadSourceAsSql() {
    var cls = state.selected;
    var src = App.$('jarSql').value;
    if (!src.trim()) {
      App.$('jarSqlResult').textContent = show({ ok: false, error: '请先填写类源码' });
      return Promise.resolve();
    }
    var sql = 'BEGIN;\nCREATE OR REPLACE CLASS ' + cls + ' FROM SOURCE $$\n' + src + '\n$$;';
    var req = { sql: sql };
    return request('/embed/sql', req).then(function (res) {
      App.$('jarSqlResult').textContent = show(res);
      logStep('按源码改类: ' + cls, 'POST', '/embed/sql', req, res);
      if (res.ok) return loadClasses(cls).then(function () { return selectClass(cls); });
      return res;
    });
  }

  /* ===== 右侧：正常业务 API 请求与改类前后对比 ===== */
  function modifyAndVerify() {
    var btn = App.$('jarRunPatchBtn');
    var path = bizPath();
    btn.disabled = true;
    var before = state.lastResult;
    var chain = Promise.resolve();

    if (!before) {
      chain = chain.then(function () {
        return request(path).then(function (res) {
          logStep('改类前业务请求', 'GET', path, null, res);
          if (!res.ok) throw new Error('业务请求失败，请先导入 j8-shop.jar: ' + res.error);
          before = res.result;
          state.lastResult = before;
          return res;
        });
      });
    }

    chain = chain.then(function () {
      var req = { sql: SQL_MODIFY_CLASS };
      return request('/embed/sql', req).then(function (res) {
        logStep('事务内修改 jar 内业务类 ShopRule', 'POST', '/embed/sql', req, res);
        if (!res.ok || (res.results && res.results.some(function (r) { return !r.ok; }))) {
          throw new Error('修改 ShopRule 失败: ' + show(res));
        }
        return res;
      });
    });

    chain = chain.then(function () {
      return request(path).then(function (res) {
        logStep('改类后同一业务请求', 'GET', path, null, res);
        if (!res.ok) throw new Error('改类后业务请求失败: ' + res.error);
        state.lastResult = res.result;
        App.$('jarApiResult').textContent = [
          '业务 API 请求结果对比（' + path + '）',
          '改类前: ' + before,
          '改类后: ' + res.result,
          '',
          '改类后响应:',
          show(res)
        ].join('\n');
        return res;
      });
    });

    chain = chain.then(function () {
      return loadClasses('ShopRule').then(function () { return refreshSelected(); });
    }).catch(function (e) {
      logStep('修改 → 业务请求中断', '', '', null, { ok: false, error: String(e) });
      App.$('jarApiResult').textContent = show({ ok: false, error: String(e) });
    }).then(function () { btn.disabled = false; });
    return chain;
  }

  function rollbackAndVerify() {
    var btn = App.$('jarRunRollbackBtn');
    var path = bizPath();
    btn.disabled = true;
    var before = state.lastResult;
    var chain = request('/embed/sql', { sql: SQL_ROLLBACK }).then(function (res) {
      logStep('事务回滚', 'POST', '/embed/sql', { sql: SQL_ROLLBACK }, res);
      if (!res.ok) throw new Error('回滚失败: ' + res.error);
      return res;
    });

    chain = chain.then(function () {
      return request(path).then(function (res) {
        logStep('回滚后同一业务请求', 'GET', path, null, res);
        state.lastResult = res.ok ? res.result : '';
        App.$('jarApiResult').textContent = [
          '业务 API 请求结果对比（' + path + '）',
          '回滚前: ' + before,
          '回滚后: ' + (res.ok ? res.result : res.error),
          '',
          '回滚后响应:',
          show(res)
        ].join('\n');
        return res;
      });
    });

    chain = chain.then(function () {
      return loadClasses('ShopRule').then(function () { return refreshSelected(); });
    }).catch(function (e) {
      logStep('回滚 → 业务请求中断', '', '', null, { ok: false, error: String(e) });
      App.$('jarApiResult').textContent = show({ ok: false, error: String(e) });
    }).then(function () { btn.disabled = false; });
    return chain;
  }

  /* ===== 一键完整演示（围绕业务 API 结果变化） ===== */
  function runDemo() {
    var btn = App.$('jarRunDemoBtn');
    btn.disabled = true;
    btn.textContent = '演示中…';
    clearFlow();

    var chain = Promise.resolve();
    function step(title, method, path, body, onResult, allowFail) {
      chain = chain.then(function () {
        return request(path, body).then(function (res) {
          logStep(title, method, path, body, res);
          if (onResult) onResult(res);
          if (!res.ok && !allowFail) throw new Error(title + ' 执行失败: ' + (res.error || ''));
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
          logStep('1. 导入业务 Java 8 jar（5 类进入内嵌运行时）', 'POST', '/embed/jar', display, res);
          if (!res.ok) throw new Error('导入失败: ' + res.error);
          return renderImport(res, '/j8-shop.jar');
        });
      });
    });

    step('2. 查看全部类清单（jar / SQL / 标准库）', 'GET', '/embed/classes', null, function (res) {
      if (res.ok) App.$('jarClassCount').textContent = '共 ' + res.total + ' 类 · jar ' + res.jar;
    });
    step('3. 查看业务类 ShopOrder 持有树', 'GET',
      '/embed/tree?class=ShopOrder&depth=6&methods=true', null, function (res) {
        if (res.ok && App.renderHoldingTree) App.$('jarTree').textContent = App.renderHoldingTree(res.tree);
      });
    step('4. 查看待修改业务类 ShopRule 的 Z 源码', 'GET', '/embed/source?class=ShopRule', null, function (res) {
      if (res.ok) App.$('jarSource').textContent = res.source;
    });
    step('5. 正常业务请求（改类前：订单小票）', 'GET', BIZ_ORDER, null, function (res) {
      state.lastResult = res.ok ? res.result : '';
      App.$('jarApiResult').textContent = '改类前业务请求（' + BIZ_ORDER + '）\n\n' + show(res);
    });
    step('6. 内嵌修改 jar 内的 ShopRule（事务内）', 'POST', '/embed/sql', { sql: SQL_MODIFY_CLASS }, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('7. 同一业务请求（改类后：币种与折扣变化）', 'GET', BIZ_ORDER, null, function (res) {
      App.$('jarApiResult').textContent = '改类后业务请求（' + BIZ_ORDER + '）\n\n' + show(res);
    });
    step('8. 查看改类后 ShopRule 源码与版本', 'GET', '/embed/source?class=ShopRule', null, function (res) {
      if (res.ok) App.$('jarSource').textContent = res.source;
    });
    step('9. 事务回滚', 'POST', '/embed/sql', { sql: SQL_ROLLBACK }, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('10. 同一业务请求（回滚后恢复原结果）', 'GET', BIZ_ORDER, null, function (res) {
      state.lastResult = res.ok ? res.result : '';
      App.$('jarApiResult').textContent = '回滚后业务请求（' + BIZ_ORDER + '）\n\n' + show(res);
    });
    step('11. SQL 新增业务类 ShopTax', 'POST', '/embed/sql', { sql: SQL_ADD_CLASS }, function (res) {
      App.$('jarSqlResult').textContent = show(res);
    });
    step('12. 业务请求：发票接口调用新增类', 'GET', BIZ_INVOICE, null, function (res) {
      App.$('jarApiResult').textContent = '新增类后业务请求（' + BIZ_INVOICE + '）\n\n' + show(res);
    });

    chain = chain.then(function () { return importSample('/j8-incompatible.jar', '13. 不兼容 jar 导入错误演示'); });
    step('14. 不兼容 jar 被拒绝后业务请求仍正常', 'GET', BIZ_ORDER, null, function (res) {
      App.$('jarApiResult').textContent = '不兼容 jar 已拒绝，业务请求不受影响：\n\n' + show(res);
    });

    chain.then(function () { return loadClasses('ShopOrder'); })
      .then(function () { return refreshSelected(); })
      .catch(function (e) {
        logStep('演示流程中断', '', '', null, { ok: false, error: String(e) });
      }).then(function () {
        btn.disabled = false;
        btn.textContent = '▶ 一键完整演示';
      });
  }

  App.register('jar', {
    init: function () {
      App.$('jarSql').value = SQL_ADD_CLASS;
      App.$('jarImportResult').classList.remove('jar-import-error');
      updateCurlDoc();

      App.$('jarRunDemoBtn').onclick = runDemo;
      App.$('jarImportBtn').onclick = function () {
        importSample(App.$('jarSampleSelect').value).catch(function (e) {
          App.$('jarImportResult').classList.add('jar-import-error');
          App.$('jarImportResult').textContent = '导入失败：' + String(e);
        });
      };
      App.$('jarFileInput').onchange = function (e) {
        var file = e.target.files && e.target.files[0];
        if (file) importLocalFile(file).catch(function (err) {
          App.$('jarImportResult').classList.add('jar-import-error');
          App.$('jarImportResult').textContent = '导入失败：' + String(err);
        });
      };
      App.$('jarSqlRunBtn').onclick = runSql;
      App.$('jarLoadSourceBtn').onclick = loadSourceAsSql;
      App.$('jarLoadZBtn').onclick = loadZSource;
      App.$('jarCallBtn').onclick = callBizApi;

      App.$('jarClassList').onclick = function (e) {
        var row = e.target.closest ? e.target.closest('.jar-class-row') : null;
        if (row && row.getAttribute('data-cls')) selectClass(row.getAttribute('data-cls'));
      };
      App.$('jarClassFilter').oninput = renderClassList;
      App.$('jarOriginFilter').onchange = renderClassList;
      App.$('jarRefreshClassesBtn').onclick = function () { loadClasses(); };
      App.$('jarTreeMethods').onchange = function () { loadTree(state.selected, this.checked); };
      App.$('jarRefreshSelectedBtn').onclick = refreshSelected;
      App.$('jarRunCallBtn').onclick = callBizApi;
      App.$('jarRunPatchBtn').onclick = modifyAndVerify;
      App.$('jarRunRollbackBtn').onclick = rollbackAndVerify;
      App.$('jarClearFlowBtn').onclick = clearFlow;
      App.$('jarCopyCurlBtn').onclick = function () { copyText(App.$('jarCurlDoc').textContent); };
      App.$('jarCopyCurlInlineBtn').onclick = function () { copyText(App.$('jarCurlDoc').textContent); };
      App.$('jarBizApi').onchange = updateCurlDoc;
      App.$('jarBizLevel').oninput = updateCurlDoc;
      document.querySelectorAll('[data-jarsql]').forEach(function (b) {
        b.onclick = function () {
          var key = b.getAttribute('data-jarsql');
          if (key === 'add') App.$('jarSql').value = SQL_ADD_CLASS;
          else if (key === 'modify') App.$('jarSql').value = SQL_MODIFY_CLASS;
          else if (key === 'rollback') App.$('jarSql').value = SQL_ROLLBACK;
          else if (key === 'source') {
            loadSource(state.selected).then(function (res) {
              App.$('jarSql').value = res.ok ? state.source : show(res);
            });
          } else if (key === 'empty') App.$('jarSql').value = '';
        };
      });
      App.on('tab', function (name) { if (name === 'jar') loadClasses(); });
      loadClasses();
    }
  });
})();
