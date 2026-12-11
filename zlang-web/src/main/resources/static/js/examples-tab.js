(function () {
  'use strict';
  var App = window.ZApp;

  App.register('examples', {
    init: function () {
      App.on('examples', renderList);

      App.$('runDemoBtn').onclick = function () {
        var selected = document.querySelector('.example-item.active');
        if (!selected) {
          App.$('demoResult').textContent = '请先从左侧选择一个示例';
          return;
        }
        App.$('demoResult').textContent = '执行中…';
        App.api('/api/demo', {
          sessionId: App.sessionId,
          id: selected.dataset.id
        }, function (data) {
          App.$('demoResult').textContent = data.ok ? App.formatDemo(data.result) : App.format(data);
          App.refreshStatus();
        });
      };
    }
  });

  function renderList(examples) {
    var list = App.$('exampleList');
    list.innerHTML = '';
    examples.forEach(function (ex, i) {
      var item = document.createElement('div');
      item.className = 'example-item' + (i === 0 ? ' active' : '');
      item.dataset.id = ex.id;
      item.innerHTML = '<b>' + App.escapeHtml(ex.title) + '</b><span>' + App.escapeHtml(ex.kind) + '</span>';
      item.onclick = function () {
        document.querySelectorAll('.example-item').forEach(function (x) { x.classList.remove('active'); });
        item.classList.add('active');
        App.$('demoTitle').textContent = ex.title;
        App.$('demoContent').textContent = ex.content;
        App.$('demoResult').textContent = '// 点击「一键运行」查看结果';
      };
      list.appendChild(item);
    });
    if (examples.length) {
      App.$('demoTitle').textContent = examples[0].title;
      App.$('demoContent').textContent = examples[0].content;
    }
  }
})();
