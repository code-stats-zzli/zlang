/**
 * Z 语言语法高亮插件（Web 演示台 / zedit 适配）。
 *
 * 把 Z 源码与 Z + SQL 命令分词后，映射为 zedit 允许的 marks 组合，
 * 在不改变原文与光标语义的前提下给编辑区着色；同时提供独立 HTML 高亮接口。
 * 暴露：window.ZHighlight = { tokenize, highlightHtml, toZeditDoc }
 */
(function () {
  'use strict';

  var KEYWORDS = new Set([
    'public', 'private', 'protected', 'static', 'final', 'abstract', 'class', 'interface',
    'extends', 'implements', 'import', 'package', 'return', 'if', 'else', 'for', 'while', 'do',
    'break', 'continue', 'switch', 'case', 'default', 'try', 'catch', 'finally', 'throw', 'throws',
    'new', 'this', 'super', 'void', 'var', 'enum', 'assert', 'synchronized', 'instanceof',
    'int', 'long', 'short', 'byte', 'char', 'boolean', 'float', 'double',
    'true', 'false', 'null',
    'CREATE', 'OR', 'REPLACE', 'CLASS', 'FROM', 'SOURCE', 'ALTER', 'ADD', 'DROP', 'MODIFY',
    'METHOD', 'FIELD', 'AS', 'DEFAULT', 'INSERT', 'INTO', 'VALUES', 'RETURN', 'SELECT', 'WHERE',
    'UPDATE', 'DELETE', 'SET', 'AND', 'CALL', 'RUN', 'SHOW', 'DESCRIBE', 'BEGIN', 'COMMIT',
    'ROLLBACK', 'CHECKPOINT', 'CLASSES', 'COMMANDS', 'STATUS', 'EXIT', 'OID'
  ]);

  var TYPES = new Set([
    'String', 'Object', 'Integer', 'Long', 'Double', 'Boolean', 'Character', 'Byte', 'Short', 'Float',
    'ArrayList', 'HashMap', 'HashSet', 'LinkedList', 'LocalDate', 'LocalTime', 'LocalDateTime',
    'Duration', 'Period', 'Optional', 'Function', 'Consumer', 'Supplier', 'Predicate', 'AtomicInt'
  ]);

  var TOKEN = /(\/\/[^\n]*|\/\*[^\n]*\*\/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\$\$|@\d+|@[A-Za-z_$][\w$]*|\b\d+(?:\.\d+)?[fLd]?\b|\b[A-Za-z_$][\w$]*\b)/g;

  // zedit 仅接受 bold / italic / strike / code / link 五种 mark；用组合区分语义类别。
  var MARKS = {
    kw: [{ type: 'bold' }],
    type: [{ type: 'code' }],
    str: [{ type: 'bold' }, { type: 'italic' }],
    num: [{ type: 'code' }, { type: 'italic' }],
    com: [{ type: 'italic' }],
    oid: [{ type: 'code' }, { type: 'bold' }],
    plain: []
  };

  var HTML_CLASS = {
    kw: 'zh-kw', type: 'zh-type', str: 'zh-str',
    num: 'zh-num', com: 'zh-com', oid: 'zh-oid'
  };

  var seq = 0;
  function uid(prefix) { seq += 1; return prefix + '-zh-' + seq; }

  function classify(token) {
    if (/^\/\//.test(token) || /^\/\*/.test(token)) return 'com';
    if (/^"/.test(token) || /^'/.test(token) || token === '$$') return 'str';
    if (/^@\d+$/.test(token)) return 'oid';
    if (/^@[A-Za-z_$]/.test(token)) return 'kw';
    if (/^\d/.test(token)) return 'num';
    if (KEYWORDS.has(token)) return 'kw';
    if (TYPES.has(token) || /^[A-Z]/.test(token)) return 'type';
    return 'plain';
  }

  /** 把一行源码切成 {text, kind} 片段，拼接后与原文逐字节一致。 */
  function tokenize(line) {
    var out = [];
    var last = 0;
    var m;
    TOKEN.lastIndex = 0;
    while ((m = TOKEN.exec(line)) !== null) {
      if (m.index > last) out.push({ text: line.slice(last, m.index), kind: 'plain' });
      out.push({ text: m[0], kind: classify(m[0]) });
      last = m.index + m[0].length;
    }
    if (last < line.length) out.push({ text: line.slice(last), kind: 'plain' });
    return out.length ? out : [{ text: '', kind: 'plain' }];
  }

  function escapeHtml(s) {
    return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;')
      .replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }

  /** 生成带高亮 span 的 HTML，供静态展示使用。 */
  function highlightHtml(text) {
    return String(text == null ? '' : text).replace(/\r\n/g, '\n').split('\n').map(function (line) {
      return tokenize(line).map(function (t) {
        var cls = HTML_CLASS[t.kind];
        return cls ? '<span class="' + cls + '">' + escapeHtml(t.text) + '</span>' : escapeHtml(t.text);
      }).join('');
    }).join('\n');
  }

  /** 生成 zedit 文档 JSON：文本不变，仅附加 marks 着色。 */
  function toZeditDoc(text) {
    var lines = String(text == null ? '' : text).replace(/\r\n/g, '\n').split('\n');
    return JSON.stringify({
      id: uid('doc'),
      type: 'doc',
      children: lines.map(function (line) {
        return {
          id: uid('b'),
          type: 'paragraph',
          attrs: {},
          children: tokenize(line).map(function (t) {
            return { id: uid('t'), type: 'text', text: t.text, marks: MARKS[t.kind] || [] };
          })
        };
      })
    });
  }

  window.ZHighlight = {
    tokenize: tokenize,
    highlightHtml: highlightHtml,
    toZeditDoc: toZeditDoc
  };
})();
