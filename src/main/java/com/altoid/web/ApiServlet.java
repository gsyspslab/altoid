package com.altoid.web;

import com.altoid.config.MonitorConfig;
import com.altoid.ingest.sdk.SdkChangeListener;
import com.altoid.store.ChangeStore;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

public final class ApiServlet extends HttpServlet {
    private final ChangeStore store;
    private final String defaultTheme;
    private final MonitorConfig.SnapshotConfig snapshotConfig;
    private final SdkChangeListener sdk;
    private final String environment;
    private final String databasePath;
    private final String configServerEndpoint;

    public ApiServlet(
            ChangeStore store,
            MonitorConfig config,
            SdkChangeListener sdk) {
        this.store = store;
        this.defaultTheme = MonitorConfig.UiConfig.normalizeTheme(config.monitor.ui.defaultTheme);
        this.snapshotConfig = config.monitor.snapshot;
        this.sdk = sdk;
        this.environment = config.monitor.environment != null ? config.monitor.environment : "default";
        this.databasePath = config.databasePath().toString();
        String host = config.monitor.configServer.primary.host;
        int port = config.monitor.configServer.primary.port;
        this.configServerEndpoint = host + ":" + port;
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String path = req.getPathInfo() != null ? req.getPathInfo() : "/";
        try {
            if ("/admin/snapshot".equals(path)) {
                handleSnapshot(resp);
            } else {
                resp.setStatus(HttpServletResponse.SC_NOT_FOUND);
                writeJson(resp, "{\"error\":\"not found\"}");
            }
        } catch (Exception e) {
            resp.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            writeJson(resp, "{\"error\":\"" + escape(e.getMessage()) + "\"}");
        }
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String path = req.getPathInfo() != null ? req.getPathInfo() : "/";

        try {
            if ("/changes".equals(path) || "/changes/".equals(path)) {
                handleSearch(req, resp);
            } else if (path.startsWith("/changes/")) {
                String id = path.substring("/changes/".length());
                handleOne(id, resp);
            } else if ("/status".equals(path)) {
                handleStatus(resp);
            } else if ("/ui-config".equals(path)) {
                handleUiConfig(resp);
            } else if ("/activity".equals(path)) {
                handleActivity(req, resp);
            } else {
                resp.setStatus(HttpServletResponse.SC_NOT_FOUND);
                writeJson(resp, "{\"error\":\"not found\"}");
            }
        } catch (Exception e) {
            resp.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            writeJson(resp, "{\"error\":\"" + escape(e.getMessage()) + "\"}");
        }
    }

    private void handleSearch(HttpServletRequest req, HttpServletResponse resp) throws Exception {
        ChangeStore.ChangeSearchQuery q = new ChangeStore.ChangeSearchQuery();
        q.from = req.getParameter("from");
        q.to = req.getParameter("to");
        q.objectType = req.getParameter("objectType");
        q.tenant = req.getParameter("tenant");
        q.objectName = req.getParameter("objectName");
        q.user = req.getParameter("user");
        q.application = req.getParameter("application");
        q.operation = req.getParameter("operation");
        q.status = req.getParameter("status");
        q.freeText = req.getParameter("q");
        String limit = req.getParameter("limit");
        if (limit != null) {
            q.limit = Math.min(200, Math.max(1, Integer.parseInt(limit)));
        }
        String cursor = req.getParameter("cursor");
        if (cursor != null && cursor.contains("|")) {
            int sep = cursor.indexOf('|');
            q.cursorOccurredAt = cursor.substring(0, sep);
            q.cursorId = cursor.substring(sep + 1);
            q.cursor = cursor;
        }
        ChangeStore.SearchResult result = store.search(q);
        writeJson(resp, JsonMapper.MAPPER.writeValueAsString(result));
    }

    private void handleOne(String id, HttpServletResponse resp) throws Exception {
        Optional<com.altoid.model.ChangeEventRecord> record = store.findById(id);
        if (record.isEmpty()) {
            resp.setStatus(HttpServletResponse.SC_NOT_FOUND);
            writeJson(resp, "{\"error\":\"not found\"}");
            return;
        }
        writeJson(resp, JsonMapper.MAPPER.writeValueAsString(record.get()));
    }

    private void handleStatus(HttpServletResponse resp) throws Exception {
        ChangeStore.StatusSnapshot snap = store.status();
        for (ChangeStore.SourceStatus src : snap.sources) {
            if ("SDK".equals(src.source) && "DISCONNECTED".equals(src.connectionState)) {
                snap.sdkDisconnected = true;
            }
        }
        snap.environment = environment;
        snap.databasePath = databasePath;
        snap.configServerEndpoint = configServerEndpoint;
        writeJson(resp, JsonMapper.MAPPER.writeValueAsString(snap));
    }

    private void handleUiConfig(HttpServletResponse resp) throws IOException {
        writeJson(resp, "{\"defaultTheme\":\"" + defaultTheme + "\"}");
    }

    private void handleActivity(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        long after = 0;
        String raw = req.getParameter("after");
        if (raw != null && !raw.isEmpty()) {
            try {
                after = Long.parseLong(raw.trim());
            } catch (NumberFormatException ignored) {
                after = 0;
            }
        }
        ActivityLog.Snapshot snap = ActivityLog.get().snapshotAfter(after);
        writeJson(resp, JsonMapper.MAPPER.writeValueAsString(snap));
    }

    private void handleSnapshot(HttpServletResponse resp) throws IOException {
        if (!snapshotConfig.enabled) {
            resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
            writeJson(resp, "{\"error\":\"snapshot disabled in configuration\"}");
            return;
        }
        if (sdk == null || !sdk.isConnected()) {
            resp.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            writeJson(resp, "{\"error\":\"Configuration Server not connected\"}");
            return;
        }
        int refreshed = sdk.refreshKnownObjectSnapshots();
        writeJson(resp, "{\"refreshed\":" + refreshed + "}");
    }

    private static void writeJson(HttpServletResponse resp, String body) throws IOException {
        resp.setContentType("application/json");
        PrintWriter out = resp.getWriter();
        out.write(body);
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\"", "'");
    }
}