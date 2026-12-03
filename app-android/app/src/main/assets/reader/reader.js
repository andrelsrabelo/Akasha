/*
 * Motor do leitor de livros (EPUB) dentro do WebView.
 * - Paginação por colunas CSS (1 ou 2), ou rolagem vertical contínua.
 * - Tipografia/tema aplicados por CSS sem recarregar o capítulo.
 * - Posições = deslocamento em caracteres do texto do <body> (igual a Range.toString()).
 * - Destaques (<mark>), busca, seleção, toques e gestos; eventos vão para Android.post().
 */
(function () {
  'use strict';
  var cfg = window.__RCFG || {};
  var S = cfg.settings || {};
  var W = 0, H = 0, page = 0, pages = 1, ready = false, lastOffset = 0;
  var styleEl = null, reportTimer = null, justSwiped = false;
  // Âncora fixa durante ajustes ao vivo (pinça/sliders): todo reflow volta para o mesmo trecho,
  // sem "andar" a cada passo. Liberada quando a pessoa volta a interagir com a página.
  var liveAnchor = null, pendingPreview = null, pinch = null;
  function anchor() { return liveAnchor != null ? liveAnchor : lastOffset; }
  function endLive() { liveAnchor = null; }
  var R = (window.R = {});
  var IMP = ' !important';
  var COLORS = {
    yellow: 'rgba(255,204,0,.42)', green: 'rgba(76,217,100,.38)', blue: 'rgba(64,156,255,.36)',
    pink: 'rgba(255,64,129,.34)', purple: 'rgba(175,82,222,.36)'
  };

  function post(type, data) {
    try { window.Android.post(type, JSON.stringify(data || {})); } catch (e) { /* sem ponte */ }
  }
  function se() { return document.scrollingElement || document.documentElement; }
  function paged() { return !S.scroll; }
  function cols() { return paged() ? (S.columns || 1) : 1; }

  // ------------------------------------------------------------------ Estilo

  function css() {
    var r = [], mh = S.marginH || 0, mv = S.marginV || 0;
    if (S.fontFaces) r.push(S.fontFaces);
    r.push(':root{color-scheme:' + (S.dark ? 'dark' : 'light') + ';-webkit-text-size-adjust:100%' + IMP +
      ';font-size:var(--r-fs,' + (S.fontSize || 100) + '%)' + IMP + ';background:' + S.bg + IMP + ';color:' + S.fg + IMP + '}');
    r.push('body{background:transparent' + IMP + ';color:' + S.fg + IMP + ';margin:0' + IMP + ';max-width:none' + IMP +
      ';-webkit-hyphens:' + (S.hyphens ? 'auto' : 'manual') + ';hyphens:' + (S.hyphens ? 'auto' : 'manual') + '}');
    r.push('body *{color:inherit' + IMP + ';background-color:transparent' + IMP + '}');
    r.push('body a, body a *{color:' + S.link + IMP + '}');
    if (S.font) r.push('body, body *:not(code):not(pre):not(kbd):not(samp):not(tt){font-family:' + S.font + IMP + '}');
    if (S.weight) r.push('body, body p, body li, body div, body blockquote, body dd{font-weight:' + S.weight + IMP + '}');
    if (S.lineHeight) r.push('body, body p, body li, body div, body blockquote, body dd, body span{line-height:' + S.lineHeight + IMP + '}');
    if (S.paraSpacing >= 0) r.push('body p{margin-top:0' + IMP + ';margin-bottom:' + S.paraSpacing + 'em' + IMP + '}');
    if (S.wordSpacing) r.push('body, body *{word-spacing:' + S.wordSpacing + 'em' + IMP + '}');
    if (S.letterSpacing) r.push('body, body *{letter-spacing:' + S.letterSpacing + 'em' + IMP + '}');
    if (S.align && S.align !== 'publisher') {
      r.push('body p, body li, body blockquote, body dd{text-align:' + S.align + IMP + '}');
    }
    r.push('img, svg, video{max-width:100%' + IMP + ';height:auto;object-fit:contain;break-inside:avoid}');
    if (paged()) {
      // Colunas do tamanho exato da tela: página n começa em n*W. Margens laterais no body (valem em cada coluna).
      // Altura em px medida (var --r-h): no WebView do Android "100vh" pode valer só uma linha.
      r.push('html{height:var(--r-h,100vh)' + IMP + ';width:100vw' + IMP + ';margin:0' + IMP + ';padding:' + mv + 'px 0' + IMP +
        ';box-sizing:border-box' + IMP + ';column-count:' + cols() + IMP + ';column-gap:0' + IMP +
        ';column-fill:auto' + IMP + ';overflow:hidden' + IMP + '}');
      r.push('body{padding:0 ' + mh + 'px' + IMP + ';box-sizing:border-box' + IMP + ';overflow:visible' + IMP + ';height:auto' + IMP + '}');
      r.push('img, svg, video{max-height:calc(var(--r-h,100vh) - ' + (2 * mv + 6) + 'px)' + IMP + '}');
      r.push('.r-nav{display:none' + IMP + '}');
    } else {
      r.push('html{height:auto' + IMP + ';width:auto' + IMP + ';margin:0' + IMP + ';padding:0' + IMP +
        ';column-count:auto' + IMP + ';overflow-x:hidden' + IMP + ';overflow-y:auto' + IMP + '}');
      r.push('body{padding:' + mv + 'px ' + mh + 'px' + IMP + ';box-sizing:border-box' + IMP + '}');
    }
    for (var k in COLORS) r.push('body mark.r-hl-' + k + '{background-color:' + COLORS[k] + IMP + '}');
    r.push('body mark.r-hl{color:inherit' + IMP + ';border-radius:2px;padding:0' + IMP + '}');
    r.push('body mark.r-note{border-bottom:2px dotted ' + S.fg + IMP + '}');
    r.push('body mark.r-search{background-color:rgba(255,149,0,.6)' + IMP + ';color:inherit' + IMP + '}');
    r.push('::selection{background:' + (S.dark ? 'rgba(120,160,255,.45)' : 'rgba(40,100,255,.28)') + '}');
    return r.join('\n');
  }

  function applyStyle() {
    if (!styleEl) {
      styleEl = document.createElement('style');
      styleEl.id = 'r-style';
      (document.head || document.documentElement).appendChild(styleEl);
    }
    // Tamanho em variável: a pinça muda só ela, sem regerar a folha de estilo.
    document.documentElement.style.setProperty('--r-fs', (S.fontSize || 100) + '%');
    styleEl.textContent = css();
  }

  // Botões "capítulo anterior/próximo" no modo rolagem (rótulos em ::before, fora do textContent).
  function addChapterNav() {
    if (document.getElementById('r-nav-next') || !document.body) return;
    var make = function (id, dir, label) {
      var d = document.createElement('div');
      d.id = id; d.className = 'r-nav'; d.setAttribute('data-dir', dir); d.setAttribute('data-label', label);
      return d;
    };
    if (cfg.hasPrev) document.body.insertBefore(make('r-nav-prev', '-1', '← Capítulo anterior'), document.body.firstChild);
    if (cfg.hasNext) document.body.appendChild(make('r-nav-next', '1', 'Continue deslizando para o próximo capítulo ↓'));
  }

  // ------------------------------------------------------------------ Layout e navegação

  /** Altura real da área visível (o app também informa via cfg.viewHeight). */
  function viewportHeight() {
    var h = window.innerHeight || 0;
    if (h < 200 && cfg.viewHeight) h = cfg.viewHeight;
    if (h < 200) h = Math.max(h, window.screen ? window.screen.height : 0);
    return h;
  }

  function layout() {
    var de = document.documentElement;
    var vh = viewportHeight();
    de.style.setProperty('--r-h', vh + 'px');
    W = de.clientWidth || window.innerWidth; H = vh;
    var fill = document.getElementById('r-fill');
    if (fill) fill.parentNode.removeChild(fill);
    if (paged()) {
      pages = Math.max(1, Math.round(se().scrollWidth / W));
      // 2 colunas com nº ímpar de colunas: completa a última página para o scroll alcançá-la.
      if (cols() === 2 && Math.round(se().scrollWidth / (W / 2)) % 2 === 1 && document.body) {
        fill = document.createElement('div');
        fill.id = 'r-fill';
        fill.setAttribute('style', 'break-before:column;height:1px;');
        document.body.appendChild(fill);
        pages = Math.max(1, Math.round(se().scrollWidth / W));
      }
      page = Math.min(page, pages - 1);
      se().scrollLeft = page * W;
    } else {
      pages = Math.max(1, Math.ceil(se().scrollHeight / H));
    }
  }

  function goPage(p, animate) {
    page = Math.max(0, Math.min(pages - 1, p));
    var x = page * W;
    if (animate && S.animations) window.scrollTo({ left: x, top: 0, behavior: 'smooth' });
    else se().scrollLeft = x;
    report(animate && S.animations ? 380 : 30);
  }

  R.turn = function (dir) {
    if (!ready) return;
    endLive();
    if (paged()) {
      if (page + dir < 0) { post('edge', { dir: -1 }); return; }
      if (page + dir >= pages) { post('edge', { dir: 1 }); return; }
      goPage(page + dir, true);
    } else {
      var y = se().scrollTop, max = se().scrollHeight - H;
      if (dir > 0 && y >= max - 4) { post('edge', { dir: 1 }); return; }
      if (dir < 0 && y <= 4) { post('edge', { dir: -1 }); return; }
      window.scrollBy({ top: dir * Math.max(80, H - 2 * (S.marginV || 0) - 24), behavior: S.animations ? 'smooth' : 'auto' });
    }
  };

  function textOffset(node, off) {
    try {
      var r = document.createRange();
      r.setStart(document.body, 0);
      r.setEnd(node, off);
      return r.toString().length;
    } catch (e) { return 0; }
  }

  function totalLen() { return document.body ? document.body.textContent.length : 0; }

  function caretOffset(x, y) {
    var r = document.caretRangeFromPoint ? document.caretRangeFromPoint(x, y) : null;
    if (!r || !r.startContainer || r.startContainer.nodeType !== 3) return -1;
    return textOffset(r.startContainer, r.startOffset);
  }

  function firstVisibleOffset() {
    var mh = S.marginH || 0, mv = S.marginV || 0, xs = [mh + 6, W * 0.3, W * 0.5];
    for (var y = mv + 6; y < H - mv; y += 14) {
      for (var i = 0; i < xs.length; i++) { var o = caretOffset(xs[i], y); if (o >= 0) return o; }
    }
    return Math.round((paged() ? page / pages : se().scrollTop / Math.max(1, se().scrollHeight)) * totalLen());
  }

  function lastVisibleOffset() {
    var mh = S.marginH || 0, mv = S.marginV || 0, xs = [W - mh - 6, W * 0.7, W * 0.5];
    for (var y = H - mv - 6; y > mv; y -= 14) {
      for (var i = 0; i < xs.length; i++) { var o = caretOffset(xs[i], y); if (o >= 0) return o; }
    }
    return Math.round((paged() ? (page + 1) / pages : (se().scrollTop + H) / Math.max(1, se().scrollHeight)) * totalLen());
  }

  function report(delay) {
    clearTimeout(reportTimer);
    reportTimer = setTimeout(doReport, delay == null ? 200 : delay);
  }

  function doReport() {
    if (!ready) return;
    if (!paged()) {
      pages = Math.max(1, Math.ceil(se().scrollHeight / H));
      var max = Math.max(1, se().scrollHeight - H);
      page = Math.min(pages - 1, Math.round(se().scrollTop / max * (pages - 1)));
    }
    lastOffset = firstVisibleOffset();
    var total = totalLen(), end = lastVisibleOffset();
    // Ponto vazio (fim de capítulo) pode "grudar" num texto anterior: limita ao intervalo plausível.
    if (end < lastOffset) end = (paged() && page >= pages - 1) ? total : lastOffset;
    post('pos', { page: page, pages: pages, offset: lastOffset, end: end, total: total });
  }

  /** Range entre dois deslocamentos de texto. */
  function rangeAt(start, end) {
    if (!document.body) return null;
    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT | 8), n, pos = 0, started = false, last = null;
    var r = document.createRange();
    while ((n = w.nextNode())) {
      var len = n.nodeValue.length;
      last = n;
      if (!started && start <= pos + len) { r.setStart(n, Math.max(0, Math.min(len, start - pos))); started = true; }
      if (started && end <= pos + len) { r.setEnd(n, Math.max(0, Math.min(len, end - pos))); return r; }
      pos += len;
    }
    if (started && last) { r.setEnd(last, last.nodeValue.length); return r; }
    return null;
  }

  function rectAt(off) {
    var spans = [1, 24, 120, 600];
    for (var i = 0; i < spans.length; i++) {
      var r = rangeAt(off, off + spans[i]);
      if (!r) return null;
      var rects = r.getClientRects();
      for (var j = 0; j < rects.length; j++) if (rects[j].width > 0 || rects[j].height > 0) return rects[j];
    }
    return null;
  }

  function goToRect(rc) {
    if (!rc) { if (paged()) goPage(0, false); return; }
    if (paged()) goPage(Math.floor((rc.left + se().scrollLeft + 1) / W), false);
    else { se().scrollTop = Math.max(0, rc.top + se().scrollTop - (S.marginV || 0) - 8); report(30); }
  }

  function goToOffset(off) { goToRect(rectAt(Math.max(0, off || 0))); }

  function goToAnchor(id) {
    var el = id ? document.getElementById(id) : null;
    if (!el) { if (paged()) goPage(0, false); return; }
    var rc = el.getBoundingClientRect();
    if (rc.width === 0 && rc.height === 0 && el.firstChild && el.nextElementSibling) rc = el.nextElementSibling.getBoundingClientRect();
    goToRect(rc);
  }

  function goToEnd() {
    if (paged()) goPage(pages - 1, false);
    else { se().scrollTop = se().scrollHeight; report(30); }
  }

  R.goToOffset = function (off) { endLive(); goToOffset(off); };
  R.goToAnchor = function (id) { endLive(); goToAnchor(id); };

  // ------------------------------------------------------------------ Destaques

  function unwrap(selector) {
    var ms = document.querySelectorAll(selector);
    for (var i = 0; i < ms.length; i++) {
      var m = ms[i], p = m.parentNode;
      while (m.firstChild) p.insertBefore(m.firstChild, m);
      p.removeChild(m);
      p.normalize();
    }
  }

  function wrap(start, end, cls, id, title) {
    if (!document.body || end <= start) return;
    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT), list = [], n;
    while ((n = w.nextNode())) list.push(n);
    var pos = 0;
    for (var i = 0; i < list.length; i++) {
      var t = list[i], len = t.nodeValue.length, s = Math.max(start, pos), e = Math.min(end, pos + len);
      if (s < e && t.parentNode && t.parentNode.namespaceURI !== 'http://www.w3.org/2000/svg' &&
          /\S/.test(t.nodeValue.substring(s - pos, e - pos))) {
        var node = t;
        if (e - pos < len) node.splitText(e - pos);
        if (s - pos > 0) node = node.splitText(s - pos);
        var m = document.createElement('mark');
        m.className = cls;
        m.setAttribute('data-id', id);
        if (title) m.setAttribute('title', title);
        node.parentNode.insertBefore(m, node);
        m.appendChild(node);
      }
      pos += len;
      if (pos >= end) break;
    }
  }

  /** [{id,start,end,color,note}] do capítulo atual. */
  R.setHighlights = function (list) {
    unwrap('mark.r-hl');
    (list || []).forEach(function (h) {
      wrap(h.start, h.end, 'r-hl r-hl-' + (h.color || 'yellow') + (h.note ? ' r-note' : ''), h.id, h.note || '');
    });
  };

  // ------------------------------------------------------------------ Seleção e busca

  R.selection = function () {
    var s = window.getSelection();
    if (!s || s.rangeCount === 0 || s.isCollapsed) return null;
    var r = s.getRangeAt(0);
    var st = textOffset(r.startContainer, r.startOffset), en = textOffset(r.endContainer, r.endOffset);
    // Parágrafo ao redor do trecho (~250 caracteres antes e depois) para a IA entender o sentido.
    var all = document.body ? document.body.textContent : '';
    var ctx = all.substring(Math.max(0, st - 250), Math.min(all.length, en + 250)).replace(/\s+/g, ' ').trim();
    return { text: s.toString(), start: st, end: en, context: ctx };
  };

  R.clearSelection = function () { var s = window.getSelection(); if (s) s.removeAllRanges(); };

  function fold(str) {
    var o = '';
    for (var i = 0; i < str.length; i++) {
      var c = str[i];
      if (c.charCodeAt(0) >= 128) c = c.normalize('NFD')[0];
      o += c.toLowerCase()[0];
    }
    return o;
  }

  /** Realça a n-ésima ocorrência (sem acento/maiúsculas) e vai até ela. */
  R.find = function (q, occurrence) {
    unwrap('mark.r-search');
    if (!document.body || !q) return false;
    var text = fold(document.body.textContent), fq = fold(q), at = -1, from = 0;
    for (var k = 0; k <= (occurrence || 0); k++) {
      var j = text.indexOf(fq, from);
      if (j < 0) break;
      at = j; from = j + fq.length;
    }
    if (at < 0) return false;
    wrap(at, at + fq.length, 'r-search', 'search');
    goToOffset(at);
    return true;
  };

  R.clearSearch = function () { unwrap('mark.r-search'); };

  // ------------------------------------------------------------------ Configuração

  R.apply = function (settings, hasPrev, hasNext) {
    var off = anchor();
    S = settings;
    pendingPreview = null;
    cfg.hasPrev = hasPrev; cfg.hasNext = hasNext;
    applyStyle();
    if (!paged()) addChapterNav();
    waitAssets(function () { layout(); goToOffset(off); });
  };

  /**
   * Prévia ao vivo (painel de ajustes, inclusive enquanto arrasta um slider): aplica no próximo
   * frame, juntando as chamadas do mesmo frame, e volta sempre para a mesma âncora. Não espera
   * fontes/imagens (quem troca de fonte passa por R.apply). Nada é gravado aqui.
   */
  R.preview = function (settings) {
    if (!ready) { S = settings; return; }
    if (liveAnchor == null) liveAnchor = lastOffset;
    var first = !pendingPreview;
    pendingPreview = settings;
    if (!first) return;
    requestAnimationFrame(function () {
      if (!pendingPreview) return;
      S = pendingPreview; pendingPreview = null;
      applyStyle();
      if (!paged()) addChapterNav();
      layout();
      goToOffset(anchor());
    });
  };

  function waitAssets(cb) {
    var done = false;
    var fin = function () {
      if (done) return;
      done = true;
      requestAnimationFrame(function () { requestAnimationFrame(cb); });
    };
    setTimeout(fin, 2500);
    var ps = [];
    if (document.fonts && document.fonts.ready) ps.push(document.fonts.ready);
    var imgs = document.images || [];
    for (var i = 0; i < imgs.length; i++) {
      if (!imgs[i].complete) ps.push(new Promise(function (res) { imgs[i].addEventListener('load', res); imgs[i].addEventListener('error', res); }));
    }
    Promise.all(ps).then(fin, fin);
  }

  function restore(t) {
    t = t || {};
    if (t.type === 'end') goToEnd();
    else if (t.type === 'anchor') goToAnchor(t.anchor);
    else if (t.type === 'offset') goToOffset(t.offset);
    else if (paged()) goPage(0, false);
  }

  // ------------------------------------------------------------------ Toques e gestos

  var sx = 0, sy = 0, st = 0, multi = false;
  // Rolagem contínua: no fim (ou início) do capítulo, continuar puxando passa para o próximo (ou anterior).
  var pullEdge = 0, pulled = false;
  function scrollMax() { return Math.max(0, se().scrollHeight - (window.innerHeight || H)); }
  document.addEventListener('touchstart', function (e) {
    multi = e.touches.length > 1;
    if (!multi && !pinch) endLive();
    var t = e.touches[0]; sx = t.clientX; sy = t.clientY; st = Date.now();
    pulled = false;
    pullEdge = 0;
    if (!paged() && ready && !multi) {
      if (se().scrollTop >= scrollMax() - 6) pullEdge = 1;
      else if (se().scrollTop <= 4) pullEdge = -1;
    }
  }, { passive: true });

  document.addEventListener('touchmove', function (e) {
    if (paged() || !ready || pulled || multi || !pullEdge) return;
    var dy = e.touches[0].clientY - sy;
    if (pullEdge === 1 && dy < -90 && se().scrollTop >= scrollMax() - 6 && cfg.hasNext) {
      pulled = true; post('edge', { dir: 1 });
    } else if (pullEdge === -1 && dy > 140 && se().scrollTop <= 4 && cfg.hasPrev) {
      pulled = true; post('edge', { dir: -1 });
    }
  }, { passive: true });

  // Pinça (dois dedos) = tamanho da fonte, ao vivo: a cada degrau de 5% o texto é rediagramado
  // (um reflow por frame, via requestAnimationFrame) e volta para a mesma âncora. Se um reflow
  // passar de ~50 ms (capítulo longo/aparelho lento), o resto do gesto vira escala visual do
  // WebView (feita no Kotlin, evento 'pinchScale') com reflow real quando os dedos param ou ao
  // soltar. A preferência só é gravada ao soltar (evento 'fontSize').
  function touchDist(t) { var dx = t[0].clientX - t[1].clientX, dy = t[0].clientY - t[1].clientY; return Math.sqrt(dx * dx + dy * dy); }
  function clampPct(v) { return Math.max(60, Math.min(250, Math.round(v / 5) * 5)); }
  function now() { return window.performance ? performance.now() : Date.now(); }
  function reflowFont(pct) {
    S.fontSize = pct;
    document.documentElement.style.setProperty('--r-fs', pct + '%');
    layout();
    goToOffset(anchor());
  }
  function pinchSettle() {
    if (!pinch) return;
    clearTimeout(pinch.settle);
    if (pinch.shown !== pinch.last) { reflowFont(pinch.last); pinch.shown = pinch.last; }
    if (pinch.scaled) { pinch.scaled = false; post('pinchScale', { scale: 1, x: 0, y: 0 }); }
  }
  function pinchFrame() {
    if (!pinch) return;
    pinch.raf = 0;
    if (pinch.last === pinch.shown) return;
    if (!pinch.heavy) {
      var t0 = now();
      reflowFont(pinch.last);
      pinch.shown = pinch.last;
      if (now() - t0 > 50) pinch.heavy = true;
    } else {
      pinch.scaled = true;
      post('pinchScale', { scale: pinch.last / pinch.shown, x: pinch.mx, y: pinch.my });
      clearTimeout(pinch.settle);
      pinch.settle = setTimeout(pinchSettle, 220);
    }
  }
  document.addEventListener('touchstart', function (e) {
    if (e.touches.length === 2 && ready) {
      var p0 = S.fontSize || 100, d0 = touchDist(e.touches);
      if (liveAnchor == null) liveAnchor = lastOffset;
      pinch = { d0: d0 > 0 ? d0 : 1, p0: p0, last: p0, shown: p0, moved: false, heavy: false, scaled: false, raf: 0, settle: 0, mx: 0, my: 0 };
    }
  }, { passive: true });
  document.addEventListener('touchmove', function (e) {
    if (!pinch || e.touches.length < 2) return;
    var pct = clampPct(pinch.p0 * touchDist(e.touches) / pinch.d0);
    pinch.mx = (e.touches[0].clientX + e.touches[1].clientX) / 2;
    pinch.my = (e.touches[0].clientY + e.touches[1].clientY) / 2;
    if (pct !== pinch.last) {
      pinch.last = pct; pinch.moved = true;
      post('pinch', { percent: pct, phase: 'move' });
      if (!pinch.raf) pinch.raf = requestAnimationFrame(pinchFrame);
    }
  }, { passive: true });
  function pinchEnd(e) {
    if (!pinch || e.touches.length >= 2) return;
    if (pinch.raf) cancelAnimationFrame(pinch.raf);
    pinchSettle();
    var done = pinch; pinch = null;
    post('pinch', { percent: done.last, phase: 'end' });
    if (done.moved && done.last !== done.p0) post('fontSize', { percent: done.last });
  }
  document.addEventListener('touchend', pinchEnd, { passive: true });
  document.addEventListener('touchcancel', pinchEnd, { passive: true });

  document.addEventListener('touchend', function (e) {
    if (!paged() || multi || !ready) return;
    var t = e.changedTouches[0], dx = t.clientX - sx, dy = t.clientY - sy;
    var sel = window.getSelection();
    if (sel && !sel.isCollapsed) return;
    if (Math.abs(dx) > 40 && Math.abs(dx) > Math.abs(dy) * 1.3 && Date.now() - st < 900) {
      justSwiped = true;
      setTimeout(function () { justSwiped = false; }, 400);
      R.turn((dx < 0) !== !!S.rtl ? 1 : -1);
    }
  }, { passive: true });

  document.addEventListener('click', function (e) {
    var target = e.target && e.target.closest ? e.target : null;
    var nav = target ? target.closest('.r-nav') : null;
    if (nav) { post('edge', { dir: parseInt(nav.getAttribute('data-dir'), 10) }); return; }
    var a = target ? target.closest('a') : null;
    if (a && (a.getAttribute('href') || a.getAttribute('xlink:href'))) {
      e.preventDefault();
      var raw = a.getAttribute('href') || a.getAttribute('xlink:href');
      try { post('link', { href: new URL(raw, document.baseURI).href }); } catch (err) { /* link inválido */ }
      return;
    }
    var m = target ? target.closest('mark.r-hl') : null;
    if (m) { post('hl', { id: m.getAttribute('data-id') }); return; }
    if (justSwiped) return;
    var sel = window.getSelection();
    if (sel && !sel.isCollapsed) return;
    var x = e.clientX, zone = x < W * 0.28 ? 'left' : x > W * 0.72 ? 'right' : 'center';
    if (zone !== 'center' && S.tapToTurn) { R.turn((zone === 'right') !== !!S.rtl ? 1 : -1); return; }
    post('tap', { zone: zone });
  }, true);

  window.addEventListener('scroll', function () { if (!paged()) report(250); }, { passive: true });
  window.addEventListener('resize', function () {
    if (!ready) return;
    var off = anchor();
    setTimeout(function () { layout(); goToOffset(off); }, 120);
  });

  // ------------------------------------------------------------------ Início

  function boot() {
    var root = document.documentElement;
    // O container de colunas é sempre LTR; a direção do texto do livro fica no body.
    var dir = root.getAttribute('dir');
    if (dir && document.body && !document.body.getAttribute('dir')) document.body.setAttribute('dir', dir);
    root.setAttribute('dir', 'ltr');
    var style = document.createElement('style');
    style.textContent = '.r-nav{display:block;margin:28px auto;padding:14px 18px;text-align:center;border:1px solid currentColor;' +
      'border-radius:14px;opacity:.75;font:600 15px sans-serif;max-width:320px}.r-nav::before{content:attr(data-label)}' +
      'html:not(.r-ready) body{visibility:hidden}';
    (document.head || root).appendChild(style);
    applyStyle();
    if (!paged()) addChapterNav();
    waitAssets(function () {
      layout();
      R.setHighlights(cfg.highlights || []);
      ready = true;
      var t = cfg.target || {};
      if (t.type === 'search') {
        if (!R.find(t.query, t.occurrence || 0) && paged()) goPage(0, false);
      } else restore(t);
      root.classList.add('r-ready');
      post('ready', { nonce: cfg.nonce });
      report(60);
    });
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
  else boot();
})();
