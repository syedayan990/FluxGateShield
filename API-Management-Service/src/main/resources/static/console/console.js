/* =====================================================================
 * FluxGateShield Console  (served by API-Management at /console)
 *
 * One admin UI for all three services:
 *   Management :8081  login, organizations, tenant admins, routes + policies, consumers, plans, keys, audit
 *   Gateway    :8080  health, upstream health / circuit breakers, route tester
 *   Analytics  :8082  KPIs, traffic chart, per-route stats, request log
 *
 *   1. Config & state       5. Shell (sidebar, top bar with live pills, router)
 *   2. Helpers              6. Pages
 *   3. API client           7. Route editor
 *   4. Signal strip         8. Start
 * ===================================================================== */
"use strict";

/* ===================================================================== */
/* 1. CONFIG & STATE                                                      */
/* ===================================================================== */

const DEFAULT_URLS = {
    management: window.location.origin,   // this console is served by API-Management
    gateway: "http://localhost:8080",
    analytics: "http://localhost:8082",
};

const store = {
    get(area, key, fallback) {
        try {
            const v = window[area].getItem(key);
            return v == null ? fallback : JSON.parse(v);
        } catch {
            return fallback;
        }
    },
    set(area, key, value) {
        try {
            value == null ? window[area].removeItem(key) : window[area].setItem(key, JSON.stringify(value));
        } catch { /* private mode */
        }
    },
};

const urls = {...DEFAULT_URLS, ...store.get("localStorage", "fgs-urls", {})};
/** { token, role, organizationId, username, expiresAt } */
let session = store.get("sessionStorage", "fgs-session", null);
/** data shared between pages */
const cache = {};

/** [group, [[page id, label, icon name]]] - the third value is a key of ICONS */
const NAV = {
    PLATFORM_ADMIN: [
        ["Overview", [["overview", "Dashboard", "dashboard"]]],
        ["Management", [["organizations", "Organizations", "layers"]]],
        ["Monitoring", [["analytics", "Analytics", "trend"], ["logs", "Request logs", "file"], ["health", "System health", "pulse"]]],
        ["Account", [["settings", "Settings", "sliders"]]],
    ],
    TENANT_ADMIN: [
        ["Overview", [["overview", "Dashboard", "dashboard"]]],
        ["Gateway", [["routes", "Routes", "routes"], ["consumers", "Consumers & plans", "users"], ["tester", "Route tester", "send"]]],
        ["Monitoring", [["analytics", "Analytics", "trend"], ["logs", "Request logs", "file"], ["audit", "Audit logs", "clipboard"], ["health", "System health", "pulse"]]],
        ["Account", [["organization", "Organization", "building"], ["settings", "Settings", "sliders"]]],
    ],
};

/** Stroke icons, 24x24 grid. */
const ICONS = {
    dashboard: "M3 3h7v7H3zM14 3h7v7h-7zM14 14h7v7h-7zM3 14h7v7H3z",
    layers: "M12 2 2 7l10 5 10-5-10-5zM2 17l10 5 10-5M2 12l10 5 10-5",
    trend: "M3 17l6-6 4 4 8-8M14 7h7v7",
    file: "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M8 13h8M8 17h6",
    pulse: "M22 12h-4l-3 9L9 3l-3 9H2",
    sliders: "M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6",
    routes: "M4 7h14l-4-4M20 17H6l4 4",
    users: "M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM22 21v-2a4 4 0 0 0-3-3.9M16 3.1a4 4 0 0 1 0 7.8",
    send: "M22 2 11 13M22 2l-7 20-4-9-9-4z",
    clipboard: "M9 2h6v4H9zM16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2M9 12h6M9 16h4",
    building: "M3 21h18M5 21V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16M9 7h2M13 7h2M9 11h2M13 11h2M9 15h2M13 15h2",
    search: "M11 19a8 8 0 1 0 0-16 8 8 0 0 0 0 16zM21 21l-4.3-4.3",
    bell: "M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9M13.7 21a2 2 0 0 1-3.4 0",
    refresh: "M21 12a9 9 0 1 1-2.6-6.4M21 3v6h-6",
    check: "M22 11.1V12a10 10 0 1 1-5.9-9.1M22 4 12 14l-3-3",
    x: "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20zM15 9l-6 6M9 9l6 6",
    clock: "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20zM12 6v6l4 2",
    zap: "M13 2 3 14h9l-1 8 10-12h-9l1-8z",
    shield: "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z",
    chevron: "M15 18l-6-6 6-6",
    menu: "M3 6h18M3 12h18M3 18h18",
    moon: "M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z",
    sun: "M12 17a5 5 0 1 0 0-10 5 5 0 0 0 0 10zM12 1v2M12 21v2M4.2 4.2l1.4 1.4M18.4 18.4l1.4 1.4M1 12h2M21 12h2M4.2 19.8l1.4-1.4M18.4 5.6l1.4-1.4",
    logout: "M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4M16 17l5-5-5-5M21 12H9",
    up: "M7 17 17 7M8 7h9v9",
    down: "M7 7l10 10M17 8v9H8",
    pie: "M21.2 15.9A10 10 0 1 1 8 2.8M22 12A10 10 0 0 0 12 2v10z",
    list: "M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01",
};

function icon(name, size = 18) {
    return `<svg class="ico" viewBox="0 0 24 24" width="${size}" height="${size}" aria-hidden="true"><path d="${ICONS[name] || ""}"/></svg>`;
}

const HTTP_METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"];
const RANGES = [["15m", "15 min"], ["1h", "1 hour"], ["6h", "6 hours"], ["24h", "24 hours"], ["7d", "7 days"], ["30d", "30 days"]];
const OUTCOMES = ["SUCCESS", "TARGET_CLIENT_ERROR", "TARGET_SERVER_ERROR", "RATE_LIMITED", "QUOTA_EXCEEDED",
    "UNAUTHORIZED", "FORBIDDEN", "IP_BLOCKED", "WAF_BLOCKED", "CORS_PREFLIGHT", "CORS_REJECTED", "CACHE_HIT",
    "CIRCUIT_OPEN", "BULKHEAD_FULL", "ROUTE_NOT_FOUND", "METHOD_NOT_ALLOWED", "TARGET_TIMEOUT", "TARGET_UNAVAILABLE",
    "IDEMPOTENT_REPLAY", "IDEMPOTENCY_CONFLICT", "IDEMPOTENCY_MISMATCH", "IDEMPOTENCY_KEY_MISSING",
    "POLICY_UNAVAILABLE", "PAYLOAD_TOO_LARGE", "INVALID_REQUEST", "GATEWAY_ERROR"];
const AUTH_MODES = [
    ["NONE", "Open", "Anyone can call it. Rate limit per client IP."],
    ["API_KEY", "API key", "Callers send X-API-Key with a key of one of your consumers."],
    ["JWT", "OAuth token", "Callers send Authorization: Bearer with a token from your OAuth server."],
    ["API_KEY_OR_JWT", "API key or token", "Either of the two."],
];

/* ===================================================================== */
/* 2. HELPERS                                                             */
/* ===================================================================== */

const $ = (selector, root = document) => root.querySelector(selector);
const $$ = (selector, root = document) => [...root.querySelectorAll(selector)];

function esc(value) {
    return String(value ?? "").replace(/[&<>"']/g, (c) => ({
        "&": "&amp;",
        "<": "&lt;",
        ">": "&gt;",
        '"': "&quot;",
        "'": "&#39;"
    }[c]));
}

const fmt = (n) => (n == null || Number.isNaN(Number(n)) ? "–" : Number(n).toLocaleString());
const pct = (n) => (n == null ? "–" : `${Number(n).toFixed(Number(n) < 10 ? 1 : 0)}%`);
const ms = (n) => (n == null ? "–" : `${fmt(Math.round(n))} ms`);

/** 1234 -> 1.2K, 48210 -> 48K */
function compact(n) {
    const v = Number(n) || 0;
    if (Math.abs(v) >= 1e6) return `${(v / 1e6).toFixed(Math.abs(v) >= 1e7 ? 0 : 1)}M`;
    if (Math.abs(v) >= 1e3) return `${(v / 1e3).toFixed(Math.abs(v) >= 1e4 ? 0 : 1)}K`;
    return String(Math.round(v));
}

/** 840 -> "840ms", 1510 -> "1.51s" */
const shortMs = (n) => (n == null ? "–" : n >= 1000 ? `${(n / 1000).toFixed(2)}s` : `${Math.round(n)}ms`);
const methodBadge = (m) => `<span class="method m-${esc(String(m).toLowerCase())}">${esc(m)}</span>`;

function fmtDate(value) {
    if (!value) return "–";
    const d = new Date(value);
    return Number.isNaN(d.getTime()) ? esc(value) : d.toLocaleString(undefined, {
        dateStyle: "medium",
        timeStyle: "short"
    });
}

function ago(value) {
    if (!value) return "never";
    const s = Math.round((Date.now() - new Date(value).getTime()) / 1000);
    if (s < 60) return `${Math.max(s, 0)} s ago`;
    if (s < 3600) return `${Math.round(s / 60)} min ago`;
    if (s < 86400) return `${Math.round(s / 3600)} h ago`;
    return `${Math.round(s / 86400)} days ago`;
}

function chip(text, tone = "neutral") {
    return `<span class="chip ${tone}">${esc(text)}</span>`;
}

function statusTone(status) {
    return {
        ACTIVE: "ok",
        PENDING: "warn",
        SUSPENDED: "bad",
        DELETED: "bad",
        REVOKED: "bad",
        SUCCESS: "ok"
    }[status] || "neutral";
}

function outcomeTone(outcome) {
    if (["SUCCESS", "CACHE_HIT", "IDEMPOTENT_REPLAY", "CORS_PREFLIGHT"].includes(outcome)) return "ok";
    if (["RATE_LIMITED", "QUOTA_EXCEEDED", "TARGET_CLIENT_ERROR", "METHOD_NOT_ALLOWED", "ROUTE_NOT_FOUND"].includes(outcome)) return "warn";
    return "bad";
}

function httpTone(code) {
    return code >= 500 ? "bad" : code >= 400 ? "warn" : "ok";
}

function toast(message, tone = "ok") {
    const el = document.createElement("div");
    el.className = `toast ${tone === "bad" ? "bad" : ""}`;
    el.textContent = message;
    $("#toasts").append(el);
    setTimeout(() => el.remove(), tone === "bad" ? 6000 : 3500);
}

/* ---- modal ---- */
let modalCloseHandler = null;

function openModal(title, html, {wide = false, onClose = null} = {}) {
    $("#modalTitle").textContent = title;
    $("#modalBody").innerHTML = html;
    $(".modal-panel").classList.toggle("wide", wide);
    $("#modal").hidden = false;
    modalCloseHandler = onClose;
    setTimeout(() => ($("#modalBody input:not([type=hidden]), #modalBody select, #modalBody textarea") || $(".modal-head .icon-btn")).focus(), 30);
    return $("#modalBody");
}

function closeModal() {
    $("#modal").hidden = true;
    $("#modalBody").innerHTML = "";
    const handler = modalCloseHandler;
    modalCloseHandler = null;
    if (handler) handler();
}

function confirmDialog(title, message, actionLabel = "Delete") {
    return new Promise((resolve) => {
        let answered = false;
        const body = openModal(title, `
      <p style="margin-top:0">${message}</p>
      <div class="form-actions">
        <button class="btn" type="button" data-answer="no">Cancel</button>
        <button class="btn primary" type="button" data-answer="yes">${esc(actionLabel)}</button>
      </div>`, {
            onClose: () => {
                if (!answered) resolve(false);
            }
        });
        body.onclick = (event) => {
            const button = event.target.closest("[data-answer]");
            if (!button) return;
            answered = true;
            closeModal();
            resolve(button.dataset.answer === "yes");
        };
    });
}

function codeBlock(text) {
    return `<pre class="codeblock"><button class="copy" type="button" data-copy="${esc(text)}">Copy</button>${esc(text)}</pre>`;
}

async function copyText(text) {
    try {
        await navigator.clipboard.writeText(text);
        toast("Copied to clipboard");
    } catch {
        toast("Copy failed - select the text and copy it by hand", "bad");
    }
}

function emptyState(title, text, actionHtml = "") {
    return `<div class="empty"><h3>${esc(title)}</h3><p>${esc(text)}</p>${actionHtml}</div>`;
}

function readouts(items) {
    return `<div class="readouts">${items.map(([label, value, note = "", tone = "", extra = ""]) => `
    <div class="readout ${tone}"><div class="value">${value}</div><div class="label">${esc(label)}</div>${note ? `<div class="note">${esc(note)}</div>` : ""}${extra}</div>`).join("")}</div>`;
}

function uuid() {
    return crypto.randomUUID ? crypto.randomUUID() : `${Date.now().toString(16)}-${Math.random().toString(16).slice(2)}`;
}

function getPath(obj, path) {
    return path.split(".").reduce((o, k) => (o == null ? undefined : o[k]), obj);
}

function setPath(obj, path, value) {
    const keys = path.split(".");
    let o = obj;
    keys.slice(0, -1).forEach((k, i) => {
        if (o[k] == null) o[k] = /^\d+$/.test(keys[i + 1]) ? [] : {};
        o = o[k];
    });
    o[keys.at(-1)] = value;
}

/* ===================================================================== */
/* 3. API CLIENT                                                          */

/* ===================================================================== */

class ApiError extends Error {
    constructor(status, message, fields = {}) {
        super(message);
        this.status = status;
        this.fields = fields || {};
    }
}

/**
 * service = "management" | "gateway" | "analytics"
 * Errors of the backend look like { status, message, errors: { field: message } }.
 */
async function api(service, path, {method = "GET", body, query, auth = true} = {}) {
    const url = new URL(urls[service] + path);
    Object.entries(query || {}).forEach(([k, v]) => {
        if (v !== undefined && v !== null && v !== "") url.searchParams.set(k, v);
    });
    const headers = {Accept: "application/json"};
    if (body !== undefined) headers["Content-Type"] = "application/json";
    if (auth && session?.token) headers.Authorization = `Bearer ${session.token}`;

    let response;
    try {
        response = await fetch(url, {method, headers, body: body === undefined ? undefined : JSON.stringify(body)});
    } catch {
        throw new ApiError(0, `${service[0].toUpperCase() + service.slice(1)} service is not reachable at ${urls[service]}. Is it running?`);
    }
    if (response.status === 401 && auth && service !== "gateway") {
        signOut("Your session has expired. Sign in again.");
        throw new ApiError(401, "Session expired");
    }
    const text = await response.text();
    let data = null;
    try {
        data = text ? JSON.parse(text) : null;
    } catch {
        data = text;
    }
    if (!response.ok) {
        const message = (data && data.message) || (response.status === 403 ? "You are not allowed to do this." : `Request failed (HTTP ${response.status})`);
        throw new ApiError(response.status, message, data && data.errors);
    }
    return data;
}

/* ===================================================================== */
/* 4. SIGNAL STRIP - which gates a route passes                           */
/* ===================================================================== */

/** In pipeline order. group = colour (access = blue, traffic = amber, backend = green). tab = editor tab. */
const SIGNALS = [
    {key: "version", label: "API version", group: "traffic", tab: "basics", on: (r, p) => !!p.apiVersion},
    {key: "ip", label: "IP filter", group: "traffic", tab: "traffic", on: (r, p) => !!p.ipFilter},
    {key: "cors", label: "CORS", group: "traffic", tab: "traffic", on: (r, p) => !!p.cors},
    {
        key: "auth",
        label: "Authentication",
        group: "access",
        tab: "access",
        on: (r) => !!r.authMode && r.authMode !== "NONE"
    },
    {
        key: "quota",
        label: "Plan quotas",
        group: "access",
        tab: "access",
        on: (r) => !!r.authMode && r.authMode !== "NONE"
    },
    {
        key: "rate",
        label: "Rate limit",
        group: "traffic",
        tab: "basics",
        on: (r) => (r.requestsPerMinute ?? r.requestPerMinute) > 0
    },
    {key: "body", label: "Body limit", group: "traffic", tab: "traffic", on: (r, p) => !!p.limits},
    {key: "waf", label: "Firewall", group: "traffic", tab: "traffic", on: (r, p) => !!p.waf?.enabled},
    {key: "cache", label: "Cache", group: "traffic", tab: "data", on: (r, p) => !!p.cache},
    {key: "idem", label: "Idempotency", group: "traffic", tab: "basics", on: (r) => !!r.idempotencyEnable},
    {key: "bulkhead", label: "Bulkhead", group: "backend", tab: "backends", on: (r, p) => !!p.bulkhead},
    {
        key: "transform",
        label: "Body transform",
        group: "traffic",
        tab: "data",
        on: (r, p) => !!(p.requestTransform?.length || p.responseTransform?.length)
    },
    {
        key: "release",
        label: "Canary / blue-green",
        group: "backend",
        tab: "backends",
        on: (r, p) => !!(p.canary || p.blueGreen)
    },
    {
        key: "lb",
        label: "Load balancing",
        group: "backend",
        tab: "backends",
        on: (r, p) => !!p.loadBalancing?.upstreams?.length
    },
    {key: "health", label: "Health checks", group: "backend", tab: "backends", on: (r, p) => !!p.healthCheck},
    {
        key: "breaker",
        label: "Circuit breaker",
        group: "backend",
        tab: "backends",
        on: (r, p) => !!p.circuitBreaker?.enabled
    },
    {key: "retry", label: "Retry", group: "backend", tab: "backends", on: (r, p) => !!p.retry},
    {key: "stream", label: "Streaming", group: "backend", tab: "backends", on: (r, p) => !!p.streaming?.enabled},
];

function activeSignals(route) {
    const policies = route.policies || {};
    return SIGNALS.map((s) => ({...s, active: s.on(route, policies)}));
}

/** compact row of lamps (tables) */
function signalStrip(route) {
    const signals = activeSignals(route);
    const lit = signals.filter((s) => s.active).map((s) => s.label);
    return `<span class="signals" title="${esc(lit.length ? lit.join(", ") : "No gates")}" aria-label="Active gates: ${esc(lit.join(", ") || "none")}">
    ${signals.map((s) => `<i class="signal ${s.active ? `on ${s.group}` : ""}"></i>`).join("")}</span>`;
}

/** big track with labels (editor side panel) - clicking a gate opens its tab */
function signalLegend(route) {
    return `<div class="signal-legend">${activeSignals(route).map((s) => `
    <span class="${s.active ? "on" : ""}"><button class="signal ${s.active ? `on ${s.group}` : ""}" type="button" data-goto-tab="${s.tab}"
      aria-label="${esc(s.label)}: ${s.active ? "on" : "off"}"></button>${esc(s.label)}</span>`).join("")}</div>`;
}

/* ===================================================================== */
/* 5. SHELL - login, rail, top bar, router                                */

/* ===================================================================== */

function applyTheme() {
    const theme = store.get("localStorage", "fgs-theme", "dark");
    const dark = theme === "dark" || (theme === "system" && window.matchMedia("(prefers-color-scheme: dark)").matches);
    document.documentElement.dataset.theme = dark ? "dark" : "light";
}

function renderLogin(message = "") {
    const gates = ["Route", "IP filter", "Key / token", "Quota", "Rate limit", "Firewall", "Cache", "Balancer", "Breaker", "Backend"];
    const groups = ["traffic", "traffic", "access", "access", "traffic", "traffic", "traffic", "backend", "backend", "backend"];
    $("#app").innerHTML = `
    <div class="login">
      <section class="login-story">
        <div class="brand"><span class="brand-mark">${icon("shield", 20)}</span>
          <span class="brand-name">FluxGateShield<small>Gateway control room</small></span></div>
        <div class="story-main">
          <h1>Every request, routed through the right gates.</h1>
          <p>Register backend APIs as routes, decide who may call them and how often, and watch the traffic as it happens.</p>
          <div class="lamp-key">
            <span><i class="k-access"></i>Who may call</span>
            <span><i class="k-traffic"></i>What the gateway checks</span>
            <span><i class="k-backend"></i>How it reaches your backends</span>
          </div>
        </div>
        <div class="track" aria-hidden="true">
          ${gates.map((g, i) => `<span class="gate on ${groups[i]}" style="--i:${i}"><i></i>${g}</span>`).join("")}
        </div>
      </section>
      <section class="login-form">
        <div class="login-card">
          <form id="loginForm" novalidate>
            <h2>Sign in</h2>
            <p class="lead">Platform admins manage organizations. Tenant admins manage their own APIs.</p>
            <label class="field"><span>Username</span><input class="input" name="username" autocomplete="username" required></label>
            <label class="field"><span>Password</span><input class="input" name="password" type="password" autocomplete="current-password" required></label>
            <p class="form-message" role="alert">${esc(message)}</p>
            <button class="btn primary" type="submit">Sign in</button>
            <details><summary>Service addresses</summary>
              <p>Management <code>${esc(urls.management)}</code><br>Gateway <code>${esc(urls.gateway)}</code><br>Analytics <code>${esc(urls.analytics)}</code></p>
              <p>You can change them after signing in, under Settings.</p></details>
          </form>
        </div>
      </section>
    </div>`;
    const form = $("#loginForm");
    form.username.focus();
    form.onsubmit = async (event) => {
        event.preventDefault();
        const username = form.username.value.trim();
        const password = form.password.value;
        const messageEl = $(".form-message", form);
        if (!username || !password) {
            messageEl.textContent = "Enter your username and password.";
            return;
        }
        const button = $("button[type=submit]", form);
        button.disabled = true;
        button.textContent = "Signing in…";
        try {
            const data = await api("management", "/api/auth/login", {
                method: "POST",
                body: {username, password},
                auth: false
            });
            if (!NAV[data.role]) {
                messageEl.textContent = `The account "${username}" (${data.role}) is a technical account and cannot use the console.`;
                return;
            }
            session = {
                token: data.token, role: data.role, organizationId: data.organizationId, username,
                expiresAt: Date.now() + (data.expireInSeconds || 3600) * 1000
            };
            store.set("sessionStorage", "fgs-session", session);
            location.hash = "#/overview";
            renderShell();
        } catch (error) {
            messageEl.textContent = error.status === 401 || error.status === 400 ? "Wrong username or password." : error.message;
        } finally {
            button.disabled = false;
            button.textContent = "Sign in";
        }
    };
}

function signOut(message = "") {
    session = null;
    Object.keys(cache).forEach((k) => delete cache[k]);
    store.set("sessionStorage", "fgs-session", null);
    clearInterval(renderShell.timer);
    history.replaceState(null, "", location.pathname);
    renderLogin(message);
}

function renderShell() {
    const roleLabel = session.role === "PLATFORM_ADMIN" ? "Platform admin" : "Tenant admin";
    const collapsed = store.get("localStorage", "fgs-rail-collapsed", false);
    const initial = esc((session.username || "?")[0].toUpperCase());
    $("#app").innerHTML = `
    <div class="shell ${collapsed ? "collapsed" : ""}">
      <aside class="rail" aria-label="Main navigation">
        <a class="brand" href="#/overview"><span class="brand-mark">${icon("shield", 20)}</span>
          <span class="brand-name">FluxGateShield <span class="brand-sub">Admin</span></span></a>
        <button class="rail-collapse" type="button" data-action="toggleRail" aria-label="Collapse or expand the menu" title="Collapse menu">${icon("chevron", 14)}</button>
        <nav class="nav">${NAV[session.role].map(([group, items]) => `
          <div class="nav-group">${group}</div>
          ${items.map(([id, label, ico]) => `<a class="nav-link" href="#/${id}" data-page="${id}" title="${esc(label)}">${icon(ico)}<span class="nav-label">${label}</span></a>`).join("")}`).join("")}
        </nav>
        <div class="rail-foot" aria-label="Service status">
          ${["management", "gateway", "analytics"].map((s) => `<a class="service-lamp" href="#/health" title="${s} - ${esc(urls[s])}">
            <span class="lamp-dot" id="lamp-${s}"></span><span class="nav-label">${s[0].toUpperCase() + s.slice(1)}</span></a>`).join("")}
        </div>
      </aside>
      <div class="main">
        <header class="topbar">
          <button class="icon-btn menu-btn" type="button" data-action="toggleNav" aria-label="Open navigation">${icon("menu", 20)}</button>
          <div class="top-title" id="topTitle"></div>
          <span class="spacer"></span>
          <a class="pulse-pill" href="#/analytics" id="pulseRpm" title="Requests per minute, last 15 minutes">
            <span class="mini-bars"></span><span class="pulse-value">– /min</span></a>
          <a class="pulse-pill err" href="#/logs" id="pulseErr" title="Error rate (4xx + 5xx), last 15 minutes">
            <span class="lamp-dot"></span><span class="mini-bars"></span><span class="pulse-value">–</span><span class="pulse-count" hidden></span></a>
          <button class="search-btn" type="button" data-action="palette" aria-label="Search and jump (Ctrl+K)">
            ${icon("search", 15)}<span class="label-text">Search…</span><kbd>Ctrl K</kbd></button>
          <label class="live-toggle" title="Refresh numbers automatically">
            <input type="checkbox" id="liveToggle" ${isLive() ? "checked" : ""}><span class="live-dot" aria-hidden="true"></span>
            <span class="label-text">Live</span></label>
          <div class="dropdown" id="bellMenu">
            <button class="icon-btn bell-btn" type="button" data-action="toggleMenu" data-menu="bellMenu" aria-label="Recent problems" aria-expanded="false">
              ${icon("bell", 18)}<span class="bell-count" hidden></span></button>
            <div class="menu-panel wide" role="menu"><div class="menu-head">Problems in the last 15 minutes</div><div id="bellList"><p class="menu-empty">Loading…</p></div>
              <a class="menu-foot" href="#/logs">Open request logs</a></div>
          </div>
          <div class="dropdown" id="userMenu">
            <button class="avatar" type="button" data-action="toggleMenu" data-menu="userMenu" aria-label="Account menu" aria-expanded="false">${initial}</button>
            <div class="menu-panel" role="menu">
              <div class="menu-user"><strong>${esc(session.username)}</strong><span id="railOrg">${roleLabel}</span></div>
              <a class="menu-item" href="#/settings">${icon("sliders", 16)}Settings</a>
              <button class="menu-item" type="button" data-action="toggleTheme">${icon("sun", 16)}<span class="theme-label">Light theme</span></button>
              <button class="menu-item danger" type="button" data-action="signOut">${icon("logout", 16)}Sign out</button>
            </div>
          </div>
        </header>
        <main class="page" id="page" tabindex="-1"></main>
      </div>
      <div class="scrim" data-action="toggleNav" aria-hidden="true"></div>
    </div>`;
    $("#liveToggle").onchange = (event) => {
        store.set("localStorage", "fgs-live", event.target.checked);
        toast(event.target.checked ? "Live updates on" : "Live updates paused");
        if (event.target.checked) pollPulse();
    };
    syncThemeLabel();
    observePage($("#page"));
    pollServices();
    pollPulse(true);
    clearInterval(renderShell.timer);
    let tick = 0;
    renderShell.timer = setInterval(() => {
        tick++;
        if (tick % 2 === 0) pollServices();
        if (!document.hidden && isLive()) pollPulse();
    }, 15000);
    if (session.role === "TENANT_ADMIN") {
        loadOrganization().then((org) => {
            if (org) $("#railOrg").textContent = `${roleLabel}, ${org.name}`;
        }).catch(() => {
        });
    }
    route();
}

function syncThemeLabel() {
    const dark = document.documentElement.dataset.theme === "dark";
    const label = $(".theme-label");
    if (!label) return;
    label.textContent = dark ? "Light theme" : "Dark theme";
    label.previousElementSibling.outerHTML = icon(dark ? "sun" : "moon", 16);
}

/** Small bar chart for the top bar pills. */
function miniBars(values) {
    const v = (values || []).slice(-14);
    const max = Math.max(1, ...v);
    return v.map((n) => `<i style="height:${Math.max(8, (n / max) * 100).toFixed(0)}%"></i>`).join("");
}

/** Top bar: requests per minute, error rate and the bell, from the last 15 minutes. */
async function pollPulse(first = false) {
    if (!session) return;
    const scope = {range: "15m"};
    const [ov, ts, logs] = await Promise.all([
        api("analytics", "/api/analytics/overview", {query: scope}).catch(() => null),
        api("analytics", "/api/analytics/timeseries", {query: scope}).catch(() => null),
        api("analytics", "/api/analytics/logs", {query: {range: "15m", limit: 100}}).catch(() => null),
    ]);
    const rpm = $("#pulseRpm");
    const err = $("#pulseErr");
    if (!rpm) return;
    if (ov) {
        const total = ov.totalRequests || 0;
        const errRate = total ? ((ov.clientErrorCount + ov.serverErrorCount) / total) * 100 : 0;
        $(".pulse-value", rpm).textContent = `${Number(ov.requestsPerMinute || 0).toFixed(ov.requestsPerMinute < 10 ? 1 : 0)} /min`;
        $(".mini-bars", rpm).innerHTML = miniBars(ts?.points?.map((p) => p.requests));
        $(".pulse-value", err).textContent = `${errRate.toFixed(errRate < 10 ? 1 : 0)}%`;
        $(".mini-bars", err).innerHTML = miniBars(ts?.points?.map((p) => p.clientErrors + p.serverErrors));
        const count = $(".pulse-count", err);
        count.hidden = !ov.serverErrorCount;
        count.textContent = compact(ov.serverErrorCount);
        count.title = `${fmt(ov.serverErrorCount)} server errors (5xx)`;
        err.classList.toggle("calm", errRate < 1);
    } else if (first) {
        $(".pulse-value", rpm).textContent = "offline";
        rpm.title = "The Analytics service did not answer";
    }
    const problems = (logs || []).filter((r) => outcomeTone(r.outcome) === "bad");
    const badge = $(".bell-count");
    badge.hidden = !problems.length;
    badge.textContent = problems.length > 99 ? "99+" : problems.length;
    $("#bellList").innerHTML = logs == null ? `<p class="menu-empty">The Analytics service did not answer.</p>`
        : problems.length ? problems.slice(0, 7).map((r) => `<a class="menu-row" href="#/logs">
        ${chip(r.statusCode, httpTone(r.statusCode))}<span class="menu-row-main"><span class="mono">${esc(r.method)} ${esc(r.path)}</span>
        <small>${esc(r.outcome.replaceAll("_", " ").toLowerCase())}, ${ago(r.timestamp)}</small></span></a>`).join("")
            : `<p class="menu-empty">No failed requests. All quiet.</p>`;
}

function closeMenus(except = null) {
    $$(".dropdown.open").forEach((d) => {
        if (d === except) return;
        d.classList.remove("open");
        $("[aria-expanded]", d)?.setAttribute("aria-expanded", "false");
    });
}

async function pollServices() {
    const check = async (service) => {
        const lamp = $(`#lamp-${service}`);
        if (!lamp) return;
        try {
            const response = await fetch(`${urls[service]}/health`, {headers: {Accept: "application/json"}});
            lamp.className = `lamp-dot ${response.ok ? "up" : "down"}`;
        } catch {
            lamp.className = "lamp-dot down";
        }
    };
    await Promise.all(["management", "gateway", "analytics"].map(check));
}

async function loadOrganization(force = false) {
    if (session?.role !== "TENANT_ADMIN") return null;
    if (!cache.org || force) cache.org = await api("management", "/api/tenant/organization");
    return cache.org;
}

/** "#/routes/12" -> ["routes", "12"] */
function route() {
    if (!session) return renderLogin();
    if (session.expiresAt && Date.now() > session.expiresAt) return signOut("Your session has expired. Sign in again.");
    const [name = "overview", ...params] = location.hash.replace(/^#\/?/, "").split("/").filter(Boolean);
    const allowed = NAV[session.role].flatMap(([, items]) => items.map(([id]) => id));
    const pageName = allowed.includes(name) ? name : "overview";
    pageTimers.forEach(clearInterval);
    pageTimers = [];
    leaveGuard = null;
    lastHash = location.hash;
    $$(".nav-link").forEach((a) => {
        if (a.dataset.page !== pageName) a.removeAttribute("aria-current"); else a.setAttribute("aria-current", "page");
    });
    $(".shell")?.classList.remove("nav-open");
    closeMenus();
    const navItem = NAV[session.role].flatMap(([, items]) => items).find(([id]) => id === pageName);
    if (navItem && $("#topTitle")) $("#topTitle").innerHTML = `${icon(navItem[2])}<span>${esc(navItem[1])}</span>`;
    // every navigation renders into a FRESH container: a slow, older page that finishes later
    // writes into its own (now detached) container and can never overwrite the current page
    const host = $("#page");
    host.innerHTML = "";
    const page = document.createElement("div");
    host.append(page);
    page.innerHTML = `<div class="skeleton" style="width:40%;height:28px;margin:8px 0 24px"></div><div class="panel"><div class="skeleton"></div><div class="skeleton" style="width:70%"></div><div class="skeleton" style="width:55%"></div></div>`;
    const render = PAGES[pageName];
    Promise.resolve().then(() => render(page, params)).catch((error) => {
        if (error.status === 401 || !page.isConnected) return;
        page.innerHTML = `<div class="panel">${emptyState("This page could not load", error.message,
            `<button class="btn" type="button" data-action="reload">Try again</button>`)}</div>`;
    });
    host.focus({preventScroll: true});
    window.scrollTo(0, 0);
}

function pageHead(title, text, actions = "") {
    document.title = `${title} - FluxGateShield`;
    return `<div class="page-head"><div><h1>${esc(title)}</h1>${text ? `<p>${text}</p>` : ""}</div>${actions ? `<div class="actions">${actions}</div>` : ""}</div>`;
}

/* ===================================================================== */
/* 5b. LIVE & INTERACTIVE HELPERS                                         */
/* ===================================================================== */

let pageTimers = [];     // intervals of the current page, cleared on every navigation
let leaveGuard = null;   // () => true when the current page has unsaved changes
let lastHash = "";
const reducedMotion = () => window.matchMedia("(prefers-reduced-motion: reduce)").matches;
const isLive = () => store.get("localStorage", "fgs-live", true);

/** Runs fn every ms while this page is shown, the tab is visible and "Live" is on. */
function every(ms, fn, page) {
    const id = setInterval(() => {
        if (!page.isConnected) return clearInterval(id);
        if (document.hidden || !isLive()) return;
        Promise.resolve(fn()).catch(() => { /* next tick tries again */
        });
    }, ms);
    pageTimers.push(id);
}

/** Watches the page: new readouts count up to their value, new tables become cards on phones. */
function observePage(host) {
    const enhance = () => {
        $$(".readout:not([data-done]), .stat:not([data-done])", host).forEach((r) => {
            r.dataset.done = "1";
            countUp(r);
        });
        $$("table:not([data-labelled])", host).forEach(labelTable);
    };
    new MutationObserver(enhance).observe(host, {childList: true, subtree: true});
}

const lastNumbers = new Map();

function countUp(readout) {
    const el = $(".value", readout);
    const key = `${location.hash}|${$(".label", readout)?.textContent}`;
    const m = el?.textContent.match(/^([^\d-]*)(-?[\d,]*\.?\d+)(.*)$/);
    if (!m) return;
    const to = parseFloat(m[2].replace(/,/g, ""));
    const decimals = (m[2].split(".")[1] || "").length;
    const from = lastNumbers.has(key) ? lastNumbers.get(key) : 0;
    lastNumbers.set(key, to);
    if (from === to || reducedMotion()) return;
    if (lastNumbers.size > 1 && from !== 0) readout.classList.add("changed");
    const started = performance.now();
    const step = (now) => {
        const k = Math.min(1, (now - started) / 700);
        const v = from + (to - from) * (1 - Math.pow(1 - k, 3));
        el.textContent = m[1] + v.toLocaleString(undefined, {
            minimumFractionDigits: decimals,
            maximumFractionDigits: decimals
        }) + m[3];
        if (k < 1) requestAnimationFrame(step);
    };
    requestAnimationFrame(step);
}

/** Copies every column title into data-label, so CSS can show each row as a card on small screens. */
function labelTable(table) {
    table.dataset.labelled = "1";
    const heads = $$("thead th", table).map((th) => th.textContent.trim());
    if (!heads.length) return;
    table.classList.add("cards");
    $$("tbody tr", table).forEach((tr) => [...tr.children].forEach((td, i) => {
        td.dataset.label = heads[i] || "";
    }));
}

/** Small trend line (overview readout). */
function sparkline(values) {
    if (!values?.length) return "";
    const max = Math.max(1, ...values);
    const pts = values.map((v, i) => `${((i / Math.max(1, values.length - 1)) * 100).toFixed(1)},${(28 - (v / max) * 26).toFixed(1)}`).join(" ");
    return `<svg class="spark" viewBox="0 0 100 30" preserveAspectRatio="none" aria-hidden="true"><polyline points="${pts}"/></svg>`;
}

/* ---- chart hover: crosshair + values at the pointer ---- */
function chartHover(event) {
    const wrap = event.target.closest?.(".chart-plot");
    if (!wrap) return;
    const points = JSON.parse(wrap.dataset.points);
    const rect = wrap.getBoundingClientRect();
    const {w: W, l: L, r: R} = JSON.parse(wrap.dataset.layout);
    const slot = (W - L - R) / points.length;
    const xView = ((event.clientX - rect.left) / rect.width) * W;
    const i = Math.max(0, Math.min(points.length - 1, Math.floor((xView - L) / slot)));
    const [time, requests, success, errors, limited, latency] = points[i];
    const xPx = ((L + slot * (i + 0.5)) / W) * rect.width;
    let tip = $(".chart-tip", wrap);
    if (!tip) {
        wrap.insertAdjacentHTML("beforeend", `<div class="chart-tip" role="status"></div>`);
        tip = $(".chart-tip", wrap);
    }
    $$(".bar-col", wrap).forEach((b, k) => b.classList.toggle("hot", k === i));
    tip.innerHTML = `<strong>${new Date(time).toLocaleString(undefined, {dateStyle: "medium", timeStyle: "short"})}</strong>
    <span><i class="total"></i>Total<b>${fmt(requests)}</b></span><span><i class="success"></i>Success<b>${fmt(success)}</b></span>
    <span><i class="errors"></i>Errors<b>${fmt(errors)}</b></span><span><i class="limited"></i>Limited<b>${fmt(limited)}</b></span>
    <span><i class="latency"></i>Avg latency<b>${shortMs(latency)}</b></span>`;
    const half = 95;
    tip.style.left = `${Math.min(Math.max(xPx, half), rect.width - half)}px`;
    wrap.classList.add("hovering");
}

document.addEventListener("pointermove", chartHover);
document.addEventListener("pointerleave", (event) => {
    const wrap = event.target.classList?.contains("chart-plot") ? event.target : null;
    if (!wrap) return;
    wrap.classList.remove("hovering");
    $$(".bar-col.hot", wrap).forEach((b) => b.classList.remove("hot"));
}, true);

/* ---- command palette (Ctrl+K): jump to any page, route, consumer or organization ---- */
async function openPalette() {
    if (!session || $(".palette")) return;
    const items = NAV[session.role].flatMap(([group, list]) => list.map(([id, label]) => ({
        label,
        hint: group,
        href: `#/${id}`
    })));
    document.body.insertAdjacentHTML("beforeend", `<div class="palette" role="dialog" aria-modal="true" aria-label="Jump to">
    <div class="palette-box"><input class="palette-input" placeholder="Jump to a page, route or consumer" aria-label="Search">
    <ul class="palette-list" role="listbox"></ul><div class="palette-foot">↑ ↓ to move, Enter to open, Esc to close</div></div></div>`);
    const box = $(".palette");
    const input = $(".palette-input", box);
    const list = $(".palette-list", box);
    let active = 0;
    let shown = items;
    const draw = () => {
        const q = input.value.toLowerCase().trim();
        shown = items.filter((it) => `${it.label} ${it.hint}`.toLowerCase().includes(q)).slice(0, 12);
        active = Math.min(active, Math.max(0, shown.length - 1));
        list.innerHTML = shown.map((it, i) => `<li role="option" aria-selected="${i === active}" data-i="${i}"><span>${esc(it.label)}</span><small>${esc(it.hint)}</small></li>`).join("")
            || `<li class="none">Nothing found for "${esc(input.value)}"</li>`;
    };
    const close = () => box.remove();
    const go = (it) => {
        if (!it) return;
        close();
        location.hash = it.href;
    };
    input.oninput = () => {
        active = 0;
        draw();
    };
    input.onkeydown = (event) => {
        if (event.key === "ArrowDown") {
            active = Math.min(shown.length - 1, active + 1);
            draw();
            event.preventDefault();
        } else if (event.key === "ArrowUp") {
            active = Math.max(0, active - 1);
            draw();
            event.preventDefault();
        } else if (event.key === "Enter") go(shown[active]);
        else if (event.key === "Escape") close();
    };
    box.onclick = (event) => {
        const li = event.target.closest("[data-i]");
        if (li) go(shown[Number(li.dataset.i)]);
        else if (event.target === box) close();
    };
    draw();
    input.focus();
    // add live data in the background, the list grows when it arrives
    try {
        if (session.role === "TENANT_ADMIN") {
            const [routes, consumers] = await Promise.all([cache.routes || api("management", "/api/tenant/route"), cache.consumers || api("management", "/api/tenant/consumers")]);
            cache.routes = routes;
            cache.consumers = consumers;
            routes.forEach((r) => items.push({
                label: r.name,
                hint: `Route ${r.pathPattern}`,
                href: `#/routes/${r.id}`
            }));
            consumers.forEach((c) => items.push({
                label: c.name,
                hint: `Consumer on ${c.planName}`,
                href: "#/consumers"
            }));
            items.push({label: "New route", hint: "Action", href: "#/routes/new"});
        } else {
            const orgs = cache.orgs || await api("management", "/api/platform/organization");
            cache.orgs = orgs;
            orgs.forEach((o) => items.push({label: o.name, hint: `Organization /${o.slug}/`, href: "#/organizations"}));
        }
        if (box.isConnected) draw();
    } catch { /* pages are enough */
    }
}

/* ===================================================================== */
/* 6. PAGES                                                               */
/* ===================================================================== */

const PAGES = {};

/* ---------------------------------------------------------------- dashboard (both roles) */
const DASH_RANGES = ["15m", "1h", "6h", "24h", "7d", "30d"];

/** Totals of a list of time-series points. */
function sumPoints(points) {
    const t = {requests: 0, success: 0, errors: 0, latencyWeight: 0};
    points.forEach((p) => {
        const errors = (p.clientErrors || 0) + (p.serverErrors || 0);
        t.requests += p.requests || 0;
        t.errors += errors;
        t.success += Math.max(0, (p.requests || 0) - errors);
        t.latencyWeight += (p.avgLatencyMs || 0) * (p.requests || 0);
    });
    t.successRate = t.requests ? (t.success / t.requests) * 100 : null;
    t.errorRate = t.requests ? (t.errors / t.requests) * 100 : null;
    t.latency = t.requests ? t.latencyWeight / t.requests : null;
    return t;
}

function minutesLabel(min) {
    if (min < 60) return `${Math.round(min)} min`;
    if (min < 48 * 60) return `${+(min / 60).toFixed(1)} h`;
    return `${+(min / 1440).toFixed(1)} days`;
}

/**
 * Compares the newer half of the period with the older half, so every card can say
 * "up 3% vs previous 12 h" without a second request to the backend.
 */
function periodChange(series) {
    const pts = series?.points || [];
    if (pts.length < 4) return null;
    const mid = Math.floor(pts.length / 2);
    const older = sumPoints(pts.slice(0, mid));
    const newer = sumPoints(pts.slice(mid));
    const rel = (a, b) => (a ? ((b - a) / a) * 100 : null);
    return {
        label: `vs previous ${minutesLabel((pts.length - mid) * (series.bucketMinutes || 1))}`,
        requests: rel(older.requests, newer.requests),
        successRate: older.successRate == null || newer.successRate == null ? null : newer.successRate - older.successRate,
        errorRate: older.errorRate == null || newer.errorRate == null ? null : newer.errorRate - older.errorRate,
        latency: rel(older.latency, newer.latency),
    };
}

/** One KPI card. goodWhenUp decides the colour of the change arrow. */
function statCard({label, value, iconName, tone, change, changeLabel, goodWhenUp = true, note = ""}) {
    let foot = `<span class="muted">${esc(note)}</span>`;
    if (change != null && Number.isFinite(change)) {
        const up = change >= 0;
        const flat = Math.abs(change) < 0.05;
        const good = flat ? "flat" : up === goodWhenUp ? "good" : "bad";
        foot = `<span class="delta ${good}">${icon(up ? "up" : "down", 13)}${Math.abs(change).toFixed(1)}%</span><span class="muted">${esc(changeLabel)}</span>`;
    }
    return `<div class="stat tone-${tone}">
    <div class="stat-top"><span class="label">${esc(label)}</span><span class="stat-icon">${icon(iconName, 17)}</span></div>
    <div class="value">${value}</div>
    <div class="stat-foot">${foot}</div></div>`;
}

/** The four cards at the top of the dashboard and the analytics page. */
function statCards(ov, series) {
    if (!ov) return emptyState("Traffic numbers are not available", "The Analytics service did not answer. The rest of the console still works.");
    const total = ov.totalRequests || 0;
    const successRate = total ? (ov.successCount / total) * 100 : null;
    const errorRate = total ? ((ov.clientErrorCount + ov.serverErrorCount) / total) * 100 : null;
    const c = periodChange(series) || {};
    const rateText = (v) => (v == null ? "–" : `${v.toFixed(v >= 99.95 || v === 0 ? 0 : v < 10 ? 2 : 1)}%`);
    return `<div class="stat-grid">
    ${statCard({
        label: "Total requests",
        value: fmt(total),
        iconName: "pulse",
        tone: "teal",
        change: c.requests,
        changeLabel: c.label,
        note: `${Number(ov.requestsPerMinute || 0).toFixed(1)} per minute`
    })}
    ${statCard({
        label: "Success rate",
        value: rateText(successRate),
        iconName: "check",
        tone: "green",
        change: c.successRate,
        changeLabel: c.label,
        note: `${fmt(ov.successCount)} successful`
    })}
    ${statCard({
        label: "Error rate",
        value: rateText(errorRate),
        iconName: "x",
        tone: "red",
        change: c.errorRate,
        changeLabel: c.label,
        goodWhenUp: false,
        note: `${fmt(ov.serverErrorCount)} × 5xx, ${fmt(ov.clientErrorCount)} × 4xx`
    })}
    ${statCard({
        label: "Avg latency",
        value: `${fmt(ov.avgLatencyMs)}ms`,
        iconName: "clock",
        tone: "amber",
        change: c.latency,
        changeLabel: c.label,
        goodWhenUp: false,
        note: ov.p95LatencyMs ? `p95 ${shortMs(ov.p95LatencyMs)}` : `slowest ${shortMs(ov.maxLatencyMs)}`
    })}
  </div>`;
}

/** "Nice" upper bound for an axis: 2,734 -> 3,000 */
function niceMax(v) {
    if (v <= 0) return 1;
    const p = Math.pow(10, Math.floor(Math.log10(v)));
    const n = v / p;
    return (n <= 1 ? 1 : n <= 1.5 ? 1.5 : n <= 2 ? 2 : n <= 3 ? 3 : n <= 4 ? 4 : n <= 5 ? 5 : n <= 6 ? 6 : n <= 8 ? 8 : 10) * p;
}

/** Smooth line through points (Catmull-Rom converted to cubic Bezier). */
function smoothPath(pts) {
    if (!pts.length) return "";
    if (pts.length < 3) return pts.map(([x, y], i) => `${i ? "L" : "M"}${x.toFixed(1)},${y.toFixed(1)}`).join(" ");
    let d = `M${pts[0][0].toFixed(1)},${pts[0][1].toFixed(1)}`;
    for (let i = 0; i < pts.length - 1; i++) {
        const p0 = pts[i - 1] || pts[i], p1 = pts[i], p2 = pts[i + 1], p3 = pts[i + 2] || p2;
        const c1 = [p1[0] + (p2[0] - p0[0]) / 6, p1[1] + (p2[1] - p0[1]) / 6];
        const c2 = [p2[0] - (p3[0] - p1[0]) / 6, p2[1] - (p3[1] - p1[1]) / 6];
        d += ` C${c1[0].toFixed(1)},${c1[1].toFixed(1)} ${c2[0].toFixed(1)},${c2[1].toFixed(1)} ${p2[0].toFixed(1)},${p2[1].toFixed(1)}`;
    }
    return d;
}

/** Bars = all requests per time bucket, green line = successful, red dashed line = errors. */
function comboChart(points, bucketMinutes) {
    const W = 900, H = 280, L = 0, R = 0, T = 12, B = 28;
    const n = points.length;
    const slot = (W - L - R) / n;
    const barW = Math.max(1, Math.min(slot * 0.78, 40));
    const errorsOf = (p) => (p.clientErrors || 0) + (p.serverErrors || 0);
    const max = niceMax(Math.max(1, ...points.map((p) => p.requests)));
    const cx = (i) => L + slot * (i + 0.5);
    const y = (v) => T + (1 - v / max) * (H - T - B);
    const ticks = [0, 0.25, 0.5, 0.75, 1].map((f) => max * f);
    const labelEvery = Math.max(1, Math.ceil(n / 8));
    const label = (t) => {
        const d = new Date(t);
        return bucketMinutes >= 1440 ? d.toLocaleDateString(undefined, {day: "numeric", month: "short"})
            : bucketMinutes >= 360 ? `${d.toLocaleDateString(undefined, {
                    day: "numeric",
                    month: "short"
                })} ${d.toLocaleTimeString(undefined, {hour: "2-digit", minute: "2-digit"})}`
                : d.toLocaleTimeString(undefined, {hour: "2-digit", minute: "2-digit"});
    };
    const success = points.map((p, i) => [cx(i), y(Math.max(0, p.requests - errorsOf(p)))]);
    const errors = points.map((p, i) => [cx(i), y(errorsOf(p))]);
    const dots = n <= 60;
    const data = esc(JSON.stringify(points.map((p) => [p.time, p.requests, Math.max(0, p.requests - errorsOf(p)), errorsOf(p), p.rateLimited || 0, p.avgLatencyMs])));
    return `<div class="chart-wrap">
    <div class="chart-axis-y">${ticks.map((t) => `<span style="top:${((y(t) / H) * 100).toFixed(2)}%">${compact(t)}</span>`).join("")}</div>
    <div class="chart-plot" data-points="${data}" data-layout='{"w":${W},"l":${L},"r":${R}}'>
    <svg class="chart combo" viewBox="0 0 ${W} ${H}" preserveAspectRatio="none" role="img" aria-label="Requests over time, up to ${fmt(max)} per ${bucketMinutes} minutes">
    ${ticks.map((t) => `<line class="grid-line" x1="0" x2="${W}" y1="${y(t).toFixed(1)}" y2="${y(t).toFixed(1)}"/>`).join("")}
    ${points.map((p, i) => `<g class="bar-col"><rect class="bar-bg" x="${(cx(i) - slot / 2).toFixed(1)}" y="${T}" width="${slot.toFixed(1)}" height="${H - T - B}"/>
      <rect class="bar-v" x="${(cx(i) - barW / 2).toFixed(1)}" y="${y(p.requests).toFixed(1)}" width="${barW.toFixed(1)}" height="${Math.max(0, y(0) - y(p.requests)).toFixed(1)}" rx="${Math.min(3, barW / 4).toFixed(1)}"/></g>`).join("")}
    <path class="line success" d="${smoothPath(success)}"/>
    <path class="line errors" d="${smoothPath(errors)}"/>
    ${dots ? success.map(([x, yy]) => `<circle class="dot success" cx="${x.toFixed(1)}" cy="${yy.toFixed(1)}" r="2.6"/>`).join("") : ""}
    ${dots ? errors.map(([x, yy]) => `<circle class="dot errors" cx="${x.toFixed(1)}" cy="${yy.toFixed(1)}" r="2.6"/>`).join("") : ""}
    </svg>
    <div class="chart-axis-x">${points.map((p, i) => (i % labelEvery === 0 ? `<span class="${(i / labelEvery) % 2 ? "alt" : ""}" style="left:${((cx(i) / W) * 100).toFixed(2)}%">${label(p.time)}</span>` : "")).join("")}</div>
    </div>
  </div>`;
}

function chartLegend(series) {
    const t = sumPoints(series?.points || []);
    return `<span><i class="total"></i>${compact(t.requests)} Total</span><span><i class="success"></i>${compact(t.success)} Success</span>
    <span><i class="errors"></i>${compact(t.errors)} Errors</span>`;
}

/** p-th percentile of a sorted list (nearest rank). */
function percentile(sorted, p) {
    if (!sorted.length) return null;
    return sorted[Math.min(sorted.length - 1, Math.max(0, Math.ceil(p * sorted.length) - 1))];
}

function latencyPanel(logs, ov) {
    const values = (logs || []).map((r) => Number(r.latencyMs)).filter((v) => Number.isFinite(v)).sort((a, b) => a - b);
    if (!values.length) return emptyState("No requests yet", "Percentiles appear once requests go through the gateway in this period.");
    const rows = [["p50", "Half of the requests were faster", 0.5, "green"], ["p90", "9 of 10 were faster", 0.9, "blue"],
        ["p95", "19 of 20 were faster", 0.95, "amber"], ["p99", "99 of 100 were faster", 0.99, "red"]].map(([k, text, p, tone]) => [k, text, percentile(values, p), tone]);
    const top = Math.max(1, ...rows.map((r) => r[2]));
    return `<div class="pct-list">${rows.map(([k, text, v, tone]) => `
    <div class="pct-row" title="${esc(text)}"><div class="pct-label"><span>${k}<small>${esc(text)}</small></span><strong>${shortMs(v)}</strong></div>
      <div class="pct-track"><i class="tone-${tone}" style="width:${Math.max(2, (v / top) * 100).toFixed(1)}%"></i></div></div>`).join("")}</div>
    <p class="panel-note">Measured over the last ${fmt(values.length)} requests of this period${ov?.p95LatencyMs ? `. Over all traffic the gateway estimates p95 at ${shortMs(ov.p95LatencyMs)}` : ""}.</p>`;
}

function topRoutesPanel(stats, routes, orgName) {
    if (!stats?.length) return emptyState("No traffic yet", "Routes appear here after their first request in this period.");
    const byId = Object.fromEntries((routes || []).map((r) => [r.routeId, r]));
    return `<ol class="toplist">${[...stats].sort((a, b) => b.requests - a.requests).slice(0, 6).map((s, i) => {
        const r = byId[s.routeId];
        const errorRate = s.requests ? ((s.clientErrors + s.serverErrors) / s.requests) * 100 : 0;
        return `<li><button type="button" class="toplist-row" data-top-route="${esc(s.routeId)}" title="Show only this route in Analytics">
      <span class="rank">${i + 1}</span>
      <span class="tl-main"><span class="tl-path">${r ? [...(r.allowedMethods || [])].sort().slice(0, 2).map(methodBadge).join("") : ""}
        <span class="mono">${esc(r ? r.pathPattern : s.routeId)}</span></span>
        <small>${esc(r ? `${r.name}, ${s.routeId}` : orgName ? orgName(s.organizationId) : s.routeId)}</small></span>
      <span class="tl-stats">
        <span title="Requests">${icon("up", 13)}${fmt(s.requests)}</span>
        <span class="${s.avgLatencyMs > 1000 ? "warn" : "ok"}" title="Average latency">${icon("clock", 13)}${shortMs(s.avgLatencyMs)}</span>
        <span class="${errorRate > 5 ? "bad" : "muted"}" title="Errors (4xx + 5xx)">${icon("x", 13)}${errorRate.toFixed(1)}%</span>
      </span></button></li>`;
    }).join("")}</ol>`;
}

function responseMixPanel(ov) {
    if (!ov || !ov.totalRequests) return emptyState("Nothing to break down yet", "Send a few requests through the gateway.");
    const total = ov.totalRequests;
    const limited = Math.min(ov.rateLimitedCount || 0, ov.clientErrorCount || 0);
    const parts = [
        ["Successful", ov.successCount, "green", "2xx and 3xx answers, cache hits"],
        ["Rate limited", limited, "amber", "429: rate limit or plan quota reached"],
        ["Other client errors", Math.max(0, (ov.clientErrorCount || 0) - limited), "blue", "4xx: wrong key, blocked, not found"],
        ["Server errors", ov.serverErrorCount, "red", "5xx: backend failed, timed out or circuit open"],
    ];
    return `<div class="mix-bar" role="img" aria-label="Share of answers">${parts.map(([l, v, tone]) => (v ? `<i class="tone-${tone}" style="width:${((v / total) * 100).toFixed(2)}%" title="${esc(l)}: ${fmt(v)}"></i>` : "")).join("")}</div>
    <ul class="mix-list">${parts.map(([l, v, tone, text]) => `<li><span class="mix-dot tone-${tone}"></span><span class="mix-name">${esc(l)}<small>${esc(text)}</small></span>
      <span class="mix-num"><strong>${fmt(v)}</strong><small>${((v / total) * 100).toFixed(1)}%</small></span></li>`).join("")}</ul>
    ${ov.idempotentReplayCount ? `<p class="panel-note">${fmt(ov.idempotentReplayCount)} repeated POST requests were answered from the idempotency store.</p>` : ""}`;
}

function recentPanel(logs) {
    if (!logs?.length) return emptyState("No requests in this period", "Requests show up here a few seconds after they pass the gateway.");
    return `<ul class="recent">${logs.slice(0, 7).map((r) => `<li><a href="#/logs" title="${esc(r.correlationId || "")}">
    ${methodBadge(r.method)}<span class="recent-main"><span class="mono">${esc(r.path)}</span><small>${esc(r.consumerName || r.clientIp || "–")}, ${ago(r.timestamp)}</small></span>
    ${chip(r.statusCode, httpTone(r.statusCode))}<span class="recent-ms">${shortMs(r.latencyMs)}</span></a></li>`).join("")}</ul>`;
}

PAGES.overview = async (page) => {
    const platform = session.role === "PLATFORM_ADMIN";
    const state = store.get("sessionStorage", "fgs-dash", {range: "24h"});
    if (!DASH_RANGES.includes(state.range)) state.range = "24h";

    const [org, routes, consumers, orgs] = await Promise.all([
        platform ? null : loadOrganization(true),
        platform ? [] : api("management", "/api/tenant/route"),
        platform ? [] : api("management", "/api/tenant/consumers").catch(() => []),
        platform ? api("management", "/api/platform/organization") : null,
    ]);
    if (platform) cache.orgs = orgs; else cache.routes = routes;
    const orgName = (id) => (orgs || []).find((o) => String(o.id) === String(id))?.name || `Organization #${id}`;
    const subtitle = platform
        ? `${fmt(orgs.length)} organizations, ${fmt(orgs.filter((o) => o.status === "ACTIVE").length)} active`
        : `${esc(org.name)}, routes under <code>/${esc(org.slug)}/</code> ${chip(org.status, statusTone(org.status))}`;

    page.innerHTML = pageHead("Dashboard", subtitle, `
      <div class="segmented" id="dashRange" role="group" aria-label="Period">${DASH_RANGES.map((r) => `<button type="button" data-range="${r}" aria-pressed="${r === state.range}">${r}</button>`).join("")}</div>
      <button class="btn" type="button" id="dashRefresh">${icon("refresh", 15)}<span>Refresh</span></button>`) + `
    <div id="dashStats"><div class="stat-grid">${'<div class="stat"><div class="skeleton"></div><div class="skeleton" style="width:50%"></div></div>'.repeat(4)}</div></div>
    <div class="panel">
      <div class="panel-head"><h2>${icon("trend")}Request traffic</h2><div class="tools chart-legend" id="dashLegend"></div></div>
      <div class="panel-body chart-body" id="dashChart"><div class="skeleton"></div><div class="skeleton" style="width:70%"></div></div>
    </div>
    <div class="grid two">
      <div class="panel"><div class="panel-head"><h2>${icon("zap")}Top routes</h2><span class="muted tools">by request count</span></div>
        <div class="panel-body" id="dashTop"><div class="skeleton"></div></div></div>
      <div class="panel"><div class="panel-head"><h2>${icon("clock")}Latency percentiles</h2></div>
        <div class="panel-body" id="dashPct"><div class="skeleton"></div></div></div>
    </div>
    <div class="grid two">
      <div class="panel"><div class="panel-head"><h2>${icon("pie")}Response mix</h2></div><div class="panel-body" id="dashMix"><div class="skeleton"></div></div></div>
      <div class="panel"><div class="panel-head"><h2>${icon("list")}Recent requests</h2><div class="tools"><a class="btn small" href="#/logs">All requests</a></div></div>
        <div class="panel-body tight" id="dashRecent"><div class="skeleton"></div></div></div>
    </div>
    <div id="dashExtra"></div>`;

    // things that need action, under the charts
    if (platform) {
        const pending = orgs.filter((o) => o.status === "PENDING");
        if (pending.length) $("#dashExtra").innerHTML = `<div class="panel"><div class="panel-head"><h2>${icon("layers")}Waiting for activation</h2><span class="muted">${fmt(pending.length)}</span></div>
      <div class="table-wrap"><table><tbody>${pending.map((o) => `<tr><td><strong>${esc(o.name)}</strong><span class="sub mono">${esc(o.slug)}</span></td>
        <td class="muted small">${fmtDate(o.createdAt)}</td>
        <td class="right"><button class="btn small" type="button" data-action="orgStatus" data-id="${o.id}">Change status</button></td></tr>`).join("")}</tbody></table></div></div>`;
    } else {
        const secured = routes.filter((r) => r.authMode && r.authMode !== "NONE");
        const steps = [
            [routes.length > 0, `Register your first route: a path like <code>/${esc(org.slug)}/orders/**</code> pointing at your backend.`, "#/routes/new"],
            [secured.length > 0, "Protect a route with an API key or OAuth token, under the route's Access tab.", "#/routes"],
            [consumers.length > 0, "Add a consumer on a plan and give it an API key.", "#/consumers"],
        ];
        if (steps.some(([done]) => !done)) $("#dashExtra").innerHTML = `<div class="panel"><div class="panel-head"><h2>${icon("check")}Getting set up</h2>
      <span class="muted">${steps.filter(([d]) => d).length} of ${steps.length} done</span></div>
      <div class="panel-body"><ol class="steps">${steps.map(([done, text, href]) => `<li class="${done ? "done" : ""}">${text} ${done ? "" : `<a href="${href}">Open</a>`}</li>`).join("")}</ol></div></div>`;
    }

    const load = async () => {
        store.set("sessionStorage", "fgs-dash", state);
        const scope = {range: state.range};
        const refresh = $("#dashRefresh", page);
        refresh?.classList.add("spinning");
        const [ov, series, stats, logs] = await Promise.all([
            api("analytics", "/api/analytics/overview", {query: scope}).catch(() => null),
            api("analytics", "/api/analytics/timeseries", {query: scope}).catch(() => null),
            api("analytics", "/api/analytics/routes", {query: scope}).catch(() => null),
            api("analytics", "/api/analytics/logs", {query: {range: state.range, limit: 200}}).catch(() => null),
        ]);
        refresh?.classList.remove("spinning");
        if (!page.isConnected) return;
        $("#dashStats", page).innerHTML = statCards(ov, series);
        $("#dashLegend", page).innerHTML = series?.points?.length ? chartLegend(series) : "";
        $("#dashChart", page).innerHTML = series?.points?.length ? comboChart(series.points, series.bucketMinutes)
            : emptyState(ov ? "No traffic in this period" : "Analytics is not reachable", ov ? "Send a few requests through the gateway, or pick a longer period." : "Start the Analytics service to see the traffic chart.");
        $("#dashTop", page).innerHTML = topRoutesPanel(stats, routes, platform ? orgName : null);
        $("#dashPct", page).innerHTML = latencyPanel(logs, ov);
        $("#dashMix", page).innerHTML = responseMixPanel(ov);
        $("#dashRecent", page).innerHTML = recentPanel(logs);
    };

    $("#dashRange", page).onclick = (event) => {
        const button = event.target.closest("[data-range]");
        if (!button) return;
        state.range = button.dataset.range;
        $$("#dashRange button", page).forEach((b) => b.setAttribute("aria-pressed", String(b === button)));
        load();
    };
    $("#dashRefresh", page).onclick = () => load();
    $("#dashTop", page).onclick = (event) => {
        const row = event.target.closest("[data-top-route]");
        if (!row) return;
        const a = store.get("sessionStorage", "fgs-analytics", {range: "24h", routeId: "", organizationId: ""});
        store.set("sessionStorage", "fgs-analytics", {...a, range: state.range, routeId: row.dataset.topRoute});
        location.hash = "#/analytics";
    };
    await load();
    every(15000, load, page);
};

/* ---------------------------------------------------------------- organizations (platform) */
PAGES.organizations = async (page) => {
    const orgs = await api("management", "/api/platform/organization");
    cache.orgs = orgs;
    page.innerHTML = pageHead("Organizations", "Each organization is a tenant with its own routes, consumers and admin. Its slug is the first part of every route path.",
        `<button class="btn primary" type="button" data-action="orgCreate">New organization</button>`) + `
    <div class="panel">
      <div class="panel-head"><input class="input" id="orgSearch" placeholder="Search by name or slug" style="max-width:320px">
        <div class="tools"><span class="muted small">${fmt(orgs.length)} organizations</span></div></div>
      <div class="table-wrap" id="orgTable"></div>
    </div>`;
    const draw = () => {
        const q = $("#orgSearch").value.toLowerCase();
        const rows = orgs.filter((o) => `${o.name} ${o.slug}`.toLowerCase().includes(q));
        $("#orgTable").innerHTML = rows.length ? `<table>
      <thead><tr><th>Organization</th><th>Status</th><th>Created</th><th></th></tr></thead>
      <tbody>${rows.map((o) => `<tr>
        <td><strong>${esc(o.name)}</strong><span class="sub mono">/${esc(o.slug)}/…</span></td>
        <td>${chip(o.status, statusTone(o.status))}</td>
        <td class="muted small">${fmtDate(o.createdAt)}</td>
        <td class="right nowrap">
          <button class="btn small" type="button" data-action="orgAdmin" data-id="${o.id}">Tenant admin</button>
          <button class="btn small" type="button" data-action="orgStatus" data-id="${o.id}">Status</button>
          <button class="btn small" type="button" data-action="orgEdit" data-id="${o.id}">Edit</button>
          <button class="btn small danger" type="button" data-action="orgDelete" data-id="${o.id}">Delete</button></td></tr>`).join("")}</tbody></table>`
            : emptyState(orgs.length ? "No organization matches" : "No organizations yet",
                orgs.length ? "Try another name." : "Create the first tenant, then give it a tenant admin.",
                orgs.length ? "" : `<button class="btn primary" type="button" data-action="orgCreate">New organization</button>`);
    };
    $("#orgSearch").oninput = draw;
    draw();
};

function orgForm(org) {
    const body = openModal(org ? `Edit ${org.name}` : "New organization", `
    <form id="orgForm" class="form-grid" novalidate>
      <label class="field full"><span>Name</span><input class="input" name="name" value="${esc(org?.name)}" required minlength="3" maxlength="100"></label>
      <label class="field full"><span>Slug</span><input class="input mono" name="slug" value="${esc(org?.slug)}" required pattern="[a-z0-9]+(-[a-z0-9]+)*" maxlength="100">
        <span class="hint">Lowercase letters, digits and dashes. Every route of this organization starts with /slug/.</span></label>
      <div class="full form-actions"><span class="form-message"></span>
        <button class="btn" type="button" data-close>Cancel</button>
        <button class="btn primary" type="submit">${org ? "Save organization" : "Create organization"}</button></div>
    </form>`);
    const form = $("#orgForm", body);
    const nameInput = form.elements.name;
    if (!org) nameInput.oninput = () => {
        if (!form.slug.dataset.touched) form.slug.value = nameInput.value.toLowerCase().trim().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
    };
    form.slug.oninput = () => {
        form.slug.dataset.touched = "1";
    };
    form.onsubmit = async (event) => {
        event.preventDefault();
        const payload = {name: nameInput.value.trim(), slug: form.slug.value.trim()};
        if (await submitForm(form, () => api("management", org ? `/api/platform/organization/${org.id}` : "/api/platform/organization",
            {
                method: org ? "PUT" : "POST",
                body: payload
            }), org ? "Organization saved" : `Organization ${payload.name} created. Activate it and add a tenant admin.`)) route();
    };
}

async function orgStatus(org) {
    const body = openModal(`Status of ${org.name}`, `
    <form id="statusForm" novalidate>
      <div class="rows">${[["PENDING", "Created, not yet allowed to send traffic."], ["ACTIVE", "Routes are live on the gateway."],
        ["SUSPENDED", "All routes stop at once (the gateway answers 404). Reversible."]].map(([s, text]) => `
        <label class="check" style="border-radius:9px;padding:10px 12px"><input type="radio" name="status" value="${s}" ${org.status === s ? "checked" : ""}>
          <span><strong>${s[0] + s.slice(1).toLowerCase()}</strong><br><span class="muted small">${text}</span></span></label>`).join("")}</div>
      <div class="form-actions"><span class="form-message"></span><button class="btn" type="button" data-close>Cancel</button>
        <button class="btn primary" type="submit">Save status</button></div>
    </form>`);
    const form = $("#statusForm", body);
    form.onsubmit = async (event) => {
        event.preventDefault();
        if (await submitForm(form, () => api("management", `/api/platform/organization/${org.id}/status`,
            {method: "PATCH", body: {status: form.status.value}}), "Status saved")) route();
    };
}

async function orgAdmin(org) {
    let admin = null;
    try {
        admin = await api("management", `/api/platform/organization/${org.id}/tenant-admin`);
    } catch (error) {
        if (error.status !== 404) throw error;
    }
    const body = openModal(`Tenant admin of ${org.name}`, `
    <p class="muted" style="margin-top:0">${admin ? `Signs in as <strong>${esc(admin.username)}</strong> and manages this organization's routes and consumers.`
        : "This organization has no admin yet. Create one so the tenant can sign in."}</p>
    <form id="adminForm" class="form-grid" novalidate>
      <label class="field"><span>Username</span><input class="input" name="username" value="${esc(admin?.username)}" required minlength="4" maxlength="100" autocomplete="off"></label>
      <label class="field"><span>${admin ? "New password" : "Password"}</span><input class="input" name="password" type="password" ${admin ? "" : "required"} minlength="6" maxlength="100" autocomplete="new-password">
        <span class="hint">${admin ? "Required by the API when saving; enter the current or a new one." : "At least 6 characters."}</span></label>
      <label class="switch full"><input type="checkbox" name="enabled" ${!admin || admin.enabled ? "checked" : ""}> Can sign in</label>
      <div class="full form-actions"><span class="form-message"></span>
        ${admin ? `<button class="btn danger" type="button" id="deleteAdmin">Remove admin</button>` : ""}
        <button class="btn" type="button" data-close>Cancel</button>
        <button class="btn primary" type="submit">${admin ? "Save admin" : "Create admin"}</button></div>
    </form>`);
    const form = $("#adminForm", body);
    form.onsubmit = async (event) => {
        event.preventDefault();
        const payload = {
            username: form.username.value.trim(),
            password: form.password.value,
            enabled: form.enabled.checked
        };
        await submitForm(form, () => api("management", `/api/platform/organization/${org.id}/tenant-admin`,
            {
                method: admin ? "PUT" : "POST",
                body: payload
            }), admin ? "Tenant admin saved" : `Tenant admin ${payload.username} created`);
    };
    $("#deleteAdmin", body)?.addEventListener("click", async () => {
        if (!(await confirmDialog("Remove tenant admin", `Remove <strong>${esc(admin.username)}</strong>? Nobody can sign in for ${esc(org.name)} until you create a new admin.`, "Remove admin"))) return;
        try {
            await api("management", `/api/platform/organization/${org.id}/tenant-admin`, {method: "DELETE"});
            toast("Tenant admin removed");
        } catch (error) {
            toast(error.message, "bad");
        }
    });
}

/* ---------------------------------------------------------------- tenant organization */
PAGES.organization = async (page) => {
    const org = await loadOrganization(true);
    page.innerHTML = pageHead("Organization", "Your organization's details. The slug can only be changed by a platform admin.") + `
    <div class="grid two">
      <div class="panel"><div class="panel-head"><h2>Details</h2></div><div class="panel-body">
        <form id="tenantOrgForm" novalidate>
          <label class="field"><span>Name</span><input class="input" name="name" value="${esc(org.name)}" required minlength="4" maxlength="100"></label>
          <div class="form-actions"><span class="form-message"></span><button class="btn primary" type="submit">Save name</button></div>
        </form></div></div>
      <div class="panel"><div class="panel-head"><h2>On the gateway</h2></div><div class="panel-body"><dl class="kv">
        <dt>Slug</dt><dd><code>${esc(org.slug)}</code></dd>
        <dt>Route paths</dt><dd><code>${esc(urls.gateway)}/${esc(org.slug)}/…</code></dd>
        <dt>Status</dt><dd>${chip(org.status, statusTone(org.status))}</dd>
        <dt>Created</dt><dd>${fmtDate(org.createdAt)}</dd></dl></div></div>
    </div>`;
    const form = $("#tenantOrgForm");
    form.onsubmit = async (event) => {
        event.preventDefault();
        if (await submitForm(form, () => api("management", "/api/tenant/organization", {
            method: "PUT",
            body: {name: form.elements.name.value.trim()}
        }), "Organization name saved", false)) {
            const org = await loadOrganization(true);
            $("#railOrg").textContent = org.name;
        }
    };
};

/* ---------------------------------------------------------------- routes list */
PAGES.routes = async (page, params) => {
    if (params[0]) return routeEditor(page, params[0]);
    const routes = await api("management", "/api/tenant/route");
    cache.routes = routes;
    page.innerHTML = pageHead("Routes", "Each route forwards one public path to your backend. The lamps show which gates a request passes on the way.",
        `<a class="btn primary" href="#/routes/new">New route</a>`) + `
    <div class="panel">
      <div class="panel-head"><input class="input" id="routeSearch" placeholder="Search name, path or target" style="max-width:320px">
        <div class="tools"><div class="segmented" id="routeFilter">
          <button type="button" data-filter="all" aria-pressed="true">All</button><button type="button" data-filter="live" aria-pressed="false">Live</button>
          <button type="button" data-filter="paused" aria-pressed="false">Paused</button></div></div></div>
      <div class="table-wrap" id="routeTable"></div>
    </div>
    <div class="panel"><div class="panel-head"><h2>What the lamps mean</h2></div><div class="panel-body">
      <div class="signal-legend">${SIGNALS.map((s) => `<span class="on"><i class="signal on ${s.group}"></i>${esc(s.label)}</span>`).join("")}</div>
      <p class="muted small" style="margin:12px 0 0">Blue: who may call. Amber: what the gateway checks or changes. Green: how it talks to your backends.</p></div></div>`;
    let filter = "all";
    const draw = () => {
        const q = $("#routeSearch").value.toLowerCase();
        const rows = routes.filter((r) => (filter === "all" || (filter === "live") === r.active)
            && `${r.name} ${r.routeId} ${r.pathPattern} ${r.targetBaseUrl}`.toLowerCase().includes(q));
        $("#routeTable").innerHTML = rows.length ? `<table>
      <thead><tr><th>Route</th><th>Methods</th><th>Gates</th><th>Backend</th><th>Status</th></tr></thead>
      <tbody>${rows.map((r) => `<tr class="clickable" data-href="#/routes/${r.id}">
        <td><strong>${esc(r.name)}</strong><span class="sub mono">${esc(r.pathPattern)}</span></td>
        <td class="nowrap">${[...(r.allowedMethods || [])].sort().map(methodBadge).join("")}</td>
        <td>${signalStrip(r)}</td>
        <td><span class="mono small">${esc(r.targetBaseUrl)}</span>${r.policies?.loadBalancing?.upstreams?.length ? `<span class="sub">+ ${r.policies.loadBalancing.upstreams.length} more</span>` : ""}</td>
        <td><label class="switch" data-stop><input type="checkbox" data-action="routeToggle" data-id="${r.id}" ${r.active ? "checked" : ""}
          aria-label="Route ${esc(r.name)} live"></label></td></tr>`).join("")}</tbody></table>`
            : emptyState(routes.length ? "No route matches" : "No routes yet",
                routes.length ? "Change the search or the filter." : "Create a route to put one of your backend APIs behind the gateway.",
                routes.length ? "" : `<a class="btn primary" href="#/routes/new">New route</a>`);
    };
    $("#routeSearch").oninput = draw;
    $("#routeFilter").onclick = (event) => {
        const button = event.target.closest("[data-filter]");
        if (!button) return;
        filter = button.dataset.filter;
        $$("#routeFilter button").forEach((b) => b.setAttribute("aria-pressed", String(b === button)));
        draw();
    };
    draw();
};

/* ---------------------------------------------------------------- consumers & plans */
PAGES.consumers = async (page) => {
    const [plans, consumers, routes] = await Promise.all([
        api("management", "/api/tenant/plans"),
        api("management", "/api/tenant/consumers"),
        api("management", "/api/tenant/route").catch(() => []),
    ]);
    Object.assign(cache, {plans, consumers, routes});
    const limit = (v) => (v ? fmt(v) : "no limit");
    const secured = routes.filter((r) => r.authMode && r.authMode !== "NONE").length;

    page.innerHTML = pageHead("Consumers & plans", "Consumers are the apps and partners that call your APIs. Each one is on a plan that sets how many requests it may make.",
            `<button class="btn" type="button" data-action="planCreate">New plan</button><button class="btn primary" type="button" data-action="consumerCreate">New consumer</button>`) +
        (routes.length && !secured ? `<div class="panel" style="border-color:var(--amber)"><div class="panel-body">
      None of your routes asks for a key or token yet, so plans are not applied. Open a route and choose an option on its Access tab.</div></div>` : "") + `
    <div class="panel">
      <div class="panel-head"><h2>Plans</h2><span class="muted">limits per consumer, over all your routes</span></div>
      ${plans.length ? `<div class="table-wrap"><table>
        <thead><tr><th>Plan</th><th class="num">Per minute</th><th class="num">Per day</th><th class="num">Per month</th><th class="num">Consumers</th><th></th></tr></thead>
        <tbody>${plans.map((p) => `<tr>
          <td><strong>${esc(p.name)}</strong><span class="sub">${esc(p.description || "")}</span></td>
          <td class="num">${limit(p.requestsPerMinute)}</td><td class="num">${limit(p.requestsPerDay)}</td><td class="num">${limit(p.requestsPerMonth)}</td>
          <td class="num">${fmt(consumers.filter((c) => c.planId === p.id).length)}</td>
          <td class="right nowrap"><button class="btn small" type="button" data-action="planEdit" data-id="${p.id}">Edit</button>
            <button class="btn small danger" type="button" data-action="planDelete" data-id="${p.id}">Delete</button></td></tr>`).join("")}</tbody></table></div>`
            : emptyState("No plans yet", "Start with a plan such as Free: 60 per minute and 1,000 per day. Every consumer needs one.",
                `<button class="btn primary" type="button" data-action="planCreate">New plan</button>`)}
    </div>
    <div class="panel">
      <div class="panel-head"><h2>Consumers</h2><div class="tools"><input class="input" id="consumerSearch" placeholder="Search consumers" style="max-width:260px"></div></div>
      <div class="table-wrap" id="consumerTable"></div>
    </div>`;
    const draw = () => {
        const q = $("#consumerSearch").value.toLowerCase();
        const rows = consumers.filter((c) => `${c.name} ${c.planName} ${c.jwtClientId || ""}`.toLowerCase().includes(q));
        $("#consumerTable").innerHTML = rows.length ? `<table>
      <thead><tr><th>Consumer</th><th>Plan</th><th>OAuth client id</th><th class="num">Active keys</th><th>Status</th><th></th></tr></thead>
      <tbody>${rows.map((c) => `<tr>
        <td><strong>${esc(c.name)}</strong><span class="sub">${esc(c.description || "")}</span></td>
        <td>${chip(c.planName, "info")}</td>
        <td>${c.jwtClientId ? `<code>${esc(c.jwtClientId)}</code>` : `<span class="muted">–</span>`}</td>
        <td class="num">${fmt(c.activeKeys)}</td>
        <td>${c.enabled ? chip("Enabled", "ok") : chip("Disabled", "bad")}</td>
        <td class="right nowrap"><button class="btn small" type="button" data-action="consumerKeys" data-id="${c.id}">API keys</button>
          <button class="btn small" type="button" data-action="consumerEdit" data-id="${c.id}">Edit</button>
          <button class="btn small danger" type="button" data-action="consumerDelete" data-id="${c.id}">Delete</button></td></tr>`).join("")}</tbody></table>`
            : emptyState(consumers.length ? "No consumer matches" : "No consumers yet",
                consumers.length ? "Try another search." : "Create a consumer, then give it an API key.",
                consumers.length || !plans.length ? "" : `<button class="btn primary" type="button" data-action="consumerCreate">New consumer</button>`);
    };
    $("#consumerSearch").oninput = draw;
    draw();
};

function planForm(plan) {
    const body = openModal(plan ? `Edit plan ${plan.name}` : "New plan", `
    <form id="planForm" class="form-grid" novalidate>
      <label class="field full"><span>Name</span><input class="input" name="name" value="${esc(plan?.name)}" required minlength="2" maxlength="100" placeholder="Free"></label>
      <label class="field full"><span>Description</span><input class="input" name="description" value="${esc(plan?.description)}" maxlength="500" placeholder="For testing and small apps"></label>
      ${[["requestsPerMinute", "Requests per minute"], ["requestsPerDay", "Requests per day"], ["requestsPerMonth", "Requests per month"]].map(([name, label]) => `
        <label class="field"><span>${label}</span><input class="input" name="${name}" type="number" min="1" value="${esc(plan?.[name] ?? "")}" placeholder="No limit"></label>`).join("")}
      <p class="full muted small" style="margin:0">Leave a field empty for no limit. Day and month counters reset at midnight UTC (05:30 IST).</p>
      <div class="full form-actions"><span class="form-message"></span><button class="btn" type="button" data-close>Cancel</button>
        <button class="btn primary" type="submit">${plan ? "Save plan" : "Create plan"}</button></div>
    </form>`);
    const form = $("#planForm", body);
    form.onsubmit = async (event) => {
        event.preventDefault();
        const num = (input) => (input.value.trim() === "" ? null : Number(input.value));
        const payload = {
            name: form.elements.name.value.trim(),
            description: form.description.value.trim() || null,
            requestsPerMinute: num(form.requestsPerMinute),
            requestsPerDay: num(form.requestsPerDay),
            requestsPerMonth: num(form.requestsPerMonth)
        };
        if (await submitForm(form, () => api("management", plan ? `/api/tenant/plans/${plan.id}` : "/api/tenant/plans",
            {
                method: plan ? "PUT" : "POST",
                body: payload
            }), plan ? "Plan saved. Gateways use the new limits within a second." : `Plan ${payload.name} created`)) route();
    };
}

function consumerForm(consumer) {
    const plans = cache.plans || [];
    if (!plans.length) {
        toast("Create a plan first. Every consumer needs one.", "bad");
        return planForm(null);
    }
    const body = openModal(consumer ? `Edit ${consumer.name}` : "New consumer", `
    <form id="consumerForm" class="form-grid" novalidate>
      <label class="field full"><span>Name</span><input class="input" name="name" value="${esc(consumer?.name)}" required minlength="2" maxlength="100" placeholder="Android app"></label>
      <label class="field full"><span>Description</span><input class="input" name="description" value="${esc(consumer?.description)}" maxlength="500" placeholder="Who is this and how to reach them"></label>
      <label class="field"><span>Plan</span><select class="select" name="planId">${plans.map((p) => `<option value="${p.id}" ${consumer?.planId === p.id ? "selected" : ""}>${esc(p.name)}</option>`).join("")}</select></label>
      <label class="field"><span>OAuth client id</span><input class="input mono" name="jwtClientId" value="${esc(consumer?.jwtClientId)}" maxlength="200" placeholder="Optional">
        <span class="hint">Only for routes that accept OAuth tokens: the client id inside the token.</span></label>
      <label class="switch full"><input type="checkbox" name="enabled" ${!consumer || consumer.enabled ? "checked" : ""}> Enabled. When off, all its keys and tokens are refused.</label>
      <div class="full form-actions"><span class="form-message"></span><button class="btn" type="button" data-close>Cancel</button>
        <button class="btn primary" type="submit">${consumer ? "Save consumer" : "Create consumer"}</button></div>
    </form>`);
    const form = $("#consumerForm", body);
    form.onsubmit = async (event) => {
        event.preventDefault();
        const payload = {
            name: form.elements.name.value.trim(),
            description: form.description.value.trim() || null,
            planId: Number(form.planId.value),
            jwtClientId: form.jwtClientId.value.trim() || null,
            enabled: form.enabled.checked
        };
        const saved = await submitForm(form, () => api("management", consumer ? `/api/tenant/consumers/${consumer.id}` : "/api/tenant/consumers",
            {
                method: consumer ? "PUT" : "POST",
                body: payload
            }), consumer ? "Consumer saved" : `Consumer ${payload.name} created. Create its first API key now.`, !!consumer);
        if (saved && !consumer) consumerKeys(saved);
        else if (saved) route();
    };
}

async function consumerKeys(consumer, newKey = null) {
    const keys = await api("management", `/api/tenant/consumers/${consumer.id}/keys`);
    const body = openModal(`API keys of ${consumer.name}`, `
    ${newKey ? `<div class="secret"><p>Copy this key now. It is stored only as a hash and is never shown again.</p>${codeBlock(newKey)}
      <p class="small" style="margin:10px 0 0;font-weight:400">The consumer sends it in the <code>X-API-Key</code> header.</p></div>` : ""}
    <form id="keyForm" class="form-grid" novalidate>
      <label class="field"><span>Label</span><input class="input" name="label" maxlength="100" placeholder="Production server"></label>
      <label class="field"><span>Expires after (days)</span><input class="input" name="expiresInDays" type="number" min="1" max="3650" placeholder="Never"></label>
      <div class="full form-actions" style="margin-top:0"><span class="form-message"></span><button class="btn primary" type="submit">Create key</button></div>
    </form>
    <div class="table-wrap" style="margin-top:18px">${keys.length ? `<table>
      <thead><tr><th>Key</th><th>Label</th><th>Status</th><th>Created</th><th>Expires</th><th></th></tr></thead>
      <tbody>${keys.map((k) => `<tr><td><code>${esc(k.keyPrefix)}…</code></td><td>${esc(k.label || "–")}</td>
        <td>${chip(k.status === "ACTIVE" ? "Active" : "Revoked", statusTone(k.status))}</td>
        <td class="small">${fmtDate(k.createdAt)}</td><td class="small">${k.expiresAt ? fmtDate(k.expiresAt) : "Never"}</td>
        <td class="right">${k.status === "ACTIVE" ? `<button class="btn small danger" type="button" data-revoke="${k.id}">Revoke</button>` : ""}</td></tr>`).join("")}</tbody></table>`
        : emptyState("No keys yet", "Create a key and hand it to the consumer.")}</div>`, {
        wide: true,
        onClose: () => route()
    });
    const form = $("#keyForm", body);
    form.onsubmit = async (event) => {
        event.preventDefault();
        const days = form.expiresInDays.value.trim();
        const created = await submitForm(form, () => api("management", `/api/tenant/consumers/${consumer.id}/keys`,
            {
                method: "POST",
                body: {label: form.label.value.trim() || null, expiresInDays: days ? Number(days) : null}
            }), null, false);
        if (created) {
            modalCloseHandler = null;
            consumerKeys(consumer, created.apiKey);
        }
    };
    body.onclick = async (event) => {
        const button = event.target.closest("[data-revoke]");
        if (!button) return;
        if (!window.confirm("Revoke this key? Requests with it are refused within a second.")) return;
        try {
            await api("management", `/api/tenant/consumers/${consumer.id}/keys/${button.dataset.revoke}`, {method: "DELETE"});
            toast("Key revoked");
            modalCloseHandler = null;
            consumerKeys(consumer);
        } catch (error) {
            toast(error.message, "bad");
        }
    };
}

/* ---------------------------------------------------------------- analytics */
PAGES.analytics = async (page) => {
    const state = store.get("sessionStorage", "fgs-analytics", {range: "24h", routeId: "", organizationId: ""});
    if (session.role === "PLATFORM_ADMIN" && !cache.orgs) cache.orgs = await api("management", "/api/platform/organization").catch(() => []);

    page.innerHTML = pageHead("Analytics", "Traffic that went through the gateway. Numbers come from the Analytics service and lag a few seconds behind.") + `
    <div class="panel"><div class="panel-head">
      <div class="segmented" id="rangePick">${RANGES.map(([v, l]) => `<button type="button" data-range="${v}" aria-pressed="${v === state.range}">${l}</button>`).join("")}</div>
      <div class="tools">
        ${session.role === "PLATFORM_ADMIN" ? `<select class="select" id="orgPick" style="width:auto"><option value="">All organizations</option>
          ${(cache.orgs || []).map((o) => `<option value="${o.id}" ${String(o.id) === String(state.organizationId) ? "selected" : ""}>${esc(o.name)}</option>`).join("")}</select>` : ""}
        <select class="select" id="routePick" style="width:auto"><option value="">All routes</option></select>
      </div></div></div>
    <div id="analyticsReadouts"><div class="skeleton"></div></div>
    <div class="panel"><div class="panel-head"><h2>${icon("trend")}Requests over time</h2><div class="tools chart-legend" id="analyticsLegend"></div></div>
      <div class="panel-body chart-body" id="analyticsChart"><div class="skeleton"></div></div></div>
    <div class="panel"><div class="panel-head"><h2>Routes</h2><span class="muted">click a route to see only its traffic</span></div>
      <div class="table-wrap" id="analyticsRoutes"><div class="skeleton"></div></div></div>`;

    const load = async () => {
        store.set("sessionStorage", "fgs-analytics", state);
        const scope = {range: state.range, organizationId: state.organizationId || undefined};
        const [overview, series, routes] = await Promise.all([
            api("analytics", "/api/analytics/overview", {query: scope}),
            api("analytics", "/api/analytics/timeseries", {query: {...scope, routeId: state.routeId || undefined}}),
            api("analytics", "/api/analytics/routes", {query: scope}),
        ]);
        $("#routePick").innerHTML = `<option value="">All routes</option>${routes.map((r) => `<option value="${esc(r.routeId)}" ${r.routeId === state.routeId ? "selected" : ""}>${esc(r.routeId)}</option>`).join("")}`;
        $("#analyticsReadouts").innerHTML = statCards(overview, series);
        $("#analyticsLegend").innerHTML = series.points?.length ? chartLegend(series) : "";
        $("#analyticsChart").innerHTML = series.points?.length ? comboChart(series.points, series.bucketMinutes)
            : emptyState("No traffic in this period", "Send a few requests through the gateway, or pick a longer period.");
        const max = Math.max(1, ...routes.map((r) => r.requests));
        $("#analyticsRoutes").innerHTML = routes.length ? `<table>
      <thead><tr><th>Route</th>${session.role === "PLATFORM_ADMIN" ? "<th>Organization</th>" : ""}<th>Share</th><th class="num">Requests</th>
        <th class="num">Errors</th><th class="num">Limited</th><th class="num">Avg</th><th class="num">Max</th></tr></thead>
      <tbody>${routes.map((r) => `<tr class="clickable" data-analytics-route="${esc(r.routeId)}">
        <td><strong>${esc(r.routeId)}</strong></td>
        ${session.role === "PLATFORM_ADMIN" ? `<td class="small">${esc((cache.orgs || []).find((o) => o.id === r.organizationId)?.name || r.organizationId)}</td>` : ""}
        <td><div class="bar"><i style="width:${(r.requests / max) * 100}%"></i></div></td>
        <td class="num">${fmt(r.requests)}</td>
        <td class="num">${r.serverErrors ? chip(pct(r.errorRatePercent), "bad") : fmt(r.clientErrors)}</td>
        <td class="num">${fmt(r.rateLimited)}</td><td class="num">${ms(r.avgLatencyMs)}</td><td class="num">${ms(r.maxLatencyMs)}</td></tr>`).join("")}</tbody></table>`
            : emptyState("No routes with traffic", "Routes appear here after their first request.");
    };
    const reload = () => load().catch((error) => {
        $("#analyticsReadouts").innerHTML = emptyState("Analytics could not load", error.message);
    });

    $("#rangePick").onclick = (event) => {
        const button = event.target.closest("[data-range]");
        if (!button) return;
        state.range = button.dataset.range;
        $$("#rangePick button").forEach((b) => b.setAttribute("aria-pressed", String(b === button)));
        reload();
    };
    $("#routePick").onchange = (event) => {
        state.routeId = event.target.value;
        reload();
    };
    if ($("#orgPick")) $("#orgPick").onchange = (event) => {
        state.organizationId = event.target.value;
        state.routeId = "";
        reload();
    };
    $("#analyticsRoutes").onclick = (event) => {
        const row = event.target.closest("[data-analytics-route]");
        if (!row) return;
        state.routeId = row.dataset.analyticsRoute;
        reload();
        $("#analyticsChart").scrollIntoView({behavior: "smooth", block: "center"});
    };
    await load();
    every(15000, load, page);
};

/* ---------------------------------------------------------------- request log */
PAGES.logs = async (page) => {
    const state = {
        range: "1h",
        routeId: "",
        outcome: "",
        correlationId: "",
        limit: 100, ...store.get("sessionStorage", "fgs-logs", {})
    };
    page.innerHTML = pageHead("Request log", "Single requests as the gateway saw them. Search by correlation id when someone reports a problem.") + `
    <div class="panel">
      <form class="panel-head" id="logFilters" novalidate>
        <select class="select" name="range" style="width:auto">${RANGES.map(([v, l]) => `<option value="${v}" ${v === state.range ? "selected" : ""}>Last ${l}</option>`).join("")}</select>
        <input class="input" name="routeId" placeholder="Route id" value="${esc(state.routeId)}" style="max-width:170px">
        <select class="select" name="outcome" style="width:auto"><option value="">Every outcome</option>${OUTCOMES.map((o) => `<option ${o === state.outcome ? "selected" : ""}>${o}</option>`).join("")}</select>
        <input class="input mono" name="correlationId" placeholder="Correlation id" value="${esc(state.correlationId)}" style="max-width:260px">
        <div class="tools"><label class="switch small" title="Show new requests as they arrive"><input type="checkbox" id="followLogs"> Follow</label>
          <button class="btn primary" type="submit">Search</button></div>
      </form>
      <div class="table-wrap" id="logTable"><div class="skeleton"></div></div>
    </div>`;
    const form = $("#logFilters");
    let rows = [];
    let seen = new Set();
    const keyOf = (r) => `${r.correlationId}|${r.timestamp}`;
    const load = async (quiet = false) => {
        store.set("sessionStorage", "fgs-logs", state);
        if (!quiet) $("#logTable").innerHTML = `<div class="skeleton"></div><div class="skeleton" style="width:60%"></div>`;
        try {
            rows = await api("analytics", "/api/analytics/logs", {query: state});
        } catch (error) {
            $("#logTable").innerHTML = emptyState("The request log could not load", error.message);
            return;
        }
        $("#logTable").innerHTML = rows.length ? `<table>
      <thead><tr><th>Time</th><th>Request</th><th>Route</th><th>Result</th><th class="num">Latency</th><th>Caller</th></tr></thead>
      <tbody>${rows.map((r, i) => `<tr class="clickable ${quiet && !seen.has(keyOf(r)) ? "fresh" : ""}" data-log="${i}">
        <td class="small nowrap">${fmtDate(r.timestamp)}</td>
        <td>${methodBadge(r.method)}<span class="mono small">${esc(r.path)}</span></td>
        <td class="small">${esc(r.routeId || "–")}</td>
        <td class="nowrap">${chip(r.statusCode, httpTone(r.statusCode))} ${chip(r.outcome, outcomeTone(r.outcome))}</td>
        <td class="num">${ms(r.latencyMs)}</td>
        <td class="small">${esc(r.consumerName || r.clientIp || "–")}</td></tr>`).join("")}</tbody></table>`
            : emptyState("No requests found", "Widen the period or clear a filter.");
        seen = new Set(rows.map(keyOf));
    };
    form.onsubmit = (event) => {
        event.preventDefault();
        ["range", "routeId", "outcome", "correlationId"].forEach((k) => {
            state[k] = form[k].value.trim();
        });
        load();
    };
    every(5000, () => ($("#followLogs", page)?.checked ? load(true) : null), page);
    $("#logTable").onclick = (event) => {
        const row = event.target.closest("[data-log]");
        if (!row) return;
        const r = rows[Number(row.dataset.log)];
        const body = openModal(`${r.method} ${r.path}`, `
      <dl class="kv">${[["Time", fmtDate(r.timestamp)], ["Result", `${chip(r.statusCode, httpTone(r.statusCode))} ${chip(r.outcome, outcomeTone(r.outcome))}`],
            ["Route", esc(r.routeId || "–")], ["Latency", ms(r.latencyMs)], ["Consumer", esc(r.consumerName ? `${r.consumerName} (#${r.consumerId})` : "–")],
            ["Client IP", esc(r.clientIp || "–")], ["Correlation id", `<code>${esc(r.correlationId)}</code>`], ["Trace id", `<code>${esc(r.traceId || "–")}</code>`],
            ["Rate limited", r.rateLimited ? "yes" : "no"], ["Idempotent replay", r.idempotentReplay ? "yes" : "no"]]
            .map(([k, v]) => `<dt>${k}</dt><dd>${v}</dd>`).join("")}</dl>
      <div class="form-actions"><button class="btn" type="button" id="sameCorrelation">All requests with this correlation id</button></div>`, {wide: true});
        $("#sameCorrelation", body).onclick = () => {
            closeModal();
            form.correlationId.value = r.correlationId;
            form.requestSubmit();
        };
    };
    load();
};

/* ---------------------------------------------------------------- audit */
PAGES.audit = async (page) => {
    const records = await api("management", "/api/tenant/audit-records");
    page.innerHTML = pageHead("Audit log", "Every change made in your organization: who did what, and when.") + `
    <div class="panel"><div class="panel-head"><input class="input" id="auditSearch" placeholder="Search action, resource or person" style="max-width:340px">
      <div class="tools"><span class="muted small">${fmt(records.length)} entries</span></div></div>
      <div class="table-wrap" id="auditTable"></div></div>`;
    const draw = () => {
        const q = $("#auditSearch").value.toLowerCase();
        const rows = records.filter((r) => `${r.actor} ${r.action} ${r.resourceType} ${r.resourceId} ${r.details}`.toLowerCase().includes(q));
        $("#auditTable").innerHTML = rows.length ? `<table>
      <thead><tr><th>When</th><th>Who</th><th>What</th><th>Details</th><th>Result</th></tr></thead>
      <tbody>${rows.map((r) => `<tr><td class="small nowrap">${fmtDate(r.createdAt)}</td><td>${esc(r.actor)}</td>
        <td><strong>${esc((r.action || "").replaceAll("_", " ").toLowerCase())}</strong><span class="sub">${esc(r.resourceType)} ${esc(r.resourceId || "")}</span></td>
        <td class="small">${esc(r.details || "")}</td><td>${chip(r.result || "–", statusTone(r.result))}</td></tr>`).join("")}</tbody></table>`
            : emptyState(records.length ? "Nothing matches" : "No changes recorded yet", records.length ? "Try another search." : "Changes to routes, plans, consumers and keys appear here.");
    };
    $("#auditSearch").oninput = draw;
    draw();
};

/* ---------------------------------------------------------------- health */
PAGES.health = async (page) => {
    page.innerHTML = pageHead("System health", "Live status of the three services and of every backend the gateway checks.",
        `<button class="btn" type="button" data-action="reload">Check again</button>`) + `
    <div class="grid three" id="healthCards">${["management", "gateway", "analytics"].map((s) => `<div class="panel" id="health-${s}"><div class="skeleton"></div></div>`).join("")}</div>
    <div class="panel"><div class="panel-head"><h2>Backends seen by the gateway</h2><span class="muted">health checks and circuit breakers of this gateway instance</span></div>
      <div class="table-wrap" id="upstreams"><div class="skeleton"></div></div></div>`;
    pollServices();
    const describe = (service, data) => {
        const up = data && (data.serviceStatus || data.healthStatus || "").toUpperCase().includes("UP");
        const rows = service === "management" ? [["Database", data?.dbStatus], ["Checked", fmtDate(data?.timestamp)]]
            : service === "gateway" ? [["Routes loaded", fmt(data?.routesLoaded)], ["Configuration", data?.lastConfigRefresh ? `refreshed ${ago(data.lastConfigRefresh)}` : "not loaded yet"]]
                : [["Description", data?.serviceDescription]];
        return `<div class="panel-head"><span class="lamp-dot ${data ? (up ? "up" : "down") : "down"}"></span><h2>${service[0].toUpperCase() + service.slice(1)}</h2>
      <div class="tools">${data ? chip(up ? "Running" : "Problem", up ? "ok" : "bad") : chip("Not reachable", "bad")}</div></div>
      <div class="panel-body"><dl class="kv"><dt>Address</dt><dd><code>${esc(urls[service])}</code></dd>
      ${data ? rows.map(([k, v]) => `<dt>${k}</dt><dd>${esc(v ?? "–")}</dd>`).join("") : `<dt>Fix</dt><dd>Start the service, or correct its address under Settings.</dd>`}</dl></div>`;
    };
    const refresh = async () => {
        await Promise.all(["management", "gateway", "analytics"].map(async (s) => {
            let data = null;
            try {
                data = await api(s, "/health", {auth: false});
            } catch { /* shown as not reachable */
            }
            if (page.isConnected) $(`#health-${s}`).innerHTML = describe(s, data);
        }));
        try {
            const status = await api("gateway", "/health/upstreams", {auth: false});
            const checks = Object.entries(status.healthChecks || {});
            const breakers = Object.entries(status.circuitBreakers || {});
            $("#upstreams").innerHTML = checks.length || breakers.length ? `<table>
      <thead><tr><th>Backend</th><th>Kind</th><th>State</th></tr></thead><tbody>
      ${checks.map(([url, text]) => `<tr><td class="mono small">${esc(url)}</td><td>Health check</td><td>${chip(text.startsWith("UP") ? "Up" : "Down", text.startsWith("UP") ? "ok" : "bad")} <span class="small muted">${esc(text.replace(/^(UP|DOWN) /, ""))}</span></td></tr>`).join("")}
      ${breakers.map(([key, text]) => `<tr><td class="mono small">${esc(key.split("|")[1] || key)}<span class="sub">route ${esc(key.split("|")[0])}</span></td><td>Circuit breaker</td>
        <td>${chip(text.split(" ")[0].replace("_", " ").toLowerCase(), text.startsWith("CLOSED") ? "ok" : text.startsWith("OPEN") ? "bad" : "warn")} <span class="small muted">${esc(text.replace(/^\S+ /, ""))}</span></td></tr>`).join("")}
      </tbody></table>` : emptyState("Nothing to show yet", "Backends appear here when a route has health checks or a circuit breaker and has received traffic.");
        } catch (error) {
            $("#upstreams").innerHTML = emptyState("The gateway did not answer", error.message);
        }
    };
    await refresh();
    every(10000, refresh, page);
};

/* ---------------------------------------------------------------- route tester */
PAGES.tester = async (page) => {
    const routes = await api("management", "/api/tenant/route");
    cache.routes = routes;
    const live = routes.filter((r) => r.active);
    if (!live.length) {
        page.innerHTML = pageHead("Route tester", "") + `<div class="panel">${emptyState("No live route to test", "Create a route, or switch one on in the route list.", `<a class="btn primary" href="#/routes/new">New route</a>`)}</div>`;
        return;
    }
    page.innerHTML = pageHead("Route tester", "Build a request, send it through the gateway and see what comes back. The same request is ready to copy for curl and PowerShell.") + `
    <div class="grid two">
      <div class="panel"><div class="panel-head"><h2>Request</h2></div><div class="panel-body">
        <form id="testForm" class="form-grid" novalidate>
          <label class="field full"><span>Route</span><select class="select" name="route">${live.map((r) => `<option value="${r.id}">${esc(r.name)} (${esc(r.pathPattern)})</option>`).join("")}</select></label>
          <label class="field"><span>Method</span><select class="select" name="method"></select></label>
          <label class="field"><span>Path after the route prefix</span><input class="input mono" name="suffix" placeholder="42"></label>
          <label class="field full"><span>Full address</span><input class="input mono" name="url" readonly></label>
          <label class="field full" id="credField"><span>API key or token</span><input class="input mono" name="credential" autocomplete="off"></label>
          <label class="field full"><span>Extra headers</span><textarea class="textarea" name="headers" rows="3" placeholder="X-Canary: true&#10;X-API-Version: v2"></textarea>
            <span class="hint">One per line, as Name: value.</span></label>
          <label class="field full" id="bodyField"><span>Body (JSON)</span><textarea class="textarea" name="body" rows="5">{\n  "hello": "gateway"\n}</textarea></label>
          <div class="full form-actions" style="margin-top:0">
            <button class="btn" type="button" id="copyCurl">Copy curl</button><button class="btn" type="button" id="copyPs">Copy PowerShell</button>
            <button class="btn primary" type="submit">Send request</button></div>
        </form></div></div>
      <div class="panel"><div class="panel-head"><h2>Response</h2><div class="tools" id="testMeta"></div></div>
        <div class="panel-body" id="testResult"><p class="muted" style="margin:0">Send the request to see status, headers and body here.</p>
          <div id="testGates" style="margin-top:16px"></div></div></div>
    </div>`;
    const form = $("#testForm");
    const f = form.elements;   // form.method would be the <form>'s own method attribute, so always go through .elements
    const current = () => live.find((r) => String(r.id) === f.route.value);
    const prefix = (r) => r.pathPattern.replace(/\/\*\*$/, "").replace(/\/\*$/, "").replace(/\{[^}]+\}/g, "1");
    const build = () => {
        const r = current();
        const method = f.method.value;
        const headers = f.headers.value.split("\n").map((l) => l.split(":")).filter(([k, ...v]) => k.trim() && v.length).map(([k, ...v]) => [k.trim(), v.join(":").trim()]);
        const credential = f.credential.value.trim();
        if (credential && !$("#credField").hidden) headers.unshift(r.authMode === "JWT" ? ["Authorization", `Bearer ${credential}`] : ["X-API-Key", credential]);
        if (r.idempotencyEnable && method === "POST") headers.push(["Idempotency-Key", form.dataset.idem || (form.dataset.idem = uuid())]);
        const hasBody = ["POST", "PUT", "PATCH"].includes(method);
        if (hasBody) headers.push(["Content-Type", "application/json"]);
        return {r, method, url: f.url.value, headers, body: hasBody ? f.body.value : null};
    };
    const sync = () => {
        const r = current();
        const keep = f.method.value;
        f.method.innerHTML = [...r.allowedMethods].sort().map((m) => `<option ${m === keep ? "selected" : ""}>${m}</option>`).join("");
        const suffix = f.suffix.value.trim().replace(/^\//, "");
        f.url.value = `${urls.gateway}${prefix(r)}${suffix ? `/${suffix}` : ""}`;
        $("#credField").hidden = !r.authMode || r.authMode === "NONE";
        $("#credField span").textContent = r.authMode === "JWT" ? "Access token" : r.authMode === "API_KEY" ? "API key" : "API key (or a token)";
        $("#bodyField").hidden = !["POST", "PUT", "PATCH"].includes(f.method.value);
        $("#testGates").innerHTML = `<p class="small muted" style="margin:0 0 8px">Gates on this route</p>${signalStrip(r)}`;
    };
    form.oninput = (event) => {
        if (event.target.name !== "url") sync();
    };
    f.route.onchange = () => {
        delete form.dataset.idem;
        sync();
    };
    sync();
    const shellQuote = (s) => `'${s.replace(/'/g, "'\\''")}'`;
    $("#copyCurl").onclick = () => {
        const req = build();
        copyText([`curl -i -X ${req.method} ${shellQuote(req.url)}`, ...req.headers.map(([k, v]) => `-H ${shellQuote(`${k}: ${v}`)}`), ...(req.body ? [`--data ${shellQuote(req.body)}`] : [])].join(" \\\n  "));
    };
    $("#copyPs").onclick = () => {
        const req = build();
        const h = req.headers.filter(([k]) => k !== "Content-Type").map(([k, v]) => `"${k}" = "${v.replace(/"/g, '`"')}"`).join("; ");
        copyText(`Invoke-WebRequest -SkipHttpErrorCheck -Method ${req.method} -Uri "${req.url}"${h ? ` -Headers @{ ${h} }` : ""}${req.body ? ` -ContentType "application/json" -Body '${req.body.replace(/'/g, "''")}'` : ""}`);
    };
    form.onsubmit = async (event) => {
        event.preventDefault();
        const req = build();
        const started = performance.now();
        $("#testResult").innerHTML = `<div class="skeleton"></div>`;
        try {
            const response = await fetch(req.url, {
                method: req.method,
                headers: Object.fromEntries(req.headers),
                body: req.body ?? undefined
            });
            const text = await response.text();
            let pretty = text;
            try {
                pretty = JSON.stringify(JSON.parse(text), null, 2);
            } catch { /* not JSON */
            }
            const shown = [...response.headers.entries()];
            $("#testMeta").innerHTML = `${chip(response.status, httpTone(response.status))} <span class="small muted">${Math.round(performance.now() - started)} ms</span>`;
            $("#testResult").innerHTML = `
        <dl class="kv">${shown.map(([k, v]) => `<dt class="mono small">${esc(k)}</dt><dd class="mono small">${esc(v)}</dd>`).join("") || "<dt>Headers</dt><dd class='muted'>The browser hides them unless the route's CORS settings expose them.</dd>"}</dl>
        <div style="margin-top:14px">${codeBlock(pretty || "(empty body)")}</div>`;
        } catch {
            $("#testMeta").innerHTML = chip("Blocked", "bad");
            $("#testResult").innerHTML = `<p style="margin-top:0"><strong>The browser did not get an answer it may read.</strong></p>
        <p class="muted">Usually this is CORS: the gateway answered, but the route does not allow pages from <code>${esc(location.origin)}</code>.
        Add that origin on the route's Traffic tab under Browser access (CORS), or use the curl / PowerShell button and run the request in a terminal.</p>`;
        }
        delete form.dataset.idem;
    };
};

/* ---------------------------------------------------------------- settings */
PAGES.settings = async (page) => {
    const theme = store.get("localStorage", "fgs-theme", "dark");
    page.innerHTML = pageHead("Settings", "These settings are stored in this browser only.") + `
    <div class="grid two">
      <div class="panel"><div class="panel-head"><h2>Service addresses</h2></div><div class="panel-body">
        <form id="urlForm" novalidate>
          ${["management", "gateway", "analytics"].map((s) => `<label class="field" style="margin-bottom:12px"><span>${s[0].toUpperCase() + s.slice(1)}</span>
            <input class="input mono" name="${s}" value="${esc(urls[s])}" required></label>`).join("")}
          <div class="form-actions"><button class="btn" type="button" id="resetUrls">Reset to defaults</button><button class="btn primary" type="submit">Save addresses</button></div>
        </form></div></div>
      <div class="panel"><div class="panel-head"><h2>Appearance</h2></div><div class="panel-body">
        <div class="segmented" id="themePick">${[["system", "Like my computer"], ["light", "Light"], ["dark", "Dark"]].map(([v, l]) => `
          <button type="button" data-theme="${v}" aria-pressed="${v === theme}">${l}</button>`).join("")}</div>
        <dl class="kv" style="margin-top:22px"><dt>Signed in as</dt><dd>${esc(session.username)}</dd><dt>Role</dt><dd>${esc(session.role)}</dd>
          <dt>Session ends</dt><dd>${fmtDate(session.expiresAt)}</dd></dl></div></div>
    </div>`;
    const form = $("#urlForm");
    form.onsubmit = (event) => {
        event.preventDefault();
        const next = {};
        ["management", "gateway", "analytics"].forEach((s) => {
            next[s] = form[s].value.trim().replace(/\/+$/, "");
        });
        Object.assign(urls, next);
        store.set("localStorage", "fgs-urls", next);
        toast("Addresses saved");
        pollServices();
    };
    $("#resetUrls").onclick = () => {
        store.set("localStorage", "fgs-urls", null);
        Object.assign(urls, DEFAULT_URLS);
        route();
        toast("Addresses reset");
    };
    $("#themePick").onclick = (event) => {
        const button = event.target.closest("[data-theme]");
        if (!button) return;
        store.set("localStorage", "fgs-theme", button.dataset.theme);
        $$("#themePick button").forEach((b) => b.setAttribute("aria-pressed", String(b === button)));
        applyTheme();
        syncThemeLabel();
    };
};

/** Shared submit flow: disables the button, shows field errors under the inputs, toasts on success. */
async function submitForm(form, request, successMessage, closeAfter = true) {
    const button = $("button[type=submit]", form);
    $$(".field .error", form).forEach((e) => e.remove());
    $$(".invalid", form).forEach((e) => e.classList.remove("invalid"));
    const messageEl = $(".form-message", form);
    if (messageEl) messageEl.textContent = "";
    button.disabled = true;
    try {
        const result = await request();
        if (closeAfter && !$("#modal").hidden) closeModal();
        if (successMessage) toast(successMessage);
        return result ?? true;
    } catch (error) {
        let placed = 0;
        Object.entries(error.fields || {}).forEach(([name, message]) => {
            const input = form.elements[name] || form.elements[name.split(".")[0]];
            if (!input || !input.closest) return;
            input.classList.add("invalid");
            input.closest(".field")?.insertAdjacentHTML("beforeend", `<span class="error">${esc(message)}</span>`);
            placed++;
        });
        if (messageEl) messageEl.textContent = placed ? "Fix the marked fields." : error.message;
        else toast(error.message, "bad");
        return null;
    } finally {
        button.disabled = false;
    }
}

/* ===================================================================== */
/* 7. ROUTE EDITOR                                                        */
/* ===================================================================== */

const POLICY_DEFAULTS = {
    ipFilter: () => ({allow: [], deny: []}),
    waf: () => ({enabled: true}),
    cors: () => ({
        allowedOrigins: ["http://localhost:5173"],
        allowedMethods: [],
        allowedHeaders: [],
        exposedHeaders: [],
        allowCredentials: false,
        maxAgeSeconds: 600
    }),
    limits: () => ({maxRequestBodyBytes: 1048576}),
    loadBalancing: () => ({strategy: "ROUND_ROBIN", upstreams: [{url: "", weight: 1}]}),
    healthCheck: () => ({path: "/health", intervalSeconds: 10, unhealthyThreshold: 2}),
    circuitBreaker: () => ({enabled: true, failureThreshold: 5, openSeconds: 30}),
    retry: () => ({maxAttempts: 2, backoffMs: 100, retryOnStatus: [502, 503, 504]}),
    bulkhead: () => ({maxConcurrentRequests: 50}),
    cache: () => ({ttlSeconds: 30}),
    streaming: () => ({enabled: true}),
    canary: (d) => ({url: "", weightPercent: 10, headerName: "X-Canary", headerValue: "true"}),
    blueGreen: (d) => ({blueUrl: d.targetBasedUrl || "", greenUrl: "", active: "BLUE"}),
    requestTransform: () => [{action: "ADD_FIELD", field: "", value: ""}],
    responseTransform: () => [{action: "REMOVE_FIELD", field: ""}],
};

/** Field definitions per policy. type: text | url | number | list (comma) | lines | bool | select | statuses */
const POLICY_SECTIONS = {
    traffic: [
        {
            key: "ipFilter",
            title: "IP allow and deny lists",
            text: "Block networks, or only let certain networks in. One address or range per line, like 10.0.0.0/8.",
            fields: [{
                path: "allow",
                label: "Only allow these",
                type: "lines",
                hint: "Empty = everyone except the deny list"
            }, {path: "deny", label: "Always block these", type: "lines"}]
        },
        {
            key: "waf",
            title: "Firewall",
            text: "Block requests that look like attacks: SQL injection, script injection, path traversal and command injection.",
            fields: []
        },
        {
            key: "cors",
            title: "Browser access (CORS)",
            text: "Let web apps on other domains call this route from the browser. The gateway answers the browser's preflight itself.",
            fields: [{
                path: "allowedOrigins",
                label: "Allowed origins",
                type: "lines",
                hint: "One per line, like https://app.example.com. Use * for any site."
            },
                {path: "allowedMethods", label: "Allowed methods", type: "list", hint: "Empty = the route's methods"},
                {
                    path: "allowedHeaders",
                    label: "Allowed request headers",
                    type: "list",
                    hint: "Empty = whatever the browser asks for"
                },
                {
                    path: "exposedHeaders",
                    label: "Headers the page may read",
                    type: "list",
                    hint: "Empty = gateway headers like X-Correlation-Id"
                },
                {path: "maxAgeSeconds", label: "Remember the answer for (seconds)", type: "number"},
                {path: "allowCredentials", label: "Allow cookies and credentials", type: "bool"}]
        },
        {
            key: "limits",
            title: "Request size limit",
            text: "Refuse bodies above this size with 413. Must be below the gateway-wide 10 MB.",
            fields: [{
                path: "maxRequestBodyBytes",
                label: "Largest body (bytes)",
                type: "number",
                hint: "1048576 = 1 MB"
            }]
        },
    ],
    backends: [
        {
            key: "loadBalancing",
            title: "More backends",
            text: "Spread traffic over several copies of your service. The route's main target is always the first one.",
            fields: [{
                path: "strategy",
                label: "How to choose",
                type: "select",
                options: [["ROUND_ROBIN", "Take turns"], ["RANDOM", "Random"], ["WEIGHTED", "By weight"]]
            },
                {path: "upstreams", type: "upstreams"}]
        },
        {
            key: "healthCheck",
            title: "Health checks",
            text: "Ask every backend regularly whether it is healthy, and stop sending traffic to the ones that are not.",
            fields: [{path: "path", label: "Health path", type: "text"}, {
                path: "intervalSeconds",
                label: "Every (seconds)",
                type: "number"
            },
                {path: "unhealthyThreshold", label: "Failed checks before taking it out", type: "number"}]
        },
        {
            key: "circuitBreaker",
            title: "Circuit breaker",
            text: "After repeated failures, pause a backend for a while and answer fast instead of waiting for timeouts.",
            fields: [{path: "failureThreshold", label: "Failures in a row", type: "number"}, {
                path: "openSeconds",
                label: "Pause for (seconds)",
                type: "number"
            }]
        },
        {
            key: "retry",
            title: "Retry",
            text: "Try another backend when one fails. Only for GET, HEAD, OPTIONS, PUT and DELETE; never for POST.",
            fields: [{path: "maxAttempts", label: "Attempts in total", type: "number"}, {
                path: "backoffMs",
                label: "Wait between attempts (ms)",
                type: "number"
            },
                {path: "retryOnStatus", label: "Retry on these status codes", type: "statuses"}]
        },
        {
            key: "bulkhead",
            title: "Parallel request limit",
            text: "Cap how many requests of this route run at the same time, so one slow backend cannot block the others.",
            fields: [{path: "maxConcurrentRequests", label: "At most at once", type: "number"}]
        },
        {
            key: "release",
            title: "Release a new version",
            text: "Send part of the traffic to a new version first (canary), or switch everything between two versions at once (blue-green).",
            fields: []
        },
        {
            key: "streaming",
            title: "Streaming",
            text: "Pass the response through as it arrives, for server-sent events and large downloads. Turns off caching and response changes.",
            fields: []
        },
    ],
    data: [
        {
            key: "cache",
            title: "Response cache",
            text: "Answer repeated GET requests from Redis without calling your backend. Each consumer gets its own cache.",
            fields: [{path: "ttlSeconds", label: "Keep answers for (seconds)", type: "number"}]
        },
        {
            key: "requestTransform",
            title: "Change request bodies",
            text: "Add, remove or rename JSON fields, or replace text, before the request reaches your backend.",
            fields: [{path: "", type: "transforms"}]
        },
        {
            key: "responseTransform",
            title: "Change response bodies",
            text: "The same rules, applied to your backend's answer before it goes back to the caller.",
            fields: [{path: "", type: "transforms"}]
        },
    ],
};

const EDITOR_TABS = [["basics", "Basics"], ["access", "Access"], ["traffic", "Traffic"], ["backends", "Backends"], ["data", "Cache & body"], ["headers", "Headers"], ["json", "JSON"], ["history", "History"]];

async function routeEditor(page, idParam) {
    const isNew = idParam === "new";
    const org = await loadOrganization();
    let source = null;
    if (!isNew) {
        source = await api("management", `/api/tenant/route/${idParam}`);
    }
    /** the draft is the single source of truth; every tab renders from it */
    const draft = source ? {
        routeId: source.routeId,
        name: source.name,
        pathPattern: source.pathPattern,
        targetBasedUrl: source.targetBaseUrl,
        targetPathPrefix: source.targetPathPrefix,
        requestPerMinute: source.requestsPerMinute,
        responseTimeoutMs: source.responseTimeoutMs,
        idempotencyEnable: source.idempotencyEnable,
        active: source.active,
        allowedMethods: [...(source.allowedMethods || [])],
        authMode: source.authMode || "NONE",
        jwtIssuer: source.jwtIssuer || "",
        jwtJwksUri: source.jwtJwksUri || "",
        jwtAudience: source.jwtAudience || "",
        jwtClientClaim: source.jwtClientClaim || "azp",
        headerRules: (source.headerRules || []).map(({direction, action, headerName, headerValue}) => ({
            direction,
            action,
            headerName,
            headerValue: headerValue || ""
        })),
        policies: JSON.parse(JSON.stringify(source.policies || {})),
    } : {
        routeId: "",
        name: "",
        pathPattern: `/${org.slug}/`,
        targetBasedUrl: "http://localhost:9000",
        targetPathPrefix: "/",
        requestPerMinute: 60,
        responseTimeoutMs: 5000,
        idempotencyEnable: false,
        active: true,
        allowedMethods: ["GET"],
        authMode: "NONE",
        jwtIssuer: "",
        jwtJwksUri: "",
        jwtAudience: "",
        jwtClientClaim: "azp",
        headerRules: [],
        policies: {},
    };
    let tab = "basics";
    let dirty = false;
    let errors = [];

    page.innerHTML = pageHead(isNew ? "New route" : draft.name,
        isNew ? `Paths of your organization start with <code>/${esc(org.slug)}/</code>.` : `<span class="mono">${esc(draft.pathPattern)}</span>, configuration version ${fmt(source.configurationVersion)}`,
        `<a class="btn ghost" href="#/routes">Back to routes</a>`) + `
    <div class="editor">
      <div class="panel">
        <div class="tabs" role="tablist">${EDITOR_TABS.filter(([id]) => !(isNew && id === "history")).map(([id, label]) => `
          <button class="tab" type="button" role="tab" data-tab="${id}" aria-selected="${id === tab}">${label}<span class="count" data-count="${id}" hidden></span></button>`).join("")}</div>
        <div id="tabBody"></div>
      </div>
      <aside class="editor-side">
        <div class="panel"><div class="panel-head"><h2>Gates on this route</h2></div><div class="panel-body" id="sideGates"></div></div>
        <div class="panel side-summary"><div class="panel-body" id="sideSummary"></div></div>
        <div id="sideErrors"></div>
        <div class="panel save-panel"><div class="panel-body">
          <label class="switch"><input type="checkbox" id="activeToggle" ${draft.active ? "checked" : ""}> Live on the gateway</label>
          <button class="btn primary" type="button" id="saveRoute">${isNew ? "Create route" : "Save changes"}</button>
          ${isNew ? "" : `<button class="btn danger" type="button" id="deleteRoute">Delete route</button>`}
        </div></div>
      </aside>
    </div>`;

    const tabBody = $("#tabBody");
    leaveGuard = () => dirty && page.isConnected;

    /* ---------------- rendering ---------------- */
    const field = (label, inner, hint = "", cls = "") => `<label class="field ${cls}"><span>${label}</span>${inner}${hint ? `<span class="hint">${hint}</span>` : ""}</label>`;
    const input = (path, attrs = "", value = getPath(draft, path)) => `<input class="input" data-bind="${path}" value="${esc(value ?? "")}" ${attrs}>`;

    function renderPolicyField(base, f) {
        const path = f.path ? `${base}.${f.path}` : base;
        const value = getPath(draft, path);
        switch (f.type) {
            case "number":
                return field(f.label, `<input class="input" type="number" data-bind="${path}" data-type="number" value="${esc(value ?? "")}">`, f.hint);
            case "list":
                return field(f.label, `<input class="input" data-bind="${path}" data-type="list" value="${esc((value || []).join(", "))}">`, f.hint);
            case "statuses":
                return field(f.label, `<input class="input" data-bind="${path}" data-type="numbers" value="${esc((value || []).join(", "))}">`, "Comma separated, 500-599");
            case "lines":
                return field(f.label, `<textarea class="textarea" rows="3" data-bind="${path}" data-type="lines">${esc((value || []).join("\n"))}</textarea>`, f.hint, "full");
            case "bool":
                return `<label class="switch full"><input type="checkbox" data-bind="${path}" data-type="bool" ${value ? "checked" : ""}> ${f.label}</label>`;
            case "select":
                return field(f.label, `<select class="select" data-bind="${path}">${f.options.map(([v, l]) => `<option value="${v}" ${v === value ? "selected" : ""}>${l}</option>`).join("")}</select>`);
            case "upstreams":
                return `<div class="full"><div class="rows">${(value || []).map((u, i) => `<div class="row upstream">
          <input class="input mono" data-bind="${path}.${i}.url" value="${esc(u.url)}" placeholder="http://orders-2:9000" aria-label="Backend address">
          <input class="input" type="number" min="1" max="100" data-bind="${path}.${i}.weight" data-type="number" value="${esc(u.weight)}" aria-label="Weight">
          <button class="btn small" type="button" data-remove="${path}" data-index="${i}">Remove</button></div>`).join("")}</div>
          <button class="btn small" type="button" data-add="${path}" style="margin-top:8px">Add backend</button>
          <p class="hint muted small" style="margin:6px 0 0">Main target: <code>${esc(draft.targetBasedUrl)}</code> (weight 1). Weight only matters for "By weight".</p></div>`;
            case "transforms":
                return `<div class="full"><div class="rows">${(value || []).map((t, i) => transformRow(path, t, i)).join("")}</div>
          <button class="btn small" type="button" data-add="${path}" style="margin-top:8px">Add rule</button></div>`;
            default:
                return field(f.label, input(path), f.hint);
        }
    }

    function transformRow(path, t, i) {
        const p = `${path}.${i}`;
        const second = {
            ADD_FIELD: [["field", "Field, like meta.source"], ["value", "Value: text, number, true or {json}"]],
            REMOVE_FIELD: [["field", "Field, like internal.notes"]],
            RENAME_FIELD: [["field", "Old name"], ["newName", "New name"]],
            REPLACE_TEXT: [["pattern", "Find (regular expression)"], ["replacement", "Replace with"]],
        }[t.action] || [];
        const val = (k) => (k === "value" && t.value !== undefined && typeof t.value !== "string" ? JSON.stringify(t.value) : t[k] ?? "");
        return `<div class="row transform">
      <select class="select" data-bind="${p}.action" data-rerender aria-label="Action">${[["ADD_FIELD", "Add field"], ["REMOVE_FIELD", "Remove field"], ["RENAME_FIELD", "Rename field"], ["REPLACE_TEXT", "Replace text"]]
            .map(([v, l]) => `<option value="${v}" ${v === t.action ? "selected" : ""}>${l}</option>`).join("")}</select>
      ${second.map(([k, ph]) => `<input class="input mono" data-bind="${p}.${k}" ${k === "value" ? 'data-type="jsonish"' : ""} value="${esc(val(k))}" placeholder="${ph}" aria-label="${ph}">`).join("")}
      ${second.length === 1 ? "<span></span>" : ""}
      <button class="btn small" type="button" data-remove="${path}" data-index="${i}">Remove</button></div>`;
    }

    function policySection(section) {
        const p = draft.policies;
        let on;
        if (section.key === "release") on = !!(p.canary || p.blueGreen);
        else on = p[section.key] != null && !(Array.isArray(p[section.key]) && !p[section.key].length);
        let body = "";
        if (section.key === "release") {
            const mode = p.canary ? "canary" : p.blueGreen ? "blueGreen" : "";
            body = `<div class="segmented" style="margin-bottom:14px" role="group" aria-label="Release type">
          <button type="button" data-release="canary" aria-pressed="${mode === "canary"}">Canary</button>
          <button type="button" data-release="blueGreen" aria-pressed="${mode === "blueGreen"}">Blue-green</button></div>
        <div class="form-grid">${mode === "canary" ? `
          ${field("New version address", input("policies.canary.url", 'placeholder="http://orders-v2:9000"'), "", "full")}
          ${field(`Share of traffic: <strong id="canaryPct">${esc(p.canary.weightPercent)}%</strong>`, `<input type="range" min="0" max="100" step="1" data-bind="policies.canary.weightPercent" data-type="number" value="${esc(p.canary.weightPercent)}">`, "", "full")}
          ${field("Testers send header", input("policies.canary.headerName"))}${field("with value", input("policies.canary.headerValue"), "Requests with this header always reach the new version.")}`
                : mode === "blueGreen" ? `
          ${field("Blue address", input("policies.blueGreen.blueUrl"))}${field("Green address", input("policies.blueGreen.greenUrl"))}
          ${field("Live colour", `<select class="select" data-bind="policies.blueGreen.active"><option value="BLUE" ${p.blueGreen.active === "BLUE" ? "selected" : ""}>Blue</option>
            <option value="GREEN" ${p.blueGreen.active === "GREEN" ? "selected" : ""}>Green</option></select>`, "Switching moves all traffic at once. Switching back is the rollback.")}` : ""}</div>`;
        } else {
            body = section.fields.length ? `<div class="form-grid">${section.fields.map((f) => renderPolicyField(`policies.${section.key}`, f)).join("")}</div>` : "";
        }
        return `<section class="policy ${on ? "" : "off"}" id="policy-${section.key}">
      <div class="policy-head"><div><h3>${section.title}</h3><p>${section.text}</p></div>
        <label class="switch"><input type="checkbox" data-policy="${section.key}" ${on ? "checked" : ""} aria-label="${esc(section.title)}"></label></div>
      ${body ? `<div class="policy-body">${body}</div>` : ""}</section>`;
    }

    function renderTab() {
        $$(".tab").forEach((t) => t.setAttribute("aria-selected", String(t.dataset.tab === tab)));
        if (tab === "basics") {
            tabBody.innerHTML = `<div class="panel-body"><div class="form-grid">
        ${field("Name", input("name", 'maxlength="100"'), "Shown in the console and in analytics.")}
        ${field("Route id", input("routeId", `maxlength="100" ${isNew ? "" : "readonly"}`), isNew ? "Short and unique, like orders-v1. Cannot change later." : "Cannot change.")}
        ${field("Public path", input("pathPattern"), `Must start with /${esc(org.slug)}/. Use ** for everything below, like /${esc(org.slug)}/orders/**.`, "full")}
        ${field("Backend address", input("targetBasedUrl"), "Where your service runs, like http://orders:9000. From Docker use http://host.docker.internal:9000.", "full")}
        ${field("Backend path prefix", input("targetPathPrefix"), "Put in front of the rest of the path, usually /.")}
        ${field("API version", input("policies.apiVersion", 'placeholder="Optional, like v2"'), "Callers who send X-API-Version with this value get this route.")}
        ${field("Requests per minute", `<input class="input" type="number" min="1" data-bind="requestPerMinute" data-type="number" value="${esc(draft.requestPerMinute)}">`, "Per caller: per consumer on protected routes, otherwise per IP.")}
        ${field("Timeout (ms)", `<input class="input" type="number" min="1" data-bind="responseTimeoutMs" data-type="number" value="${esc(draft.responseTimeoutMs)}">`, "After this the caller gets 504.")}
        <div class="field full"><span>Methods</span><div class="checks">${HTTP_METHODS.map((m) => `<label class="check"><input type="checkbox" data-method="${m}" ${draft.allowedMethods.includes(m) ? "checked" : ""}> ${m}</label>`).join("")}</div></div>
        <label class="switch full"><input type="checkbox" data-bind="idempotencyEnable" data-type="bool" ${draft.idempotencyEnable ? "checked" : ""}>
          Idempotency for POST: repeated requests with the same Idempotency-Key get the first answer again</label>
      </div></div>`;
        } else if (tab === "access") {
            const jwt = draft.authMode === "JWT" || draft.authMode === "API_KEY_OR_JWT";
            tabBody.innerHTML = `<div class="panel-body">
        <div class="rows">${AUTH_MODES.map(([v, l, text]) => `<label class="check" style="border-radius:9px;padding:10px 12px">
          <input type="radio" name="authMode" data-bind="authMode" data-rerender value="${v}" ${draft.authMode === v ? "checked" : ""}>
          <span><strong>${l}</strong><br><span class="muted small">${text}</span></span></label>`).join("")}</div>
        ${draft.authMode !== "NONE" ? `<p class="small" style="margin:16px 0 0">Callers need a consumer. Their plan's limits apply on top of this route's rate limit.
          <a href="#/consumers">Manage consumers and plans</a></p>` : ""}
        ${jwt ? `<div class="form-grid" style="margin-top:18px">
          ${field("Token issuer", input("jwtIssuer", 'placeholder="https://auth.example.com/realms/acme"'), "Must equal the iss value inside the token.", "full")}
          ${field("Public keys address (JWKS)", input("jwtJwksUri", 'placeholder="https://auth.example.com/realms/acme/protocol/openid-connect/certs"'), "", "full")}
          ${field("Audience", input("jwtAudience", 'placeholder="Optional"'), "If set, the token must be meant for it.")}
          ${field("Client id claim", input("jwtClientClaim"), "azp for Keycloak and Auth0, cid for Okta, otherwise client_id.")}</div>` : ""}</div>`;
        } else if (POLICY_SECTIONS[tab]) {
            tabBody.innerHTML = POLICY_SECTIONS[tab].map(policySection).join("");
        } else if (tab === "headers") {
            tabBody.innerHTML = `<div class="panel-body"><p class="muted" style="margin-top:0">Add or remove headers on the way to your backend (request) or back to the caller (response).</p>
        <div class="rows">${draft.headerRules.map((h, i) => `<div class="row header-rule">
          <select class="select" data-bind="headerRules.${i}.direction" aria-label="Direction"><option value="REQUEST" ${h.direction === "REQUEST" ? "selected" : ""}>Request</option><option value="RESPONSE" ${h.direction === "RESPONSE" ? "selected" : ""}>Response</option></select>
          <select class="select" data-bind="headerRules.${i}.action" data-rerender aria-label="Action"><option value="ADD" ${h.action === "ADD" ? "selected" : ""}>Add</option><option value="REMOVE" ${h.action === "REMOVE" ? "selected" : ""}>Remove</option></select>
          <input class="input mono" data-bind="headerRules.${i}.headerName" value="${esc(h.headerName)}" placeholder="X-Source" aria-label="Header name">
          <input class="input mono" data-bind="headerRules.${i}.headerValue" value="${esc(h.headerValue)}" placeholder="${h.action === "REMOVE" ? "Not needed" : "Value"}" ${h.action === "REMOVE" ? "disabled" : ""} aria-label="Header value">
          <button class="btn small" type="button" data-remove="headerRules" data-index="${i}">Remove</button></div>`).join("") || `<p class="muted">No header rules.</p>`}</div>
        <button class="btn small" type="button" data-add="headerRules" style="margin-top:10px">Add header rule</button></div>`;
        } else if (tab === "json") {
            tabBody.innerHTML = `<div class="panel-body"><p class="muted" style="margin-top:0">All advanced settings of this route as JSON. Edit and apply, or copy them to another route.</p>
        <textarea class="textarea" id="policyJson" rows="18" spellcheck="false">${esc(JSON.stringify(cleanPolicies(draft.policies) || {}, null, 2))}</textarea>
        <div class="form-actions"><span class="form-message" id="jsonMessage"></span><button class="btn primary" type="button" id="applyJson">Apply JSON</button></div></div>`;
            $("#applyJson").onclick = () => {
                try {
                    const parsed = JSON.parse($("#policyJson").value || "{}");
                    if (typeof parsed !== "object" || Array.isArray(parsed)) throw new Error("The JSON must be an object { ... }");
                    draft.policies = parsed;
                    dirty = true;
                    refreshSide();
                    toast("JSON applied. Save the route to keep it.");
                } catch (error) {
                    $("#jsonMessage").textContent = `Invalid JSON: ${error.message}`;
                }
            };
        } else if (tab === "history") {
            tabBody.innerHTML = `<div class="skeleton"></div>`;
            api("management", `/api/tenant/route-versions/${encodeURIComponent(draft.routeId)}`).then((versions) => {
                tabBody.innerHTML = versions.length ? `<div class="table-wrap"><table><thead><tr><th>Version</th><th>Change</th><th>When</th><th></th></tr></thead><tbody>
          ${versions.sort((a, b) => b.versionNumber - a.versionNumber).map((v, i) => `<tr><td>v${fmt(v.versionNumber)}</td><td>${chip(v.changeType, "neutral")}</td>
            <td class="small">${fmtDate(v.createdAt)}</td><td class="right"><button class="btn small" type="button" data-version="${i}">View</button></td></tr>`).join("")}</tbody></table></div>`
                    : emptyState("No history yet", "Every save creates a version here.");
                tabBody.onclick = (event) => {
                    const b = event.target.closest("[data-version]");
                    if (!b) return;
                    const v = versions[Number(b.dataset.version)];
                    let snapshot = v.configurationSnapshot;
                    try {
                        snapshot = JSON.stringify(JSON.parse(snapshot), null, 2);
                    } catch { /* keep as is */
                    }
                    openModal(`Version ${v.versionNumber} (${v.changeType})`, codeBlock(snapshot), {wide: true});
                };
            }).catch((error) => {
                tabBody.innerHTML = emptyState("History could not load", error.message);
            });
            return;
        }
        tabBody.onclick = null;
        refreshSide();
    }

    function refreshSide() {
        const routeLike = {...draft, requestsPerMinute: draft.requestPerMinute};
        $("#sideGates").innerHTML = `${signalStrip(routeLike)}<div style="margin-top:14px">${signalLegend(routeLike)}</div>`;
        $("#sideSummary").innerHTML = `<dl>
      <dt>Path</dt><dd class="mono">${esc(draft.pathPattern || "–")}</dd>
      <dt>Backend</dt><dd class="mono">${esc(draft.targetBasedUrl || "–")}</dd>
      <dt>Methods</dt><dd>${draft.allowedMethods.map(methodBadge).join("") || "–"}</dd>
      <dt>Callers</dt><dd>${esc(AUTH_MODES.find(([v]) => v === draft.authMode)?.[1] || "Open")}</dd>
      <dt>Limit</dt><dd>${fmt(draft.requestPerMinute)} per minute</dd></dl>
      ${dirty ? `<p class="small" style="margin:12px 0 0;color:var(--amber-ink)">Unsaved changes</p>` : ""}`;
        $("#sideErrors").innerHTML = errors.length ? `<ul class="error-list">${errors.map((e) => `<li>${esc(e)}</li>`).join("")}</ul>` : "";
        const counts = {};
        activeSignals(routeLike).forEach((s) => {
            if (s.active) counts[s.tab] = (counts[s.tab] || 0) + 1;
        });
        $$("[data-count]").forEach((el) => {
            const n = counts[el.dataset.count];
            el.hidden = !n;
            el.textContent = n || "";
        });
        if ($("#canaryPct") && draft.policies.canary) $("#canaryPct").textContent = `${draft.policies.canary.weightPercent}%`;
    }

    /* ---------------- reading input ---------------- */
    function parseValue(el) {
        const raw = el.type === "checkbox" ? el.checked : el.value;
        switch (el.dataset.type) {
            case "number":
                return raw === "" ? null : Number(raw);
            case "bool":
                return !!raw;
            case "list":
                return raw.split(",").map((s) => s.trim()).filter(Boolean);
            case "lines":
                return raw.split("\n").map((s) => s.trim()).filter(Boolean);
            case "numbers":
                return raw.split(",").map((s) => Number(s.trim())).filter((n) => Number.isInteger(n));
            case "jsonish": {
                const t = raw.trim();
                if (/^(-?\d+(\.\d+)?|true|false|null)$/.test(t) || /^[{["]/.test(t)) {
                    try {
                        return JSON.parse(t);
                    } catch {
                        return raw;
                    }
                }
                return raw;
            }
            default:
                return raw;
        }
    }

    tabBody.addEventListener("input", (event) => {
        const el = event.target;
        if (el.dataset.bind && el.type !== "radio" && el.tagName !== "SELECT") {
            setPath(draft, el.dataset.bind, parseValue(el));
            if (el.dataset.bind === "policies.apiVersion" && !el.value.trim()) delete draft.policies.apiVersion;
            dirty = true;
            refreshSide();
        }
    });
    tabBody.addEventListener("change", (event) => {
        const el = event.target;
        if (el.dataset.policy) {
            const key = el.dataset.policy;
            if (key === "release") {
                if (el.checked) draft.policies.canary = POLICY_DEFAULTS.canary(draft);
                else {
                    delete draft.policies.canary;
                    delete draft.policies.blueGreen;
                }
            } else if (el.checked) draft.policies[key] = POLICY_DEFAULTS[key](draft);
            else delete draft.policies[key];
            dirty = true;
            return renderTab();
        }
        if (el.dataset.method) {
            draft.allowedMethods = $$("[data-method]", tabBody).filter((c) => c.checked).map((c) => c.dataset.method);
            dirty = true;
            return refreshSide();
        }
        if (el.dataset.bind && (el.type === "radio" || el.type === "checkbox" || el.tagName === "SELECT")) {
            setPath(draft, el.dataset.bind, parseValue(el));
            dirty = true;
            if ("rerender" in el.dataset) {
                const m = el.dataset.bind.match(/^(policies\.\w+Transform)\.(\d+)\.action$/);
                if (m) {   // switching the action keeps only the fields that action needs
                    const rule = getPath(draft, `${m[1]}.${m[2]}`);
                    const keep = {
                        ADD_FIELD: ["field", "value"],
                        REMOVE_FIELD: ["field"],
                        RENAME_FIELD: ["field", "newName"],
                        REPLACE_TEXT: ["pattern", "replacement"]
                    }[rule.action];
                    Object.keys(rule).forEach((k) => {
                        if (k !== "action" && !keep.includes(k)) delete rule[k];
                    });
                }
                return renderTab();
            }
            refreshSide();
        }
    });
    tabBody.addEventListener("click", (event) => {
        const add = event.target.closest("[data-add]");
        const remove = event.target.closest("[data-remove]");
        const release = event.target.closest("[data-release]");
        if (add) {
            const list = getPath(draft, add.dataset.add) || [];
            const item = add.dataset.add === "headerRules" ? {
                    direction: "REQUEST",
                    action: "ADD",
                    headerName: "",
                    headerValue: ""
                }
                : add.dataset.add.endsWith("upstreams") ? {url: "", weight: 1} : {
                    action: "ADD_FIELD",
                    field: "",
                    value: ""
                };
            setPath(draft, add.dataset.add, [...list, item]);
        } else if (remove) {
            const list = [...(getPath(draft, remove.dataset.remove) || [])];
            list.splice(Number(remove.dataset.index), 1);
            setPath(draft, remove.dataset.remove, list);
            if (!list.length && remove.dataset.remove.startsWith("policies.") && remove.dataset.remove.endsWith("Transform")) delete draft.policies[remove.dataset.remove.split(".")[1]];
        } else if (release) {
            if (release.dataset.release === "canary") {
                delete draft.policies.blueGreen;
                draft.policies.canary ||= POLICY_DEFAULTS.canary(draft);
            } else {
                delete draft.policies.canary;
                draft.policies.blueGreen ||= POLICY_DEFAULTS.blueGreen(draft);
            }
        } else return;
        dirty = true;
        renderTab();
    });

    $(".tabs").onclick = (event) => {
        const t = event.target.closest("[data-tab]");
        if (!t) return;
        tab = t.dataset.tab;
        renderTab();
    };
    $("#sideGates").onclick = (event) => {
        const g = event.target.closest("[data-goto-tab]");
        if (!g) return;
        tab = g.dataset.gotoTab;
        renderTab();
    };
    $("#activeToggle").onchange = (event) => {
        draft.active = event.target.checked;
        dirty = true;
        refreshSide();
    };

    /* ---------------- save / delete ---------------- */
    $("#saveRoute").onclick = async (event) => {
        errors = localChecks(draft, org);
        if (errors.length) {
            refreshSide();
            $("#sideErrors").scrollIntoView({block: "nearest"});
            return;
        }
        const button = event.currentTarget;
        button.disabled = true;
        const payload = {
            ...draft,
            routeId: draft.routeId.trim(),
            name: draft.name.trim(),
            pathPattern: draft.pathPattern.trim(),
            targetBasedUrl: draft.targetBasedUrl.trim(),
            jwtIssuer: draft.jwtIssuer?.trim() || null,
            jwtJwksUri: draft.jwtJwksUri?.trim() || null,
            jwtAudience: draft.jwtAudience?.trim() || null,
            jwtClientClaim: draft.jwtClientClaim?.trim() || null,
            headerRules: draft.headerRules.filter((h) => h.headerName.trim()).map((h) => ({
                ...h,
                headerValue: h.action === "REMOVE" ? null : h.headerValue
            })),
            policies: cleanPolicies(draft.policies),
        };
        try {
            const saved = await api("management", isNew ? "/api/tenant/route" : `/api/tenant/route/${source.id}`, {
                method: isNew ? "POST" : "PUT",
                body: payload
            });
            dirty = false;
            leaveGuard = null;
            errors = [];
            toast(isNew ? `Route ${saved.name} created. Gateways pick it up within a second.` : "Route saved. Gateways pick it up within a second.");
            location.hash = `#/routes/${saved.id}`;
            if (!isNew) route();
        } catch (error) {
            errors = [error.message, ...Object.entries(error.fields || {}).map(([k, v]) => `${k}: ${v}`)];
            refreshSide();
        } finally {
            button.disabled = false;
        }
    };
    $("#deleteRoute")?.addEventListener("click", async () => {
        if (!(await confirmDialog("Delete route", `Delete <strong>${esc(draft.name)}</strong>? Calls to <code>${esc(draft.pathPattern)}</code> get 404 within a second.`))) return;
        try {
            await api("management", `/api/tenant/route/${source.id}`, {method: "DELETE"});
            leaveGuard = null;
            toast("Route deleted");
            location.hash = "#/routes";
        } catch (error) {
            toast(error.message, "bad");
        }
    });

    page.addEventListener("keydown", (event) => {
        if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "s") {
            event.preventDefault();
            $("#saveRoute").click();
        }
    });
    renderTab();
}

/** Remove empty sections so the API gets null instead of {} and never [] lists of nothing. */
function cleanPolicies(policies) {
    const p = JSON.parse(JSON.stringify(policies || {}));
    ["requestTransform", "responseTransform"].forEach((k) => {
        if (Array.isArray(p[k]) && !p[k].length) delete p[k];
    });
    if (p.loadBalancing) p.loadBalancing.upstreams = (p.loadBalancing.upstreams || []).filter((u) => u.url?.trim());
    if (p.apiVersion === "" || p.apiVersion == null) delete p.apiVersion;
    return Object.keys(p).length ? p : null;
}

/** Quick checks before sending; the server checks everything again. */
function localChecks(d, org) {
    const e = [];
    const url = (v) => /^https?:\/\/[^/\s]+/i.test(v || "");
    if (!d.name.trim() || d.name.trim().length < 4) e.push("Name needs at least 4 characters.");
    if (!d.routeId.trim()) e.push("Route id is required.");
    if (!d.pathPattern.startsWith(`/${org.slug}/`) || d.pathPattern.trim() === `/${org.slug}/`) e.push(`Public path must start with /${org.slug}/ and continue, like /${org.slug}/orders/**.`);
    if (!url(d.targetBasedUrl)) e.push("Backend address must start with http:// or https://.");
    if (!d.targetPathPrefix.startsWith("/")) e.push("Backend path prefix must start with /.");
    if (!d.allowedMethods.length) e.push("Choose at least one method.");
    if (!(d.requestPerMinute >= 1)) e.push("Requests per minute must be 1 or more.");
    if (!(d.responseTimeoutMs >= 1)) e.push("Timeout must be 1 ms or more.");
    if ((d.authMode === "JWT" || d.authMode === "API_KEY_OR_JWT") && (!d.jwtIssuer.trim() || !url(d.jwtJwksUri))) e.push("OAuth tokens need the issuer and a valid public keys address.");
    const p = d.policies;
    (p.loadBalancing?.upstreams || []).forEach((u, i) => {
        if (u.url && !url(u.url)) e.push(`Backend ${i + 2} is not a valid address.`);
    });
    if (p.cors && !p.cors.allowedOrigins?.length) e.push("Browser access needs at least one allowed origin.");
    if (p.canary && !url(p.canary.url)) e.push("Canary needs the new version's address.");
    if (p.blueGreen && (!url(p.blueGreen.blueUrl) || !url(p.blueGreen.greenUrl))) e.push("Blue-green needs both addresses.");
    if (p.streaming?.enabled && (p.cache || p.responseTransform?.length)) e.push("Streaming cannot be combined with the response cache or response changes.");
    return e;
}

/* ===================================================================== */
/* 8. START - global clicks and the router                                */
/* ===================================================================== */

const ACTIONS = {
    signOut: () => signOut(),
    palette: () => openPalette(),
    reload: () => route(),
    toggleNav: () => $(".shell").classList.toggle("nav-open"),
    toggleTheme: () => {
        const next = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
        store.set("localStorage", "fgs-theme", next);
        applyTheme();
        syncThemeLabel();
        closeMenus();
    },
    toggleRail: () => {
        const shell = $(".shell");
        shell.classList.toggle("collapsed");
        store.set("localStorage", "fgs-rail-collapsed", shell.classList.contains("collapsed"));
    },
    toggleMenu: (d) => {
        const menu = $(`#${d.menu}`);
        const open = !menu.classList.contains("open");
        closeMenus(menu);
        menu.classList.toggle("open", open);
        $("[aria-expanded]", menu).setAttribute("aria-expanded", String(open));
    },
    orgCreate: () => orgForm(null),
    orgEdit: (d) => orgForm(cache.orgs.find((o) => String(o.id) === d.id)),
    orgStatus: (d) => orgStatus(cache.orgs.find((o) => String(o.id) === d.id)),
    orgAdmin: (d) => orgAdmin(cache.orgs.find((o) => String(o.id) === d.id)).catch((e) => toast(e.message, "bad")),
    orgDelete: async (d) => {
        const org = cache.orgs.find((o) => String(o.id) === d.id);
        if (!(await confirmDialog("Delete organization", `Delete <strong>${esc(org.name)}</strong>? Its routes stop working at once.`))) return;
        try {
            await api("management", `/api/platform/organization/${org.id}`, {method: "DELETE"});
            toast("Organization deleted");
            route();
        } catch (e) {
            toast(e.message, "bad");
        }
    },
    planCreate: () => planForm(null),
    planEdit: (d) => planForm(cache.plans.find((p) => String(p.id) === d.id)),
    planDelete: async (d) => {
        const plan = cache.plans.find((p) => String(p.id) === d.id);
        if (!(await confirmDialog("Delete plan", `Delete the plan <strong>${esc(plan.name)}</strong>?`))) return;
        try {
            await api("management", `/api/tenant/plans/${plan.id}`, {method: "DELETE"});
            toast("Plan deleted");
            route();
        } catch (e) {
            toast(e.message, "bad");
        }
    },
    consumerCreate: () => consumerForm(null),
    consumerEdit: (d) => consumerForm(cache.consumers.find((c) => String(c.id) === d.id)),
    consumerKeys: (d) => consumerKeys(cache.consumers.find((c) => String(c.id) === d.id)).catch((e) => toast(e.message, "bad")),
    consumerDelete: async (d) => {
        const consumer = cache.consumers.find((c) => String(c.id) === d.id);
        if (!(await confirmDialog("Delete consumer", `Delete <strong>${esc(consumer.name)}</strong> and all its API keys? Its requests are refused at once.`))) return;
        try {
            await api("management", `/api/tenant/consumers/${consumer.id}`, {method: "DELETE"});
            toast("Consumer deleted");
            route();
        } catch (e) {
            toast(e.message, "bad");
        }
    },
};

document.addEventListener("click", (event) => {
    if (!event.target.closest(".dropdown")) closeMenus();
    else if (event.target.closest(".menu-panel a, .menu-panel .menu-item")) setTimeout(closeMenus, 0);
    const copy = event.target.closest("[data-copy]");
    if (copy) return copyText(copy.dataset.copy);
    if (event.target.closest("[data-close]")) return closeModal();
    const action = event.target.closest("[data-action]");
    if (action && action.type !== "checkbox" && ACTIONS[action.dataset.action]) return ACTIONS[action.dataset.action](action.dataset);
    if (event.target.closest("[data-stop], a, button, input, select, label")) return;
    const row = event.target.closest("[data-href]");
    if (row) location.hash = row.dataset.href;
});

/* route list: live switch */
document.addEventListener("change", async (event) => {
    const el = event.target;
    if (el.dataset.action !== "routeToggle") return;
    el.disabled = true;
    try {
        await api("management", `/api/tenant/route/${el.dataset.id}`, {method: "PATCH", body: {active: el.checked}});
        toast(el.checked ? "Route is live" : "Route paused. The gateway answers 404 for it now.");
    } catch (error) {
        el.checked = !el.checked;
        toast(error.message, "bad");
    } finally {
        el.disabled = false;
    }
});

document.addEventListener("keydown", (event) => {
    if (event.key !== "Escape") return;
    if (!$("#modal").hidden) closeModal(); else closeMenus();
});
window.addEventListener("hashchange", () => {
    if (!session) return;
    if (location.hash === lastHash) return;
    if (leaveGuard?.() && !window.confirm("This route has unsaved changes. Leave without saving?")) {
        history.replaceState(null, "", lastHash || "#/overview");   // stay on the editor
        return;
    }
    route();
});
window.addEventListener("beforeunload", (event) => {
    if (leaveGuard?.()) {
        event.preventDefault();
        event.returnValue = "";
    }
});
document.addEventListener("keydown", (event) => {
    const typing = /^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement?.tagName || "");
    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        openPalette();
    } else if (event.key === "/" && !typing && session) {
        event.preventDefault();
        openPalette();
    }
});
window.matchMedia("(prefers-color-scheme: dark)").addEventListener?.("change", () => {
    applyTheme();
    syncThemeLabel();
});

applyTheme();
observePage($("#modalBody"));   // tables inside dialogs also become cards on phones
if (session && session.expiresAt > Date.now()) renderShell(); else renderLogin();