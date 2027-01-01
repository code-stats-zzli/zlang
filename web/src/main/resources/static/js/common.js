(function () {
  'use strict';

  var App = window.ZApp = window.ZApp || {};
  App.sessionId = null;
  App.examples = [];
  App.modules = {};
  App.hooks = { session: [], examples: [], status: [], directories: [], tab: [] };
  var refreshing = false;

  App.$ = function (id) { return document.getElementById(id); };

  App.register = function (name, module) {
    App.modules[name] = module;
  };

  App.on = function (event, fn) {
    if (!App.hooks[event]) App.hooks[event] = [];
    App.hooks[event].push(fn);
  };

  App.emit = function (event, value) {
    (App.hooks[event] || []).forEach(function (fn) {
      try { fn(value); } catch (e) { console.error('[ZApp] hook ' + event, e); }
    });
  };

  App.api = function (path, body, cb) {
    var opt = (body === null || body === undefined) ? {} : {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    };
    fetch(path, opt).then(function (r) { return r.json(); })
      .then(function (data) { cb(data); })
      .catch(function (e) { cb({ ok: false, error: String(e) }); });
  };

  App.setStatus = function (online, err) {
    var dot = App.$('statusDot');
    if (dot) dot.classList.toggle('on', !!online);
    var text = App.$('statusText');
    if (text) {
      text.textContent = online
        ? '引擎已连接 · 会话 ' + (App.sessionId || '')
        : ('连接失败' + (err ? ': ' + err : ''));
    }
  };

  App.bindTabs = function () {
    var tabs = document.querySelectorAll('.tab');
    tabs.forEach(function (tab) {
      tab.addEventListener('click', function () {
        tabs.forEach(function (x) { x.classList.remove('active'); });
        document.querySelectorAll('.panel').forEach(function (p) { p.classList.remove('active'); });
        tab.classList.add('active');
        var panel = App.$('panel-' + tab.dataset.tab);
        if (panel) panel.classList.add('active');
        App.emit('tab', tab.dataset.tab);
      });
    });
  };

  App.showTab = function (name) {
    var tab = document.querySelector('.tab[data-tab="' + name + '"]');
    if (tab) tab.click();
  };

  App.refreshStatus = function () {
    if (!App.sessionId || refreshing) return;
    refreshing = true;
    App.api('/api/status?sessionId=' + encodeURIComponent(App.sessionId), null, function (data) {
      refreshing = false;
      if (!data.ok) { App.setStatus(false, data.error); return; }
      App.setStatus(true);
      App.emit('status', data.status || {});
    });
  };

  App.startPolling = function () {
    App.refreshStatus();
    setInterval(App.refreshStatus, 1000);
  };

  App.fillSelect = function (sel, items, getCode, targetId) {
    if (!sel || !items || !items.length) return;
    sel.innerHTML = '';
    items.forEach(function (item, i) {
      var option = document.createElement('option');
      option.value = String(i);
      option.textContent = item.title;
      sel.appendChild(option);
    });
    var target = App.$(targetId);
    if (target) target.value = getCode(items[0]);
    sel.onchange = function () {
      var next = App.$(targetId);
      if (next) next.value = getCode(items[Number(sel.value)]);
    };
  };

  App.runSql = function (sql, cb) {
    App.api('/api/sql', { sessionId: App.sessionId, sql: sql }, cb);
  };

  /** 查询类结果：只取真正带返回行的语句（SELECT / SHOW / DESCRIBE / CALL 等）。 */
  App.queryRows = function (results) {
    if (!Array.isArray(results)) return [];
    return results.filter(function (r) {
      return r && Array.isArray(r.rows) && r.rows.length > 0;
    });
  };

  /** 把查询返回行渲染成独立表格，每条语句一段，列按出现顺序合并。 */
  App.queryTablesHtml = function (results) {
    var sets = App.queryRows(results);
    if (!sets.length) return '<div class="muted empty">暂无查询结果</div>';
    return sets.map(function (r, index) {
      var cols = [];
      r.rows.forEach(function (row) {
        Object.keys(row).forEach(function (col) {
          if (cols.indexOf(col) < 0) cols.push(col);
        });
      });
      var html = '<div class="query-set">'
        + '<div class="query-set-head"><b>' + App.escapeHtml((index + 1) + '. ' + (r.status || (r.ok ? 'OK' : 'ERR')))
        + '</b><span class="query-command">' + App.escapeHtml(r.command || '') + '</span>'
        + '<span class="badge">' + r.rows.length + ' 行</span></div>'
        + '<div class="table-wrap"><table><thead><tr>';
      cols.forEach(function (col) { html += '<th>' + App.escapeHtml(col) + '</th>'; });
      html += '</tr></thead><tbody>';
      r.rows.forEach(function (row) {
        html += '<tr>';
        cols.forEach(function (col) {
          var value = row[col] == null ? '' : String(row[col]);
          html += '<td>' + App.escapeHtml(value) + '</td>';
        });
        html += '</tr>';
      });
      return html + '</tbody></table></div></div>';
    }).join('');
  };

  App.renderQueryTables = function (id, results) {
    var host = App.$(id);
    if (!host) return;
    var sets = App.queryRows(results);
    host.innerHTML = sets.length ? App.queryTablesHtml(results)
      : '<div class="muted empty">' + (host.getAttribute('data-empty') || '查询类结果以表格显示') + '</div>';
    host.classList.toggle('active', sets.length > 0);
  };

  App.formatSqlResults = function (results) {
    if (!Array.isArray(results)) return App.format(results);
    return results.map(function (r) {
      var head = (r.ok ? '[OK] ' : '[ERR] ') + (r.status || '') + '  ' + (r.command || '');
      var lines = [head];
      if (r.message) lines.push('  ' + r.message);
      if (r.error) lines.push('  错误: ' + r.error);
      if (r.rows && r.rows.length) {
        r.rows.forEach(function (row) { lines.push('  ' + JSON.stringify(row)); });
      }
      return lines.join('\n');
    }).join('\n');
  };

  App.normalizeResult = function (r) {
    if (!r) return '';
    if (Array.isArray(r.output)) {
      return '输出: ' + r.output.join(' | ') + (r.return ? '  返回: ' + r.return : '');
    }
    if (r.rows && r.rows.length) return r.rows.map(function (row) { return JSON.stringify(row); }).join('\n');
    return r.message || r.error || App.format(r);
  };

  App.formatDemo = function (result) {
    if (!result) return '';
    var out = '示例: ' + (result.title || result.id) + '  [' + (result.kind || '') + ']\n\n';
    if (Array.isArray(result.results)) {
      result.results.forEach(function (r) {
        if (r && r.ok !== undefined && r.command !== undefined) {
          out += '> ' + r.command + '\n' + App.normalizeResult(r) + '\n\n';
        } else {
          out += App.normalizeResult(r) + '\n\n';
        }
      });
    }
    return out;
  };

  App.formatDirectoryResult = function (result) {
    if (!result) return '';
    var loaded = result.loaded || {};
    var executed = result.result || {};
    return '目录: ' + (loaded.directory || '-') + '\n'
      + '文件: ' + (loaded.files || []).join(', ') + '\n'
      + '输出: ' + ((executed.output || []).join(' | ') || '(无)') + '\n'
      + '返回: ' + (executed.return == null ? '-' : executed.return);
  };

  App.format = function (x) {
    if (x == null) return '';
    if (typeof x === 'string') return x;
    return JSON.stringify(x, null, 2);
  };

  App.formatTime = function (ms) {
    if (!ms) return '--:--:--';
    var d = new Date(ms);
    function two(n) { return n < 10 ? '0' + n : String(n); }
    return two(d.getHours()) + ':' + two(d.getMinutes()) + ':' + two(d.getSeconds());
  };

  App.escapeHtml = function (s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  };

  App.openModal = function (title, contentNode, buttons) {
    var backdrop = App.$('modalBackdrop');
    if (!backdrop) return;
    App.$('modalTitle').textContent = title;
    var body = App.$('modalBody');
    body.innerHTML = '';
    if (contentNode) body.appendChild(contentNode);
    var footer = App.$('modalFooter');
    footer.innerHTML = '';
    (buttons || []).forEach(function (b) {
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'btn ' + (b.primary ? 'primary' : (b.danger ? 'danger' : 'ghost'));
      btn.textContent = b.label;
      btn.onclick = b.onClick;
      footer.appendChild(btn);
    });
    backdrop.hidden = false;
  };

  App.closeModal = function () {
    var backdrop = App.$('modalBackdrop');
    if (backdrop) backdrop.hidden = true;
  };

  /** 复制文本到剪贴板，带旧浏览器回退。 */
  App.copyText = function (text, done) {
    function fallback() {
      var ta = document.createElement('textarea');
      ta.value = text;
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      var ok = false;
      try { ok = document.execCommand('copy'); } catch (e) { ok = false; }
      document.body.removeChild(ta);
      done(ok);
    }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(function () { done(true); }, fallback);
    } else fallback();
  };
})();
