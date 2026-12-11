(function () {
  'use strict';
  var App = window.ZApp;

  var SOURCE_EXAMPLES = [
    { id: 'src-basic', title: '算术与函数', code:
'public static int add(int a, int b) {\n' +
'  return a + b;\n' +
'}\n' +
'public static void main() {\n' +
'  int a = 3;\n' +
'  int b = 4;\n' +
'  print(a + b * 2);   // 11\n' +
'  print(add(a, b));   // 7\n' +
'}\n' },
    { id: 'src-loop', title: '循环求和', code:
'public static void main() {\n' +
'  int sum = 0;\n' +
'  for (int i = 1; i <= 10; i++) {\n' +
'    sum = sum + i;\n' +
'  }\n' +
'  print(sum);   // 55\n' +
'}\n' },
    { id: 'src-class', title: '类与对象', code:
'public class Counter {\n' +
'  private int value;\n' +
'  public Counter(int value) { this.value = value; }\n' +
'  public int inc() { this.value = this.value + 1; return this.value; }\n' +
'}\n' +
'public static void main() {\n' +
'  Counter c = new Counter(10);\n' +
'  print(c.inc());\n' +
'}\n' }
  ];

  App.register('source', {
    init: function () {
      App.fillSelect(App.$('sourceExample'), SOURCE_EXAMPLES, function (item) { return item.code; }, 'sourceCode');

      App.on('examples', function (examples) {
        var filtered = examples.filter(function (e) { return e.kind === 'source'; });
        if (filtered.length) {
          App.fillSelect(App.$('sourceExample'), filtered, function (e) { return e.content; }, 'sourceCode');
        }
      });

      App.$('runSourceBtn').onclick = function () {
        var out = App.$('sourceOut');
        out.textContent = '执行中…';
        App.api('/api/source/run', {
          sessionId: App.sessionId,
          source: App.$('sourceCode').value
        }, function (data) {
          out.textContent = App.format(data.ok ? data.result : data);
          App.refreshStatus();
        });
      };

      App.$('clearSourceOut').onclick = function () { App.$('sourceOut').textContent = ''; };
    }
  });
})();
