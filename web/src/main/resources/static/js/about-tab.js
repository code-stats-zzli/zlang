(function () {
  'use strict';
  var App = window.ZApp;

  App.register('about', {
    init: function () {
      App.api('/api/health', null, function (data) {
        if (!data.ok) return;
        var node = App.$('aboutEngine');
        if (node) node.textContent = data.engine + ' · ' + data.mode;
      });
    }
  });
})();
