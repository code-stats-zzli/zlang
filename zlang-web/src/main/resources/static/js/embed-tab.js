(function () {
  'use strict';
  var App = window.ZApp;

  var PRESETS = {
    reset: [
      'CREATE OR REPLACE CLASS Greeter (version int DEFAULT 1);',
      'ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return "v" + this.version + ": hello " + name; }$$;'
    ].join('\n'),
    v2: [
      'CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2);',
      'ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return "v2: 你好 " + name; }$$;',
      'ALTER CLASS Greeter ADD METHOD times AS $$public int times(int k) { return k * 2; }$$;'
    ].join('\n'),
    v3: [
      'CREATE OR REPLACE CLASS Greeter (version int DEFAULT 3);',
      'ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return "v3: 改写后执行 " + name + "，字段 version=" + this.version; }$$;'
    ].join('\n'),
    rollback: [
      'BEGIN;',
      'CREATE OR REPLACE CLASS Greeter (version int DEFAULT 9);',
      'ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return "临时修改 " + name; }$$;',
      'ROLLBACK;'
    ].join('\n')
  };

  var currentOid = 1;

  function request(path, body) {
    var opt = (body === null || body === undefined) ? {} : {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    };
    return fetch(path, opt).then(function (r) { return r.json(); })
      .catch(function (e) { return { ok: false, error: String(e) }; });
  }

  function show(value) {
    return JSON.stringify(value, null, 2);
  }

  function renderInfo(res) {
    if (!res || !res.ok) return;
    App.$('embedModeBadge').textContent = '内嵌模式: ' + res.mode
      + ' · 类 ' + res.classes + ' · 固定 @' + res.fixedOid;
  }

  function renderSource(res) {
    if (!res || !res.ok) return;
    App.$('embedSourceVersion').textContent = res.class + ' · version ' + res.version;
    App.$('embedSource').textContent = res.source;
  }

  function renderObject(res) {
    if (!res || !res.ok || !res.object) return;
    currentOid = res.object.oid;
    App.$('embedObjectBadge').textContent = '@' + res.object.oid + ' · ' + res.object.class;
    App.$('embedObject').textContent = show(res.object);
  }

  function renderCall(res) {
    if (!res) return;
    App.$('embedCallResult').textContent = show(res);
  }

  function renderTreeText(node) {
    var lines = [];
    function visit(n, prefix, isRoot) {
      if (!n) return;
      var fields = (n.fields || []).length;
      var children = n.children || [];
      lines.push((isRoot ? '' : prefix) + n.class
        + '  [depth ' + n.depth + ', fields ' + fields + ', edges ' + children.length + ']');
      for (var i = 0; i < children.length; i++) {
        var e = children[i];
        var last = i === children.length - 1;
        var branch = (isRoot ? '' : prefix) + (last ? '└─ ' : '├─ ');
        var detail = e.via + ' ' + e.label + ' → ' + e.type;
        if (e.method) detail += ' (' + e.method + ')';
        if (e.cycle) detail += ' [cycle]';
        else if (e.truncated) detail += ' [depth limit]';
        else if (e.builtin) detail += ' [builtin]';
        lines.push(branch + detail);
        if (e.node) visit(e.node, prefix + (last ? '   ' : '│  '), false);
      }
    }
    visit(node, '', true);
    return lines.join('\n');
  }

  function loadTree(className, methods) {
    var cls = (className || 'OrderService').trim() || 'OrderService';
    var path = '/embed/tree?class=' + encodeURIComponent(cls)
      + '&depth=6&methods=' + (methods ? 'true' : 'false');
    return request(path).then(function (res) {
      App.$('embedTree').textContent = res.ok ? renderTreeText(res.tree) : show(res);
      return res;
    });
  }

  function refresh() {
    return request('/embed/info').then(function (info) {
      renderInfo(info);
      if (!info.ok || !info.fixedClass) return { ok: false };
      return request('/embed/source?class=' + encodeURIComponent(info.fixedClass));
    }).then(function (src) {
      renderSource(src);
      return request('/embed/object');
    }).then(function (obj) {
      renderObject(obj);
      return obj;
    });
  }

  function callObject() {
    var method = App.$('embedCallMethod').value.trim();
    var argsText = App.$('embedCallArgs').value.trim() || '[]';
    var args;
    try {
      args = JSON.parse(argsText);
      if (!Array.isArray(args)) throw new Error('参数必须是 JSON 数组');
    } catch (e) {
      renderCall({ ok: false, error: '参数解析失败: ' + e.message });
      return Promise.resolve(null);
    }
    if (!method) {
      renderCall({ ok: false, error: 'method 不能为空' });
      return Promise.resolve(null);
    }
    var body = { oid: currentOid, method: method, args: args };
    return request('/embed/object/call', body).then(function (res) {
      renderCall(res);
      return res;
    });
  }

  function runSql(text) {
    return request('/embed/sql', { sql: text }).then(function (res) {
      App.$('embedSqlResult').textContent = show(res);
      return res;
    });
  }

  function clearFlow() {
    var host = App.$('embedFlow');
    if (!host) return;
    host.innerHTML = '<div class="muted empty">点击「▶ 一键演示完整流程」查看每一步真实接口调用与结果变化。</div>';
    host.setAttribute('data-empty', '1');
  }

  function logStep(title, method, path, body, res) {
    var host = App.$('embedFlow');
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
      html += '<pre class="embed-step-body">' + App.escapeHtml('请求: ' + show(body)) + '</pre>';
    }
    html += '<pre class="embed-step-body">' + App.escapeHtml('响应: ' + show(res)) + '</pre>';
    div.innerHTML = html;
    host.appendChild(div);
    host.scrollTop = host.scrollHeight;
  }

  var J8_CHANGED_SQL = [
    'BEGIN;',
    'CREATE OR REPLACE CLASS J8Demo FROM SOURCE $$',
    'public class J8Demo {',
    '  private int base;',
    '  public J8Demo(int base) { this.base = base; }',
    '  public int sumTo(int n) { return 999 + this.base; }',
    '  public static String describe(int n) { J8Demo d = new J8Demo(3); return "NEW:" + d.sumTo(n); }',
    '}$$;'
  ].join('\n');

  function arrayBufferToBase64(buf) {
    var bytes = new Uint8Array(buf), binary = '';
    for (var i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
    return window.btoa(binary);
  }

  function importJarDemo() {
    var btn = App.$('embedJarBtn');
    var out = App.$('embedJarResult');
    btn.disabled = true;
    btn.textContent = '导入中…';
    out.textContent = '正在读取 /j8-demo.jar…';

    var chain = fetch('/j8-demo.jar').then(function (r) {
      if (!r.ok) throw new Error('读取示例 jar 失败: HTTP ' + r.status);
      return r.arrayBuffer();
    }).then(function (buf) {
      var b64 = arrayBufferToBase64(buf);
      var req = { jarBase64: b64 };
      return request('/embed/jar', req).then(function (res) {
        logStep('J8-1. 导入 Java 8 jar（字节码 → Z AST）', 'POST', '/embed/jar',
          { jarBase64: '<' + buf.byteLength + ' bytes>' }, res);
        if (!res.ok) throw new Error('导入失败: ' + res.error);
        return res;
      });
    });

    function step(title, method, path, body) {
      chain = chain.then(function () {
        return request(path, body).then(function (res) {
          logStep(title, method, path, body, res);
          if (!res.ok) throw new Error(title + ' 执行失败');
          out.textContent = show(res);
          return res;
        });
      });
    }

    var describe = { 'class': 'J8Demo', 'method': 'describe', 'args': [6] };
    step('J8-2. 用 Z 指令运行导入的 main 逻辑', 'POST', '/embed/call', describe);
    step('J8-3. 事务内 SQL 实时改类', 'POST', '/embed/sql', { sql: J8_CHANGED_SQL });
    step('J8-4. 再次调用验证新逻辑生效', 'POST', '/embed/call', describe);
    step('J8-5. 事务回滚', 'POST', '/embed/sql', { sql: 'ROLLBACK;' });
    step('J8-6. 回滚后恢复原逻辑', 'POST', '/embed/call', describe);

    chain.catch(function (e) {
      out.textContent = show({ ok: false, error: String(e) });
      logStep('TSL-J8 流程中断', '', '', null, { ok: false, error: String(e) });
    }).then(function () {
      btn.disabled = false;
      btn.textContent = '导入示例 jar 并验证改类';
    });
  }

  function runDemo() {
    var btn = App.$('embedRunDemoBtn');
    btn.disabled = true;
    btn.textContent = '演示中…';
    clearFlow();

    var chain = Promise.resolve();
    function step(title, method, path, body, onResult) {
      chain = chain.then(function () {
        var req = typeof body === 'function' ? body() : body;
        return request(path, req).then(function (res) {
          logStep(title, method, path, req, res);
          if (onResult) onResult(res);
          if (!res.ok) throw new Error(title + ' 执行失败');
          return res;
        });
      });
    }

    step('1. 幂等初始化默认 Z 脚本', 'POST', '/embed/sql', { sql: PRESETS.reset }, function (res) {
      if (res.ok) App.$('embedSql').value = PRESETS.v2;
    });
    step('2. 查看内嵌运行时', 'GET', '/embed/info', null, renderInfo);
    step('3. 读取默认 Z 脚本逻辑', 'GET', '/embed/source?class=Greeter', null, renderSource);
    step('4. 获取固定对象（带类信息）', 'GET', '/embed/object', null, renderObject);
    step('5. 调用默认方法', 'POST', '/embed/object/call',
      function () { return { oid: currentOid, method: 'hello', args: ['Z'] }; }, renderCall);
    step('6. SQL 实时修改类方法', 'POST', '/embed/sql', { sql: PRESETS.v2 }, function (res) {
      App.$('embedSqlResult').textContent = show(res);
    });
    step('7. 读取修改后的 Z 源码', 'GET', '/embed/source?class=Greeter', null, renderSource);
    step('8. 同一固定对象保持不变', 'GET', '/embed/object', null, renderObject);
    step('9. 同一对象调用修改后方法', 'POST', '/embed/object/call',
      function () { return { oid: currentOid, method: 'hello', args: ['Z'] }; }, renderCall);
    step('10. 新增方法立即生效', 'POST', '/embed/object/call',
      function () { return { oid: currentOid, method: 'times', args: [21] }; }, function (res) {
        App.$('embedCallMethod').value = 'times';
        App.$('embedCallArgs').value = '[21]';
        renderCall(res);
      });
    step('11. 依据 AST 生成多类持有结构树', 'GET', '/embed/tree?class=OrderService&methods=true', null,
      function (res) {
        if (res && res.ok) App.$('embedTree').textContent = renderTreeText(res.tree);
      });

    chain.catch(function (e) {
      logStep('流程中断', '', '', null, { ok: false, error: String(e) });
    }).then(function () {
      btn.disabled = false;
      btn.textContent = '▶ 一键演示完整流程';
      refresh();
    });
  }

  App.register('embed', {
    init: function () {
      App.$('embedSql').value = PRESETS.v2;
      App.$('embedRunDemoBtn').onclick = runDemo;
      App.$('embedRefreshBtn').onclick = function () {
        refresh().then(callObject);
      };
      App.$('embedCallBtn').onclick = callObject;
      App.$('embedSqlBtn').onclick = function () {
        runSql(App.$('embedSql').value).then(function (res) {
          if (res.ok) return refresh().then(function () { return callObject(); });
        });
      };
      App.$('embedClearLogBtn').onclick = clearFlow;
      App.$('embedJarBtn').onclick = importJarDemo;
      App.$('embedTreeBtn').onclick = function () {
        loadTree(App.$('embedTreeClass').value, App.$('embedTreeMethods').checked);
      };
      App.$('embedTreeMethods').onchange = function () {
        loadTree(App.$('embedTreeClass').value, App.$('embedTreeMethods').checked);
      };
      document.querySelectorAll('[data-embedsql]').forEach(function (b) {
        b.onclick = function () {
          var key = b.getAttribute('data-embedsql');
          if (PRESETS[key]) App.$('embedSql').value = PRESETS[key];
        };
      });
      App.on('tab', function (name) {
        if (name === 'embed') {
          refresh();
          loadTree(App.$('embedTreeClass').value, App.$('embedTreeMethods').checked);
        }
      });
      refresh();
      loadTree('OrderService', true);
    }
  });
})();
