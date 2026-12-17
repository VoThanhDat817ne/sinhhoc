(function() {
  var initCfg = window.__NONCHECK_INIT__ || { enabled: true, devName: "Noncheck Dev" };

  if (window.__noncheckLoaded) {
    if (window.__noncheckUpdateConfig) {
      window.__noncheckUpdateConfig(initCfg);
    }
    return;
  }
  window.__noncheckLoaded = true;

  var settings = {
    enabled: Boolean(initCfg.enabled),
    devName: String(initCfg.devName || "Noncheck Dev")
  };

  var QUESTION_SELECTORS = [
    '[data-testid="question-container-text"]',
    '[data-cy="question-text"]',
    '#questionText',
    '.question-text-color',
    '[class*="question-text"]',
    '.query-text'
  ];

  var OPTION_SELECTORS = [
    'button.option',
    '.options-container button',
    '.options-container .option',
    '[role="option"]',
    '[data-cy^="option-"]',
    '[data-testid^="option-"]'
  ];

  var lastSignature = "";
  var resultRecordedForSig = "";
  var isSolving = false;
  var debounceTimer = null;
  var hudCollapsed = false;
  var reqCounter = 0;
  var pendingCallbacks = {};

  var tracker = {
    streak: 0,
    maxStreak: 0,
    correct: 0,
    wrong: 0,
    rank: "--",
    progress: "--/--",
    history: []
  };

  function injectStyles() {
    if (document.getElementById("nc-helper-style")) return;
    var style = document.createElement("style");
    style.id = "nc-helper-style";
    style.textContent = `
      .wg-ai-highlight {
        outline: 3px solid #22c55e !important;
        outline-offset: -3px !important;
        box-shadow: 0 0 0 4px rgba(34, 197, 94, 0.35) !important;
        position: relative !important;
      }
      .wg-ai-badge {
        position: absolute;
        top: 6px;
        left: 8px;
        background: #16a34a;
        color: #ffffff;
        font: 700 11px/1 system-ui, -apple-system, sans-serif;
        padding: 4px 8px;
        border-radius: 5px;
        z-index: 9999;
        pointer-events: none;
        letter-spacing: 0.3px;
        box-shadow: 0 2px 6px rgba(0, 0, 0, 0.4);
      }
      #wg-helper-hud {
        position: fixed;
        top: 10px;
        right: 10px;
        z-index: 2147483647;
        width: min(252px, calc(100vw - 20px));
        background: rgba(14, 18, 27, 0.96);
        backdrop-filter: blur(8px);
        color: #e5e7eb;
        border: 1px solid #2a3142;
        border-radius: 12px;
        font: 500 12px/1.4 system-ui, -apple-system, sans-serif;
        box-shadow: 0 10px 28px rgba(0, 0, 0, 0.55);
        user-select: none;
        overflow: hidden;
      }
      #wg-helper-hud.collapsed .wg-body { display: none; }
      #wg-helper-hud .wg-head {
        display: flex;
        align-items: center;
        justify-content: space-between;
        padding: 7px 9px;
        background: #161b26;
        border-bottom: 1px solid #252b38;
        cursor: grab;
        touch-action: none;
      }
      #wg-helper-hud .wg-title-wrap {
        display: flex;
        align-items: center;
        gap: 6px;
        min-width: 0;
      }
      #wg-helper-hud .wg-brand-text {
        display: flex;
        flex-direction: column;
        line-height: 1.15;
        min-width: 0;
      }
      #wg-helper-hud .wg-app-name {
        font-weight: 700;
        font-size: 12px;
        color: #f9fafb;
        display: flex;
        align-items: center;
        gap: 5px;
      }
      #wg-helper-hud .wg-dev-tag {
        font-size: 9.5px;
        color: #38bdf8;
        white-space: nowrap;
        overflow: hidden;
        text-overflow: ellipsis;
        max-width: 112px;
      }
      #wg-helper-hud .wg-dot {
        width: 7px;
        height: 7px;
        border-radius: 50%;
        background: #6b7280;
        flex-shrink: 0;
      }
      #wg-helper-hud .wg-dot.on { background: #22c55e; }
      #wg-helper-hud .wg-head-actions { display: flex; align-items: center; gap: 4px; }
      #wg-helper-hud .wg-body { padding: 9px; }

      #wg-helper-hud .wg-streak-box {
        background: #121620;
        border: 1px solid #262c3a;
        border-radius: 8px;
        padding: 8px 9px;
        margin-bottom: 8px;
      }
      #wg-helper-hud .wg-streak-top {
        display: flex;
        align-items: center;
        justify-content: space-between;
        margin-bottom: 7px;
      }
      #wg-helper-hud .wg-streak-main { display: flex; align-items: center; gap: 7px; }
      #wg-helper-hud .wg-flame {
        width: 22px;
        height: 22px;
        border-radius: 6px;
        background: rgba(249, 115, 22, 0.14);
        border: 1px solid rgba(249, 115, 22, 0.35);
        display: flex;
        align-items: center;
        justify-content: center;
        color: #fb923c;
      }
      #wg-helper-hud .wg-flame.hot {
        background: rgba(249, 115, 22, 0.25);
        border-color: #f97316;
        color: #fdba74;
      }
      #wg-helper-hud .wg-streak-num { font-size: 17px; font-weight: 700; line-height: 1; color: #f9fafb; }
      #wg-helper-hud .wg-streak-label { font-size: 9.5px; color: #9ca3af; text-transform: uppercase; letter-spacing: 0.4px; }
      #wg-helper-hud .wg-streak-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 5px; margin-bottom: 7px; }
      #wg-helper-hud .wg-stat { background: #1b202b; border-radius: 6px; padding: 4px 5px; text-align: center; }
      #wg-helper-hud .wg-stat-val { font-size: 11.5px; font-weight: 700; color: #f3f4f6; }
      #wg-helper-hud .wg-stat-lbl { font-size: 9.5px; color: #8b93a6; }
      #wg-helper-hud .wg-hist-row {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 6px;
        padding-top: 6px;
        border-top: 1px solid #222735;
      }
      #wg-helper-hud .wg-dots { display: flex; gap: 3px; align-items: center; }
      #wg-helper-hud .wg-hdot { width: 7px; height: 7px; border-radius: 50%; background: #2b3140; }
      #wg-helper-hud .wg-hdot.ok { background: #22c55e; }
      #wg-helper-hud .wg-hdot.bad { background: #ef4444; }
      #wg-helper-hud .wg-acc { font-size: 10.5px; font-weight: 600; color: #9ca3af; }

      #wg-helper-hud button {
        background: #1e232e;
        color: #d1d5db;
        border: 1px solid #303645;
        border-radius: 6px;
        padding: 5px 7px;
        font: 600 11px/1 system-ui, -apple-system, sans-serif;
        cursor: pointer;
      }
      #wg-helper-hud .wg-btns { display: flex; gap: 5px; }
      #wg-helper-hud .wg-btns button { flex: 1; padding: 7px 6px; }
      #wg-helper-hud button.nc-primary { background: #172554; border-color: #3b82f6; color: #93c5fd; }
      #wg-helper-hud .wg-mini-btn { padding: 4px 6px; font-size: 10.5px; color: #9ca3af; }
      #wg-helper-hud .wg-status {
        margin-top: 7px;
        padding-top: 6px;
        border-top: 1px solid #232834;
        color: #9ca3af;
        font-size: 11px;
        white-space: nowrap;
        overflow: hidden;
        text-overflow: ellipsis;
      }
      #wg-helper-hud .wg-status.ok { color: #4ade80; }
      #wg-helper-hud .wg-status.err { color: #f87171; }
      #wg-helper-hud .wg-note {
        margin-top: 5px;
        font-size: 11px;
        line-height: 1.35;
        color: #cbd5e1;
        background: #141821;
        border-radius: 6px;
        padding: 6px 8px;
        display: none;
        word-break: break-word;
      }
      #wg-helper-hud .wg-note-model {
        font-size: 10px;
        color: #60a5fa;
        margin-bottom: 2px;
        white-space: nowrap;
        overflow: hidden;
        text-overflow: ellipsis;
      }
    `;
    document.head.appendChild(style);
  }

  function makeDraggable(hud, handle) {
    var dragging = false;
    var startX = 0, startY = 0, startLeft = 0, startTop = 0;

    function beginDrag(clientX, clientY, target, e) {
      if (target && target.closest && target.closest("button")) return;
      dragging = true;
      var rect = hud.getBoundingClientRect();
      startX = clientX;
      startY = clientY;
      startLeft = rect.left;
      startTop = rect.top;
      hud.style.right = "auto";
      hud.style.left = rect.left + "px";
      hud.style.top = rect.top + "px";
      if (e && e.cancelable) e.preventDefault();
    }

    function moveDrag(clientX, clientY, e) {
      if (!dragging) return;
      var maxX = Math.max(6, window.innerWidth - hud.offsetWidth - 6);
      var maxY = Math.max(6, window.innerHeight - hud.offsetHeight - 6);
      hud.style.left = Math.min(Math.max(6, startLeft + (clientX - startX)), maxX) + "px";
      hud.style.top = Math.min(Math.max(6, startTop + (clientY - startY)), maxY) + "px";
      if (e && e.cancelable) e.preventDefault();
    }

    function endDrag() { dragging = false; }

    handle.addEventListener("touchstart", function(e) {
      if (e.touches && e.touches[0]) beginDrag(e.touches[0].clientX, e.touches[0].clientY, e.target, e);
    }, { passive: false });
    window.addEventListener("touchmove", function(e) {
      if (dragging && e.touches && e.touches[0]) moveDrag(e.touches[0].clientX, e.touches[0].clientY, e);
    }, { passive: false });
    window.addEventListener("touchend", endDrag);
    window.addEventListener("touchcancel", endDrag);

    handle.addEventListener("mousedown", function(e) { beginDrag(e.clientX, e.clientY, e.target, e); });
    window.addEventListener("mousemove", function(e) { moveDrag(e.clientX, e.clientY, e); });
    window.addEventListener("mouseup", endDrag);
  }

  function createHud() {
    if (document.getElementById("wg-helper-hud")) return;
    var hud = document.createElement("div");
    hud.id = "wg-helper-hud";
    hud.innerHTML = `
      <div class="wg-head" id="wg-drag-handle">
        <div class="wg-title-wrap">
          <svg width="22" height="22" viewBox="0 0 100 100" style="flex-shrink:0;">
            <defs>
              <linearGradient id="ncHudG" x1="0%" y1="0%" x2="100%" y2="100%">
                <stop offset="0%" stop-color="#38BDF8"/>
                <stop offset="55%" stop-color="#22C55E"/>
                <stop offset="100%" stop-color="#4ADE80"/>
              </linearGradient>
            </defs>
            <rect x="2" y="2" width="96" height="96" rx="22" fill="#0D111A" stroke="#263247" stroke-width="4"/>
            <polygon points="24,27 35,22 35,77 24,77" fill="url(#ncHudG)"/>
            <polygon points="35,22 44,22 66,68 66,77 57,77 35,32" fill="url(#ncHudG)"/>
            <polygon points="65,30 76,21 76,77 65,77" fill="url(#ncHudG)"/>
          </svg>
          <div class="wg-brand-text">
            <div class="wg-app-name">
              <span class="wg-dot" id="wg-dot"></span>
              <span>Noncheck</span>
            </div>
            <div class="wg-dev-tag" id="wg-dev-tag"></div>
          </div>
        </div>
        <div class="wg-head-actions">
          <button id="wg-btn-toggle" class="wg-mini-btn">Bật</button>
          <button id="wg-btn-collapse" class="wg-mini-btn">—</button>
        </div>
      </div>

      <div class="wg-body">
        <div class="wg-streak-box">
          <div class="wg-streak-top">
            <div class="wg-streak-main">
              <div class="wg-flame" id="wg-flame">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="currentColor">
                  <path d="M12.7 2.2c.2 2.4-.9 4.2-2.2 5.7-1.2 1.3-2.5 2.7-2.5 4.9 0 2.3 1.8 4.2 4 4.2s4-1.9 4-4.2c0-1.1-.4-2.1-1-2.9.9.3 2.5 1.5 2.5 4.2 0 3.7-2.9 6.7-6.5 6.7S4.5 17.8 4.5 14c0-3.3 2.1-5.8 4-7.8 1.5-1.6 3.1-3.1 4.2-4z"/>
                </svg>
              </div>
              <div>
                <div class="wg-streak-num" id="wg-streak-val">0</div>
                <div class="wg-streak-label">Soi Streak</div>
              </div>
            </div>
            <button id="wg-btn-reset-streak" class="wg-mini-btn">Reset</button>
          </div>

          <div class="wg-streak-grid">
            <div class="wg-stat">
              <div class="wg-stat-val" id="wg-max-val">0</div>
              <div class="wg-stat-lbl">Max</div>
            </div>
            <div class="wg-stat">
              <div class="wg-stat-val" id="wg-rank-val">--</div>
              <div class="wg-stat-lbl">Hạng</div>
            </div>
            <div class="wg-stat">
              <div class="wg-stat-val" id="wg-prog-val">--/--</div>
              <div class="wg-stat-lbl">Câu</div>
            </div>
          </div>

          <div class="wg-hist-row">
            <div class="wg-dots" id="wg-hist-dots"></div>
            <div class="wg-acc" id="wg-acc-val">0Đ / 0S</div>
          </div>
        </div>

        <div class="wg-btns">
          <button id="wg-btn-rescan" class="nc-primary">Quét lại</button>
          <button id="wg-btn-settings">Cài đặt</button>
        </div>
        <div class="wg-status" id="wg-status">Đang chờ câu hỏi...</div>
        <div class="wg-note" id="wg-note">
          <div class="wg-note-model" id="wg-note-model"></div>
          <div id="wg-note-text"></div>
        </div>
      </div>
    `;
    document.body.appendChild(hud);
    makeDraggable(hud, hud.querySelector("#wg-drag-handle"));

    hud.querySelector("#wg-btn-toggle").addEventListener("click", function() {
      settings.enabled = !settings.enabled;
      if (window.NoncheckAndroid && window.NoncheckAndroid.toggleEnabled) {
        window.NoncheckAndroid.toggleEnabled(settings.enabled);
      }
      applyEnabledState();
    });

    hud.querySelector("#wg-btn-collapse").addEventListener("click", function() {
      hudCollapsed = !hudCollapsed;
      hud.classList.toggle("collapsed", hudCollapsed);
      hud.querySelector("#wg-btn-collapse").textContent = hudCollapsed ? "+" : "—";
    });

    hud.querySelector("#wg-btn-rescan").addEventListener("click", function() {
      lastSignature = "";
      isSolving = false;
      scanAndSolve();
    });

    hud.querySelector("#wg-btn-settings").addEventListener("click", function() {
      if (window.NoncheckAndroid && window.NoncheckAndroid.openSettings) {
        window.NoncheckAndroid.openSettings();
      }
    });

    hud.querySelector("#wg-btn-reset-streak").addEventListener("click", function() {
      tracker.streak = 0;
      tracker.maxStreak = 0;
      tracker.correct = 0;
      tracker.wrong = 0;
      tracker.history = [];
      resultRecordedForSig = "";
      renderStreakHud();
    });

    renderHudState();
    renderStreakHud();
  }

  function renderHudState() {
    var dot = document.getElementById("wg-dot");
    var btnToggle = document.getElementById("wg-btn-toggle");
    var devTag = document.getElementById("wg-dev-tag");
    if (!dot || !btnToggle) return;
    dot.classList.toggle("on", settings.enabled);
    btnToggle.textContent = settings.enabled ? "Bật" : "Tắt";
    if (devTag) devTag.textContent = "Dev: " + (settings.devName || "Noncheck Dev");
  }

  function renderStreakHud() {
    var streakEl = document.getElementById("wg-streak-val");
    var flameEl = document.getElementById("wg-flame");
    var maxEl = document.getElementById("wg-max-val");
    var rankEl = document.getElementById("wg-rank-val");
    var progEl = document.getElementById("wg-prog-val");
    var accEl = document.getElementById("wg-acc-val");
    var dotsEl = document.getElementById("wg-hist-dots");
    if (!streakEl) return;

    streakEl.textContent = String(tracker.streak);
    flameEl.classList.toggle("hot", tracker.streak >= 3);
    maxEl.textContent = String(tracker.maxStreak);
    rankEl.textContent = tracker.rank;
    progEl.textContent = tracker.progress;

    var total = tracker.correct + tracker.wrong;
    var pct = total > 0 ? Math.round((tracker.correct / total) * 100) : 0;
    accEl.textContent =
      total > 0 ? tracker.correct + "Đ/" + tracker.wrong + "S (" + pct + "%)" : "0Đ / 0S";

    dotsEl.innerHTML = "";
    var slots = 10;
    var recent = tracker.history.slice(-slots);
    for (var i = 0; i < slots; i++) {
      var d = document.createElement("span");
      d.className = "wg-hdot";
      if (i < recent.length) d.classList.add(recent[i] ? "ok" : "bad");
      dotsEl.appendChild(d);
    }
  }

  function setStatus(text, type) {
    var el = document.getElementById("wg-status");
    if (!el) return;
    el.textContent = text;
    el.className = "wg-status" + (type ? " " + type : "");
  }

  function setNote(modelLabel, reasonText) {
    var box = document.getElementById("wg-note");
    var mEl = document.getElementById("wg-note-model");
    var tEl = document.getElementById("wg-note-text");
    if (!box || !mEl || !tEl) return;
    if (!modelLabel && !reasonText) {
      box.style.display = "none";
      return;
    }
    mEl.textContent = modelLabel || "";
    tEl.textContent = reasonText || "";
    box.style.display = "block";
  }

  function isInsideHud(el) {
    var hud = document.getElementById("wg-helper-hud");
    return Boolean(hud && (el === hud || hud.contains(el)));
  }

  function isVisible(el) {
    if (!el || isInsideHud(el)) return false;
    var rect = el.getBoundingClientRect();
    var style = window.getComputedStyle(el);
    return (
      rect.width > 10 &&
      rect.height > 10 &&
      style.display !== "none" &&
      style.visibility !== "hidden" &&
      style.opacity !== "0"
    );
  }

  function extractOptionText(optionEl) {
    if (!optionEl) return "";
    var optRect = optionEl.getBoundingClientRect();
    var marked = [];
    var idx = 0;

    optionEl.querySelectorAll("*").forEach(function(child) {
      var t = (child.textContent || "").trim();
      if (!/^[1-6]$/.test(t)) return;
      var r = child.getBoundingClientRect();
      var isCornerSmall =
        r.width > 0 && r.width <= 44 && r.height <= 44 &&
        r.right >= optRect.right - 28 && r.top <= optRect.top + 28;
      if (isCornerSmall) {
        child.setAttribute("data-wg-shortcut", String(idx++));
        marked.push(child);
      }
    });

    var clone = optionEl.cloneNode(true);
    marked.forEach(function(node) { node.removeAttribute("data-wg-shortcut"); });
    clone.querySelectorAll("[data-wg-shortcut], script, style, .katex-mathml, .wg-ai-badge, [class*='shortcut'], .sr-only")
      .forEach(function(n) { n.remove(); });
    return (clone.textContent || "").replace(/\s+/g, " ").trim();
  }

  function extractCleanText(el) {
    if (!el) return "";
    var clone = el.cloneNode(true);
    clone.querySelectorAll("script, style, .katex-mathml, .wg-ai-badge, .sr-only")
      .forEach(function(n) { n.remove(); });
    return (clone.textContent || "").replace(/\s+/g, " ").trim();
  }

  function findOptions() {
    for (var s = 0; s < OPTION_SELECTORS.length; s++) {
      var found = Array.from(document.querySelectorAll(OPTION_SELECTORS[s])).filter(isVisible);
      var roots = found.filter(function(el) {
        return !found.some(function(other) { return other !== el && other.contains(el); });
      });
      if (roots.length >= 2 && roots.length <= 6) {
        var texts = roots.map(extractOptionText);
        if (texts.filter(function(t) { return t.length > 0; }).length >= 2) return roots;
      }
    }

    var candidates = Array.from(document.querySelectorAll('button, [role="button"], [tabindex="0"]'))
      .filter(function(el) {
        if (!isVisible(el)) return false;
        var r = el.getBoundingClientRect();
        return r.top > window.innerHeight * 0.25 && r.bottom < window.innerHeight - 20 && r.width >= 75 && r.height >= 44;
      });

    var groups = new Map();
    candidates.forEach(function(el) {
      var parent = el.parentElement;
      if (!parent) return;
      if (!groups.has(parent)) groups.set(parent, []);
      groups.get(parent).push(el);
    });

    var result = [];
    groups.forEach(function(items) {
      if (result.length) return;
      if (items.length >= 2 && items.length <= 6) {
        var texts = items.map(extractOptionText);
        if (texts.filter(function(t) { return t.length > 0; }).length >= 2) result = items;
      }
    });
    return result;
  }

  function findQuestionImage(optionTop) {
    var found = [];
    document.querySelectorAll("img").forEach(function(img) {
      if (!isVisible(img)) return;
      var src = img.currentSrc || img.src;
      if (!src || src.startsWith("data:image/svg")) return;
      var r = img.getBoundingClientRect();
      if (r.top >= 35 && r.bottom <= optionTop + 30 && r.width >= 55 && r.height >= 45) {
        found.push({ url: src, area: r.width * r.height });
      }
    });

    document.querySelectorAll("div, figure, section").forEach(function(el) {
      if (!isVisible(el)) return;
      var r = el.getBoundingClientRect();
      if (r.top < 35 || r.bottom > optionTop + 30 || r.width < 55 || r.height < 45) return;
      if (r.width > window.innerWidth * 0.9 && r.height > window.innerHeight * 0.65) return;
      var bg = window.getComputedStyle(el).backgroundImage;
      if (!bg || bg === "none") return;
      var match = bg.match(/url\(["']?(https?:\/\/[^"')]+|data:image\/[^"')]+)["']?\)/i);
      if (match && match[1]) found.push({ url: match[1], area: r.width * r.height });
    });

    if (!found.length) return "";
    found.sort(function(a, b) { return b.area - a.area; });
    return found[0].url;
  }

  function getQuestionAndOptions() {
    var optionEls = findOptions();
    if (optionEls.length < 2) return null;

    var optionTop = Math.min.apply(null, optionEls.map(function(el) {
      return el.getBoundingClientRect().top;
    }));

    var questionText = "";
    for (var i = 0; i < QUESTION_SELECTORS.length; i++) {
      var el = document.querySelector(QUESTION_SELECTORS[i]);
      if (el && isVisible(el)) {
        var text = extractCleanText(el);
        if (text.length >= 2) { questionText = text; break; }
      }
    }

    if (!questionText) {
      var textBlocks = Array.from(document.querySelectorAll("p, div, span, h1, h2, h3"))
        .filter(function(el) {
          if (!isVisible(el)) return false;
          if (optionEls.some(function(o) { return o.contains(el) || el.contains(o); })) return false;
          var r = el.getBoundingClientRect();
          if (r.top < 40 || r.bottom > optionTop + 10 || r.width < 120) return false;
          var t = extractCleanText(el);
          return t.length >= 10 && !/^\d+\s*\/\s*\d+$/.test(t);
        })
        .sort(function(a, b) { return extractCleanText(b).length - extractCleanText(a).length; });
      if (textBlocks.length) questionText = extractCleanText(textBlocks[0]);
    }

    var imageUrl = findQuestionImage(optionTop);
    if (!questionText && !imageUrl) return null;

    return {
      question: questionText || "(Quan sát hình ảnh đính kèm)",
      imageUrl: imageUrl,
      elements: optionEls,
      options: optionEls.map(function(el) { return extractOptionText(el) || "(Hình ảnh / trống)"; })
    };
  }

  function syncStreakFromPage() {
    var vh = window.innerHeight;
    var vw = window.innerWidth;
    var changed = false;

    var candidates = document.querySelectorAll("span, div, p, button");
    var foundRank = null, foundStreak = null, foundProg = null, detectedResult = null;

    for (var i = 0; i < candidates.length; i++) {
      var el = candidates[i];
      if (el.children.length > 2 || !isVisible(el)) continue;
      var text = (el.textContent || "").replace(/\s+/g, " ").trim();
      if (!text || text.length > 30) continue;
      var r = el.getBoundingClientRect();

      if (r.top < 75 && r.left < vw * 0.55) {
        if (!foundRank && /^\d+(st|nd|rd|th)$/i.test(text)) foundRank = text;
        else if (foundStreak === null && /^\d{1,3}$/.test(text) && r.left > 35) foundStreak = parseInt(text, 10);
      }
      if (!foundProg && r.top >= 35 && r.top < vh * 0.35 && /^\d+\s*\/\s*\d+$/.test(text)) {
        foundProg = text.replace(/\s+/g, "");
      }
      if (detectedResult === null && r.top > vh * 0.68) {
        if (/^(✓\s*)?(câu đúng|chính xác|correct)$/i.test(text)) detectedResult = true;
        else if (/^(✕|×|x)?\s*(sai|không đúng|incorrect|wrong)$/i.test(text)) detectedResult = false;
      }
    }

    if (foundRank && foundRank !== tracker.rank) { tracker.rank = foundRank; changed = true; }
    if (foundProg && foundProg !== tracker.progress) { tracker.progress = foundProg; changed = true; }
    if (foundStreak !== null && foundStreak !== tracker.streak) {
      tracker.streak = foundStreak;
      if (tracker.streak > tracker.maxStreak) tracker.maxStreak = tracker.streak;
      changed = true;
    }

    if (detectedResult !== null && lastSignature && resultRecordedForSig !== lastSignature) {
      resultRecordedForSig = lastSignature;
      if (detectedResult) {
        tracker.correct += 1;
        if (foundStreak === null) tracker.streak += 1;
        if (tracker.streak > tracker.maxStreak) tracker.maxStreak = tracker.streak;
      } else {
        tracker.wrong += 1;
        if (foundStreak === null) tracker.streak = 0;
      }
      tracker.history.push(detectedResult);
      if (tracker.history.length > 20) tracker.history.shift();
      changed = true;
    }

    if (changed) renderStreakHud();
  }

  function clearHighlights() {
    document.querySelectorAll(".wg-ai-highlight").forEach(function(el) { el.classList.remove("wg-ai-highlight"); });
    document.querySelectorAll(".wg-ai-badge").forEach(function(el) { el.remove(); });
  }

  function highlightOption(el, letter) {
    clearHighlights();
    el.classList.add("wg-ai-highlight");
    var badge = document.createElement("span");
    badge.className = "wg-ai-badge";
    badge.textContent = "ĐÁP ÁN " + letter;
    el.appendChild(badge);
  }

  function scanAndSolve() {
    syncStreakFromPage();
    if (!settings.enabled || isSolving) return;

    var data = getQuestionAndOptions();
    if (!data) {
      setStatus("Đang chờ câu hỏi...");
      return;
    }

    var signature = data.question + "|||" + (data.imageUrl || "") + "|||" + data.options.join("||");
    if (signature === lastSignature) return;

    lastSignature = signature;
    isSolving = true;
    clearHighlights();
    setStatus(data.imageUrl ? "Đang đọc ảnh + câu hỏi..." : "Đang suy luận câu hỏi...");

    var reqId = "req_" + (++reqCounter) + "_" + Date.now();
    pendingCallbacks[reqId] = function(res) {
      isSolving = false;

      if (!res || res.error) {
        setStatus((res && res.error) || "Không nhận được phản hồi AI.", "err");
        return;
      }

      var current = getQuestionAndOptions();
      if (!current) return;
      var currentSig = current.question + "|||" + (current.imageUrl || "") + "|||" + current.options.join("||");
      if (currentSig !== signature) {
        lastSignature = "";
        scanAndSolve();
        return;
      }

      var targetEl = current.elements[res.index];
      if (!targetEl) {
        setStatus("Không tìm thấy ô đáp án.", "err");
        return;
      }

      var shortModel = (res.usedModel || "").split("/").pop();
      var tag = res.usedImage ? " [Ảnh]" : " [Chữ]";
      setNote(shortModel + tag, res.reason || ("Chọn " + res.letter));

      // CHỈ GỢI Ý - KHÔNG TỰ ĐỘNG CLICK
      highlightOption(targetEl, res.letter);
      setStatus("Gợi ý đáp án: " + res.letter, "ok");
    };

    if (window.NoncheckAndroid && window.NoncheckAndroid.solveQuestion) {
      window.NoncheckAndroid.solveQuestion(
        reqId,
        data.question,
        data.imageUrl || "",
        JSON.stringify(data.options)
      );
    } else {
      isSolving = false;
      setStatus("Không tìm thấy cầu nối Android.", "err");
    }
  }

  function scheduleScan() {
    if (debounceTimer) clearTimeout(debounceTimer);
    debounceTimer = setTimeout(scanAndSolve, 400);
  }

  function applyEnabledState() {
    renderHudState();
    if (!settings.enabled) {
      clearHighlights();
      setStatus("Đang tắt");
    } else {
      lastSignature = "";
      scheduleScan();
    }
  }

  window.__noncheckReceiveResult = function(reqId, res) {
    var cb = pendingCallbacks[reqId];
    if (cb) {
      delete pendingCallbacks[reqId];
      cb(res);
    }
  };

  window.__noncheckUpdateConfig = function(newCfg) {
    var prevEnabled = settings.enabled;
    settings = Object.assign({}, settings, newCfg || {});
    renderHudState();
    if (prevEnabled !== settings.enabled) applyEnabledState();
  };

  window.__noncheckForceRescan = function() {
    lastSignature = "";
    isSolving = false;
    scanAndSolve();
  };

  function boot() {
    if (!document.body) { setTimeout(boot, 250); return; }
    injectStyles();
    createHud();
    if (settings.enabled) scheduleScan();
    else setStatus("Đang tắt");

    var observer = new MutationObserver(function(mutations) {
      var hud = document.getElementById("wg-helper-hud");
      var isOnlyHud = mutations.every(function(m) {
        return hud && (m.target === hud || hud.contains(m.target));
      });
      if (isOnlyHud) return;
      scheduleScan();
    });

    observer.observe(document.body, { childList: true, subtree: true, characterData: true });
    setInterval(syncStreakFromPage, 800);
  }

  boot();
})();
