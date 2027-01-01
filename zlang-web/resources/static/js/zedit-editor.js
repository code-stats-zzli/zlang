(function () {
  'use strict';

  var App = window.ZApp;
  var seq = 0;

  function nextId(prefix) {
    seq += 1;
    return prefix + '-' + seq;
  }

  /** 把多行纯文本转成 zedit 文档 JSON（每行一个 paragraph block）。 */
  function textToDoc(text) {
    var lines = String(text == null ? '' : text).replace(/\r\n/g, '\n').split('\n');
    return JSON.stringify({
      id: nextId('doc'),
      type: 'doc',
      children: lines.map(function (line) {
        return {
          id: nextId('b'),
          type: 'paragraph',
          attrs: {},
          children: [{ id: nextId('t'), type: 'text', text: line, marks: [] }]
        };
      })
    });
  }

  /**
   * 在 zedit 块级编辑器之上提供 Z + SQL 交互所需的编辑、执行与智能补全能力。
   * 交互采用「窗口直接编辑 → Ctrl+Enter 或按钮执行 → 结果区回显」，不使用单行输入框。
   */
  function mount(hostId, options) {
    options = options || {};
    var host = App.$(hostId);
    if (!host) return null;
    var hintsHost = options.hintsHost ? App.$(options.hintsHost) : null;
    var countBadge = options.countBadge ? App.$(options.countBadge) : null;
    var engine = window.Zedit && window.Zedit.mountEditor
      ? window.Zedit.mountEditor(host, { placeholder: options.placeholder || '', autoFocus: false })
      : null;

    var state = {
      editor: engine,
      items: [],
      index: -1,
      visible: false,
      timer: null,
      requestSeq: 0,
      execute: options.execute || function () {}
    };

    function getValue() {
      return engine ? engine.getText() : (host.innerText || '');
    }

    function setValue(text) {
      var plain = text == null ? '' : String(text);
      if (engine) {
        engine.setJSON(window.ZHighlight
          ? window.ZHighlight.toZeditDoc(plain)
          : textToDoc(plain));
      } else {
        host.textContent = plain;
      }
      hideHints();
    }

    function focus() {
      if (engine) engine.focus();
      else host.focus();
    }

    function hideHints() {
      state.items = [];
      state.index = -1;
      state.visible = false;
      if (hintsHost) { hintsHost.hidden = true; hintsHost.innerHTML = ''; }
      if (countBadge) countBadge.textContent = '智能提示 0';
    }

    function hintRow(item, i) {
      var row = document.createElement('div');
      row.className = 'sql-console-hint' + (i === state.index ? ' active' : '');
      var name = document.createElement('b');
      name.textContent = item.label || '';
      var kind = document.createElement('span');
      kind.className = 'hint-kind';
      kind.textContent = item.kind || '';
      row.appendChild(name);
      row.appendChild(kind);
      if (item.detail) {
        var detail = document.createElement('span');
        detail.className = 'hint-detail';
        detail.textContent = item.detail;
        row.appendChild(detail);
      }
      row.onclick = function () { accept(i); };
      return row;
    }

    function renderHints() {
      if (!hintsHost) return;
      hintsHost.innerHTML = '';
      if (!state.visible || !state.items.length) { hintsHost.hidden = true; return; }
      state.items.slice(0, 12).forEach(function (item, i) {
        hintsHost.appendChild(hintRow(item, i));
      });
      hintsHost.hidden = false;
    }

    /** 用当前补全项替换光标所在行尾部的标识符，保持其余内容不变。 */
    function accept(i) {
      var item = state.items[i];
      if (!item) return;
      var text = getValue();
      var lines = text.replace(/\r\n/g, '\n').split('\n');
      var last = lines.length - 1;
      var current = lines[last] || '';
      var token = /[A-Za-z_$][\w$.]*$/.exec(current);
      var insert = item.insert || item.label;
      if (token) {
        lines[last] = current.slice(0, token.index) + insert;
      } else {
        lines[last] = current + insert;
      }
      setValue(lines.join('\n'));
      hideHints();
      focus();
    }

    function requestHints() {
      if (!options.completions || !App.sessionId) return;
      var text = getValue();
      var lines = text.replace(/\r\n/g, '\n').split('\n');
      var line = lines[lines.length - 1] || '';
      var token = /[A-Za-z_$][\w$.]*$/.exec(line);
      var prefix = token ? token[0] : '';
      if (prefix.length < 1) { hideHints(); return; }
      var reqId = ++state.requestSeq;
      App.api('/api/completions', {
        sessionId: App.sessionId,
        prefix: prefix,
        line: line
      }, function (data) {
        if (reqId !== state.requestSeq || !data || data.ok === false) return;
        state.items = data.items || [];
        state.index = state.items.length ? 0 : -1;
        state.visible = state.items.length > 0;
        if (countBadge) countBadge.textContent = '智能提示 ' + state.items.length;
        renderHints();
      });
    }

    function scheduleHints() {
      if (state.timer) clearTimeout(state.timer);
      state.timer = setTimeout(requestHints, 120);
    }

    if (engine) {
      engine.onChange(scheduleHints);
      // 捕获阶段拦截，避免 zedit 自身把 Enter 处理成插入换行
      host.addEventListener('keydown', function (e) {
        if (e.ctrlKey && e.key === 'Enter') {
          e.preventDefault();
          e.stopPropagation();
          hideHints();
          state.execute();
          return;
        }
        if (e.key === 'Escape') { hideHints(); return; }
        if (state.visible && state.items.length) {
          if (e.key === 'ArrowDown') {
            e.preventDefault();
            e.stopPropagation();
            state.index = (state.index + 1) % state.items.length;
            renderHints();
            return;
          }
          if (e.key === 'ArrowUp') {
            e.preventDefault();
            e.stopPropagation();
            state.index = (state.index - 1 + state.items.length) % state.items.length;
            renderHints();
            return;
          }
          if (e.key === 'Tab' || e.key === 'Enter') {
            e.preventDefault();
            e.stopPropagation();
            accept(Math.max(0, state.index));
            return;
          }
        }
        if (e.key === 'Enter' && !e.shiftKey && !e.ctrlKey && !e.altKey && options.enterExecutes) {
          e.preventDefault();
          e.stopPropagation();
          hideHints();
          state.execute();
          return;
        }
        if (e.key === 'ArrowUp' && options.onHistoryUp) {
          e.preventDefault();
          e.stopPropagation();
          hideHints();
          options.onHistoryUp();
          return;
        }
        if (e.key === 'ArrowDown' && options.onHistoryDown) {
          e.preventDefault();
          e.stopPropagation();
          hideHints();
          options.onHistoryDown();
        }
      }, true);
    }

    return {
      editor: engine,
      getValue: getValue,
      setValue: setValue,
      focus: focus,
      hideHints: hideHints,
      refreshHints: requestHints
    };
  }

  App.ZEdit = { mount: mount, textToDoc: textToDoc };
})();
