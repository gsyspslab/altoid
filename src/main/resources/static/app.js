(function () {
  const API = "/api";
  let cursor = null;
  let pollTimer = null;
  let activityAfter = 0;
  let activityPoll = null;

  const themeSwitch = document.getElementById("themeSwitch");
  const body = document.body;
  const initialDark = document.documentElement.getAttribute("data-initial-dark") === "1";
  themeSwitch.checked = initialDark;

  function applyTheme(dark) {
    body.classList.toggle("theme-dark", dark);
    body.classList.toggle("theme-light", !dark);
    themeSwitch.checked = dark;
  }

  themeSwitch.addEventListener("change", () => {
    const dark = themeSwitch.checked;
    applyTheme(dark);
    try {
      localStorage.setItem("altoid-theme", dark ? "dark" : "light");
    } catch (e) { /* ignore */ }
  });

  function qs(params) {
    const parts = [];
    for (const [k, v] of Object.entries(params)) {
      if (v) parts.push(encodeURIComponent(k) + "=" + encodeURIComponent(v));
    }
    return parts.length ? "?" + parts.join("&") : "";
  }

  async function fetchStatus() {
    const res = await fetch(API + "/status");
    const data = await res.json();
    const banner = document.getElementById("statusBanner");
    if (data.sdkDisconnected) {
      banner.textContent =
        "Configuration Server connection is down. The change list may be incomplete until the connection is restored.";
      banner.classList.remove("hidden");
    } else {
      banner.classList.add("hidden");
    }
  }

  async function loadChanges(append) {
    const params = {
      q: document.getElementById("q").value.trim(),
      operation: document.getElementById("operation").value,
      status: document.getElementById("status").value,
      limit: 50,
    };
    if (append && cursor) params.cursor = cursor;

    const res = await fetch(API + "/changes" + qs(params));
    const data = await res.json();
    const tbody = document.getElementById("changesBody");
    if (!append) tbody.innerHTML = "";

    for (const row of data.items || []) {
      const tr = document.createElement("tr");
      tr.dataset.id = row.id;
      tr.innerHTML =
        "<td>" +
        fmtTime(row.occurredAt) +
        "</td><td>" +
        formatOp(row.operation) +
        "</td><td class=\"col-object-name\"><span class=\"object-name\">" +
        esc(displayObjectName(row)) +
        "</span></td><td class=\"col-object-type\"><span class=\"object-type\">" +
        esc(formatObjectType(row.objectType)) +
        "</span></td><td>" +
        esc(row.tenant || "—") +
        "</td><td>" +
        esc(row.userName || "—") +
        "</td><td><span class=\"badge\">" +
        row.status +
        "</span></td>";
      tr.addEventListener("click", () => selectRow(tr, row.id));
      tbody.appendChild(tr);
    }

    cursor = data.nextCursor || null;
    document.getElementById("loadMore").classList.toggle("hidden", !cursor);
  }

  async function loadDetail(id) {
    const res = await fetch(API + "/changes/" + encodeURIComponent(id));
    if (!res.ok) return;
    const ev = await res.json();
    const panel = document.getElementById("detailPanel");
    let rows = "";
    for (const c of ev.changes || []) {
      if (isNoisePath(c.path)) {
        continue;
      }
      rows +=
        "<tr><td class=\"prop-path\" title=\"" +
        esc(c.path) +
        "\">" +
        esc(labelPath(c.path)) +
        "</td><td class=\"prop-value\">" +
        formatPrevCell(c.oldValue) +
        "</td><td class=\"prop-value\">" +
        esc(c.newValue ?? "—") +
        "</td></tr>";
    }
    const dbidLine =
      ev.objectDbid != null
        ? "<p class=\"detail-ids\">DBID " + esc(String(ev.objectDbid)) + "</p>"
        : "";
    const userLine = ev.userName
      ? "<dt>User</dt><dd>" + esc(ev.userName) + "</dd>"
      : "<dt>User</dt><dd class=\"user-unknown\">—</dd>";
    panel.innerHTML =
      "<h2 class=\"detail-title\"><span class=\"object-name\">" +
      esc(displayObjectName(ev)) +
      "</span> " +
      "<span class=\"object-type object-type--inline\">" +
      esc(formatObjectType(ev.objectType)) +
      "</span></h2>" +
      dbidLine +
      "<dl class=\"meta meta-compact\">" +
      "<dt>When (UTC)</dt><dd>" +
      fmtTime(ev.occurredAt) +
      "</dd>" +
      userLine +
      "<dt>Status</dt><dd>" +
      esc(ev.status) +
      "</dd>" +
      "</dl>" +
      (rows
        ? "<table class=\"prop-table\"><thead><tr><th>Property</th><th>Previous</th><th>New</th></tr></thead>"
        : "<p class=\"placeholder\">No property-level differences were captured for this event.</p>") +
      (rows ? "<tbody>" + rows + "</tbody></table>" : "");
  }

  function selectRow(tr, id) {
    document.querySelectorAll(".changes-table tr.selected").forEach((r) => r.classList.remove("selected"));
    tr.classList.add("selected");
    loadDetail(id);
  }

  function fmtTime(iso) {
    if (!iso) return "—";
    try {
      return new Date(iso).toISOString().replace("T", " ").replace("Z", " UTC");
    } catch (e) {
      return iso;
    }
  }

  function esc(s) {
    return String(s)
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/"/g, "&quot;");
  }

  function displayObjectName(row) {
    if (row.objectName) {
      return row.objectName;
    }
    if (row.objectDbid != null) {
      return "#" + row.objectDbid;
    }
    return "—";
  }

  function formatOp(op) {
    if (!op) return "—";
    switch (String(op).toUpperCase()) {
      case "CREATE":
        return "Create";
      case "UPDATE":
        return "Update";
      case "DELETE":
        return "Delete";
      case "OTHER":
        return "Other";
      default:
        return op;
    }
  }

  function formatObjectType(type) {
    if (!type) {
      return "—";
    }
    return type.replace(/^CFG/i, "");
  }

  function labelPath(path) {
    if (!path) {
      return "—";
    }
    if (path.startsWith("options/")) {
      return path
        .slice(8)
        .split("/")
        .filter(Boolean)
        .join(" › ");
    }
    if (path.startsWith("option.")) {
      return path.slice(7);
    }
    if (path.startsWith("userProperty.")) {
      return path.slice(13);
    }
    if (path.startsWith("flexProperty.")) {
      return path.slice(13);
    }
    return path
      .replace(/([A-Z])/g, " $1")
      .replace(/^./, (s) => s.toUpperCase())
      .trim();
  }

  function formatPrevCell(oldValue) {
    if (oldValue == null || oldValue === "") {
      return "<span class=\"prev-unknown\" title=\"No prior snapshot — change this object again after the monitor has seen it once for before/after values.\">Not recorded</span>";
    }
    return esc(oldValue);
  }

  function isNoisePath(path) {
    if (!path) {
      return true;
    }
    const p = path.toLowerCase();
    return (
      p.includes("rawobject") ||
      p.includes("configurationservice") ||
      p === "endpoint" ||
      p === "parent" ||
      p === "metadata"
    );
  }

  document.getElementById("refreshBtn").addEventListener("click", () => {
    cursor = null;
    loadChanges(false);
    fetchStatus();
  });

  const auditInput = document.getElementById("auditFileInput");
  const auditMsg = document.getElementById("auditImportMsg");
  document.getElementById("importAuditBtn").addEventListener("click", () => auditInput.click());
  auditInput.addEventListener("change", async () => {
    const file = auditInput.files && auditInput.files[0];
    auditInput.value = "";
    if (!file) return;
    auditMsg.textContent = "Importing " + file.name + "…";
  const form = new FormData();
    form.append("file", file);
    try {
      const res = await fetch(API + "/admin/audit/import", { method: "POST", body: form });
      const data = await res.json();
      if (!res.ok) {
        auditMsg.textContent = "Import failed: " + (data.error || res.statusText);
        return;
      }
      if (data.duplicate) {
        auditMsg.textContent =
          "File re-processed: " + data.imported + " refreshed, " + data.skipped + " skipped.";
      } else {
        auditMsg.textContent =
          "Imported " + data.imported + " events from " + data.fileName + ".";
      }
      cursor = null;
      loadChanges(false);
      fetchStatus();
    } catch (e) {
      auditMsg.textContent = "Import failed: " + e.message;
    }
  });
  document.getElementById("loadMore").addEventListener("click", () => loadChanges(true));
  document.getElementById("q").addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      cursor = null;
      loadChanges(false);
    }
  });

  const activityConsole = document.getElementById("activityConsole");
  const activityLog = document.getElementById("activityLog");
  const activityToggle = document.getElementById("activityToggle");
  const activityClear = document.getElementById("activityClear");

  function activityCollapsed() {
    try {
      return localStorage.getItem("altoid-activity-collapsed") === "1";
    } catch (e) {
      return false;
    }
  }

  function setActivityCollapsed(collapsed) {
    activityConsole.classList.toggle("collapsed", collapsed);
    activityToggle.setAttribute("aria-expanded", collapsed ? "false" : "true");
    try {
      localStorage.setItem("altoid-activity-collapsed", collapsed ? "1" : "0");
    } catch (e) { /* ignore */ }
  }

  setActivityCollapsed(activityCollapsed());

  activityToggle.addEventListener("click", () => {
    setActivityCollapsed(!activityConsole.classList.contains("collapsed"));
  });

  activityClear.addEventListener("click", () => {
    activityLog.innerHTML = "";
  });

  function fmtActivityTime(iso) {
    if (!iso) return "";
    try {
      const d = new Date(iso);
      return d.toISOString().replace("T", " ").replace("Z", "");
    } catch (e) {
      return iso;
    }
  }

  function appendActivityLines(lines) {
    if (!lines || !lines.length) return;
    for (const line of lines) {
      const p = document.createElement("p");
      p.className = "line" + (line.level === "warn" ? " line--warn" : line.level === "error" ? " line--error" : "");
      p.innerHTML =
        "<time>" + esc(fmtActivityTime(line.at)) + "</time>" + esc(line.message || "");
      activityLog.appendChild(p);
    }
    activityLog.scrollTop = activityLog.scrollHeight;
  }

  async function pollActivity() {
    try {
      const res = await fetch(API + "/activity?after=" + encodeURIComponent(String(activityAfter)));
      const data = await res.json();
      if (data.lines && data.lines.length) {
        appendActivityLines(data.lines);
      }
      if (data.lastId != null && data.lastId > activityAfter) {
        activityAfter = data.lastId;
      }
    } catch (e) {
      /* ignore transient poll errors */
    }
  }

  cursor = null;
  loadChanges(false);
  fetchStatus();
  pollActivity();
  activityPoll = setInterval(pollActivity, 2000);
  pollTimer = setInterval(() => {
    loadChanges(false);
    fetchStatus();
  }, 15000);
})();