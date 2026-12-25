// Android-Gegenstück zu preload.js/main.js: stellt window.api über die native Brücke bereit
'use strict';
(function () {
  const B = window.AndroidBridge;
  const waiting = new Map();
  let nextId = 1;
  function call(method, arg = '') {
    return new Promise((resolve, reject) => {
      const id = String(nextId++);
      waiting.set(id, { resolve, reject });
      B.call(id, method, typeof arg === 'string' ? arg : JSON.stringify(arg));
    });
  }
  window.onAndroidResult = (id) => {
    const p = waiting.get(id), raw = B.take(id);
    if (!p || raw == null) return;
    waiting.delete(id);
    const r = JSON.parse(raw);
    if (r.error !== undefined) p.reject(new Error(r.error)); else p.resolve(r.value);
  };

  const http = (probe) => (req) => call('http', { ...req, probe });
  const newClient = (probe) => new CardDAV(http(probe), B.davUrl());
  const dav = newClient(false);
  let account = null;                       // { appleId, book } – das Passwort bleibt auf der nativen Seite
  const accountReady = call('account').then(a => { account = a; });
  const book = () => { if (!account) throw new Error('Nicht mit iCloud verbunden'); return account.book; };

  let filesCb = null;
  window.onAndroidFiles = async () => { const f = await call('incoming'); if (f.length && filesCb) filesCb(f); };

  window.api = {
    platform: 'android',
    haptic: () => B.haptic(),
    ready: () => B.ready(),
    load: () => call('load'),
    save: (data) => call('save', data),
    initialFiles: () => call('incoming'),
    onOpenFiles: (cb) => { filesCb = cb; },
    importDialog: async () => (await call('import')) || [],
    exportDialog: async ({ defaultName, content, ext }) => !!(await call('export', { name: defaultName, content: (ext === 'csv' ? '\uFEFF' : '') + content, mime: ext === 'csv' ? 'text/csv' : 'text/x-vcard' })),
    share: (name, content) => call('share', { name, content }),
    pickPhoto: () => call('photo'),
    confirm: (opts) => appleAlert(opts),
    log: (msg) => call('log', msg),
    openExternal: (url) => call('open', url).catch(e => toast(e.message)),
    backups: () => call('backups'),
    readBackup: (name) => call('readBackup', name),
    icloud: {
      status: async () => { await accountReady; return account ? { connected: true, appleId: account.appleId } : { connected: false }; },
      connect: async (appleId, pass) => {
        await call('accountTry', { appleId: appleId.trim(), pass: pass.trim() });
        const found = await newClient(true).discover();
        await call('accountCommit', found.book);
        account = { appleId: appleId.trim(), book: found.book };
        return { connected: true, appleId: account.appleId };
      },
      disconnect: async () => { await call('accountDelete'); account = null; return true; },
      book: async () => new URL(book()).pathname,
      list: async () => dav.list(book()),
      multiget: async (hrefs) => dav.multiget(book(), hrefs),
      put: async (href, data, etag) => dav.put(book(), href, data, etag),
      del: async (href, etag) => dav.del(book(), href, etag)
    }
  };

  // Rückfrage im Stil eines iPadOS-Hinweises
  let closeAlert = null;
  function appleAlert({ message, detail, ok, cancel, danger = true }) {
    closeAlert?.(false);
    return new Promise(resolve => {
      const back = document.createElement('div'); back.className = 'alert-back';
      back.innerHTML = '<div class="alert" role="alertdialog"><div class="alert-txt"><b></b><p></p></div><div class="alert-btns"><button class="a-cancel"></button><button class="a-ok"></button></div></div>';
      back.querySelector('b').textContent = message; back.querySelector('p').textContent = detail || '';
      const y = back.querySelector('.a-ok'), n = back.querySelector('.a-cancel');
      y.textContent = ok || 'Löschen'; n.textContent = cancel || 'Abbrechen'; y.classList.toggle('danger-text', danger && !ok);
      closeAlert = (v) => { closeAlert = null; back.remove(); resolve(v); };
      y.onclick = () => closeAlert(true); n.onclick = () => closeAlert(false);
      document.activeElement?.blur(); document.body.append(back);
    });
  }
  window.dismissAlert = () => { if (!closeAlert) return false; closeAlert(false); return true; };
})();
