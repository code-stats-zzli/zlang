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
    host.innerHTML = '<div class="muted empty">点击「▶ 一键完整演示」查看多类导入、新增类、修改类与回滚的完整链路。</div>';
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

  function renderImport(res, jarName) {
    App.$('jarImportResult').textContent = show(res);
    var imp = res && res.import;
    if (!imp) return;
    var cov = imp.coverage || {};
    App.$('jarImportBadge').textContent = 'mainClass: ' + imp.mainClass
      + ' · 类 ' + (imp.classes || []).length
      + ' · 事务安全: ' + (cov.transactionSafe === false ? '否' : '是');
    var sel = App.$('jarClassSelect');
    sel.innerHTML = '';
    (imp.classes || []).forEach(function (name) {
      var opt = document.createElement('option');
      opt.value = name;
      opt.textContent = name;
      sel.appendChild(opt);
    });
    if (imp.mainClass) sel.value = imp.mainClass;
    App.$('jarImportResult').setAttribute('data-jar', jarName || '');
    return loadSource(sel.value);
  }

  function loadSource(className) {
    var cls = (className || App.$('jarClassSelect').value || 'ShopApp').trim();
    return request('/embed/source?class=' + encodeURIComponent(cls)).then(function (res) {
      App.$('jarSource').textContent = res.ok ? res.source : show(res);
      return res;
    });
  }

  function loadTree(className, methods) {
    var cls = (className || 'ShopOrder').trim() || 'ShopOrder';
    var path = '/embed/tree?class=' + encodeURIComponent(cls)
      + '&depth=6&methods=' + (methods ? 'true' : 'false');
    return request(path).then(function (res) {
      App.$('jarTree').textContent = res.ok
        ? (App.renderHoldingTree ? App.renderHoldingTree(res.tree) : show(res.tree))
        : show(res);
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

  function curlDoc() {
    var parts = [
      '# TSL-J8 多类导入完整请求示例（BASE=http://localhost:8080）',
      'BASE=http://localhost:8080',
      'JAR_B64=$(base64 -w0 examples/j8/j8-shop.jar)',
      '',
      '# 1. 导入多类 Java 8 jar（字节码 → Z AST，5 个类进入同一 Catalog）',
      curlPost('/embed/jar', { jarBase64: '$JAR_B64' }),
      '',
      '# 2. 查看导入类的 Z 源码（Catalog 实时渲染）',
      "curl -s '$BASE/embed/source?class=ShopApp'",
      '',
      '# 3. 用 Z 指令调用导入类入口 / 业务方法',
      curlPost('/embed/call', CALL_ENTRY),
      curlPost('/embed/call', CALL_TOTAL),
      '',
      '# 4. 依据 AST 查看导入类多类持有树',
      "curl -s '$BASE/embed/tree?class=ShopOrder&depth=6&methods=true'",
      '',
      '# 5. 运行中新增类 ShopTax（不在 jar 内，且直接调用导入的 ShopService）',
      curlPost('/embed/sql', { sql: SQL_ADD_CLASS }),
      curlPost('/embed/call', CALL_NEW),
      '',
      '# 6. 事务内修改导入类 ShopRule（currency / discount 即时生效）',
      curlPost('/embed/sql', { sql: SQL_MODIFY_CLASS }),
      curlPost('/embed/call', CALL_ENTRY),
      curlPost('/embed/call', CALL_NEW),
      '',
      '# 7. 事务回滚，恢复 jar 导入时的原逻辑',
      curlPost('/embed/sql', { sql: SQL_ROLLBACK }),
      curlPost('/embed/call', CALL_ENTRY)
    ];
    return parts.join('\n');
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

  function importSample(url, title) {
    return fetch(url).then(function (r) {
      if (!r.ok) throw new Error('读取示例 jar 失败: HTTP ' + r.status);
      return r.arrayBuffer();
    }).then(function (buf) {
      var b64 = arrayBufferToBase64(buf);
      var req = { jarBase64: b64 };
      var display = { jarBase64: '<' + buf.byteLength + ' bytes / ' + b64.length + ' chars>' };
      return request('/embed/jar', req).then(function (res) {
        logStep(title || '导入 ' + url, 'POST', '/embed/jar', display, res);
        if (!res.ok) throw new Error('导入失败: ' + res.error);
        renderImport(res, url);
        return res;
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
          else {
            renderImport(res, file.name);
            resolve(res);
          }
        }).catch(reject);
      };
      reader.onerror = function () { reject(new Error('读取文件失败')); };
      reader.readAsArrayBuffer(file);
    });
  }

  function runDemo() {
    var btn = App.$('jarRunDemoBtn');
    btn.disabled = true;
    btn.textContent = '演示中…';
    clearFlow();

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
        logStep('0. 查看内嵌运行时', 'GET', '/embed/info', null, res);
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
          renderImport(res, '/j8-shop.jar');
          App.$('jarModifyResult').textContent = show({ ok: true, hint: 'jar 已导入，开始 SQL 新增类 / 修改类演示' });
        });
      });
    });

    step('2. 查看导入类 Z 源码', 'GET', '/embed/source?class=ShopApp', null, function (res) {
      if (res.ok) App.$('jarSource').textContent = res.source;
    });
    step('3. 用 Z 指令调用导入入口 ShopApp.summary(2)', 'POST', '/embed/call', CALL_ENTRY, function (res) {
      App.$('jarModifyResult').textContent = show(res);
    });
    step('4. 调用导入业务类 ShopService.total(2)', 'POST', '/embed/call', CALL_TOTAL);
    step('5. 依据 AST 生成导入类持有树', 'GET',
      '/embed/tree?class=ShopOrder&depth=6&methods=true', null, function (res) {
        if (res.ok && App.renderHoldingTree) App.$('jarTree').textContent = App.renderHoldingTree(res.tree);
      });
    step('6. SQL 新增类 ShopTax（不在 jar 内）', 'POST', '/embed/sql', { sql: SQL_ADD_CLASS }, function (res) {
      App.$('jarAddResult').textContent = show(res);
    });
    step('7. 调用新增类 ShopTax.invoice(2)', 'POST', '/embed/call', CALL_NEW, function (res) {
      App.$('jarAddResult').textContent = show(res);
    });
    step('8. 事务内 SQL 修改导入类 ShopRule', 'POST', '/embed/sql', { sql: SQL_MODIFY_CLASS }, function (res) {
      App.$('jarModifyResult').textContent = show(res);
    });
    step('9. 同一入口调用验证修改生效', 'POST', '/embed/call', CALL_ENTRY, function (res) {
      App.$('jarModifyResult').textContent = show(res);
    });
    step('10. 新增类同步看到修改后的导入类', 'POST', '/embed/call', CALL_NEW, function (res) {
      App.$('jarAddResult').textContent = show(res);
    });
    step('11. 事务回滚', 'POST', '/embed/sql', { sql: SQL_ROLLBACK }, function (res) {
      App.$('jarModifyResult').textContent = show(res);
    });
    step('12. 回滚后入口恢复原逻辑', 'POST', '/embed/call', CALL_ENTRY, function (res) {
      App.$('jarModifyResult').textContent = show(res);
    });
    step('13. 新增类同步恢复（ShopTax 保留）', 'POST', '/embed/call', CALL_NEW, function (res) {
      App.$('jarAddResult').textContent = show(res);
    });

    chain.catch(function (e) {
      logStep('导入流程中断', '', '', null, { ok: false, error: String(e) });
    }).then(function () {
      btn.disabled = false;
      btn.textContent = '▶ 一键完整演示';
    });
  }

  App.register('jar', {
    init: function () {
      App.$('jarCurlDoc').textContent = curlDoc();
      App.$('jarAddSql').value = SQL_ADD_CLASS;
      App.$('jarModifySql').value = SQL_MODIFY_CLASS;

      App.$('jarRunDemoBtn').onclick = runDemo;
      App.$('jarImportBtn').onclick = function () {
        var url = App.$('jarSampleSelect').value;
        importSample(url).catch(function (e) {
          App.$('jarImportResult').textContent = show({ ok: false, error: String(e) });
        });
      };
      App.$('jarFileInput').onchange = function (e) {
        var file = e.target.files && e.target.files[0];
        if (file) importLocalFile(file).catch(function (err) {
          App.$('jarImportResult').textContent = show({ ok: false, error: String(err) });
        });
      };
      App.$('jarSourceBtn').onclick = function () { loadSource(); };
      App.$('jarClassSelect').onchange = function () { loadSource(); };
      App.$('jarTreeBtn').onclick = function () {
        loadTree(App.$('jarTreeClass').value, App.$('jarTreeMethods').checked);
      };
      App.$('jarTreeMethods').onchange = function () {
        loadTree(App.$('jarTreeClass').value, App.$('jarTreeMethods').checked);
      };
      App.$('jarAddClassBtn').onclick = function () {
        var sql = App.$('jarAddSql').value;
        request('/embed/sql', { sql: sql }).then(function (res) {
          App.$('jarAddResult').textContent = show(res);
          logStep('SQL 新增类', 'POST', '/embed/sql', { sql: sql }, res);
          if (!res.ok) return;
          return request('/embed/call', CALL_NEW).then(function (callRes) {
            App.$('jarAddResult').textContent += '\n\n' + show(callRes);
            logStep('调用新增类 ShopTax.invoice(2)', 'POST', '/embed/call', CALL_NEW, callRes);
          });
        });
      };
      App.$('jarModifyBtn').onclick = function () {
        var sql = App.$('jarModifySql').value;
        request('/embed/sql', { sql: sql }).then(function (res) {
          App.$('jarModifyResult').textContent = show(res);
          logStep('SQL 修改类 / 事务', 'POST', '/embed/sql', { sql: sql }, res);
        });
      };
      App.$('jarCallBtn').onclick = function () {
        request('/embed/call', CALL_ENTRY).then(function (res) {
          App.$('jarModifyResult').textContent = show(res);
          logStep('调用导入入口 ShopApp.summary(2)', 'POST', '/embed/call', CALL_ENTRY, res);
        });
      };
      App.$('jarClearFlowBtn').onclick = clearFlow;
      App.$('jarCopyCurlBtn').onclick = function () { copyText(curlDoc()); };
      App.$('jarCopyCurlInlineBtn').onclick = function () { copyText(curlDoc()); };
      document.querySelectorAll('[data-jarsql]').forEach(function (b) {
        b.onclick = function () {
          var key = b.getAttribute('data-jarsql');
          if (key === 'add') App.$('jarAddSql').value = SQL_ADD_CLASS;
          else if (key === 'empty') App.$('jarAddSql').value = '';
          else if (key === 'modify') App.$('jarModifySql').value = SQL_MODIFY_CLASS;
          else if (key === 'rollback') App.$('jarModifySql').value = SQL_ROLLBACK;
          else if (key === 'entry') App.$('jarModifySql').value = '';
        };
      });
      App.on('tab', function (name) {
        if (name === 'jar') loadTree('ShopOrder', true);
      });
      loadTree('ShopOrder', true);
    }
  });
})();
