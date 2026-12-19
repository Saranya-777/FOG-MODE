/* ==========================================================================
   FOG MODE – Smart Train Connection Risk Alert System (Frontend SPA)
   Connects cleanly to the Java 21 API Gateway / local HTTP backend.
   Never stores API keys or claims live telemetry when DEMO mode is active.
   ========================================================================== */

(() => {
  "use strict";

  const API_BASE = window.FOG_MODE_API_BASE || "/api";

  const state = {
    token: localStorage.getItem("fogmode_token") || "",
    user: null,
    config: null,
    presets: [],
    journeys: [],
    summary: null,
    activeJourneyId: null,
    activeAlerts: [],
    historyItems: [],
    historyCursor: null,
    historyTotal: 0,
    historyRiskFilter: "ALL",
    historySearch: "",
    agentsMeta: [],
    currentPage: "dashboard",
    countdownTimer: null,
    autoRefreshTimer: null
  };

  // =========================================================================
  // Helpers & API Client
  // =========================================================================
  function esc(val) {
    if (val === null || val === undefined) return "";
    return String(val)
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;")
      .replace(/'/g, "&#39;");
  }

  function $(id) {
    return document.getElementById(id);
  }

  function toast(msg, type = "info") {
    const container = $("toast-container");
    const el = document.createElement("div");
    el.className = `toast ${type}`;
    el.textContent = msg;
    container.appendChild(el);
    setTimeout(() => {
      el.style.opacity = "0";
      setTimeout(() => el.remove(), 220);
    }, 3400);
  }

  async function api(path, opts = {}) {
    const headers = Object.assign({ "Content-Type": "application/json" }, opts.headers || {});
    if (state.token) {
      headers["Authorization"] = `Bearer ${state.token}`;
    }
    const res = await fetch(`${API_BASE}${path}`, {
      method: opts.method || "GET",
      headers,
      body: opts.body ? JSON.stringify(opts.body) : undefined
    });
    const text = await res.text();
    let data = {};
    try {
      data = text ? JSON.parse(text) : {};
    } catch {
      data = { raw: text };
    }
    if (!res.ok) {
      const errMsg = data?.error?.message || `HTTP ${res.status}`;
      const details = data?.error?.details;
      const err = new Error(details && details.length ? `${errMsg}: ${details.join(" ")}` : errMsg);
      err.status = res.status;
      err.data = data;
      throw err;
    }
    return data;
  }

  function relativeTime(isoStr) {
    if (!isoStr) return "Unknown";
    const t = Date.parse(isoStr);
    if (Number.isNaN(t)) return isoStr;
    const diffSec = Math.max(0, Math.round((Date.now() - t) / 1000));
    if (diffSec < 60) return `${diffSec}s ago`;
    const diffMin = Math.round(diffSec / 60);
    if (diffMin < 60) return `${diffMin}m ago`;
    const diffHr = Math.round(diffMin / 60);
    return `${diffHr}h ago`;
  }

  function parseMinutesOfDay(timeStr) {
    if (!timeStr) return null;
    const m = /^(\d{1,2}):(\d{2})/.exec(timeStr.trim());
    if (!m) return null;
    return parseInt(m[1], 10) * 60 + parseInt(m[2], 10);
  }

  function calcPreviewBuffer(eta, dep, transferMin) {
    const e = parseMinutesOfDay(eta);
    const d = parseMinutesOfDay(dep);
    if (e === null || d === null || Number.isNaN(transferMin) || transferMin < 0) return null;
    let diff = d - e;
    if (diff < -720) diff += 1440; // Overnight rollover
    return diff - transferMin;
  }

  function riskBadgeHtml(ra) {
    if (!ra) return `<span class="risk-badge risk-indeterminate">UNANALYZED</span>`;
    const level = ra.riskLevel || "INDETERMINATE";
    if (ra.bufferExceeded) {
      return `<span class="risk-badge risk-negative">EXCEEDED (${ra.availableBufferMinutes}m)</span>`;
    }
    if (level === "LOW") return `<span class="risk-badge risk-low">LOW RISK</span>`;
    if (level === "MODERATE") return `<span class="risk-badge risk-moderate">MODERATE</span>`;
    if (level === "HIGH") return `<span class="risk-badge risk-high">HIGH RISK</span>`;
    return `<span class="risk-badge risk-indeterminate">INDETERMINATE</span>`;
  }

  function freshnessHtml(ra) {
    if (!ra) return `<span class="cell-sub">—</span>`;
    if (ra.stale) {
      return `<span class="risk-badge risk-stale">⚠ STALE (${ra.dataAgeMinutes ?? "?"}m)</span>`;
    }
    if (ra.freshnessStatus === "FRESH") {
      return `<span class="cell-sub" style="color:#047857;font-weight:600;">● Fresh (${ra.dataAgeMinutes ?? 0}m)</span>`;
    }
    return `<span class="cell-sub">${esc(ra.freshnessStatus || "UNKNOWN")}</span>`;
  }

  function bufferDisplay(ra) {
    if (!ra || ra.availableBufferMinutes === null || ra.availableBufferMinutes === undefined) return "—";
    const b = ra.availableBufferMinutes;
    return b >= 0 ? `+${b} min` : `${b} min`;
  }

  function makeIdempotencyKey() {
    if (window.crypto?.randomUUID) return window.crypto.randomUUID();
    return `idem-${Date.now()}-${Math.random().toString(16).slice(2)}`;
  }

  // =========================================================================
  // View / Page Navigation
  // =========================================================================
  const PAGE_META = {
    dashboard: ["Passenger Dashboard", "Simulated live-style journey monitoring & risk intelligence"],
    "add-journey": ["Add Journey", "Track a connecting itinerary with instant deterministic buffer preview"],
    analysis: ["Connection Risk Analysis", "Visual transfer timeline, deterministic math & 3-agent AI guidance"],
    agents: ["AI Agent Monitoring", "Inspect independent execution of Train, Risk, and Assistant agents"],
    history: ["Journey History", "Filterable, cursor-paginated archive of monitored train connections"],
    settings: ["Settings & System Status", "Preferences and transparent AWS / AI configuration overview"]
  };

  function showTopView(viewName) {
    $("landing-view").classList.toggle("hidden", viewName !== "landing");
    $("auth-view").classList.toggle("hidden", viewName !== "auth");
    $("app-shell").classList.toggle("hidden", viewName !== "app");
    window.scrollTo({ top: 0, behavior: "instant" });
  }

  async function goToPage(page) {
    if (!PAGE_META[page]) page = "dashboard";
    state.currentPage = page;
    showTopView("app");

    document.querySelectorAll(".sidebar-nav .nav-item[data-page]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.page === page);
    });
    document.querySelectorAll(".page-panel").forEach((panel) => {
      panel.classList.toggle("active", panel.id === `page-${page}`);
    });
    $("page-title").textContent = PAGE_META[page][0];
    $("page-subtitle").textContent = PAGE_META[page][1];
    $("sidebar").classList.remove("open");

    if (page === "dashboard") await refreshDashboard();
    if (page === "add-journey") updateBufferPreview();
    if (page === "analysis") await renderAnalysisPage();
    if (page === "agents") await renderAgentsPage();
    if (page === "history") await loadHistory(true);
    if (page === "settings") await loadSettingsPage();
  }

  // =========================================================================
  // Initialization & Runtime Metadata
  // =========================================================================
  function setLoading(active, text = "Analysing train connection…") {
    const el = $("loading-overlay");
    if (!el) return;
    if ($("loading-text")) $("loading-text").textContent = text;
    el.classList.toggle("hidden", !active);
  }

  function renderAnimatedRouteSvg(journey, ra, idPrefix = "rt") {
    const first = esc(journey.firstTrainNumber || "—");
    const conn = esc(journey.connectingTrainNumber || "—");
    const eta = esc(journey.firstTrainEstimatedArrival || "Missing");
    const dep = esc(journey.connectingTrainDeparture || "Missing");
    const station = esc((journey.connectingStation || "Junction").split("(")[0].trim());
    const transfer = journey.transferTimeMinutes ?? 15;
    const riskColor = !ra || ra.riskLevel === "INDETERMINATE" ? "#94a3b8"
      : ra.riskLevel === "LOW" ? "#10b981"
      : ra.riskLevel === "MODERATE" ? "#f59e0b" : "#ef4444";
    const pathId = `${idPrefix}Path`;
    const gradId = `${idPrefix}Grad`;
    return `
      <div class="animated-route-box route-light" aria-label="Animated railway route connecting two stations">
        <svg class="route-svg" viewBox="0 0 640 88" fill="none" role="img" aria-label="Route from Train ${first} to Train ${conn} through ${station}">
          <defs>
            <linearGradient id="${gradId}" x1="40" y1="0" x2="600" y2="0" gradientUnits="userSpaceOnUse">
              <stop stop-color="#6366f1"/>
              <stop offset="0.5" stop-color="#a855f7"/>
              <stop offset="1" stop-color="${riskColor}"/>
            </linearGradient>
          </defs>
          <path d="M56 44 C 175 44, 215 18, 320 44 C 425 70, 465 44, 584 44" stroke="rgba(148,163,184,0.28)" stroke-width="6" stroke-linecap="round"/>
          <path id="${pathId}" d="M56 44 C 175 44, 215 18, 320 44 C 425 70, 465 44, 584 44" stroke="url(#${gradId})" stroke-width="3.5" stroke-dasharray="10 8" stroke-linecap="round" class="rail-dash-anim"/>
          <circle cx="56" cy="44" r="8" fill="#4f46e5" stroke="#fff" stroke-width="2.5"/>
          <circle cx="320" cy="44" r="9" fill="#a855f7" stroke="#fff" stroke-width="2.5"/>
          <circle cx="584" cy="44" r="8" fill="${riskColor}" stroke="#fff" stroke-width="2.5"/>
          <g>
            <rect x="-15" y="-7" width="30" height="14" rx="4" fill="#fff" stroke="#4f46e5" stroke-width="2"/>
            <rect x="-10" y="-3" width="6" height="5" rx="1" fill="#4f46e5"/>
            <rect x="-2" y="-3" width="6" height="5" rx="1" fill="#4f46e5"/>
            <circle cx="11" cy="0" r="2" fill="#f59e0b"/>
            <animateMotion dur="5.2s" repeatCount="indefinite" rotate="auto">
              <mpath href="#${pathId}"/>
            </animateMotion>
          </g>
          <text x="56" y="75" text-anchor="middle" fill="#cbd5e1" font-size="11" font-weight="600">${first} · ETA ${eta}</text>
          <text x="320" y="75" text-anchor="middle" fill="#e9d5ff" font-size="11" font-weight="700">${station} (${transfer}m)</text>
          <text x="584" y="75" text-anchor="middle" fill="#f8fafc" font-size="11" font-weight="600">${conn} · Dep ${dep}</text>
        </svg>
      </div>`;
  }

  function installImageFallbacks() {
    document.querySelectorAll("img[data-fallback]").forEach((img) => {
      const applyFallback = () => {
        if (img.dataset.fallbackApplied) return;
        img.dataset.fallbackApplied = "1";
        if (img.classList.contains("hero-bg-img") || img.classList.contains("auth-aside-bg")) {
          img.style.display = "none";
        } else {
          const box = document.createElement("div");
          box.className = "img-fallback-box";
          box.textContent = img.alt || "FOG MODE Railway Asset";
          img.replaceWith(box);
        }
      };
      img.addEventListener("error", applyFallback);
      if (img.complete && img.naturalWidth === 0) applyFallback();
    });
  }

  async function init() {
    installImageFallbacks();
    bindEvents();
    await loadPublicConfig();
    await loadPresets();
    await loadCurrentUser();
    renderRuntimeBadges();

    // Support direct hash navigation (#dashboard, #auth, #add-journey, etc.)
    const hash = (location.hash || "").replace("#", "");
    if (hash && PAGE_META[hash]) {
      await goToPage(hash);
    } else if (hash === "auth") {
      showTopView("auth");
    } else {
      showTopView("landing");
    }

    // Load dashboard data quietly in background so switching views feels instant
    refreshDashboard({ silent: true });
    startCountdownLoop();
  }

  async function loadPublicConfig() {
    try {
      state.config = await api("/config/public");
    } catch (e) {
      console.warn("Config load error:", e);
    }
  }

  async function loadPresets() {
    try {
      const res = await api("/presets");
      state.presets = res.presets || [];
      renderPresets();
    } catch (e) {
      console.warn("Preset load error:", e);
    }
  }

  async function loadCurrentUser() {
    try {
      const res = await api("/auth/me");
      state.user = res.user;
    } catch {
      state.user = { displayName: "Demo Passenger", email: "demo@fogmode.in", authMode: "DEMO_LOCAL_SESSION" };
    }
    const initials = (state.user.displayName || "FM")
      .split(/\s+/)
      .slice(0, 2)
      .map((s) => s[0])
      .join("")
      .toUpperCase();
    $("user-avatar").textContent = initials || "FM";
    $("user-name").textContent = state.user.displayName || "Passenger";
    $("user-email").textContent = state.user.email || "";
  }

  function renderRuntimeBadges() {
    const cfg = state.config || {};
    const liveAi = Boolean(cfg.aiLive);
    const simData = cfg.dataSimulated !== false;
    const cog = Boolean(cfg.cognitoEnforced);

    const aiText = liveAi ? `REAL CLAUDE (${cfg.aiModel})` : "DEMO AI (Simulated)";
    $("landing-ai-badge").textContent = liveAi ? "REAL CLAUDE AI" : "DEMO AI";
    $("landing-ai-badge").className = `status-pill ${liveAi ? "pill-real" : "pill-demo"}`;
    $("topbar-ai-pill").textContent = aiText;
    $("topbar-ai-pill").className = `status-pill ${liveAi ? "pill-real" : "pill-demo"}`;
    $("sb-ai-badge").textContent = liveAi ? "REAL AI" : "DEMO";
    $("sb-ai-badge").className = `mini-pill ${liveAi ? "real" : "demo"}`;

    $("topbar-data-pill").textContent = simData ? "SIMULATED DATA" : "AUTHORISED API";
    $("sb-data-badge").textContent = simData ? "SIMULATED" : "LIVE API";
    $("sb-auth-badge").textContent = cog ? "COGNITO JWT" : "LOCAL DEMO";

    $("auth-mode-notice").innerHTML = cog
      ? `Auth Mode: <strong>AMAZON COGNITO JWT</strong> enforced by API Gateway.`
      : `Auth Mode: <strong>DEMO LOCAL SESSION</strong> (Cognito User Pool configured in <code>infrastructure/template.yaml</code>)`;
  }

  // =========================================================================
  // Dashboard Rendering
  // =========================================================================
  async function refreshDashboard(opts = {}) {
    try {
      const [summary, listRes] = await Promise.all([
        api("/dashboard/summary"),
        api("/journeys?limit=50")
      ]);
      state.summary = summary;
      state.journeys = listRes.items || [];
      if (!state.activeJourneyId && state.journeys.length > 0) {
        state.activeJourneyId = state.journeys[0].id;
      } else if (state.activeJourneyId && !state.journeys.some((j) => j.id === state.activeJourneyId)) {
        state.activeJourneyId = state.journeys[0]?.id || null;
      }
      renderDashboard();
      populateJourneySelectors();
    } catch (e) {
      if (!opts.silent) toast(`Failed to load dashboard: ${e.message}`, "error");
    }
  }

  function renderDashboard() {
    const s = state.summary;
    if (!s) return;

    // Active Connection Spotlight Card (all 8 core metrics + animated railway route)
    const spotEl = $("dash-spotlight");
    const active = state.journeys.find((j) => j.id === state.activeJourneyId) || state.journeys[0];
    if (spotEl) {
      if (!active) {
        spotEl.innerHTML = `
          <div class="empty-state" style="color:#cbd5e1;padding:20px 10px;">
            <strong style="color:#fff;">No active connecting journey yet</strong>
            Load a sample journey or add your own train pair to see live-style buffer tracking.
            <div style="margin-top:14px;">
              <button class="btn btn-primary btn-sm" id="btn-spot-sample">✦ Load Sample Journey</button>
            </div>
          </div>`;
        const b = $("btn-spot-sample");
        if (b) b.addEventListener("click", loadSampleJourney);
      } else {
        const ra = active.latestRiskAssessment;
        const bufColor = ra?.bufferExceeded ? "#fca5a5" : ra?.riskLevel === "LOW" ? "#6ee7b7" : ra?.riskLevel === "MODERATE" ? "#fcd34d" : "#fca5a5";
        spotEl.innerHTML = `
          <div class="spot-top">
            <div>
              <div class="spot-eyebrow">Active Connection Spotlight · ${active.simulated ? "Simulated Data" : "Authorised API"}</div>
              <h2 class="spot-title">Train ${esc(active.firstTrainNumber)} → Train ${esc(active.connectingTrainNumber)}</h2>
              <div class="spot-sub">${esc(active.connectingStation)} · ${esc(active.firstTrainName || "Passenger-supplied train")}</div>
            </div>
            <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;">
              ${riskBadgeHtml(ra)}
              <span class="countdown-chip" id="dash-countdown-chip" data-dep="${esc(active.connectingTrainDeparture || "")}">⏱ Countdown…</span>
            </div>
          </div>
          <div class="spot-metrics">
            <div class="spot-metric"><span>First Train</span><strong>${esc(active.firstTrainNumber)}</strong></div>
            <div class="spot-metric"><span>Connecting</span><strong>${esc(active.connectingTrainNumber)}</strong></div>
            <div class="spot-metric"><span>Est. Arrival</span><strong>${esc(active.firstTrainEstimatedArrival || "Missing")}</strong></div>
            <div class="spot-metric"><span>Conn. Departs</span><strong>${esc(active.connectingTrainDeparture || "Missing")}</strong></div>
            <div class="spot-metric"><span>Transfer Time</span><strong>${esc(active.transferTimeMinutes)} min</strong></div>
            <div class="spot-metric"><span>Buffer</span><strong style="color:${bufColor}">${esc(bufferDisplay(ra))}</strong></div>
          </div>
          ${renderAnimatedRouteSvg(active, ra, "dashSpot")}
          <div class="spot-actions">
            <span>Last updated: <strong>${relativeTime(active.lastDataUpdated)}</strong>${ra?.stale ? " · ⚠ Stale data warning" : ""}</span>
            <div style="display:flex;gap:8px;flex-wrap:wrap;">
              <button class="btn btn-outline-light btn-sm" id="btn-spot-sample">✦ Load Sample Journey</button>
              <button class="btn btn-primary btn-sm" data-open-analysis="${esc(active.id)}">Open Full Risk &amp; AI Analysis →</button>
            </div>
          </div>`;
        const b = $("btn-spot-sample");
        if (b) b.addEventListener("click", loadSampleJourney);
      }
    }

    $("kpi-total").textContent = s.totalJourneys ?? 0;
    $("kpi-safe").textContent = s.safeConnections ?? 0;
    $("kpi-moderate").textContent = s.moderateRiskConnections ?? 0;
    $("kpi-high").textContent = s.highRiskConnections ?? 0;
    $("dash-last-updated").textContent = `Updated ${relativeTime(s.lastUpdated)}`;

    // SVG Risk Donut
    const counts = [
      { label: "Low Risk (≥30m)", val: s.safeConnections || 0, color: "#10b981" },
      { label: "Moderate (10–29m)", val: s.moderateRiskConnections || 0, color: "#f59e0b" },
      { label: "High (<10m / Neg)", val: s.highRiskConnections || 0, color: "#ef4444" },
      { label: "Indeterminate", val: s.indeterminateConnections || 0, color: "#64748b" }
    ];
    const total = Math.max(1, counts.reduce((acc, c) => acc + c.val, 0));
    const r = 58;
    const circ = 2 * Math.PI * r;
    let offset = 0;
    const arcs = counts
      .filter((c) => c.val > 0)
      .map((c) => {
        const dash = (c.val / total) * circ;
        const arc = `<circle cx="79" cy="79" r="${r}" fill="none" stroke="${c.color}" stroke-width="20"
          stroke-dasharray="${dash.toFixed(2)} ${circ.toFixed(2)}" stroke-dashoffset="${(-offset).toFixed(2)}"
          transform="rotate(-90 79 79)" />`;
        offset += dash;
        return arc;
      })
      .join("");

    $("risk-donut").innerHTML = `
      <svg viewBox="0 0 158 158" width="158" height="158" role="img" aria-label="Risk distribution chart">
        <circle cx="79" cy="79" r="${r}" fill="none" stroke="#e2e8f0" stroke-width="20"/>
        ${arcs}
        <text x="79" y="75" text-anchor="middle" font-size="26" font-weight="800" fill="#0f172a">${s.totalJourneys || 0}</text>
        <text x="79" y="95" text-anchor="middle" font-size="11" font-weight="600" fill="#64748b">JOURNEYS</text>
      </svg>`;

    $("risk-legend").innerHTML = counts
      .map(
        (c) => `
        <div class="legend-row">
          <span class="legend-label"><span class="legend-dot" style="background:${c.color}"></span>${esc(c.label)}</span>
          <strong>${c.val}</strong>
        </div>`
      )
      .join("");

    const warnBits = [];
    if (s.negativeBufferConnections > 0) {
      warnBits.push(`<span class="risk-badge risk-negative">${s.negativeBufferConnections} Exceeded Window</span>`);
    }
    if (s.staleDataWarnings > 0) {
      warnBits.push(`<span class="risk-badge risk-stale">⚠ ${s.staleDataWarnings} Stale Feed</span>`);
    }
    if (s.unacknowledgedAlerts > 0) {
      warnBits.push(`<span class="status-pill pill-simulated">${s.unacknowledgedAlerts} Unread Alert(s)</span>`);
    }
    $("dash-warnings-strip").innerHTML = warnBits.join("");

    // Live-style Train Status Cards
    const statusGrid = $("train-status-cards");
    if (!state.journeys.length) {
      statusGrid.innerHTML = `<div class="empty-state"><strong>No active journeys yet</strong>Use a preset or add a journey to begin monitoring.</div>`;
    } else {
      statusGrid.innerHTML = state.journeys
        .slice(0, 4)
        .map((j) => {
          const ra = j.latestRiskAssessment;
          const delay = ra?.delayMinutes;
          const delayStr = delay === null || delay === undefined ? "Unknown" : delay > 0 ? `+${delay}m late` : "On time";
          return `
            <article class="status-card">
              <div class="sc-top">
                <div>
                  <div class="sc-route">${esc(j.firstTrainNumber)} → ${esc(j.connectingTrainNumber)}</div>
                  <div class="sc-station">${esc(j.connectingStation)}</div>
                </div>
                ${riskBadgeHtml(ra)}
              </div>
              <div class="sc-times">
                <div><span class="cell-sub">ETA</span><strong>${esc(j.firstTrainEstimatedArrival || "Missing")}</strong></div>
                <div><span class="cell-sub">Delay</span><strong>${esc(delayStr)}</strong></div>
                <div><span class="cell-sub">Buffer</span><strong>${esc(bufferDisplay(ra))}</strong></div>
              </div>
              <div class="sc-foot">
                <span>${j.simulated ? "Simulated" : "Live"} · ${relativeTime(j.lastDataUpdated)}</span>
                <button class="btn btn-secondary btn-sm" data-open-analysis="${esc(j.id)}">Inspect →</button>
              </div>
            </article>`;
        })
        .join("");
    }

    // Recent Journeys Table
    const tbody = $("recent-journeys-tbody");
    const recent = s.recentJourneys || [];
    if (!recent.length) {
      tbody.innerHTML = `<tr><td colspan="7"><div class="empty-state"><strong>No journeys recorded</strong>Click “Track New Journey” to get started.</div></td></tr>`;
    } else {
      tbody.innerHTML = recent
        .map((j) => {
          const ra = j.latestRiskAssessment;
          return `
            <tr>
              <td>
                <div class="cell-primary">${esc(j.firstTrainNumber)} → ${esc(j.connectingTrainNumber)}</div>
                <div class="cell-sub">${esc(j.firstTrainName || "Passenger-supplied train")}</div>
              </td>
              <td>${esc(j.connectingStation)}</td>
              <td><span class="cell-primary">${esc(j.firstTrainEstimatedArrival || "—")}</span> / <span class="cell-sub">${esc(j.connectingTrainDeparture || "—")}</span></td>
              <td><strong>${esc(bufferDisplay(ra))}</strong></td>
              <td>${riskBadgeHtml(ra)}</td>
              <td>${freshnessHtml(ra)}</td>
              <td>
                <button class="btn btn-secondary btn-sm" data-open-analysis="${esc(j.id)}">Analyze</button>
              </td>
            </tr>`;
        })
        .join("");
    }

    bindDynamicActionButtons();
  }

  // =========================================================================
  // Presets & Add Journey Form
  // =========================================================================
  function renderPresets() {
    const miniHtml = state.presets
      .slice(0, 4)
      .map(
        (p) => `
        <button type="button" class="preset-btn" data-preset-quick="${esc(p.presetKey)}">
          <strong>${esc(p.title)}</strong>
          <span>${esc(p.firstTrainNumber)} → ${esc(p.connectingTrainNumber)}</span>
        </button>`
      )
      .join("");
    $("dashboard-presets").innerHTML = miniHtml;

    const fullHtml = state.presets
      .map(
        (p) => `
        <button type="button" class="preset-btn" data-preset-load="${esc(p.presetKey)}">
          <strong>${esc(p.title)}</strong>
          <span>${esc(p.firstTrainNumber)} → ${esc(p.connectingTrainNumber)} · ${esc(p.connectingStation)}</span>
          <span style="margin-top:4px;color:#4f46e5;">${esc(p.description)}</span>
        </button>`
      )
      .join("");
    $("presets-list").innerHTML = fullHtml;

    document.querySelectorAll("[data-preset-load]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const p = state.presets.find((x) => x.presetKey === btn.dataset.presetLoad);
        if (p) applyPresetToForm(p);
      });
    });
    document.querySelectorAll("[data-preset-quick]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const p = state.presets.find((x) => x.presetKey === btn.dataset.presetQuick);
        if (!p) return;
        applyPresetToForm(p);
        await goToPage("add-journey");
        toast(`Loaded preset: ${p.title}`, "info");
      });
    });
  }

  function applyPresetToForm(p) {
    $("j-first-num").value = p.firstTrainNumber || "";
    $("j-conn-num").value = p.connectingTrainNumber || "";
    $("j-station").value = p.connectingStation || "";
    $("j-sched-arr").value = p.firstTrainScheduledArrival || "";
    $("j-est-arr").value = p.firstTrainEstimatedArrival || "";
    $("j-conn-dep").value = p.connectingTrainDeparture || "";
    $("j-transfer").value = p.transferTimeMinutes ?? 15;
    $("j-notes").value = p.description || "";
    $("j-freshness-preset").value = p.presetKey === "stale-telemetry" ? "stale" : "fresh";
    updateBufferPreview();
  }

  function updateBufferPreview() {
    const eta = $("j-est-arr").value;
    const dep = $("j-conn-dep").value;
    const transfer = parseInt($("j-transfer").value || "0", 10);
    const buffer = calcPreviewBuffer(eta, dep, transfer);
    const numEl = $("live-preview-buffer");
    const badgeEl = $("live-preview-badge");
    const formulaEl = $("live-preview-formula");

    if (buffer === null) {
      numEl.textContent = "—";
      badgeEl.textContent = "INDETERMINATE";
      badgeEl.className = "risk-badge risk-indeterminate";
      formulaEl.textContent = "Missing ETA or Departure — risk will be marked INDETERMINATE (never invented).";
      return;
    }

    formulaEl.textContent = `Departure (${dep}) − [ETA (${eta}) + Transfer (${transfer}m)] = ${buffer} min`;
    numEl.textContent = buffer >= 0 ? `+${buffer}m` : `${buffer}m`;
    if (buffer >= 30) {
      badgeEl.textContent = "LOW RISK";
      badgeEl.className = "risk-badge risk-low";
    } else if (buffer >= 10) {
      badgeEl.textContent = "MODERATE";
      badgeEl.className = "risk-badge risk-moderate";
    } else if (buffer >= 0) {
      badgeEl.textContent = "HIGH RISK";
      badgeEl.className = "risk-badge risk-high";
    } else {
      badgeEl.textContent = "EXCEEDED WINDOW";
      badgeEl.className = "risk-badge risk-negative";
    }
  }

  async function submitJourney(runAnalyzeAfter) {
    const errEl = $("add-journey-error");
    errEl.classList.add("hidden");

    const freshnessMode = $("j-freshness-preset").value;
    const updatedIso = freshnessMode === "stale"
      ? new Date(Date.now() - 45 * 60_000).toISOString()
      : new Date(Date.now() - 2 * 60_000).toISOString();

    const payload = {
      firstTrainNumber: $("j-first-num").value.trim(),
      connectingTrainNumber: $("j-conn-num").value.trim(),
      connectingStation: $("j-station").value.trim(),
      firstTrainScheduledArrival: $("j-sched-arr").value.trim() || null,
      firstTrainEstimatedArrival: $("j-est-arr").value.trim() || null,
      connectingTrainDeparture: $("j-conn-dep").value.trim() || null,
      transferTimeMinutes: parseInt($("j-transfer").value || "0", 10),
      lastDataUpdated: updatedIso,
      notes: $("j-notes").value.trim() || null
    };

    setLoading(true, runAnalyzeAfter ? "Saving journey & running 3 Claude AI agents…" : "Saving journey…");
    try {
      const created = await api("/journeys", {
        method: "POST",
        headers: { "Idempotency-Key": makeIdempotencyKey() },
        body: payload
      });
      state.activeJourneyId = created.id;
      toast(`Journey ${created.firstTrainNumber} → ${created.connectingTrainNumber} saved.`, "success");

      if (runAnalyzeAfter) {
        await api(`/journeys/${created.id}/analyze`, { method: "POST", body: {} });
        toast("3-agent connection risk analysis complete.", "success");
        await refreshDashboard({ silent: true });
        await goToPage("analysis");
      } else {
        await refreshDashboard({ silent: true });
        await goToPage("history");
      }
    } catch (e) {
      errEl.textContent = e.message;
      errEl.classList.remove("hidden");
      toast(`Could not save journey: ${e.message}`, "error");
    } finally {
      setLoading(false);
    }
  }

  // =========================================================================
  // Connection Risk Analysis Page
  // =========================================================================
  function populateJourneySelectors() {
    const options = state.journeys.length
      ? state.journeys
          .map(
            (j) =>
              `<option value="${esc(j.id)}" ${j.id === state.activeJourneyId ? "selected" : ""}>${esc(j.firstTrainNumber)} → ${esc(j.connectingTrainNumber)} · ${esc(j.connectingStation)}</option>`
          )
          .join("")
      : `<option value="">No journeys available</option>`;

    $("analysis-journey-select").innerHTML = options;
    $("agents-journey-select").innerHTML = options;
  }

  async function renderAnalysisPage() {
    const container = $("analysis-content");
    if (!state.activeJourneyId && state.journeys.length) {
      state.activeJourneyId = state.journeys[0].id;
    }
    populateJourneySelectors();

    if (!state.activeJourneyId) {
      container.innerHTML = `<div class="card"><div class="empty-state"><strong>No journey selected</strong>Add a journey first to inspect its deterministic buffer, visual timeline, and AI recommendations.</div></div>`;
      return;
    }

    try {
      const [journey, alertRes] = await Promise.all([
        api(`/journeys/${state.activeJourneyId}`),
        api(`/journeys/${state.activeJourneyId}/alerts`)
      ]);
      state.activeAlerts = alertRes.items || [];
      const ra = journey.latestRiskAssessment;
      const agents = journey.latestAgentAnalysis;
      const pAgent = agents?.passengerAssistant?.output;
      const rAgent = agents?.connectionRisk?.output;
      const tAgent = agents?.trainIntelligence?.output;

      const aiModeLabel = agents?.overallModeLabel || (state.config?.aiLive ? "Real Claude AI" : "Demo Mode (Simulated)");
      const isSimAi = agents ? agents.simulated : !state.config?.aiLive;

      const staleBanner = ra?.stale
        ? `<div class="inline-notice notice-warn"><strong>Data Freshness Warning:</strong> Train telemetry is <strong>${ra.dataAgeMinutes ?? "?"} minutes old</strong> (exceeds stale threshold). Verify live station boards before acting.</div>`
        : "";

      const missingEtaBanner = !journey.firstTrainEstimatedArrival
        ? `<div class="inline-notice notice-info"><strong>Incomplete Data Handled Safely:</strong> First train ETA is missing. FOG MODE never invents missing railway timings.</div>`
        : "";

      const stepsHtml = (pAgent?.recommendedNextSteps || ["Run 3-Agent Analysis to generate tailored passenger next steps."])
        .map((st) => `<li>${esc(st)}</li>`)
        .join("");

      const uncertaintyHtml = (ra?.uncertaintyFlags || [])
        .map((u) => `<li>${esc(u)}</li>`)
        .join("");

      const alertsHtml = state.activeAlerts.length
        ? state.activeAlerts
            .map(
              (a) => `
              <div class="alert-item ${esc(a.severity)}">
                <div>
                  <strong>${esc(a.title)}</strong>
                  <div class="cell-sub">${esc(a.message)}</div>
                  <div class="cell-sub" style="margin-top:3px;">${relativeTime(a.createdAt)} · Source: ${esc(a.source)}</div>
                </div>
                ${
                  a.acknowledged
                    ? `<span class="mini-pill real">Acknowledged</span>`
                    : `<button class="btn btn-secondary btn-sm" data-ack-alert="${esc(a.id)}">Acknowledge</button>`
                }
              </div>`
            )
            .join("")
        : `<div class="cell-sub">No alerts logged yet for this journey.</div>`;

      const delayVal = ra?.delayMinutes;
      const delayText = delayVal === null || delayVal === undefined ? "Unknown" : delayVal > 0 ? `+${delayVal}m delay` : "On schedule";
      const timelineFinalClass = !ra || ra.riskLevel === "INDETERMINATE" ? "" : ra.riskLevel === "LOW" ? "safe" : "danger";

      container.innerHTML = `
        ${staleBanner}
        ${missingEtaBanner}

        <div class="analysis-hero">
          <div>
            <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center;">
              ${riskBadgeHtml(ra)}
              <span class="status-pill ${isSimAi ? "pill-demo" : "pill-real"}">${esc(aiModeLabel)}</span>
              <span class="status-pill pill-simulated">${journey.simulated ? "SIMULATED DATA" : "AUTHORISED API"}</span>
            </div>
            <div class="ah-route">Train ${esc(journey.firstTrainNumber)} → Train ${esc(journey.connectingTrainNumber)}</div>
            <div class="ah-station">${esc(journey.connectingStation)} · Last updated ${relativeTime(journey.lastDataUpdated)}</div>
            <div class="ah-formula">${esc(ra?.calculationFormula || "Run analysis to compute formula.")}</div>
          </div>
          <div class="ah-meter-box">
            <div style="font-size:0.7rem;letter-spacing:0.08em;color:#a5b4fc;font-weight:700;margin-bottom:6px;">AVAILABLE BUFFER</div>
            <div class="ah-buffer" style="color:${ra?.bufferExceeded ? "#fca5a5" : ra?.riskLevel === "LOW" ? "#6ee7b7" : ra?.riskLevel === "MODERATE" ? "#fcd34d" : "#fca5a5"}">
              ${esc(bufferDisplay(ra))}
            </div>
            <div class="ah-buffer-sub">Risk Score: <strong>${ra?.riskScore ?? "—"}/100</strong></div>
            <div class="countdown-chip" id="live-countdown-chip" data-dep="${esc(journey.connectingTrainDeparture || "")}">
              ⏱ Countdown: calculating…
            </div>
          </div>
        </div>

        <div class="card">
          <div class="card-header">
            <div>
              <h2>Visual Connection Timeline</h2>
              <p class="card-sub">Step-by-step view from scheduled arrival to connecting departure</p>
            </div>
            ${freshnessHtml(ra)}
          </div>
          <div class="timeline-track">
            <div class="tl-node">
              <small>1. Scheduled Arrival</small>
              <strong>${esc(journey.firstTrainScheduledArrival || "Missing")}</strong>
              <span>Train ${esc(journey.firstTrainNumber)}</span>
            </div>
            <div class="tl-node ${delayVal && delayVal > 5 ? "delay" : "safe"}">
              <small>2. Estimated Arrival</small>
              <strong>${esc(journey.firstTrainEstimatedArrival || "Missing")}</strong>
              <span>${esc(delayText)}</span>
            </div>
            <div class="tl-node transfer">
              <small>3. Station Transfer</small>
              <strong>${esc(journey.transferTimeMinutes)} min</strong>
              <span>Platform walk &amp; buffer</span>
            </div>
            <div class="tl-node ${timelineFinalClass}">
              <small>4. Connecting Departure</small>
              <strong>${esc(journey.connectingTrainDeparture || "Missing")}</strong>
              <span>Buffer: ${esc(bufferDisplay(ra))}</span>
            </div>
          </div>
          ${renderAnimatedRouteSvg(journey, ra, "analysisRoute")}
        </div>

        <div class="dash-grid-2">
          <div class="card">
            <div class="card-header">
              <div>
                <h2>Passenger Guidance (Agent 3)</h2>
                <p class="card-sub">${esc(pAgent?.headline || "Run analysis to generate guidance")}</p>
              </div>
              <span class="mini-pill ${isSimAi ? "demo" : "real"}">${isSimAi ? "DEMO AI" : "REAL CLAUDE"}</span>
            </div>
            <p style="margin-top:0;font-size:0.92rem;line-height:1.58;color:var(--text-main);">
              ${esc(pAgent?.plainLanguageSummary || ra?.primaryReason || "No analysis executed yet.")}
            </p>
            <ul class="guidance-list">${stepsHtml}</ul>
            <div class="inline-notice notice-info" style="margin-top:12px;">
              ${esc(pAgent?.alternativeOptionsNote || "No verified alternate trains supplied.")}
            </div>
            <div class="cell-sub"><strong>Disclaimer:</strong> ${esc(pAgent?.guaranteeDisclaimer || "Connection cannot be guaranteed.")}</div>
          </div>

          <div class="card">
            <div class="card-header">
              <div>
                <h2>Risk Explanation &amp; Uncertainty (Agent 2)</h2>
                <p class="card-sub">Data quality: <strong>${esc(tAgent?.dataQuality || "PENDING")}</strong></p>
              </div>
              <span class="mini-pill sim">DETERMINISTIC ANCHOR</span>
            </div>
            <p style="margin-top:0;font-size:0.9rem;line-height:1.55;">
              ${esc(rAgent?.explanation || ra?.primaryReason || "Run analysis to inspect deterministic explanation.")}
            </p>
            <h3 style="font-size:0.82rem;text-transform:uppercase;letter-spacing:0.05em;color:var(--text-soft);margin:14px 0 6px;">Uncertainty Factors</h3>
            <ul class="guidance-list">${uncertaintyHtml || "<li>No additional uncertainty flags recorded.</li>"}</ul>
            <div class="cell-sub" style="margin-top:10px;">${esc(ra?.thresholdDisclaimer || "")}</div>
          </div>
        </div>

        <div class="card">
          <div class="card-header">
            <div>
              <h2>Alert History</h2>
              <p class="card-sub">Persisted alerts generated by deterministic risk evaluations</p>
            </div>
          </div>
          ${alertsHtml}
        </div>
      `;

      document.querySelectorAll("[data-ack-alert]").forEach((btn) => {
        btn.addEventListener("click", async () => {
          try {
            await api(`/journeys/${state.activeJourneyId}/alerts/${btn.dataset.ackAlert}/ack`, { method: "POST" });
            toast("Alert acknowledged.", "success");
            await renderAnalysisPage();
          } catch (e) {
            toast(e.message, "error");
          }
        });
      });
      updateCountdownChip();
    } catch (e) {
      container.innerHTML = `<div class="card"><div class="form-error">${esc(e.message)}</div></div>`;
    }
  }

  function startCountdownLoop() {
    if (state.countdownTimer) clearInterval(state.countdownTimer);
    state.countdownTimer = setInterval(updateCountdownChip, 1000);
  }

  function updateCountdownChip() {
    document.querySelectorAll("#live-countdown-chip, #dash-countdown-chip").forEach((chip) => {
      const dep = chip.dataset.dep;
      const depMins = parseMinutesOfDay(dep);
      if (depMins === null) {
        chip.textContent = "⏱ Departure time missing";
        return;
      }
      const now = new Date();
      const target = new Date(now);
      target.setHours(Math.floor(depMins / 60), depMins % 60, 0, 0);
      if (target.getTime() < now.getTime()) {
        target.setDate(target.getDate() + 1);
      }
      const sec = Math.floor((target.getTime() - now.getTime()) / 1000);
      const h = Math.floor(sec / 3600);
      const m = Math.floor((sec % 3600) / 60);
      const s = sec % 60;
      chip.textContent = `⏱ Dep (${dep}): ${String(h).padStart(2, "0")}h ${String(m).padStart(2, "0")}m ${String(s).padStart(2, "0")}s`;
    });
  }

  async function loadSampleJourney() {
    const sample = state.presets[Math.floor(Math.random() * Math.min(3, Math.max(1, state.presets.length)))] || state.presets[0];
    if (!sample) {
      toast("No sample presets available.", "error");
      return;
    }
    setLoading(true, `Creating sample journey (${sample.firstTrainNumber} → ${sample.connectingTrainNumber})…`);
    try {
      const created = await api("/journeys", {
        method: "POST",
        headers: { "Idempotency-Key": makeIdempotencyKey() },
        body: {
          firstTrainNumber: sample.firstTrainNumber,
          connectingTrainNumber: sample.connectingTrainNumber,
          connectingStation: sample.connectingStation,
          firstTrainScheduledArrival: sample.firstTrainScheduledArrival,
          firstTrainEstimatedArrival: sample.firstTrainEstimatedArrival,
          connectingTrainDeparture: sample.connectingTrainDeparture,
          transferTimeMinutes: sample.transferTimeMinutes ?? 15,
          lastDataUpdated: new Date(Date.now() - 2 * 60_000).toISOString(),
          notes: `[Sample] ${sample.description}`
        }
      });
      await api(`/journeys/${created.id}/analyze`, { method: "POST", body: {} });
      state.activeJourneyId = created.id;
      await refreshDashboard({ silent: true });
      await goToPage("analysis");
      toast(`Loaded & analysed sample: ${sample.title}`, "success");
    } catch (e) {
      toast(`Sample journey error: ${e.message}`, "error");
    } finally {
      setLoading(false);
    }
  }

  // =========================================================================
  // AI Agent Monitoring Page
  // =========================================================================
  async function renderAgentsPage() {
    try {
      const status = await api("/agents/status");
      state.agentsMeta = status.agents || [];
      populateJourneySelectors();

      const journey = state.journeys.find((j) => j.id === state.activeJourneyId) || state.journeys[0];
      const bundle = journey?.latestAgentAnalysis;
      const resultsMap = {
        "train-intelligence": bundle?.trainIntelligence,
        "connection-risk": bundle?.connectionRisk,
        "passenger-assistant": bundle?.passengerAssistant
      };

      const isLive = Boolean(status.aiLive);
      $("agents-banner").className = `inline-notice ${isLive ? "notice-real" : "notice-demo"}`;
      $("agents-banner").innerHTML = isLive
        ? `<strong>REAL CLAUDE AI ACTIVE</strong> — Configured model: <code>${esc(status.configuredModel)}</code>.`
        : `<strong>DEMO MODE (Simulated)</strong> — <code>ANTHROPIC_API_KEY</code> is not configured in backend environment. All three agents run transparent local simulations matching their strict JSON schemas.`;

      $("agents-cards-grid").innerHTML = state.agentsMeta
        .map((meta, idx) => {
          const run = resultsMap[meta.agentId];
          const execMode = run?.executionMode || meta.executionMode;
          const isSim = run ? run.simulated : meta.simulated;
          const inputJson = run?.input ? JSON.stringify(run.input, null, 2) : "// Execute analysis to inspect live input JSON";
          const outputJson = run?.output ? JSON.stringify(run.output, null, 2) : "// Execute analysis to inspect validated output JSON";
          return `
            <article class="agent-card">
              <div class="agent-card-top">
                <div>
                  <div class="agent-num">Agent 0${idx + 1} · ${esc(meta.promptVersion)}</div>
                  <h3>${esc(meta.agentName)}</h3>
                </div>
                <span class="mini-pill ${isSim ? "demo" : "real"}">${isSim ? "SIMULATED" : "REAL CLAUDE"}</span>
              </div>
              <p class="agent-role">${esc(meta.role)}</p>
              <div class="agent-meta-grid">
                <div><span>Status</span><strong>${esc(run ? (run.valid ? "Valid JSON ✓" : "Fallback") : "Ready")}</strong></div>
                <div><span>Latency</span><strong>${run ? `${run.latencyMs} ms` : "—"}</strong></div>
                <div><span>Mode</span><strong>${esc(execMode)}</strong></div>
                <div><span>Model</span><strong>${esc(run?.model || meta.model)}</strong></div>
              </div>
              ${run?.error ? `<div class="form-error">Error: ${esc(run.error)}</div>` : ""}
              <details class="json-box">
                <summary>Inspect Input Payload (JSON)</summary>
                <pre>${esc(inputJson)}</pre>
              </details>
              <details class="json-box" open>
                <summary>Inspect Structured Output (JSON)</summary>
                <pre>${esc(outputJson)}</pre>
              </details>
            </article>`;
        })
        .join("");
    } catch (e) {
      toast(`Failed to load agent status: ${e.message}`, "error");
    }
  }

  // =========================================================================
  // Journey History Page (Filter + Search + Cursor Pagination)
  // =========================================================================
  async function loadHistory(reset = false) {
    if (reset) {
      state.historyItems = [];
      state.historyCursor = null;
    }
    try {
      const qs = new URLSearchParams({ limit: "6", risk: state.historyRiskFilter });
      if (!reset && state.historyCursor) qs.set("cursor", state.historyCursor);
      const res = await api(`/journeys?${qs.toString()}`);
      state.historyItems = reset ? (res.items || []) : state.historyItems.concat(res.items || []);
      state.historyCursor = res.nextCursor || null;
      state.historyTotal = res.totalCount ?? state.historyItems.length;
      renderHistoryTable();
    } catch (e) {
      toast(`History error: ${e.message}`, "error");
    }
  }

  function renderHistoryTable() {
    const q = state.historySearch.trim().toLowerCase();
    const filtered = state.historyItems.filter((j) => {
      if (!q) return true;
      return `${j.id} ${j.firstTrainNumber} ${j.connectingTrainNumber} ${j.connectingStation}`.toLowerCase().includes(q);
    });

    const tbody = $("history-tbody");
    if (!filtered.length) {
      tbody.innerHTML = `<tr><td colspan="9"><div class="empty-state"><strong>No matching journeys</strong>Adjust filters or add a new journey.</div></td></tr>`;
    } else {
      tbody.innerHTML = filtered
        .map((j) => {
          const ra = j.latestRiskAssessment;
          return `
            <tr>
              <td><code>${esc(j.id)}</code></td>
              <td><strong>${esc(j.firstTrainNumber)} → ${esc(j.connectingTrainNumber)}</strong></td>
              <td>${esc(j.connectingStation)}</td>
              <td><span class="cell-sub">${esc(j.firstTrainScheduledArrival || "—")}</span> / <strong>${esc(j.firstTrainEstimatedArrival || "—")}</strong> / <span class="cell-sub">${esc(j.connectingTrainDeparture || "—")}</span></td>
              <td>${esc(j.transferTimeMinutes)}m</td>
              <td><strong>${esc(bufferDisplay(ra))}</strong></td>
              <td>${riskBadgeHtml(ra)}</td>
              <td><span class="cell-sub">${relativeTime(j.updatedAt)}</span></td>
              <td>
                <div class="row-actions">
                  <button class="btn btn-secondary btn-sm" data-open-analysis="${esc(j.id)}">View</button>
                  <button class="btn btn-danger-outline btn-sm" data-delete-journey="${esc(j.id)}">✕</button>
                </div>
              </td>
            </tr>`;
        })
        .join("");
    }

    $("history-count-label").textContent = `Showing ${filtered.length} of ${state.historyTotal} journey(s)`;
    $("btn-load-more").classList.toggle("hidden", !state.historyCursor);
    bindDynamicActionButtons();
  }

  // =========================================================================
  // Settings Page
  // =========================================================================
  async function loadSettingsPage() {
    try {
      const [settings, health] = await Promise.all([api("/settings"), api("/health")]);
      $("set-transfer").value = settings.defaultTransferTimeMinutes ?? 15;
      $("set-stale").value = settings.staleThresholdMinutes ?? 15;
      $("set-refresh").value = settings.autoRefreshSeconds ?? 30;
      $("set-station").value = settings.preferredStation || "";
      $("set-alerts").checked = settings.alertsEnabled !== false;
      $("set-sound").checked = Boolean(settings.soundAlerts);

      const rows = [
        ["API Health", health.status],
        ["Storage Backend", health.storage],
        ["AI Execution Mode", health.aiMode],
        ["Configured AI Model", state.config?.aiModel || "demo-rule-engine"],
        ["Train Data Provider", health.dataProvider],
        ["Authentication Mode", health.authMode],
        ["Signed-in User", state.user?.email || "demo@fogmode.in"],
        ["AWS SAM Template", "infrastructure/template.yaml"]
      ];
      $("system-status-list").innerHTML = rows
        .map(([k, v]) => `<div class="kv-row"><span>${esc(k)}</span><strong>${esc(v)}</strong></div>`)
        .join("");
    } catch (e) {
      toast(`Settings load failed: ${e.message}`, "error");
    }
  }

  // =========================================================================
  // Event Binding
  // =========================================================================
  function bindDynamicActionButtons() {
    document.querySelectorAll("[data-open-analysis]").forEach((btn) => {
      btn.onclick = async () => {
        state.activeJourneyId = btn.dataset.openAnalysis;
        await goToPage("analysis");
      };
    });
    document.querySelectorAll("[data-delete-journey]").forEach((btn) => {
      btn.onclick = async () => {
        const id = btn.dataset.deleteJourney;
        if (!confirm(`Delete journey ${id} and its alerts?`)) return;
        try {
          await api(`/journeys/${id}`, { method: "DELETE" });
          toast(`Deleted journey ${id}.`, "success");
          if (state.activeJourneyId === id) state.activeJourneyId = null;
          await refreshDashboard({ silent: true });
          await loadHistory(true);
        } catch (e) {
          toast(e.message, "error");
        }
      };
    });
  }

  function bindEvents() {
    // Public navigation buttons & footer links
    document.querySelectorAll("[data-nav]").forEach((el) => {
      el.addEventListener("click", (e) => {
        if (el.tagName === "A") e.preventDefault();
        const target = el.dataset.nav;
        if (target === "landing") showTopView("landing");
        else if (target === "auth") showTopView("auth");
        else goToPage(target);
      });
    });

    // Global Sample Journey button
    const sampleBtn = $("btn-sample-journey");
    if (sampleBtn) sampleBtn.addEventListener("click", loadSampleJourney);

    // Sidebar navigation
    document.querySelectorAll(".sidebar-nav .nav-item[data-page]").forEach((btn) => {
      btn.addEventListener("click", () => goToPage(btn.dataset.page));
    });
    document.querySelectorAll("[data-page-go]").forEach((btn) => {
      btn.addEventListener("click", () => goToPage(btn.dataset.pageGo));
    });

    // Mobile drawer
    $("sidebar-toggle").addEventListener("click", () => $("sidebar").classList.add("open"));
    $("sidebar-close").addEventListener("click", () => $("sidebar").classList.remove("open"));

    // Auth tabs & forms
    $("tab-login").addEventListener("click", () => {
      $("tab-login").classList.add("active");
      $("tab-register").classList.remove("active");
      $("login-form").classList.remove("hidden");
      $("register-form").classList.add("hidden");
    });
    $("tab-register").addEventListener("click", () => {
      $("tab-register").classList.add("active");
      $("tab-login").classList.remove("active");
      $("register-form").classList.remove("hidden");
      $("login-form").classList.add("hidden");
    });
    $("btn-fill-demo").addEventListener("click", () => {
      $("login-email").value = "demo@fogmode.in";
      $("login-password").value = "FogMode@2026";
    });
    $("btn-continue-demo").addEventListener("click", async () => {
      state.token = "";
      localStorage.removeItem("fogmode_token");
      await loadCurrentUser();
      await goToPage("dashboard");
      toast("Signed in with seeded demo session.", "info");
    });

    $("login-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      $("login-error").classList.add("hidden");
      try {
        const res = await api("/auth/login", {
          method: "POST",
          body: { email: $("login-email").value.trim(), password: $("login-password").value }
        });
        state.token = res.token;
        localStorage.setItem("fogmode_token", res.token);
        await loadCurrentUser();
        await goToPage("dashboard");
        toast(`Welcome back, ${state.user.displayName}!`, "success");
      } catch (err) {
        $("login-error").textContent = err.message;
        $("login-error").classList.remove("hidden");
      }
    });

    $("register-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      $("reg-error").classList.add("hidden");
      try {
        const res = await api("/auth/register", {
          method: "POST",
          body: {
            displayName: $("reg-name").value.trim(),
            email: $("reg-email").value.trim(),
            password: $("reg-password").value
          }
        });
        state.token = res.token;
        localStorage.setItem("fogmode_token", res.token);
        await loadCurrentUser();
        await goToPage("dashboard");
        toast("Account created successfully!", "success");
      } catch (err) {
        $("reg-error").textContent = err.message;
        $("reg-error").classList.remove("hidden");
      }
    });

    $("btn-logout").addEventListener("click", async () => {
      try {
        await api("/auth/logout", { method: "POST" });
      } catch {}
      state.token = "";
      localStorage.removeItem("fogmode_token");
      showTopView("auth");
      toast("Signed out.", "info");
    });

    // Global refresh
    $("btn-refresh").addEventListener("click", async () => {
      await refreshDashboard();
      if (state.currentPage === "analysis") await renderAnalysisPage();
      if (state.currentPage === "agents") await renderAgentsPage();
      if (state.currentPage === "history") await loadHistory(true);
      toast("Refreshed from backend.", "info");
    });

    // Add Journey live preview
    ["j-est-arr", "j-conn-dep", "j-transfer"].forEach((id) => {
      $(id).addEventListener("input", updateBufferPreview);
    });
    $("add-journey-form").addEventListener("submit", (e) => {
      e.preventDefault();
      submitJourney(true);
    });
    $("btn-save-only").addEventListener("click", () => submitJourney(false));
    $("btn-clear-form").addEventListener("click", () => {
      $("add-journey-form").reset();
      updateBufferPreview();
    });

    // Analysis page controls
    $("analysis-journey-select").addEventListener("change", async (e) => {
      state.activeJourneyId = e.target.value;
      await renderAnalysisPage();
    });
    $("btn-rerun-analysis").addEventListener("click", async () => {
      if (!state.activeJourneyId) return;
      setLoading(true, "Re-running deterministic risk & 3 AI agents…");
      try {
        await api(`/journeys/${state.activeJourneyId}/analyze`, { method: "POST", body: {} });
        toast("Re-ran deterministic risk & all 3 AI agents.", "success");
        await refreshDashboard({ silent: true });
        await renderAnalysisPage();
      } catch (e) {
        toast(e.message, "error");
      } finally {
        setLoading(false);
      }
    });
    $("btn-export-report").addEventListener("click", async () => {
      if (!state.activeJourneyId) return;
      try {
        const report = await api(`/journeys/${state.activeJourneyId}/export`);
        const blob = new Blob([JSON.stringify(report, null, 2)], { type: "application/json" });
        const url = URL.createObjectURL(blob);
        const a = document.createElement("a");
        a.href = url;
        a.download = `fog-mode-${state.activeJourneyId}.json`;
        a.click();
        URL.revokeObjectURL(url);
        toast("Exported JSON report.", "success");
      } catch (e) {
        toast(e.message, "error");
      }
    });
    $("btn-delete-active").addEventListener("click", async () => {
      if (!state.activeJourneyId) return;
      if (!confirm(`Delete journey ${state.activeJourneyId}?`)) return;
      try {
        await api(`/journeys/${state.activeJourneyId}`, { method: "DELETE" });
        toast("Journey deleted.", "success");
        state.activeJourneyId = null;
        await refreshDashboard({ silent: true });
        await renderAnalysisPage();
      } catch (e) {
        toast(e.message, "error");
      }
    });

    // Agents page controls
    $("agents-journey-select").addEventListener("change", async (e) => {
      state.activeJourneyId = e.target.value;
      await renderAgentsPage();
    });
    $("btn-run-agents-now").addEventListener("click", async () => {
      if (!state.activeJourneyId && state.journeys[0]) state.activeJourneyId = state.journeys[0].id;
      if (!state.activeJourneyId) return toast("Add a journey first.", "error");
      setLoading(true, "Executing all 3 AI agents…");
      try {
        await api(`/journeys/${state.activeJourneyId}/analyze`, { method: "POST", body: {} });
        toast("Executed all 3 agents.", "success");
        await refreshDashboard({ silent: true });
        await renderAgentsPage();
      } catch (e) {
        toast(e.message, "error");
      } finally {
        setLoading(false);
      }
    });

    // History filters & pagination
    $("history-risk-filter").addEventListener("change", (e) => {
      state.historyRiskFilter = e.target.value;
      loadHistory(true);
    });
    $("history-search").addEventListener("input", (e) => {
      state.historySearch = e.target.value;
      renderHistoryTable();
    });
    $("btn-load-more").addEventListener("click", () => loadHistory(false));

    // Settings submit
    $("settings-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        await api("/settings", {
          method: "PUT",
          body: {
            defaultTransferTimeMinutes: parseInt($("set-transfer").value || "15", 10),
            staleThresholdMinutes: parseInt($("set-stale").value || "15", 10),
            autoRefreshSeconds: parseInt($("set-refresh").value || "30", 10),
            preferredStation: $("set-station").value.trim(),
            alertsEnabled: $("set-alerts").checked,
            soundAlerts: $("set-sound").checked
          }
        });
        toast("Preferences saved.", "success");
      } catch (err) {
        toast(err.message, "error");
      }
    });
  }

  document.addEventListener("DOMContentLoaded", init);
})();
