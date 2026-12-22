/* Pasal Khata — Android bridge: on-phone storage, files, updates. Loaded only inside the APK. */
(function () {
  var A = window.AndroidPK;
  if (!A) return;
  var st = {};
  try { st = JSON.parse(A.loadAll() || '{}') || {}; } catch (e) { st = {}; }
  var L = new Set(), fq = 0, chg = null, ver = {}, cc = {};
  function fire(p) {
    if (p === undefined) chg = '*'; else if (chg !== '*') (chg = chg || new Set()).add(p);
    if (fq) return;
    fq = setTimeout(function () { fq = 0; var c = chg; chg = null; L.forEach(function (f) { try { if (c === '*' || !f.m || f.m(c)) f(); } catch (e) { console.error(e); } }); }, 0);
  }
  function clone(v) { return JSON.parse(JSON.stringify(v)); }
  // backups on Google Drive are gzip files now; older ones are plain JSON. Read either.
  function bytesText(u) {
    if (u && u.length > 2 && u[0] === 0x1f && u[1] === 0x8b && window.DecompressionStream)
      return new Response(new Blob([u]).stream().pipeThrough(new DecompressionStream('gzip'))).text();
    return Promise.resolve(new TextDecoder('utf-8').decode(u));
  }
  function isObj(v) { return v && typeof v === 'object' && !Array.isArray(v); }
  function merge(a, b) { for (var k in b) { if (isObj(b[k]) && isObj(a[k])) merge(a[k], b[k]); else a[k] = b[k] === undefined ? null : clone(b[k]); } return a; }
  function uid() { return Date.now().toString(36) + Math.random().toString(36).slice(2, 7); }
  var META = { fromCache: false, hasPendingWrites: false };
  function snapD(p) { var v = st[p]; return { id: p.split('/').pop(), exists: !!v, data: function () { if (!v) return undefined; var k = ver[p] || 0, h = cc[p]; if (h && h[0] === k && h[1] === v) return h[2]; var c = clone(v); cc[p] = [k, v, c]; return c; }, metadata: META }; }
  function changed(p) { try { document.dispatchEvent(new CustomEvent('pkchange', { detail: p })); } catch (e) {} }
  function save(p) { ver[p] = (ver[p] || 0) + 1; if (!A.put(p, JSON.stringify(st[p]))) throw { code: 'unavailable', message: 'Could not save on phone' }; changed(p); }
  function doc(p) {
    return {
      id: p.split('/').pop(), path: p,
      get: function () { return Promise.resolve(snapD(p)); },
      set: function (d) { return new Promise(function (ok, no) { try { st[p] = clone(d); save(p); fire(p); ok(); } catch (e) { no(e); } }); },
      update: function (d) { return new Promise(function (ok, no) { if (!st[p]) return no({ code: 'invalid_argument', message: 'missing' }); try { merge(st[p], d); save(p); fire(p); ok(); } catch (e) { no(e); } }); },
      delete: function () { delete st[p]; ver[p] = (ver[p] || 0) + 1; A.del(p); changed(p); fire(p); return Promise.resolve(); },
      onSnapshot: function (f) { var g = function () { f(snapD(p)); }; g.m = function (c) { return c.has(p); }; L.add(g); setTimeout(g, 0); return function () { L.delete(g); }; },
      collection: function (sub) { return col(p + '/' + sub); }
    };
  }
  function col(c, ob, dir, lim) {
    var depth = c.split('/').length + 1;
    function run() {
      var docs = Object.keys(st).filter(function (k) { return k.indexOf(c + '/') === 0 && k.split('/').length === depth; }).map(snapD);
      if (ob) docs.sort(function (a, b) { var x = st[c + '/' + a.id][ob], y = st[c + '/' + b.id][ob]; return (x > y ? 1 : x < y ? -1 : 0) * (dir === 'desc' ? -1 : 1); });
      else docs.sort(function (a, b) { return a.id < b.id ? -1 : 1; });
      if (lim) docs = docs.slice(0, lim);
      return { docs: docs, size: docs.length, empty: !docs.length, docChanges: function () { return []; }, metadata: META };
    }
    var q = {
      path: c,
      orderBy: function (f, d) { return col(c, f, d || 'asc', lim); },
      limit: function (n) { return col(c, ob, dir, n); },
      where: function () { return q; },
      doc: function (id) { return doc(c + '/' + (id || uid())); },
      add: function (d) { var r = doc(c + '/' + uid()); return r.set(d).then(function () { return r; }); },
      get: function () { return Promise.resolve(run()); },
      onSnapshot: function (f) { var g = function () { f(run()); }; g.m = function (ch) { var hit = false; ch.forEach(function (k) { if (k.indexOf(c + '/') === 0 && k.split('/').length === depth) hit = true; }); return hit; }; L.add(g); setTimeout(g, 0); return function () { L.delete(g); }; }
    };
    return q;
  }
  var DB = { doc: doc, collection: col };

  function toB64(data) {
    return new Promise(function (ok, no) {
      if (typeof data === 'string') { var bytes = new TextEncoder().encode(data), s = ''; for (var i = 0; i < bytes.length; i += 8192) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 8192)); return ok(btoa(s)); }
      var r = new FileReader(); r.onload = function () { ok(String(r.result).split(',')[1] || ''); }; r.onerror = no; r.readAsDataURL(data instanceof Blob ? data : new Blob([data]));
    });
  }
  var DL = { save: function (o) { return toB64(o.data).then(function (b) { var r = A.saveFile(o.filename, b); if (r === 'error') throw { code: 'unavailable', message: 'save failed' }; return { status: 'saved' }; }); } };

  window.claude = { use: function (n) { return Promise.resolve(n === 'db' ? DB : n === 'downloads' ? DL : null); } };
  window.PK_LIB = { h2c: 'lib/html2canvas.min.js', jspdf: 'lib/jspdf.umd.min.js' };
  var fl = document.createElement('link'); fl.rel = 'stylesheet'; fl.href = 'fonts/fonts.css'; document.head.appendChild(fl);

  /* ---- small UI helpers (banner + confirm) ---- */
  var ne = function () { try { return localStorage.getItem('pk_lang') === 'ne'; } catch (e) { return false; } };
  var T = function (en, np) { return ne() ? np : en; };
  var css = document.createElement('style');
  css.textContent = '#pkb{position:fixed;left:12px;right:12px;top:calc(10px + env(safe-area-inset-top));z-index:90;background:var(--acc,#2457e6);color:#fff;border-radius:18px;padding:14px 16px;box-shadow:0 10px 30px rgba(0,0,0,.3);font:600 15px/1.4 "Plus Jakarta Sans","Noto Sans Devanagari",sans-serif;display:flex;flex-wrap:wrap;gap:10px;align-items:center}#pkb b{flex:1 1 160px}#pkb button{border:0;border-radius:12px;height:42px;padding:0 16px;font-weight:700;font-size:14px;font-family:inherit;background:#fff;color:var(--acc,#2457e6)}#pkb button.l{background:rgba(255,255,255,.2);color:#fff}#pkb .bar{flex:1 1 100%;height:8px;background:rgba(255,255,255,.25);border-radius:6px;overflow:hidden}#pkb .bar i{display:block;height:100%;background:#fff;width:0}' +
    '#pkc{position:fixed;inset:0;z-index:95;background:rgba(15,23,42,.5);display:flex;align-items:center;justify-content:center;padding:20px}#pkc div{background:var(--card,#fff);color:var(--ink,#0f172a);border-radius:22px;padding:20px;max-width:420px;font:500 15px/1.5 "Plus Jakarta Sans","Noto Sans Devanagari",sans-serif}#pkc h3{margin:0 0 8px;font-size:19px}#pkc p{margin:0 0 16px}#pkc button{border:0;border-radius:12px;height:46px;padding:0 18px;font-weight:700;font-size:15px;font-family:inherit;margin:4px 8px 0 0}#pkc .y{background:var(--acc,#2457e6);color:#fff}#pkc .n{background:var(--acc2,#eef2f8);color:var(--ink,#0f172a)}';
  document.head.appendChild(css);
  function banner(html) { var b = document.getElementById('pkb'); if (!b) { b = document.createElement('div'); b.id = 'pkb'; document.body.appendChild(b); } b.innerHTML = html; return b; }
  function closeBanner() { var b = document.getElementById('pkb'); if (b) b.remove(); }
  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]; }); }
  function ask(title, text, yes) {
    return new Promise(function (ok) {
      var c = document.createElement('div'); c.id = 'pkc';
      c.innerHTML = '<div><h3>' + esc(title) + '</h3><p>' + esc(text) + '</p><button class="y">' + esc(yes) + '</button><button class="n">' + T('Cancel', 'रद्द') + '</button></div>';
      document.body.appendChild(c);
      c.querySelector('.y').onclick = function () { c.remove(); ok(true); };
      c.querySelector('.n').onclick = function () { c.remove(); ok(false); };
    });
  }
  function toast(m) { var e = document.getElementById('toast'); if (!e) return; e.textContent = m; e.classList.add('on'); setTimeout(function () { e.classList.remove('on'); }, 2600); }

  var upd = null;
  window.PK = {
    native: true,
    version: function () { return A.version(); },
    back: function () {
      if (document.getElementById('pkc')) { document.getElementById('pkc').remove(); return true; }
      var s = document.getElementById('sbg');
      if (s && s.classList.contains('on')) { document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' })); return true; }
      if (location.hash && location.hash !== '#home') { location.hash = 'home'; return true; }
      ask(T('Exit Pasal Khata?', 'Pasal Khata बन्द गर्ने?'), T('Your data is saved on this phone.', 'तपाईंको डाटा यो फोनमा सुरक्षित छ।'), T('Exit', 'बन्द गर्नुहोस्')).then(function (y) { if (y) { if (A.exit) A.exit(); } });
      return true;
    },
    copy: function (t) { A.copy(t); },
    checkUpdate: function (manual) { if (manual) toast(T('Checking for updates…', 'अपडेट खोज्दै…')); A.checkUpdate(!!manual); },
    onUpdate: function (o) {
      upd = o;
      if (!o.newer) { if (o.manual) toast(T('You have the latest version (' + o.current + ')', 'तपाईंसँग नयाँ संस्करण छ (' + o.current + ')')); return; }
      var b = banner('<b>' + T('New version ', 'नयाँ संस्करण ') + esc(o.tag) + T(' is ready', ' आयो') + '</b><button class="go">' + T('Update', 'अपडेट') + '</button><button class="l">' + T('Later', 'पछि') + '</button>');
      b.querySelector('.go').onclick = function () { banner('<b>' + T('Downloading update…', 'अपडेट डाउनलोड हुँदैछ…') + '</b><span class="bar"><i id="pkp"></i></span>'); A.installUpdate(o.url); };
      b.querySelector('.l').onclick = closeBanner;
    },
    onUpdateErr: function (manual) { if (manual) toast(T('Could not check. Is the internet on?', 'जाँच्न सकिएन। इन्टरनेट छ?')); },
    onProgress: function (p) { var i = document.getElementById('pkp'); if (i) i.style.width = p + '%'; },
    onUpdateMsg: function (m) {
      if (m === 'allow') banner('<b>' + T('Allow "Install unknown apps" for Pasal Khata, then come back.', 'Pasal Khata लाई "अज्ञात एप इन्स्टल" अनुमति दिनुहोस्, अनि फर्कनुहोस्।') + '</b>');
      else if (m === 'denied') { var b = banner('<b>' + T('Permission not given. Update needs it.', 'अनुमति दिइएन।') + '</b><button class="go">' + T('Try again', 'फेरि') + '</button><button class="l">' + T('Close', 'बन्द') + '</button>'); b.querySelector('.go').onclick = function () { if (upd) A.installUpdate(upd.url); }; b.querySelector('.l').onclick = closeBanner; }
      else if (m === 'install') closeBanner();
      else { var c = banner('<b>' + T('Update failed. Check internet and try again.', 'अपडेट भएन। फेरि प्रयास गर्नुहोस्।') + '</b><button class="l">' + T('Close', 'बन्द') + '</button>'); c.querySelector('.l').onclick = closeBanner; }
    },
    restore: function () {
      var inp = document.createElement('input'); inp.type = 'file'; inp.accept = '.json,.gz,application/json,application/gzip,text/plain,*/*';
      inp.onchange = function () {
        var f = inp.files && inp.files[0]; if (!f) return;
        f.arrayBuffer().then(function (b) { return bytesText(new Uint8Array(b)); }).then(function (txt) { PK.restoreText(txt); }, function () { toast(T('This is not a Pasal Khata backup file', 'यो ब्याकअप फाइल होइन')); });
      };
      inp.click();
    },
    restoreText: function (txt, fromG) {
          var j; try { j = JSON.parse(txt); } catch (e) { toast(T('This is not a Pasal Khata backup file', 'यो ब्याकअप फाइल होइन')); return; }
          if (!j || !(j.products || j.customers || j.days)) { toast(T('This is not a Pasal Khata backup file', 'यो ब्याकअप फाइल होइन')); return; }
          var n = function (o) { return o ? Object.keys(o).length : 0; };
          ask(T('Restore backup?', 'ब्याकअप फर्काउने?'), T('This replaces everything in this app with the backup: ', 'यो एपको सबै डाटा ब्याकअपले बदलिन्छ: ') + n(j.products) + T(' products, ', ' सामान, ') + n(j.customers) + T(' customers, ', ' ग्राहक, ') + (j.days || []).length + T(' days of entries.', ' दिनको कारोबार।'), T('Yes, restore', 'हो, फर्काउनुहोस्')).then(function (yes) {
            if (!yes) return;
            if (fromG && A.gAdopt) A.gAdopt();
            A.clearAll(); st = {}; cc = {};
            var put = function (p, v) { if (v && typeof v === 'object') { st[p] = v; A.put(p, JSON.stringify(v)); } };
            var each = function (o, colName) { if (o) Object.keys(o).forEach(function (k) { put(colName + '/' + k, o[k]); }); };
            each(j.products, 'products'); each(j.customers, 'customers'); each(j.vendors, 'vendors'); each(j.orders, 'pos');
            (j.days || []).forEach(function (d) { if (d && d.d) put('days/' + d.d, d); });
            if (j.shop) put('settings/shop', j.shop);
            if (j.settings) Object.keys(j.settings).forEach(function (k) { put('settings/' + k, j.settings[k]); });
            fire(); toast(T('Backup restored ✓', 'ब्याकअप फर्कियो ✓'));
          });
    },
    g: {
      info: function () { try { return JSON.parse(A.gInfo()); } catch (e) { return {}; } },
      signIn: function () { A.gSignIn(); },
      sync: function (json, auto, force) { if (A.gSync2) A.gSync2(json, !!auto, !!force); else A.gSync(json, !!auto); },
      restore: function () { toast(T('Reading backup from Google Drive…', 'गुगल ड्राइभबाट पढ्दै…')); A.gRestore(); },
      signOut: function () { A.gSignOut(); document.dispatchEvent(new CustomEvent('pkg', { detail: { kind: 'signout', ok: true } })); }
    },
    onG: function (kind, ok, data) {
      var d = null; try { d = JSON.parse(data); } catch (e) { d = data; }
      if (kind === 'restore') {
        if (ok) { PK.onDriveRead(data, true); return; }
        toast(data === 'nofile' ? T('No backup found in this Google Drive yet.', 'यो गुगल ड्राइभमा अहिलेसम्म ब्याकअप छैन।') : T('Could not read from Google Drive. Check internet.', 'गुगल ड्राइभबाट पढ्न सकिएन।'));
      } else if (kind === 'sync' && String(data).indexOf('conflict') !== 0) {
        toast(ok ? T('Synced to Google Drive ✓', 'गुगल ड्राइभमा सिङ्क भयो ✓') : (data === 'cancel' ? T('Sign-in cancelled', 'साइन इन रद्द') : T('Could not sync. Check internet and try again.', 'सिङ्क भएन। इन्टरनेट हेरेर फेरि प्रयास गर्नुहोस्।')));
      } else if (kind === 'signin') {
        if (!ok && data !== 'cancel') toast(T('Google sign-in failed: ', 'गुगल साइन इन भएन: ') + String(data).slice(0, 120));
      }
      if (ok && (kind === 'sync' || kind === 'autosync')) { try { localStorage.setItem('pk_lastbk', String(Date.now())); } catch (e) {} }
      document.dispatchEvent(new CustomEvent('pkg', { detail: { kind: kind, ok: ok, data: d } }));
    },
    drive: {
      info: function () { try { return JSON.parse(A.driveInfo()); } catch (e) { return {}; } },
      link: function (name, json) { A.driveLink(name, json); },
      save: function (json, auto) { A.driveSave(json, !!auto); },
      unlink: function () { A.driveUnlink(); document.dispatchEvent(new Event('pkdrive')); },
      restore: function () { toast(T('Reading backup from Google Drive…', 'गुगल ड्राइभबाट पढ्दै…')); A.driveRead(); }
    },
    onDrive: function (ok, msg, auto) {
      if (ok) { if (!auto) toast(T('Saved to Google Drive ✓', 'गुगल ड्राइभमा सेभ भयो ✓')); try { localStorage.setItem('pk_lastbk', String(Date.now())); } catch (e) {} }
      else if (msg !== 'cancel' && !auto) toast(T('Could not save to Google Drive. Check internet, or choose the file again.', 'गुगल ड्राइभमा सेभ भएन। इन्टरनेट हेर्नुहोस् वा फाइल फेरि छान्नुहोस्।'));
      document.dispatchEvent(new CustomEvent('pkdrive', { detail: { ok: ok, auto: auto, msg: msg } }));
    },
    onHide: function () { try { document.dispatchEvent(new CustomEvent('pkhide')); } catch (e) {} },
    onDriveRead: function (b64, fromG) {
      if (!b64) { toast(T('Could not read the backup from Google Drive. Check internet.', 'गुगल ड्राइभबाट पढ्न सकिएन।')); return; }
      var bin = atob(b64), u = new Uint8Array(bin.length); for (var i = 0; i < bin.length; i++) u[i] = bin.charCodeAt(i);
      bytesText(u).then(function (txt) { PK.restoreText(txt, fromG); }, function () { toast(T('This is not a Pasal Khata backup file', 'यो ब्याकअप फाइल होइन')); });
    }
  };
  window.addEventListener('load', function () { setTimeout(function () { PK.checkUpdate(false); }, 4000); });
  var lastChk = Date.now();
  document.addEventListener('visibilitychange', function () { if (!document.hidden && Date.now() - lastChk > 20 * 60 * 1000) { lastChk = Date.now(); PK.checkUpdate(false); } });
})();
