'use strict';
/* Omni Agent · 业务配置与基础交互层；界面、活动流、对话与公共组件均由 zedit.min.js 提供。 */
(function () {
  const Z = window.Zedit;
  if (!Z || typeof Z.mountWorkbench !== 'function') {
    document.body.innerHTML = '<div style="padding:32px;color:#dc2626;font:14px sans-serif">zedit.min.js 未加载，无法启动界面。</div>';
    throw new Error('zedit.min.js missing');
  }
  const B = '/api';
  const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  /* 1. 通用工作台协议 → 本后端路由映射 */
  const routes = {
    getConfig: B + '/config',
    saveConfig: { url: B + '/config', method: 'POST' },
    testConfig: B + '/config/test',
    listProjects: p => B + '/project/list?user=' + encodeURIComponent(p.user),
    addProject: B + '/project/add',
    removeProject: B + '/project/remove',
    listDrives: B + '/project/drives',
    browseDir: B + '/project/dir',
    listSessions: p => B + '/session/list?user=' + encodeURIComponent(p.user),
    getSession: p => B + '/session/get?id=' + encodeURIComponent(p.id) + '&user=' + encodeURIComponent(p.user),
    saveSession: B + '/session/save',
    deleteSession: B + '/session/delete',
    listTools: B + '/tools',
    callTool: B + '/tool/call',
    listArtifacts: B + '/artifact/list',
    chatStream: B + '/chat/stream',
    research: B + '/research',
    memory: p => B + '/memory?user=' + encodeURIComponent(p.user),
    memoryRecall: p => B + '/memory/recall?q=' + encodeURIComponent(p.q) + '&user=' + encodeURIComponent(p.user),
    memoryConsolidate: B + '/memory/consolidate',
    memoryFact: B + '/memory/fact',
    memoryProfile: B + '/memory/profile',
  };

  /* 2. 业务文案、提示词、权限与工具动词 */
  const labels = {
    brand: 'Omni Agent', sidebarTitle: '工作区 / 会话', settingsHint: '模型 / 样式 / 工具',
    welcomeWorkspace: '默认工作区', welcomeMode: '标准模式', contextFoot: '鼠标悬浮「上下文」查看',
    composerHint: '推理与工具调用全部在后端执行 · Enter 发送 · Shift+Enter 换行',
    dirFoot: '供后续浏览功能扩展',
    projectDialogTitle: '新增工作区', projectDialogHint: '选择本机目录',
    disks: '磁盘', dirPath: '目录路径', dirPathHint: '点击目录进入',
    projectName: '工作区名称（可留空）', projectConfirm: '添加为工作区',
    fileDialogTitle: '加入上下文文件', fileHint: '点击目录进入，点击文件加入输入框上下文。',
    styleTab: '样式主题',
  };
  const welcomePrompts = [
    { icon: 'calculator', label: '用工具计算', hint: '(12+3)*4', prompt: '用工具算一下 (12+3)*4 等于多少' },
    { icon: 'radar', label: '服务探测', hint: 'MUCP / Zprobe', prompt: '探测一下 127.0.0.1:28080 是什么服务' },
    { icon: 'network', label: '端口扫描', hint: 'scan.ports', prompt: '扫描本机常见端口，列出开放服务' },
    { icon: 'globe', label: '网页分析', hint: 'web.analyze', prompt: '分析 http://127.0.0.1:28080/ 页面结构与标题' },
  ];
  const permissions = [
    { id: 'workspace', icon: 'shield', label: '工作区内修改' },
    { id: 'readonly', icon: 'book', label: '只读' },
    { id: 'full', icon: 'sparkle', label: '完全访问' },
  ];
  const verbs = {
    'file.read': '查看文件', 'file.write': '写入文件', 'shell.exec': '运行命令',
    'probe.zprobe': '服务探测', 'scan.ports': '端口扫描', 'web.analyze': '分析网页', 'code.stats': '统计代码',
  };
  const ARCH_DESC = {
    '/docs/architecture.svg': '能力层提供证据 → 稳定层保证收敛 → 准确层决定对错。',
    '/docs/agent-loop.svg': '循环每轮「调模型 → 执行工具 → 观察结果」，maxTurns 限次、守卫防重复、上下文压缩防溢出。',
    '/docs/accuracy.svg': '五阶段：规划 → 并行检索 → 提取断言 → 3票2反驳对抗验证 → 综合。',
    '/docs/intranet.svg': '公网检索换成内网检索，模型换成 OpenAI 兼容内网端点，准确层纯逻辑无需改动。',
  };
  function suggestArgs(name) {
    if (/^probe\./.test(name)) return '{"target":"127.0.0.1:28080","timeoutMs":1200}';
    if (/^scan\.ports$/.test(name)) return '{"host":"127.0.0.1","ports":"common","concurrency":200,"timeoutMs":500}';
    if (/^scan\.alive$/.test(name)) return '{"host":"127.0.0.1","timeoutMs":400}';
    if (/^web\./.test(name)) return '{"url":"http://127.0.0.1:28080/","timeoutMs":8000}';
    if (/^connector\.(list|types)$/.test(name)) return '{}';
    if (/^diagram\.svg$/.test(name)) return '{"title":"调用链","width":900,"height":480,"nodes":[{"id":"u","label":"用户"},{"id":"a","label":"Agent"}],"edges":[{"from":"u","to":"a"}]}';
    if (/^diagram\.tree$/.test(name)) return '{"title":"大纲","outline":"Agent\\n  能力层\\n    探测\\n    扫描"}';
    if (name === 'doc.word') return '{"title":"季度报告","paragraphs":["本季度营收增长 12%。","成本得到有效控制。"],"table":[["指标","数值"],["营收","120万"]],"fileName":"report"}';
    if (name === 'doc.excel') return '{"sheet":"销售数据","headers":["月份","销售额"],"rows":[["1月","120"],["2月","150"]],"fileName":"sales"}';
    if (name === 'doc.pdf') return '{"title":"年度白皮书","paragraphs":["这是第一段中文正文。","第二段支持自动换行与分页。"],"fileName":"whitepaper"}';
    if (name === 'doc.ppt') return '{"title":"产品汇报","slides":[{"title":"市场概况","bullets":["同比增长20%","用户突破百万"]}],"fileName":"slides"}';
    if (/^browser\./.test(name)) return '{"url":"http://127.0.0.1:28080/","fileName":"shot"}';
    if (/^code\./.test(name)) return '{"path":"agent-data/structured-test/CalcAst.java","dryRun":true}';
    if (/^disk\./.test(name)) return '{"root":"D:\\\\","path":"work\\\\agent","top":20}';
    if (name === 'zdb.sql.parse') return '{"sql":"CREATE CLASS User (id INT DEFAULT 0, name STRING);\\nSELECT id FROM User WHERE OID = @1;","tokens":false}';
    return '{}';
  }
  function artIcon(type) {
    const t = String(type || '').toLowerCase();
    if (/png|jpg|jpeg|gif|svg/.test(t)) return 'image';
    if (/xlsx|xls|csv/.test(t)) return 'table';
    if (/pptx|ppt/.test(t)) return 'monitor';
    return 'file-text';
  }
  function artifactCard(item, e, formatBytes) {
    const name = item.name || '';
    const open = item.url || (B + '/artifact/open?name=' + encodeURIComponent(name));
    const dl = item.download || (B + '/artifact/download?name=' + encodeURIComponent(name));
    return `<div class="art-card"><span class="art-ic"><i class="ic ic-${artIcon(item.type)}"></i></span>` +
      `<span class="art-meta"><span class="art-name" title="${e(name)}">${e(name)}</span>` +
      `<span class="art-sub"><span class="t">${e(item.type || 'file')}</span><span>${e(formatBytes(item.bytes))}</span></span></span>` +
      `<span class="art-acts"><a href="${open}" target="_blank" rel="noopener"><i class="ic ic-eye"></i></a><a href="${dl}"><i class="ic ic-download"></i></a></span></div>`;
  }

  /* 3. 业务设置分页（样式主题分页由框架自动提供） */
  const settingsTabs = [
    {
      id: 'config', title: '模型配置', icon: 'settings',
      html: `<div class="view-head"><h2>模型配置</h2><span>唯一模型 · OpenAI 兼容自有 API · 保存即写入文件</span></div>
      <div class="box"><div class="config-grid"><div class="config-left">
        <label>显示名称 <input id="cfgName" type="text"></label>
        <label>Base URL <input id="cfgBaseUrl" type="text" placeholder="http://127.0.0.1:11434/v1"></label>
        <label>API Key <input id="cfgApiKey" type="password"></label>
        <label>模型名 <input id="cfgModel" type="text"></label>
        <div class="row2"><label>Temperature <input id="cfgTemp" type="number" step="0.1" min="0" max="2"></label><label>Max Tokens <input id="cfgMaxTokens" type="number" step="256" min="256"></label></div>
        <div class="config-actions"><button id="cfgSave" class="btn-primary">保存配置</button><button id="cfgTest">测试连通性</button></div>
        <div id="cfgResult" class="result"></div><div class="note" id="cfgSource">配置来源：加载中…</div>
      </div><div class="config-right"><div class="pane-title">Agent 参数</div>
        <label>最大轮数 maxTurns <input id="cfgMaxTurns" type="number" min="1" max="50"></label>
        <label>上下文上限（字符） <input id="cfgCtx" type="number" step="1000" min="2000"></label>
        <label>每断言投票数 <input id="cfgVotes" type="number" min="1" max="9"></label>
        <label>反驳淘汰阈值 <input id="cfgRefute" type="number" min="1" max="9"></label>
        <div class="note"><b>接入要点</b>：仅支持 OpenAI 兼容接口，Base URL 需含 /v1。保存后写入 config/models.json，重启后仍生效；无离线模拟，未配置或不可达时会直接提示错误。</div>
      </div></div></div>`,
      mount(root, ctrl) {
        const $ = id => root.querySelector('#' + id);
        const num = id => Number($(id).value);
        const collect = () => ({
          name: $('cfgName').value, baseUrl: $('cfgBaseUrl').value, apiKey: $('cfgApiKey').value, model: $('cfgModel').value,
          temperature: num('cfgTemp'), maxTokens: num('cfgMaxTokens'), supportsFunctionCalling: true,
          agent: { maxTurns: num('cfgMaxTurns'), contextMaxChars: num('cfgCtx'), votesPerClaim: num('cfgVotes'), refutationsRequired: num('cfgRefute') },
        });
        $('cfgSave').addEventListener('click', async () => {
          try {
            const r = await ctrl.post('saveConfig', collect());
            $('cfgResult').className = 'result ok'; $('cfgResult').textContent = '已保存并写入文件（' + (r.source || '—') + '），重启后仍生效';
            await ctrl.loadConfig(); ctrl.notify('模型配置已保存', 'success');
          } catch (e) { $('cfgResult').className = 'result err'; $('cfgResult').textContent = e.message; }
        });
        $('cfgTest').addEventListener('click', async () => {
          $('cfgResult').className = 'result'; $('cfgResult').textContent = '测试中…';
          try {
            const r = await ctrl.post('testConfig', collect());
            $('cfgResult').className = 'result ' + (r.ok ? 'ok' : 'err');
            $('cfgResult').textContent = (r.ok ? '连通 ' : '失败 ') + r.detail;
          } catch (e) { $('cfgResult').className = 'result err'; $('cfgResult').textContent = e.message; }
        });
      },
    },
    {
      id: 'tools', title: '工具能力', icon: 'toolbox',
      html: `<div class="view-head"><h2>工具能力</h2><span>文档 / 浏览器 / 连接器 / 扫描 / 探测 / 绘图 均为后端自建能力</span></div>
      <div class="box"><div class="tool-split">
        <div class="tool-col"><div class="pane-title">已注册工具 <span class="hint" id="toolsSummary">加载中…</span></div><div id="toolList" class="tool-list">加载中…</div></div>
        <div class="tool-col"><div class="pane-title">能力调用台 <span class="hint">选择工具 → 填 JSON 参数 → 调用</span></div>
          <div class="cap-console">
            <label>工具名 <select id="callToolName"></select></label>
            <label>参数 JSON <textarea id="callArgs" rows="5">{}</textarea></label>
            <div class="btn-row"><button id="callToolBtn" class="btn-primary">调用能力</button><span class="hint" id="callMeta"></span></div>
            <div id="svgPreview" class="svg-preview" hidden></div><pre id="callOutput" class="result-pre">选择工具并填写参数后调用。</pre>
            <button id="svgDownload" disabled>下载 SVG</button>
          </div>
        </div>
      </div></div>
      <div class="box art-box"><div class="pane-title">可交付产物 <span class="hint">工具生成的文档 / 截图 / PDF：点击打开预览或下载</span>
        <button id="artifactRefresh" class="mini-btn" title="刷新产物" style="float:right"><i class="ic ic-refresh"></i></button></div>
        <div id="artifactList" class="art-grid"><div class="ws-empty">加载中…</div></div>
      </div>`,
    },
    {
      id: 'research', title: '深度研究', icon: 'beaker',
      html: `<div class="view-head"><h2>深度研究</h2><span>规划 → 检索 → 断言 → 3票2反驳 → 综合</span></div>
      <div class="box"><div class="composer-row"><textarea id="researchInput" rows="2">Agent 准确性机制与能力层设计是怎样的</textarea><button id="researchSend" class="btn-primary">开始研究</button></div>
        <div class="research-grid"><div class="stages" id="researchStages"><div class="empty">点击开始研究查看各阶段产出。</div></div>
        <div class="report" id="researchReport"><div class="empty">等待综合阶段…</div></div></div>
      </div>`,
      mount(root, ctrl) {
        const $ = id => root.querySelector('#' + id);
        const stageBody = s => {
          if (s.stage === 'plan') return `<ul>${(s.angles || []).map(a => `<li>${esc(a)}</li>`).join('')}</ul>`;
          if (s.stage === 'search') return `<div>命中来源 ${s.sourceCount} 条</div><ul>${(s.sources || []).map(x => `<li>${esc(x.title)} (${esc(x.source)})</li>`).join('')}</ul>`;
          if (s.stage === 'extract') return `<div>抽取 ${s.claimCount} 条断言</div><ul>${(s.claims || []).map(c => `<li>${esc(c.text)}</li>`).join('')}</ul>`;
          if (s.stage === 'verify') return `<div style="color:var(--ui-success)">通过 ${s.verified} · 淘汰 ${s.refuted}</div>`;
          if (s.stage === 'synthesize') return `<pre style="white-space:pre-wrap;font-size:12px;color:var(--ui-muted)">${esc(s.content)}</pre>`;
          return '';
        };
        $('researchSend').addEventListener('click', async () => {
          const q = $('researchInput').value.trim(); if (!q) return;
          $('researchSend').disabled = true;
          $('researchStages').innerHTML = '<div class="empty">后端处理中…</div>';
          $('researchReport').innerHTML = '<div class="empty">等待综合阶段…</div>';
          try {
            const d = await ctrl.post('research', { question: q });
            $('researchStages').innerHTML = (d.stages || []).map(s => `<div class="stage-card"><h4>${esc(s.stage)}</h4>${stageBody(s)}</div>`).join('');
            $('researchReport').textContent = d.result?.content || '';
          } catch (e) { $('researchReport').textContent = '请求失败：' + e.message; }
          finally { $('researchSend').disabled = false; }
        });
      },
    },
    {
      id: 'memory', title: '分层记忆', icon: 'brain',
      html: `<div class="view-head"><h2>Agent 分层记忆</h2><span>工作 / 情节 / 语义 / 画像 / 对话归档</span></div>
      <div class="box"><div class="toolbar">
        <input id="memoryUser" placeholder="用户标识（默认 default）" value="default" style="width:200px">
        <input id="recallQuery" placeholder="相关性检索：输入问题" style="width:240px">
        <button id="recallBtn">检索记忆</button><button id="consolidateBtn">巩固</button><button id="memoryRefresh">刷新</button>
      </div><div id="memoryView" class="mem-view">加载中…</div>
      <div class="mem-forms">
        <div><div class="pane-title">写入事实</div><input id="factContent" placeholder="要记住的事实"><input id="factCategory" placeholder="分类（general/preference/project）" value="general"><button id="factAdd">记录事实</button></div>
        <div><div class="pane-title">更新画像</div><input id="profileKey" placeholder="字段，如 background"><input id="profileValue" placeholder="值"><button id="profileAdd">更新画像</button></div>
      </div></div>`,
      mount(root, ctrl) {
        const $ = id => root.querySelector('#' + id);
        const user = () => $('memoryUser').value.trim() || ctrl.getUser();
        const run = async (fn, reload = true) => { try { await fn(); if (reload) await load(); } catch (e) { $('memoryView').textContent = e.message; } };
        async function load() {
          const u = $('memoryUser').value.trim() || ctrl.getUser();
          try {
            const d = await ctrl.api('memory', { user: u });
            const sec = (t, o) => `<div class="pane-title">${t}</div><pre>${esc(JSON.stringify(o, null, 2))}</pre>`;
            $('memoryView').innerHTML = sec('注入 Prompt 的记忆', d.prompt || '（空）')
              + sec('语义记忆（事实·置信度）', (d.semantic || []).slice(-10))
              + sec('情节记忆（事件·衰减）', (d.episodes || []).slice(-10))
              + sec('用户画像', d.profile || {}) + sec('近期摘要', (d.daily || []).slice(-5));
          } catch (e) { $('memoryView').textContent = e.message; }
        }
        $('memoryRefresh').addEventListener('click', load);
        $('recallBtn').addEventListener('click', () => run(async () => {
          const q = $('recallQuery').value.trim(); if (!q) return;
          const d = await ctrl.api('memoryRecall', { q, user: user() });
          $('memoryView').innerHTML = '<div class="pane-title">检索 "' + esc(d.query) + '" 的结果</div>'
            + ((d.matches || []).length ? d.matches.map(h => `<div class="tool-card"><h3>${esc(h.kind)} / ${esc(h.topic)} <span style="font-size:11px;color:var(--ui-highlight)">相关度 ${esc(h.relevance)}</span></h3><div>${esc(h.content)}</div></div>`).join('') : '<div>无相关记忆</div>');
        }, false));
        $('consolidateBtn').addEventListener('click', () => run(() => ctrl.post('memoryConsolidate', { user: user() })));
        $('factAdd').addEventListener('click', () => run(async () => {
          await ctrl.post('memoryFact', { user: user(), content: $('factContent').value, category: $('factCategory').value.trim() || 'general' });
          $('factContent').value = '';
        }));
        $('profileAdd').addEventListener('click', () => run(async () => {
          const key = $('profileKey').value.trim(); if (!key) return;
          await ctrl.post('memoryProfile', { user: user(), profile: { [key]: $('profileValue').value } });
          $('profileValue').value = '';
        }));
      },
    },
    {
      id: 'arch', title: '架构设计', icon: 'book',
      html: `<div class="view-head"><h2>架构设计</h2><span>后端 Spring Boot · 前端只展示</span></div>
      <div class="box"><div class="arch-tabs">
        <button class="arch-tab active" data-img="/docs/architecture.svg">三层架构</button>
        <button class="arch-tab" data-img="/docs/agent-loop.svg">Agent 循环</button>
        <button class="arch-tab" data-img="/docs/accuracy.svg">准确验证</button>
        <button class="arch-tab" data-img="/docs/intranet.svg">内网替换</button>
      </div><div class="arch-img-wrap"><img id="archImg" src="/docs/architecture.svg" alt="架构图"></div>
      <div class="arch-desc" id="archDesc"></div></div>`,
      mount(root) {
        const $ = id => root.querySelector('#' + id);
        $('archDesc').textContent = ARCH_DESC['/docs/architecture.svg'];
        root.querySelectorAll('.arch-tab').forEach(b => b.addEventListener('click', () => {
          root.querySelectorAll('.arch-tab').forEach(x => x.classList.remove('active'));
          b.classList.add('active'); $('archImg').src = b.dataset.img;
          $('archDesc').textContent = ARCH_DESC[b.dataset.img] || '';
        }));
      },
    },
  ];

  window.omniAgent = Z.mountWorkbench('#app', {
    routes, labels, welcomePrompts, permissions, verbs, settingsTabs,
    artifactBase: B + '/artifact',
    storageKey: 'omni_agent_user',
    defaults: { user: 'default', model: 'Deepseek-v4-flash' },
    systemPrompt: '你是严谨的 Agent。只有用户明确问到实时状态、网络探测、端口、服务识别、本机文件/代码、磁盘、时间时，才必须先调用工具取证（探测用 probe.zprobe，扫描用 scan.ports，网页用 web.analyze，代码用 code.*，时间用 system.info）；普通问答无需调用工具，直接回答。记忆只是历史背景，绝不能当作当前事实。',
    hooks: {
      suggestArgs,
      renderArtifact: artifactCard,
      configSource: c => '配置来源：' + (c._source || '—') + '（保存后写入 ' + (c._path || 'config/models.json') + '）',
    },
  });
})();
