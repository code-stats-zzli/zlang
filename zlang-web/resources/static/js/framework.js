/**
 * zlib 统一工作台（zlite 视图 + zedit 编辑器）
 * 对接 /api/framework/*、/api/zdb/sql 与 /api/business/{name}。
 */
(function () {
  'use strict';

  var editors = {};
  var classMap = {};

  var docSeq = 0;
  function textToDoc(text) {
    var lines = String(text == null ? '' : text).replace(/\r\n/g, '\n').split('\n');
    return JSON.stringify({
      id: 'fw-doc-' + (++docSeq), type: 'doc', children: lines.map(function (line) {
        return { id: 'fw-b-' + (++docSeq), type: 'paragraph', attrs: {},
          children: [{ id: 'fw-t-' + (++docSeq), type: 'text', text: line, marks: [] }] };
      })
    });
  }

  function mountEditor(id, placeholder) {
    var host = document.getElementById(id);
    if (!host) return null;
    if (editors[id]) {
      editors[id].focus();
      return editors[id];
    }
    var raw = window.Zedit && window.Zedit.mountEditor
      ? window.Zedit.mountEditor(host, { placeholder: placeholder || '' })
      : null;
    var engine;
    if (raw && typeof raw.setJSON === 'function') {
      engine = {
        editor: raw,
        getValue: function () { return raw.getText ? raw.getText() : (host.innerText || ''); },
        setValue: function (t) {
          var doc = window.ZHighlight ? window.ZHighlight.toZeditDoc(t || '') : textToDoc(t || '');
          raw.setJSON(doc);
        },
        focus: function () { if (raw.focus) raw.focus(); }
      };
    } else {
      host.contentEditable = 'true';
      engine = {
        editor: null,
        getValue: function () { return host.innerText || ''; },
        setValue: function (t) { host.textContent = t == null ? '' : String(t); },
        focus: function () { host.focus(); }
      };
    }
    editors[id] = engine;
    return engine;
  }

  function setEditorText(id, text) {
    var ed = mountEditor(id);
    if (ed) ed.setValue(text || '');
  }

  function getEditorText(id) {
    var ed = editors[id] || mountEditor(id);
    return ed ? ed.getValue() : '';
  }

  function request(url, method, body) {
    var opts = { method: method || 'GET', headers: {} };
    if (body != null) {
      opts.headers['Content-Type'] = 'application/json; charset=UTF-8';
      opts.body = typeof body === 'string' ? body : JSON.stringify(body);
    }
    return fetch(url, opts).then(function (r) {
      return r.text().then(function (t) {
        try { return JSON.parse(t); } catch (e) { return { ok: r.ok, raw: t }; }
      });
    });
  }

  function escapeHtml(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (m) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[m];
    });
  }

  function buildSourceTree(files) {
    var dirs = {};
    files.forEach(function (f) {
      var parts = f.path.split('/');
      var dir = parts.length > 1 ? parts.slice(0, -1).join('/') : '.';
      if (!dirs[dir]) dirs[dir] = { id: 'dir:' + dir, label: dir + '/', icon: 'folder', tone: 'warn', children: [] };
      dirs[dir].children.push({ id: 'file:' + f.path, label: f.name, path: f.path, meta: f, icon: 'file-text', tone: 'muted' });
    });
    return Object.keys(dirs).sort().map(function (k) { return dirs[k]; });
  }

  function buildAstTree(classes) {
    var pkgs = {};
    classes.forEach(function (c, idx) {
      var pkg = c.package || '(default)';
      if (!pkgs[pkg]) pkgs[pkg] = { id: 'pkg:' + pkg, label: pkg, icon: 'folder', tone: 'warn', children: [] };
      var key = 'cls:' + idx + ':' + c.name;
      classMap[key] = c;
      var node = { id: key, label: c.name + (c.kind === 'function' ? '()' : ''), icon: c.kind === 'function' ? 'zap' : 'layers', tone: 'brand', children: [] };
      if (c.fields && c.fields.length) {
        node.children.push({
          id: key + ':fields', label: '字段 (' + c.fields.length + ')', icon: 'hash', tone: 'muted',
          children: c.fields.map(function (f, fi) {
            return { id: key + ':f:' + fi, label: f.name + ' : ' + f.type, classKey: key, icon: 'tag', tone: 'muted' };
          })
        });
      }
      if (c.methods && c.methods.length) {
        node.children.push({
          id: key + ':methods', label: '方法 (' + c.methods.length + ')', icon: 'wrench', tone: 'muted',
          children: c.methods.map(function (m, mi) {
            return { id: key + ':m:' + mi, label: m.name + '(' + (m.params || []).map(function (p) {
              return p.type + ' ' + p.name;
            }).join(', ') + ')', classKey: key, icon: 'play', tone: 'muted' };
          })
        });
      }
      if (c.nested && c.nested.length) {
        node.children.push({
          id: key + ':nested', label: '内部类 (' + c.nested.length + ')', icon: 'puzzle', tone: 'muted',
          children: c.nested.map(function (n, ni) {
            return { id: key + ':n:' + ni, label: n.name, classKey: key, nested: n, icon: 'layers', tone: 'brand' };
          })
        });
      }
      pkgs[pkg].children.push(node);
    });
    return Object.keys(pkgs).sort().map(function (k) { return pkgs[k]; });
  }

  function templates(name) {
    var safe = /^[A-Za-z0-9_]+$/.test(name || '') ? name : 'my_biz';
    return {
      hello: {
        args: '{"name":"zlib"}',
        source: 'import std.json.Json;\nimport std.json.JsonValue;\n\n'
          + '/** 新增动态业务示例：' + safe + ' */\n'
          + 'public static String handle(String args) {\n'
          + '    JsonValue input = Json.parse(args);\n'
          + '    String who = input.field("name").isNull() ? "zlib" : input.field("name").asString();\n'
          + '    return "{\\"ok\\":true,\\"biz\\":\\"' + safe + '\\",\\"message\\":\\"Hello, " + who + "!\\"}";\n'
          + '}\n\n'
          + 'public static void main() { print(handle("{\\"name\\":\\"zlib\\"}")); }\n'
      },
      discount: {
        args: '{"amount":260,"rate":85}',
        source: 'import std.json.Json;\nimport std.json.JsonValue;\n\n'
          + '/** 新增动态业务示例：折扣金额计算 */\n'
          + 'public static String handle(String args) {\n'
          + '    JsonValue input = Json.parse(args);\n'
          + '    int amount = input.field("amount").isNull() ? 100 : input.field("amount").asInt();\n'
          + '    int rate = input.field("rate").isNull() ? 100 : input.field("rate").asInt();\n'
          + '    if (amount < 0 || rate < 1 || rate > 100) return "{\\"ok\\":false,\\"error\\":\\"amount>=0, rate 1..100\\"}";\n'
          + '    int payable = (amount * rate) / 100;\n'
          + '    return "{\\"ok\\":true,\\"biz\\":\\"' + safe + '\\",\\"amount\\":" + amount\n'
          + '            + ",\\"rate\\":" + rate + ",\\"payable\\":" + payable + "}";\n'
          + '}\n\n'
          + 'public static void main() { print(handle("{\\"amount\\":260,\\"rate\\":85}")); }\n'
      },
      crud: {
        args: '{"title":"新任务"}',
        source: 'import std.json.Json;\nimport std.json.JsonValue;\n'
          + 'import z.spring.jdbc.DataSourceUtils;\n\n'
          + '/** 新增动态业务示例：向内存业务表插入任务并统计 */\n'
          + 'public static String handle(String args) {\n'
          + '    JsonValue input = Json.parse(args);\n'
          + '    String title = input.field("title").isNull() ? "dynamic task" : input.field("title").asString();\n'
          + '    DataSourceUtils.query("INSERT INTO biz_task (title, done) VALUES (\'" + title + "\', false);");\n'
          + '    String count = DataSourceUtils.queryOne("SELECT COUNT(*) AS cnt FROM biz_task;", "cnt");\n'
          + '    return "{\\"ok\\":true,\\"biz\\":\\"' + safe + '\\",\\"title\\":\\"" + title + "\\",\\"tasks\\":" + count + "}";\n'
          + '}\n\n'
          + 'public static void main() { print(handle("{\\"title\\":\\"新任务\\"}")); }\n'
      }
    };
  }

  var appHost = document.getElementById('app');
  var appTemplate = appHost ? appHost.innerHTML : '';
  if (appHost) appHost.innerHTML = '';

  Zlite.createApp({
    template: appTemplate,
    data: function () {
      return {
        tabs: [
          { name: 'intro', label: '项目介绍' },
          { name: 'database', label: '数据库操作' },
          { name: 'api', label: 'API 接口' },
          { name: 'source', label: '全量代码' },
          { name: 'ast', label: 'AST 类持有树' },
          { name: 'demo', label: '业务演示与新增' }
        ],
        activeTab: 'intro',
        statusText: '连接中…',
        statusError: false,
        overview: { name: 'zlib · 轻量级业务开发框架', subtitle: '动态新增任意业务代码', framework: 'zlite',
          editor: 'zedit', zbcVersion: 10, dbUrl: 'jdbc:zdb:memory:zlib', routes: 0, beans: 0,
          sourceFiles: 0, zFiles: 0, astClasses: 0, stdlibCount: 216, poolMax: 0,
          layers: [], features: [] },
        layerCols: [ { prop: 'name', title: '层' }, { prop: 'tech', title: '技术' }, { prop: 'desc', title: '说明' } ],
        db: { url: '', poolActive: 0, poolIdle: 0, poolMax: 0, tables: [] },
        selectedTable: '',
        newTableName: '',
        sqlMsg: '',
        sqlError: false,
        sqlColumns: [],
        sqlRows: [],
        routes: [],
        routeFilter: '',
        selectedRoute: null,
        apiPath: '',
        apiOutput: '',
        files: [],
        fileFilter: '',
        sourceTree: [],
        selectedFile: '',
        fileMeta: {},
        fileHtml: '',
        sourceMsg: '',
        sourceError: false,
        astTree: [],
        astFilter: '',
        astSummary: '',
        selectedAstKey: '',
        astDetail: {},
        fieldCols: [ { prop: 'name', title: '字段' }, { prop: 'type', title: '类型' },
          { prop: 'static', title: 'static' }, { prop: 'final', title: 'final' } ],
        methodCols: [ { prop: 'name', title: '方法' }, { prop: 'returnType', title: '返回类型' },
          { prop: 'params', title: '参数' }, { prop: 'line', title: '行号' } ],
        demoOptions: [],
        demoPath: '',
        demoFunction: 'main',
        demoArgs: '[]',
        demoOutput: '',
        newBizName: '',
        newBizTemplate: 'hello',
        templateOptions: [
          { label: 'Hello  greet', value: 'hello' },
          { label: '折扣金额计算', value: 'discount' },
          { label: '操作内存业务表', value: 'crud' }
        ],
        newBizArgs: '{"name":"zlib"}',
        newBizOutput: '',
        bizList: [],
        omniInfo: null,
        omniSub: 'tools',
        omniDomain: '',
        omniTools: [],
        omniTool: null,
        omniArgsSample: '{}',
        omniAuthorized: false,
        omniToolOutput: '',
        omniToolError: false,
        omniQuestion: '查询内存库表目录',
        omniChatProject: 1,
        omniChatResult: null,
        omniProjects: [],
        omniSelectedProject: 1,
        omniNewProject: '',
        omniSessions: [],
        omniSessionTitle: '',
        omniSessionDetail: '',
        omniMemory: {},
        omniMemoryText: '',
        omniFactKind: 'semantic',
        omniFactText: '',
        omniRecallQuery: 'ZLang TSL',
        omniRecallText: '',
        omniAccuracyText: ''
      };
    },
    computed: {
      tableTree: function () {
        var self = this;
        return (this.db.tables || []).map(function (t) {
          return { id: t.name, label: t.name + '  (' + t.rows + ' 行)', table: t, icon: 'database', tone: 'brand' };
        });
      },
      selectedColumns: function () {
        var self = this;
        var found = (this.db.tables || []).filter(function (t) { return t.name === self.selectedTable; })[0];
        return found ? (found.columns || []).map(function (c) {
          return typeof c === 'string' ? { name: c, type: '-' } : c;
        }) : [];
      },
      colCols: function () {
        var cols = this.selectedColumns;
        return cols.length && typeof cols[0] === 'object' && cols[0].name
          ? [ { prop: 'name', title: '列名' }, { prop: 'type', title: '类型' } ]
          : [ { prop: '0', title: '列名' } ];
      },
      filteredRoutes: function () {
        var q = (this.routeFilter || '').toLowerCase();
        return this.routes.filter(function (r) {
          return !q || (r.path + ' ' + r.method + ' ' + r.handler).toLowerCase().indexOf(q) >= 0;
        });
      },
      filteredSourceTree: function () {
        var q = (this.fileFilter || '').toLowerCase();
        if (!q) return this.sourceTree;
        var out = [];
        this.sourceTree.forEach(function (dir) {
          var children = dir.children.filter(function (f) {
            return (f.path + ' ' + f.label).toLowerCase().indexOf(q) >= 0;
          });
          if (children.length || dir.label.toLowerCase().indexOf(q) >= 0) {
            out.push({ id: dir.id, label: dir.label, children: children.length ? children : dir.children });
          }
        });
        return out;
      },
      filteredAstTree: function () {
        var q = (this.astFilter || '').toLowerCase();
        if (!q) return this.astTree;
        var out = [];
        this.astTree.forEach(function (pkg) {
          var children = pkg.children.filter(function (c) {
            return (pkg.label + ' ' + c.label).toLowerCase().indexOf(q) >= 0;
          });
          if (children.length) out.push({ id: pkg.id, label: pkg.label, children: children });
        });
        return out;
      },
      filteredOmniTools: function () {
        var q = (this.omniDomain || '').trim().toLowerCase();
        return (this.omniTools || []).filter(function (c) {
          return !q || (c.domain + ' ' + c.id + ' ' + c.title).toLowerCase().indexOf(q) >= 0;
        });
      },
      omniProjectOptions: function () {
        return (this.omniProjects || []).map(function (p) {
          return { label: '#' + p.id + ' ' + p.name, value: p.id };
        });
      },
      astFields: function () {
        var d = this.astDetail || {};
        return (d.fields || []).map(function (f) {
          return { name: f.name, type: f.type, static: f.static ? 'Y' : '', final: f.final ? 'Y' : '' };
        });
      },
      astMethods: function () {
        var d = this.astDetail || {};
        return (d.methods || []).map(function (m) {
          return {
            name: m.name,
            returnType: m.returnType,
            params: (m.params || []).map(function (p) { return p.type + ' ' + p.name; }).join(', '),
            line: m.line
          };
        });
      }
    },
    methods: {
      toast: function (msg, err) {
        this.statusText = msg;
        this.statusError = !!err;
        if (window.Zlite && Zlite.toast) Zlite.toast(msg, err ? 'error' : 'success');
      },
      toggleTheme: function () {
        if (window.ZliteThemePanel) window.ZliteThemePanel.open();
      },
      onTab: function (name) {
        this.activeTab = name;
        if (name === 'database') this.loadDatabase();
        if (name === 'api') this.loadRoutes();
        if (name === 'source') this.loadSource();
        if (name === 'ast') this.loadAst();
        if (name === 'demo') this.loadDemoOptions();
        if (name === 'omnicode') return;
      },
      go: function (name) { this.activeTab = name; this.onTab(name); },

      loadOverview: function () {
        var self = this;
        return request('/api/framework/overview').then(function (d) {
          if (d && d.ok) { self.overview = d; self.toast('框架概况已加载', false); }
          else self.toast('概况加载失败', true);
          return d;
        });
      },
      loadDatabase: function () {
        var self = this;
        return request('/api/framework/db/tables').then(function (d) {
          if (!d || !d.ok) { self.toast('内存库元数据加载失败', true); return; }
          self.db = d;
          if (!self.selectedTable || !(d.tables || []).some(function (t) { return t.name === self.selectedTable; })) {
            self.selectedTable = d.tables && d.tables.length ? d.tables[0].name : '';
          }
        });
      },
      selectTable: function (node) {
        this.selectedTable = node.table ? node.table.name : node.id;
        setEditorText('sqlEditor', 'SELECT * FROM ' + this.selectedTable + ' LIMIT 20;');
      },
      sampleSql: function () {
        setEditorText('sqlEditor', 'SELECT COUNT(*) AS cnt FROM biz_task;');
      },
      createTable: function () {
        var name = (this.newTableName || '').trim();
        if (!/^[A-Za-z][A-Za-z0-9_]*$/.test(name)) {
          this.toast('表名需以字母开头，仅含字母、数字与下划线', true);
          return;
        }
        setEditorText('sqlEditor', 'CREATE TABLE IF NOT EXISTS ' + name
          + ' (id INT PRIMARY KEY, name VARCHAR(64), note VARCHAR(128));');
        this.runSql();
      },
      insertSampleRow: function () {
        var name = (this.newTableName || '').trim();
        if (!/^[A-Za-z][A-Za-z0-9_]*$/.test(name)) {
          this.toast('请先填写合法表名', true);
          return;
        }
        setEditorText('sqlEditor', 'INSERT INTO ' + name
          + ' (id, name, note) VALUES (1, \'zlib\', \'created in workbench\');');
        this.runSql();
      },
      querySelectedTable: function () {
        var name = this.selectedTable;
        if (!name) { this.toast('请先在左侧选择表', true); return; }
        setEditorText('sqlEditor', 'SELECT * FROM ' + name + ' LIMIT 50;');
        this.runSql();
      },
      runSql: function () {
        var self = this;
        var sql = getEditorText('sqlEditor').trim();
        if (!sql) { self.toast('请输入 SQL', true); return; }
        return request('/api/zdb/sql', 'POST', { sql: sql }).then(function (d) {
          if (!d || !d.ok) {
            self.sqlError = true;
            self.sqlMsg = d && d.error ? d.error : 'SQL 执行失败';
            self.sqlColumns = []; self.sqlRows = [];
            self.toast('SQL 执行失败', true);
            return;
          }
          var results = d.result || [];
          var first = results.length ? results[0] : null;
          var cols = first && first.columns ? first.columns : [];
          var rows = first && first.rows ? first.rows : [];
          self.sqlError = false;
          self.sqlMsg = '执行成功，返回 ' + results.length + ' 个结果集，首集 ' + rows.length + ' 行';
          self.sqlColumns = cols.map(function (c) { return { prop: typeof c === 'string' ? c : (c.name || 'col'),
            title: typeof c === 'string' ? c : (c.name || 'col') }; });
          self.sqlRows = rows.map(function (r) {
            var out = {};
            cols.forEach(function (c) {
              var k = typeof c === 'string' ? c : (c.name || 'col');
              out[k] = r && r[k] != null ? String(r[k]) : '';
            });
            return out;
          });
          self.loadDatabase();
        });
      },

      loadRoutes: function () {
        var self = this;
        return request('/api/framework/routes').then(function (d) {
          if (!d || !d.ok) { self.toast('路由加载失败', true); return; }
          self.routes = d.routes || [];
          if (!self.selectedRoute && self.routes.length) self.selectRoute(self.routes[0]);
        });
      },
      selectRoute: function (r) {
        this.selectedRoute = r;
        var path = r.path;
        if (path.indexOf('{') >= 0) path = path.replace(/\{[^}]+\}/g, '1');
        this.apiPath = path;
        this.apiOutput = '';
        if (r.method === 'POST') {
          this.$nextTick(function () { setEditorText('apiBodyEditor', '{}'); });
        }
      },
      callApi: function () {
        var self = this;
        var r = this.selectedRoute;
        if (!r) return;
        var body = r.method === 'POST' ? getEditorText('apiBodyEditor') : null;
        request(this.apiPath, r.method, body).then(function (d) {
          self.apiOutput = typeof d === 'string' ? d : JSON.stringify(d, null, 2);
        }).catch(function (e) {
          self.apiOutput = '请求失败: ' + e.message;
        });
      },

      loadSource: function () {
        var self = this;
        return request('/api/framework/source/tree').then(function (d) {
          if (!d || !d.ok) { self.toast('源码清单加载失败', true); return; }
          self.files = d.files || [];
          self.sourceTree = buildSourceTree(self.files);
          self.demoOptions = self.files.filter(function (f) {
            return f.editable && (f.path.indexOf('src/z/demo/business/') === 0 || f.path.indexOf('dynamic/') === 0);
          }).map(function (f) { return { label: f.path, value: f.path }; });
          self.bizList = self.files.filter(function (f) {
            return f.path.indexOf('dynamic/') === 0 && f.ext === 'z';
          }).map(function (f) {
            return { name: f.name.slice(0, -2), path: f.path, desc: f.size + ' B' };
          });
          if (!self.selectedFile && self.files.length) {
            var first = self.files.filter(function (f) { return f.path === 'src/main.z'; })[0] || self.files[0];
            self.selectSource({ meta: first });
          }
        });
      },
      selectSource: function (node) {
        var self = this;
        var f = node.meta;
        if (!f) {
          var found = this.files.filter(function (x) { return x.path === node.path; })[0];
          if (!found) return;
          f = found;
        }
        this.selectedFile = f.path;
        this.fileMeta = f;
        this.fileHtml = '';
        this.sourceMsg = '';
        request('/api/framework/source/file?path=' + encodeURIComponent(f.path)).then(function (d) {
          if (!d || !d.ok) { self.sourceMsg = d && d.error ? d.error : '读取失败'; self.sourceError = true; return; }
          if (d.editable) {
            self.$nextTick(function () { setEditorText('sourceEditor', d.content); });
          } else {
            var html = window.ZHighlight ? ZHighlight.highlightHtml(d.content) : escapeHtml(d.content);
            self.fileHtml = html;
          }
        });
      },
      saveSource: function () {
        var self = this;
        request('/api/framework/source/save', 'POST', {
          path: this.selectedFile, content: getEditorText('sourceEditor')
        }).then(function (d) {
          self.sourceError = !d || !d.ok;
          self.sourceMsg = d && d.ok ? (d.message + '，' + d.bytes + ' B，' + d.classes + ' 个类')
            : (d && d.error ? d.error : '保存失败');
          if (d && d.ok) self.loadOverview();
        });
      },
      runSourceFile: function () {
        var self = this;
        request('/api/framework/demo/run', 'POST', {
          source: getEditorText('sourceEditor'), function: 'main', args: '[]'
        }).then(function (d) {
          self.sourceError = !d || !d.ok;
          self.sourceMsg = d && d.ok ? JSON.stringify(d, null, 2) : (d && d.error ? d.error : '运行失败');
        });
      },

      loadAst: function () {
        var self = this;
        return request('/api/framework/ast').then(function (d) {
          if (!d || !d.ok) { self.toast('AST 加载失败', true); return; }
          window.lastAstClasses = d.classes || [];
          classMap = {};
          self.astTree = buildAstTree(window.lastAstClasses);
          self.astSummary = '解析 ' + d.parsedFiles + ' 个文件 · ' + d.classCount + ' 个类/函数';
          if (!self.selectedAstKey && window.lastAstClasses.length) {
            self.selectAst({ id: 'cls:0:' + window.lastAstClasses[0].name });
          }
        });
      },
      selectAst: function (node) {
        var key = node.classKey || node.id;
        if (node.nested) { this.astDetail = node.nested; return; }
        var c = classMap[key];
        if (!c) {
          var idx = parseInt(String(node.id || '').split(':')[1] || '0', 10);
          c = window.lastAstClasses ? window.lastAstClasses[idx] : null;
        }
        if (c) {
          this.astDetail = c;
          this.selectedAstKey = node.id;
        }
      },
      openAstFile: function () {
        var self = this;
        var path = this.astDetail.file;
        if (!path) return;
        this.go('source');
        this.loadSource().then(function () { self.selectSource({ path: path }); });
      },

      loadDemoOptions: function () {
        var self = this;
        return this.loadSource().then(function () {
          if (!self.demoPath && self.demoOptions.length) self.loadDemo(self.demoOptions[0].value);
        });
      },
      loadDemo: function (path) {
        var self = this;
        this.demoPath = path;
        if (path.indexOf('dynamic/') === 0) this.demoFunction = 'handle';
        else this.demoFunction = 'main';
        request('/api/framework/source/file?path=' + encodeURIComponent(path)).then(function (d) {
          if (d && d.ok) {
            self.$nextTick(function () { setEditorText('demoEditor', d.content); });
          } else self.demoOutput = d && d.error ? d.error : '载入失败';
        });
      },
      reloadDemo: function () { this.loadDemo(this.demoPath); },
      saveDemo: function () {
        var self = this;
        request('/api/framework/source/save', 'POST', {
          path: this.demoPath, content: getEditorText('demoEditor')
        }).then(function (d) {
          self.demoOutput = d && d.ok ? (d.message + '，' + d.bytes + ' B，AST 类 ' + d.classes)
            : (d && d.error ? d.error : '保存失败');
          if (d && d.ok) self.loadOverview();
        });
      },
      runDemo: function () {
        var self = this;
        var args = this.demoArgs || '[]';
        request('/api/framework/demo/run', 'POST', {
          source: getEditorText('demoEditor'), function: this.demoFunction, args: args
        }).then(function (d) {
          self.demoOutput = d && d.ok
            ? ('return: ' + d.return + '\noutput: ' + d.output)
            : (d && d.error ? d.error : '运行失败');
        });
      },
      createBiz: function () {
        var self = this;
        var name = (this.newBizName || '').trim();
        if (!/^[A-Za-z0-9_]+$/.test(name)) {
          this.newBizOutput = '业务名仅支持字母、数字与下划线';
          return;
        }
        var tpl = templates(name)[this.newBizTemplate] || templates(name).hello;
        this.newBizArgs = tpl.args;
        setEditorText('newBizEditor', tpl.source);
        request('/api/framework/source/save', 'POST', {
          path: 'dynamic/' + name + '.z', content: tpl.source
        }).then(function (d) {
          self.newBizOutput = d && d.ok
            ? ('已生成 dynamic/' + name + '.z（AST 类 ' + d.classes + '）\nHTTP: GET/POST /api/business/' + name)
            : (d && d.error ? d.error : '保存失败');
          if (d && d.ok) { self.loadSource(); self.loadOverview(); }
        });
      },
      callNewBiz: function () {
        var self = this;
        request('/api/framework/demo/run', 'POST', {
          source: getEditorText('newBizEditor'), function: 'handle',
          args: '[' + (self.newBizArgs || '{}') + ']'
        }).then(function (r) {
          self.newBizOutput = r && r.ok ? JSON.stringify(r, null, 2) : (r && r.error ? r.error : '调用失败');
        });
      },
      loadBiz: function (b) {
        this.newBizName = b.name;
        this.activeTab = 'demo';
        this.loadDemo(b.path);
      },

      /* ---------- OmniCode（纯 Z 实现） ---------- */
      loadOmni: function () {
        var self = this;
        return Promise.all([request('/api/omnicode/info'), request('/api/omnicode/project/list'),
          request('/api/omnicode/memory')]).then(function (res) {
          if (res[0] && res[0].ok) {
            self.omniInfo = res[0];
            self.omniTools = (res[0].tools && res[0].tools.capabilities) || [];
            if (!self.omniTool && self.omniTools.length) self.selectOmniTool(self.omniTools[0]);
          }
          if (res[1] && res[1].ok) {
            self.omniProjects = res[1].projects || [];
            if (self.omniProjects.length) {
              self.omniSelectedProject = self.omniProjects[0].id;
              self.omniChatProject = self.omniProjects[0].id;
            }
          }
          if (res[2] && res[2].ok) {
            self.omniMemory = res[2];
            self.omniMemoryText = JSON.stringify(res[2], null, 2);
          }
          self.loadOmniSessions();
        });
      },
      omniGo: function (sub) {
        this.omniSub = sub;
        if (sub === 'memory') this.loadOmniMemory();
        if (sub === 'projects') this.loadOmniSessions();
        if (sub === 'accuracy') this.loadOmniAccuracy();
      },
      omniSampleArgs: function (id) {
        var samples = {
          'file.read': '{"path":"README.md"}',
          'file.list': '{"path":"."}',
          'code.stats': '{"sourceOrPath":"src/z/demo/framework/FrameworkService.z"}',
          'code.ast': '{"sourceOrPath":"src/z/demo/omnicode/AgentLoop.z"}',
          'zdb.tables': '{}',
          'zdb.sql': '{"sql":"SELECT * FROM biz_task LIMIT 10;"}',
          'transform.digest': '{"text":"zlib + zlang"}',
          'transform.encode': '{"text":"TSL"}',
          'expression.calc': '{"expr":"(12+3)*4"}',
          'diagram.tree': '{"paths":["ZLang","zlib","zlite","zedit"]}',
          'memory.recall': '{"query":"ZLang TSL","limit":5}',
          'memory.remember': '{"kind":"semantic","text":"zlib 用纯 Z 实现 OmniCode","importance":8,"tags":"zlib"}',
          'memory.consolidate': '{}'
        };
        return samples[id] || '{}';
      },
      selectOmniTool: function (c) {
        this.omniTool = c;
        this.omniArgsSample = this.omniSampleArgs(c.id);
        this.omniAuthorized = false;
        this.omniToolOutput = '';
        this.$nextTick(function () { setEditorText('omniArgsEditor', this.omniArgsSample); }.bind(this));
      },
      resetOmniArgs: function () {
        setEditorText('omniArgsEditor', this.omniArgsSample);
      },
      callOmniTool: function () {
        var self = this;
        if (!this.omniTool) return;
        var raw = getEditorText('omniArgsEditor') || '{}';
        var args;
        try { args = JSON.parse(raw); } catch (e) { self.omniToolError = true; self.omniToolOutput = '参数 JSON 格式错误: ' + e.message; return; }
        args.authorized = !!this.omniAuthorized;
        request('/api/omnicode/tool/call', 'POST', { name: this.omniTool.id, args: args }).then(function (d) {
          self.omniToolError = !d || !d.ok;
          self.omniToolOutput = JSON.stringify(d, null, 2);
        });
      },
      omniChat: function () {
        var self = this;
        request('/api/omnicode/chat', 'POST', {
          question: this.omniQuestion, projectId: Number(this.omniChatProject) || 1
        }).then(function (d) {
          self.omniChatResult = d && d.ok ? d : null;
          if (!d || !d.ok) self.toast(d && d.error ? d.error : 'Agent 循环失败', true);
          else self.loadOmniMemory();
        });
      },
      loadOmniSessions: function () {
        var self = this;
        return request('/api/omnicode/session/list?projectId=' + (Number(this.omniSelectedProject) || 0))
          .then(function (d) { if (d && d.ok) self.omniSessions = d.sessions || []; });
      },
      omniSelectProject: function (p) {
        this.omniSelectedProject = p.id;
        this.omniChatProject = p.id;
        this.loadOmniSessions();
      },
      omniAddProject: function () {
        var self = this;
        var name = (this.omniNewProject || '').trim();
        if (!name) { this.toast('请输入工作区名', true); return; }
        request('/api/omnicode/project/add', 'POST', { name: name, root: '.' }).then(function (d) {
          if (d && d.ok) { self.omniNewProject = ''; self.loadOmni(); self.toast('已新增工作区', false); }
          else self.toast(d && d.error ? d.error : '新增失败', true);
        });
      },
      omniSaveSession: function () {
        var self = this;
        var title = (this.omniSessionTitle || '').trim();
        if (!title) { this.toast('请输入会话标题', true); return; }
        var messages = this.omniChatResult
          ? [{ role: 'user', content: this.omniQuestion }, { role: 'assistant', content: this.omniChatResult.answer }]
          : [{ role: 'user', content: '空会话' }];
        request('/api/omnicode/session/save', 'POST', {
          projectId: Number(this.omniSelectedProject) || 1, title: title, messages: messages
        }).then(function (d) {
          if (d && d.ok) { self.omniSessionTitle = ''; self.loadOmniSessions(); self.toast('会话已写入 zdb', false); }
          else self.toast(d && d.error ? d.error : '保存失败', true);
        });
      },
      omniLoadSession: function (s) {
        var self = this;
        this.omniSessionTitle = s.title;
        request('/api/omnicode/session/get?id=' + s.id).then(function (d) {
          self.omniSessionDetail = d && d.ok ? JSON.stringify(d, null, 2) : (d && d.error ? d.error : '载入失败');
        });
      },
      loadOmniMemory: function () {
        var self = this;
        return request('/api/omnicode/memory').then(function (d) {
          if (d && d.ok) { self.omniMemory = d; self.omniMemoryText = JSON.stringify(d, null, 2); }
        });
      },
      omniRecall: function () {
        var self = this;
        request('/api/omnicode/memory/recall?q=' + encodeURIComponent(this.omniRecallQuery || ''))
          .then(function (d) { self.omniRecallText = JSON.stringify(d, null, 2); });
      },
      omniAddFact: function () {
        var self = this;
        if (!this.omniFactText.trim()) { this.toast('请输入记忆文本', true); return; }
        request('/api/omnicode/memory/fact', 'POST', {
          kind: this.omniFactKind, text: this.omniFactText.trim(), importance: 8, tags: 'demo'
        }).then(function (d) {
          if (d && d.ok) { self.omniFactText = ''; self.loadOmniMemory(); self.toast('记忆已写入', false); }
        });
      },
      omniConsolidate: function () {
        var self = this;
        request('/api/omnicode/memory/consolidate', 'POST', {}).then(function (d) {
          if (d && d.ok) { self.loadOmniMemory(); self.toast('记忆巩固完成', false); }
        });
      },
      loadOmniAccuracy: function () {
        var self = this;
        request('/api/omnicode/accuracy').then(function (d) {
          self.omniAccuracyText = JSON.stringify(d, null, 2);
        });
      }
    },
    mounted: function () {
      var self = this;
      setEditorText('sqlEditor', 'SELECT * FROM biz_task LIMIT 20;');
      setEditorText('demoEditor', 'public static void main() { print("Hello, zlib!"); }');
      setEditorText('newBizEditor', templates('my_biz').hello.source);
      Promise.all([this.loadOverview(), this.loadDatabase(), this.loadRoutes(), this.loadSource(), this.loadAst()])
        .then(function () {
          self.loadDemoOptions();
          var m = /[?&]tab=([a-z]+)/.exec(window.location.search || '');
          var valid = ['intro', 'database', 'api', 'source', 'ast', 'demo', 'omnicode'];
          if (m && valid.indexOf(m[1]) >= 0 && m[1] !== 'intro') self.onTab(m[1]);
          self.toast('统一工作台已就绪', false);
        });
    }
  }).mount('#app');
})();
