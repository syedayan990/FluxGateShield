/*
 * FluxGateShield Analytics dashboard
 *
 * 1. Login  -> POST {MANAGEMENT_URL}/api/auth/login  (Management issues the JWT)
 * 2. Data   -> GET  /api/analytics/...  on THIS service, with "Authorization: Bearer <token>"
 *
 * The token is kept in sessionStorage, so it disappears when the tab is closed.
 */

// Where the API Management Service runs. Change this if you deploy it elsewhere.
const MANAGEMENT_URL = "http://localhost:8081";
const REFRESH_EVERY_MS = 30000;

let session = JSON.parse(sessionStorage.getItem("fgs-analytics") || "null");
let chart = null;
let refreshTimer = null;

const $ = (id) => document.getElementById(id);

// ------------------------------------------------------------------ helpers

function escapeHtml(value) {
  return String(value ?? "").replace(/[&<>"']/g, (c) =>
    ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

const fmt = (n) => Number(n ?? 0).toLocaleString();
const fmtTime = (iso) => new Date(iso).toLocaleString();

async function api(path, params = {}) {
  const query = new URLSearchParams();
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== "") query.set(key, value);
  });

  const response = await fetch(`${path}?${query}`, {
    headers: { Authorization: `Bearer ${session.token}` },
  });

  if (response.status === 401) {          // token expired -> back to login
    logout("Your session expired, please sign in again.");
    throw new Error("Unauthorized");
  }
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.message || `Request failed (${response.status})`);
  }
  return response.json();
}

/** Filters every analytics request uses. */
function baseParams() {
  const params = { range: $("range").value };
  if (session.role === "PLATFORM_ADMIN" && $("orgFilter").value) {
    params.organizationId = $("orgFilter").value;
  }
  return params;
}

// ------------------------------------------------------------------ login / logout

$("loginForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  $("loginError").textContent = "";

  try {
    const response = await fetch(`${MANAGEMENT_URL}/api/auth/login`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ username: $("username").value, password: $("password").value }),
    });
    const body = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(body.message || "Login failed");

    if (!["PLATFORM_ADMIN", "TENANT_ADMIN"].includes(body.role)) {
      throw new Error(`Role ${body.role} cannot open analytics`);
    }

    session = {
      token: body.token,
      role: body.role,
      organizationId: body.organizationId,
      username: $("username").value,
    };
    sessionStorage.setItem("fgs-analytics", JSON.stringify(session));
    showApp();
  } catch (error) {
    $("loginError").textContent =
      error.message === "Failed to fetch"
        ? `Cannot reach ${MANAGEMENT_URL}. Is the Management Service running (and CORS allowed)?`
        : error.message;
  }
});

function logout(message = "") {
  session = null;
  sessionStorage.removeItem("fgs-analytics");
  clearInterval(refreshTimer);
  $("appView").classList.add("hidden");
  $("loginView").classList.remove("hidden");
  $("loginError").textContent = message;
}

$("logoutBtn").addEventListener("click", () => logout());

// ------------------------------------------------------------------ rendering

function renderKpis(o) {
  const errorClass = o.errorRatePercent >= 5 ? "bad" : o.errorRatePercent >= 1 ? "warn" : "ok";
  const cards = [
    ["Total requests", fmt(o.totalRequests), `${o.requestsPerMinute} / min`, ""],
    ["Successful", fmt(o.successCount), "status < 400", "ok"],
    ["Server error rate", `${o.errorRatePercent}%`, `${fmt(o.serverErrorCount)} × 5xx`, errorClass],
    ["Client errors", fmt(o.clientErrorCount), "status 4xx", o.clientErrorCount ? "warn" : ""],
    ["Rate limited", fmt(o.rateLimitedCount), "429 responses", o.rateLimitedCount ? "warn" : ""],
    ["Avg latency", `${fmt(o.avgLatencyMs)} ms`, `max ${fmt(o.maxLatencyMs)} ms`, ""],
    ["p95 latency", `${fmt(o.p95LatencyMs)} ms`, "95% were faster", ""],
    ["Idempotent replays", fmt(o.idempotentReplayCount), "duplicates blocked", ""],
    ["Active routes", fmt(o.routesWithTraffic), "with traffic", ""],
  ];
  $("kpis").innerHTML = cards.map(([label, value, hint, cls]) => `
      <div class="kpi ${cls}">
        <div class="label">${label}</div>
        <div class="value">${value}</div>
        <div class="hint">${hint}</div>
      </div>`).join("");
}

function renderChart(series) {
  const labels = series.points.map((p) => {
    const d = new Date(p.time);
    return series.bucketMinutes >= 60 * 24
      ? d.toLocaleDateString()
      : series.bucketMinutes >= 60
        ? d.toLocaleString([], { month: "short", day: "numeric", hour: "2-digit" })
        : d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  });

  const data = {
    labels,
    datasets: [
      { label: "Requests", data: series.points.map((p) => p.requests), borderColor: "#22d3ee",
        backgroundColor: "rgba(34,211,238,.15)", fill: true, tension: 0.3, yAxisID: "y" },
      { label: "4xx", data: series.points.map((p) => p.clientErrors), borderColor: "#f59e0b", tension: 0.3, yAxisID: "y" },
      { label: "5xx", data: series.points.map((p) => p.serverErrors), borderColor: "#ef4444", tension: 0.3, yAxisID: "y" },
      { label: "Avg latency (ms)", data: series.points.map((p) => p.avgLatencyMs), borderColor: "#818cf8",
        borderDash: [5, 4], tension: 0.3, yAxisID: "latency" },
    ],
  };

  if (chart) {
    chart.data = data;
    chart.update();
    return;
  }

  chart = new Chart($("trafficChart"), {
    type: "line",
    data,
    options: {
      responsive: true,
      maintainAspectRatio: false,
      interaction: { mode: "index", intersect: false },
      plugins: { legend: { labels: { color: "#e6ebf5" } } },
      scales: {
        x: { ticks: { color: "#8a96b2", maxTicksLimit: 12 }, grid: { color: "#1c2640" } },
        y: { beginAtZero: true, ticks: { color: "#8a96b2" }, grid: { color: "#1c2640" },
             title: { display: true, text: `requests per ${series.bucketMinutes} min`, color: "#8a96b2" } },
        latency: { position: "right", beginAtZero: true, ticks: { color: "#818cf8" }, grid: { display: false } },
      },
    },
  });
}

function renderRoutes(routes) {
  // keep the route dropdown of the chart in sync
  const selected = $("routeFilter").value;
  $("routeFilter").innerHTML = `<option value="">All routes</option>` +
    routes.map((r) => `<option ${r.routeId === selected ? "selected" : ""}>${escapeHtml(r.routeId)}</option>`).join("");

  if (!routes.length) {
    $("routesTable").innerHTML = `<tr><td class="empty">No traffic in this period yet. Send a request through the gateway (port 8080).</td></tr>`;
    return;
  }

  const showOrg = session.role === "PLATFORM_ADMIN";
  $("routesTable").innerHTML = `
    <tr>${showOrg ? "<th>Org</th>" : ""}<th>Route</th><th>Requests</th><th>OK</th><th>4xx</th><th>5xx</th>
        <th>Rate limited</th><th>Error rate</th><th>Avg</th><th>p95</th><th>Max</th></tr>
    ${routes.map((r) => `
      <tr>
        ${showOrg ? `<td>${r.organizationId}</td>` : ""}
        <td><code>${escapeHtml(r.routeId)}</code></td>
        <td>${fmt(r.requests)}</td>
        <td>${fmt(r.successCount)}</td>
        <td>${fmt(r.clientErrors)}</td>
        <td>${fmt(r.serverErrors)}</td>
        <td>${fmt(r.rateLimited)}</td>
        <td>${r.errorRatePercent}%</td>
        <td>${fmt(r.avgLatencyMs)} ms</td>
        <td>${fmt(r.p95LatencyMs)} ms</td>
        <td>${fmt(r.maxLatencyMs)} ms</td>
      </tr>`).join("")}`;
}

function renderLogs(logs) {
  if (!logs.length) {
    $("logsTable").innerHTML = `<tr><td class="empty">No requests match these filters.</td></tr>`;
    return;
  }
  $("logsTable").innerHTML = `
    <tr><th>Time</th><th>Status</th><th>Outcome</th><th>Method</th><th>Path</th><th>Route</th>
        <th>Latency</th><th>Client IP</th><th>Correlation ID</th></tr>
    ${logs.map((l) => `
      <tr>
        <td>${fmtTime(l.timestamp)}</td>
        <td class="status s${String(l.statusCode)[0]}">${l.statusCode}</td>
        <td><span class="pill">${escapeHtml(l.outcome)}</span></td>
        <td>${escapeHtml(l.method)}</td>
        <td><code>${escapeHtml(l.path)}</code></td>
        <td>${escapeHtml(l.routeId ?? "-")}</td>
        <td>${fmt(l.latencyMs)} ms</td>
        <td>${escapeHtml(l.clientIp)}</td>
        <td><code>${escapeHtml(l.correlationId)}</code></td>
      </tr>`).join("")}`;
}

// ------------------------------------------------------------------ loading

async function loadLogs() {
  const params = {
    ...baseParams(),
    correlationId: $("logCorrelation").value.trim(),
    outcome: $("logOutcome").value,
    limit: 50,
  };
  // logs: default to the last hour unless the user searches for something specific
  if (!params.correlationId && !params.outcome && ["7d", "30d"].includes(params.range)) {
    params.range = "24h";
  }
  renderLogs(await api("/api/analytics/logs", params));
}

async function loadAll() {
  $("appError").textContent = "";
  try {
    const params = baseParams();
    const [overview, series, routes] = await Promise.all([
      api("/api/analytics/overview", params),
      api("/api/analytics/timeseries", { ...params, routeId: $("routeFilter").value }),
      api("/api/analytics/routes", params),
    ]);
    renderKpis(overview);
    renderChart(series);
    renderRoutes(routes);
    await loadLogs();
  } catch (error) {
    if (error.message !== "Unauthorized") $("appError").textContent = error.message;
  }
}

function scheduleRefresh() {
  clearInterval(refreshTimer);
  if ($("autoRefresh").checked) refreshTimer = setInterval(loadAll, REFRESH_EVERY_MS);
}

function showApp() {
  $("loginView").classList.add("hidden");
  $("appView").classList.remove("hidden");
  $("who").textContent = session.role === "PLATFORM_ADMIN"
    ? `${session.username} · platform admin`
    : `${session.username} · org #${session.organizationId}`;
  $("orgFilterWrap").classList.toggle("hidden", session.role !== "PLATFORM_ADMIN");
  loadAll();
  scheduleRefresh();
}

// ------------------------------------------------------------------ events

["range", "orgFilter", "routeFilter"].forEach((id) => $(id).addEventListener("change", loadAll));
$("refreshBtn").addEventListener("click", loadAll);
$("autoRefresh").addEventListener("change", scheduleRefresh);
$("logSearchBtn").addEventListener("click", () => loadLogs().catch((e) => ($("appError").textContent = e.message)));

if (session?.token) showApp();
