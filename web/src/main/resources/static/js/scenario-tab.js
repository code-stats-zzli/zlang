(function () {
  'use strict';

  var App = window.ZApp;

  function req(path, body) {
    var opt = (body === null || body === undefined) ? {} : {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    };
    return fetch(path, opt).then(function (r) { return r.json(); })
      .catch(function (e) { return { ok: false, error: String(e) }; });
  }

  function show(v) { return JSON.stringify(v, null, 2); }

  function go(tab) {
    var btn = document.querySelector('.tab[data-tab="' + tab + '"]');
    if (btn) btn.click();
  }
  window.ZScenario = { go: go };

  document.addEventListener('DOMContentLoaded', function () {
    var info = App.$('scenarioInfo');
    req('/api/scenarios/info').then(function (d) {
      if (info) info.textContent = d.ok
        ? ('当前版本 v' + d.version + ' · 三种场景：' + (d.scenarios || []).join(' / '))
        : ('演示元信息加载失败: ' + (d.error || 'unknown'));
    });

    var out = App.$('springOut');
    function append(title, path, res) {
      if (!out) return;
      out.textContent += '\n\n>>> ' + title + '\n' + path + '\n' + show(res);
      out.scrollTop = out.scrollHeight;
    }

    var springBtn = App.$('springRunBtn');
    if (springBtn) {
      springBtn.onclick = function () {
        var oid = 1;
        if (out) out.textContent = '=== Spring 宿主真实链路（/embed/*）===';
        var chain = [
          ['1. 内嵌运行时信息', 'GET /embed/info', function () { return req('/embed/info'); }],
          ['2. Java 侧固定持有的 ZObject', 'GET /embed/object', function () {
            return req('/embed/object').then(function (r) {
              if (r && r.object && r.object.oid) oid = r.object.oid;
              return r;
            });
          }],
          ['3. 默认脚本方法调用', 'POST /embed/object/call', function () {
            return req('/embed/object/call', { oid: oid, method: 'hello', args: ['ZLang'] });
          }],
          ['4. SQL 事务实时改类（v2）', 'POST /embed/sql', function () {
            return req('/embed/sql', { sql: [
              'CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2);',
              'ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return "v2: 你好 " + name; }$$;',
              'ALTER CLASS Greeter ADD METHOD times AS $$public int times(int k) { return k * 2; }$$;'
            ].join('\n') });
          }],
          ['5. 同一 OID 调用改写后方法', 'POST /embed/object/call', function () {
            return req('/embed/object/call', { oid: oid, method: 'hello', args: ['ZLang'] });
          }],
          ['6. 新增方法立即生效', 'POST /embed/object/call', function () {
            return req('/embed/object/call', { oid: oid, method: 'times', args: [21] });
          }],
          ['7. SQL 回滚验证', 'POST /embed/sql', function () {
            return req('/embed/sql', { sql: 'BEGIN;\nCREATE OR REPLACE CLASS Greeter (version int DEFAULT 9);\nROLLBACK;' });
          }],
          ['8. 回滚后同一对象恢复执行', 'POST /embed/object/call', function () {
            return req('/embed/object/call', { oid: oid, method: 'hello', args: ['ZLang'] });
          }]
        ];
        springBtn.disabled = true;
        var p = Promise.resolve();
        chain.forEach(function (item) {
          p = p.then(item[2]).then(function (r) { append(item[0], item[1], r); });
        });
        p.then(function () { springBtn.disabled = false; });
      };
    }

    var zwebOut = App.$('zwebOut');
    var probeBtn = App.$('zwebProbeBtn');
    function probe() {
      if (zwebOut) zwebOut.textContent = '正在探测 http://127.0.0.1:28080 ...';
      req('/api/scenarios/zweb/probe').then(function (d) {
        if (zwebOut) zwebOut.textContent = show(d);
        if (d.ok && zwebOut) zwebOut.textContent += '\n\n真实 zweb 服务运行中：打开 http://127.0.0.1:28080/ 查看纯 Z 工作台与原版 OmniCode 界面。';
      });
    }
    if (probeBtn) probeBtn.onclick = probe;
    probe();

    // 支持 ?tab=embed|spring|zweb 直达与 ?demo=1 自动跑真实链路（便于真实截图复现）
    var q = new URLSearchParams(window.location.search || '');
    var tab = q.get('tab');
    if (tab) {
      var target = document.querySelector('.tab[data-tab="' + tab + '"]');
      if (target) {
        document.querySelectorAll('.tab').forEach(function (x) { x.classList.remove('active'); });
        document.querySelectorAll('.panel').forEach(function (p) { p.classList.remove('active'); });
        target.classList.add('active');
        var panel = App.$('panel-' + tab);
        if (panel) panel.classList.add('active');
      }
    }
    if (q.get('demo') === '1') {
      setTimeout(function () {
        if (tab === 'spring' && springBtn) springBtn.click();
        if (tab === 'embed') {
          var embedDemo = App.$('embedRunDemoBtn');
          if (embedDemo) embedDemo.click();
        }
      }, 300);
    }
  });
})();
