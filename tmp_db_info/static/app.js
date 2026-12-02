const API = "";
let offset = 0;
const limit = 40;
let total = 0;
let selectedId = null;

function esc(s) {
  if (s == null) return "";
  return String(s)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

async function loadStatus() {
  const el = document.getElementById("statusLine");
  try {
    const res = await fetch(API + "/api/status");
    const data = await res.json();
    if (!res.ok) throw new Error(data.detail || res.statusText);
    const types = (data.operTypes || [])
      .map((t) => t.oper_type + ": " + t.n)
      .join(" · ");
    el.textContent =
      `DB ${data.database} as ${data.user} · ${data.hdbObjectRows} rows in cfg_hdb_object · oper_types ${types}`;
  } catch (e) {
    el.textContent = "DB error: " + e.message;
    el.style.color = "#e07070";
  }
}

async function loadObjectTypes() {
  const res = await fetch(API + "/api/filters/object-types");
  const data = await res.json();
  const dl = document.getElementById("objectTypes");
  dl.innerHTML = "";
  (data.items || []).forEach((t) => {
    const o = document.createElement("option");
    o.value = t;
    dl.appendChild(o);
  });
}

function queryParams() {
  const p = new URLSearchParams();
  p.set("limit", String(limit));
  p.set("offset", String(offset));
  const ot = document.getElementById("fObjectType").value.trim();
  const user = document.getElementById("fUser").value.trim();
  const oper = document.getElementById("fOperType").value;
  const q = document.getElementById("fSearch").value.trim();
  if (ot) p.set("object_type", ot);
  if (user) p.set("user", user);
  if (oper) p.set("oper_type", oper);
  if (q) p.set("q", q);
  return p;
}

async function loadEvents() {
  const res = await fetch(API + "/api/events?" + queryParams());
  const data = await res.json();
  if (!res.ok) {
    alert(data.detail || "Failed to load events");
    return;
  }
  total = data.total;
  const body = document.getElementById("eventsBody");
  body.innerHTML = "";
  (data.items || []).forEach((row) => {
    const tr = document.createElement("tr");
    if (row.id === selectedId) tr.classList.add("selected");
    tr.dataset.id = row.id;
    const t = (row.occurred_at || "").replace("T", " ").replace("+00:00", "");
    tr.innerHTML =
      "<td>" + esc(t) + "</td>" +
      "<td>" + esc(row.operation) + "</td>" +
      "<td>" + esc(row.object_type) + "</td>" +
      "<td>" + esc(row.object_dbid) + "</td>" +
      "<td>" + esc(row.object) + "</td>" +
      "<td>" + esc(row.user_name || "—") + "</td>" +
      "<td>" + esc(row.application) + "</td>";
    tr.addEventListener("click", () => selectEvent(row.id, tr));
    body.appendChild(tr);
  });
  const pager = document.getElementById("pager");
  const page = Math.floor(offset / limit) + 1;
  const pages = Math.max(1, Math.ceil(total / limit));
  pager.innerHTML =
    `Showing ${offset + 1}–${Math.min(offset + limit, total)} of ${total} (page ${page}/${pages}) `;
  if (offset > 0) {
    const prev = document.createElement("button");
    prev.textContent = "Prev";
    prev.onclick = () => { offset -= limit; loadEvents(); };
    pager.appendChild(prev);
  }
  if (offset + limit < total) {
    const next = document.createElement("button");
    next.textContent = "Next";
    next.onclick = () => { offset += limit; loadEvents(); };
    pager.appendChild(next);
  }
}

async function selectEvent(id, tr) {
  selectedId = id;
  document.querySelectorAll("#eventsBody tr").forEach((r) => r.classList.remove("selected"));
  if (tr) tr.classList.add("selected");
  const pane = document.getElementById("detailPane");
  pane.innerHTML = "<p class=\"placeholder\">Loading…</p>";
  const res = await fetch(API + "/api/events/" + id);
  const ev = await res.json();
  if (!res.ok) {
    pane.innerHTML = "<p class=\"placeholder\">" + esc(ev.detail) + "</p>";
    return;
  }
  let html = "<h2>#" + esc(ev.id) + " " + esc(ev.operation) + "</h2><dl>";
  const fields = [
    ["Time (UTC)", ev.occurred_at],
    ["Object", ev.object_type + " " + ev.object_dbid + (ev.object ? " · " + ev.object : "")],
    ["User", ev.user_name],
    ["Application", ev.application],
    ["Host", ev.host],
    ["Tenant", ev.tenant],
    ["Payload", (ev.object_data_bytes || 0) + " bytes"],
  ];
  fields.forEach(([k, v]) => {
    html += "<dt>" + esc(k) + "</dt><dd>" + esc(v || "—") + "</dd>";
  });
  html += "</dl>";
  if (ev.changes && ev.changes.length) {
    html += "<table class=\"change-table\"><thead><tr><th>Property</th><th>Before</th><th>After</th></tr></thead><tbody>";
    ev.changes.forEach((c) => {
      html +=
        "<tr><td>" + esc(c.path) + "</td><td>" + esc(c.oldValue ?? "—") +
        "</td><td>" + esc(c.newValue ?? "—") + "</td></tr>";
    });
    html += "</tbody></table>";
  } else {
    html += "<p class=\"placeholder\">No parsed property deltas (may need parser work for this shape).</p>";
  }
  if (ev.object_data_xml) {
    html +=
      "<details><summary>Raw XML</summary><pre class=\"raw-xml\">" +
      esc(ev.object_data_xml) + "</pre></details>";
  }
  pane.innerHTML = html;
}

async function loadExplore() {
  const res = await fetch(API + "/api/explore/tables");
  const data = await res.json();
  const wrap = document.getElementById("exploreTables");
  wrap.innerHTML = "";
  (data.items || []).forEach((t) => {
    const b = document.createElement("button");
    b.type = "button";
    b.textContent = t.name;
    b.title = t.notes;
    b.onclick = () => previewTable(t.name);
    wrap.appendChild(b);
  });
}

async function previewTable(name) {
  const pre = document.getElementById("explorePreview");
  pre.textContent = "Loading " + name + "…";
  const [cols, prev] = await Promise.all([
    fetch(API + "/api/explore/tables/" + name + "/columns").then((r) => r.json()),
    fetch(API + "/api/explore/tables/" + name + "/preview?limit=15").then((r) => r.json()),
  ]);
  pre.textContent =
    JSON.stringify({ columns: cols.columns, preview: prev.rows }, null, 2);
}

document.querySelectorAll(".tab").forEach((tab) => {
  tab.addEventListener("click", () => {
    document.querySelectorAll(".tab").forEach((t) => t.classList.remove("active"));
    document.querySelectorAll(".panel").forEach((p) => p.classList.remove("active"));
    tab.classList.add("active");
    document.getElementById("panel-" + tab.dataset.tab).classList.add("active");
    if (tab.dataset.tab === "explore") loadExplore();
  });
});

document.getElementById("filterForm").addEventListener("submit", (e) => {
  e.preventDefault();
  offset = 0;
  loadEvents();
});
document.getElementById("refreshBtn").addEventListener("click", () => {
  loadStatus();
  loadEvents();
});

loadStatus();
loadObjectTypes();
loadEvents();