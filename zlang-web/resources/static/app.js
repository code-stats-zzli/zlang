(function () {
  'use strict';

  var App = window.ZApp;
  document.addEventListener('DOMContentLoaded', function () {
    App.bindTabs();
    Object.keys(App.modules).forEach(function (name) {
      var module = App.modules[name];
      if (module && typeof module.init === 'function') module.init();
    });

    var backdrop = App.$('modalBackdrop');
    if (backdrop) {
      backdrop.onclick = function (e) {
        if (e.target === backdrop) App.closeModal();
      };
    }
    document.addEventListener('keydown', function (e) {
      if (e.key === 'Escape') App.closeModal();
    });

    App.$('newSessionBtn').onclick = function () {
      App.api('/api/session', {}, function (data) {
        if (!data.ok) { App.setStatus(false, data.error); return; }
        App.sessionId = data.sessionId;
        App.setStatus(true);
        App.$('sqlOut').textContent = '// 新会话 ' + App.sessionId;
        App.emit('session', App.sessionId);
        App.refreshStatus();
      });
    };

    App.api('/api/session', {}, function (data) {
      if (data.ok) {
        App.sessionId = data.sessionId;
        App.setStatus(true);
        App.emit('session', App.sessionId);
        App.startPolling();
      } else {
        App.setStatus(false, data.error);
      }
    });

    App.api('/api/directories', null, function (data) {
      if (data.ok) App.emit('directories', data.directories || []);
    });

    App.api('/api/examples', null, function (data) {
      if (data.ok) {
        App.examples = data.examples || [];
        App.emit('examples', App.examples);
      }
    });
  });
})();
