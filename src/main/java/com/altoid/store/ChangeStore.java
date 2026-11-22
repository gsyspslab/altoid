package com.altoid.store;

import com.altoid.model.ChangeEventRecord;
import com.altoid.model.ChangeOperation;
import com.altoid.model.ChangeSource;
import com.altoid.model.ChangeStatus;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

public final class ChangeStore implements AutoCloseable {
    private final Connection connection;

    public ChangeStore(java.nio.file.Path dbPath) throws SQLException {
        java.nio.file.Path parent = dbPath.getParent();
        if (parent != null) {
            try {
                java.nio.file.Files.createDirectories(parent);
            } catch (java.io.IOException e) {
                throw new SQLException("Cannot create database directory", e);
            }
        }
        connection = DriverManager.getConnection("jdbc:sqlite:" + dbPath.toAbsolutePath());
        connection.setAutoCommit(true);
        migrate();
        seedIngestState();
    }

    private void migrate() throws SQLException {
        InputStream in = getClass().getResourceAsStream("/schema.sql");
        if (in == null) {
            throw new SQLException("schema.sql not found");
        }
        try (InputStream stream = in) {
            String sql = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .lines()
                    .collect(Collectors.joining("\n"));
            for (String stmt : sql.split(";")) {
                String trimmed = stmt.trim();
                if (!trimmed.isEmpty()) {
                    try (Statement s = connection.createStatement()) {
                        s.execute(trimmed);
                    }
                }
            }
        } catch (java.io.IOException e) {
            throw new SQLException("Failed to read schema.sql", e);
        }
    }

    private void seedIngestState() throws SQLException {
        upsertIngestState("SDK", "DISCONNECTED");
        upsertIngestState("AUDIT_XML", "IDLE");
    }

    private void upsertIngestState(String source, String state) throws SQLException {
        String sql = "INSERT INTO ingest_state(source, connection_state) VALUES(?, ?) "
                + "ON CONFLICT(source) DO NOTHING";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, source);
            ps.setString(2, state);
            ps.executeUpdate();
        }
    }

    public void insertChange(ChangeEventRecord record) throws SQLException {
        String insertEvent = "INSERT INTO change_event(id, occurred_at, operation, object_type, object_dbid, "
                + "object_name, tenant, tenant_dbid, user_name, user_application, user_host, user_tenant, "
                + "status, ingested_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = connection.prepareStatement(insertEvent)) {
            ps.setString(1, record.id);
            ps.setString(2, record.occurredAt.toString());
            ps.setString(3, record.operation.name());
            ps.setString(4, record.objectType);
            setInteger(ps, 5, record.objectDbid);
            ps.setString(6, record.objectName);
            ps.setString(7, record.tenant);
            setInteger(ps, 8, record.tenantDbid);
            ps.setString(9, record.userName);
            ps.setString(10, record.userApplication);
            ps.setString(11, record.userHost);
            ps.setString(12, record.userTenant);
            ps.setString(13, record.status.name());
            ps.setString(14, record.ingestedAt.toString());
            ps.executeUpdate();
        }

        String insertDetail = "INSERT INTO change_detail(event_id, path, old_value, new_value) VALUES (?,?,?,?)";
        try (PreparedStatement ps = connection.prepareStatement(insertDetail)) {
            for (ChangeEventRecord.PropertyChange change : record.changes) {
                ps.setString(1, record.id);
                ps.setString(2, change.path);
                ps.setString(3, change.oldValue);
                ps.setString(4, change.newValue);
                ps.addBatch();
            }
            ps.executeBatch();
        }

        String insertSource = "INSERT INTO source_ref(event_id, source, source_key) VALUES (?,?,?)";
        try (PreparedStatement ps = connection.prepareStatement(insertSource)) {
            for (ChangeEventRecord.SourceReference ref : record.sources) {
                ps.setString(1, record.id);
                ps.setString(2, ref.source.name());
                ps.setString(3, ref.sourceKey);
                ps.executeUpdate();
            }
        }
    }

    public boolean sourceRefExists(String source, String sourceKey) throws SQLException {
        String sql = "SELECT 1 FROM source_ref WHERE source = ? AND source_key = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, source);
            ps.setString(2, sourceKey);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public Optional<String> findEventIdBySourceRef(String source, String sourceKey) throws SQLException {
        String sql = "SELECT event_id FROM source_ref WHERE source = ? AND source_key = ? LIMIT 1";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, source);
            ps.setString(2, sourceKey);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(rs.getString("event_id"));
                }
            }
        }
        return Optional.empty();
    }

    /** Replace audit-derived property changes when the same audit entry is imported again. */
    public void refreshAuditEvent(String eventId, ChangeEventRecord audit) throws SQLException {
        Optional<ChangeEventRecord> existing = findById(eventId);
        if (existing.isEmpty()) {
            insertChange(audit);
            return;
        }
        String update = "UPDATE change_event SET operation = ?, user_name = ?, user_application = ?, user_host = ?, "
                + "user_tenant = ?, tenant = ?, occurred_at = ? WHERE id = ?";
        try (PreparedStatement ps = connection.prepareStatement(update)) {
            ps.setString(1, audit.operation != null ? audit.operation.name() : existing.get().operation.name());
            ps.setString(2, firstNonNull(audit.userName, existing.get().userName));
            ps.setString(3, firstNonNull(audit.userApplication, existing.get().userApplication));
            ps.setString(4, firstNonNull(audit.userHost, existing.get().userHost));
            ps.setString(5, firstNonNull(audit.userTenant, existing.get().userTenant));
            ps.setString(6, firstNonNull(audit.tenant, existing.get().tenant));
            ps.setString(7, audit.occurredAt != null ? audit.occurredAt.toString() : existing.get().occurredAt.toString());
            ps.setString(8, eventId);
            ps.executeUpdate();
        }
        try (PreparedStatement del = connection.prepareStatement("DELETE FROM change_detail WHERE event_id = ?")) {
            del.setString(1, eventId);
            del.executeUpdate();
        }
        String insertDetail = "INSERT INTO change_detail(event_id, path, old_value, new_value) VALUES (?,?,?,?)";
        try (PreparedStatement ps = connection.prepareStatement(insertDetail)) {
            for (ChangeEventRecord.PropertyChange change : audit.changes) {
                ps.setString(1, eventId);
                ps.setString(2, change.path);
                ps.setString(3, change.oldValue);
                ps.setString(4, change.newValue);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public Optional<String> findProvisionalMatchId(
            String objectType,
            Integer objectDbid,
            ChangeOperation operation,
            Instant occurredAt,
            int toleranceSeconds) throws SQLException {
        if (objectType == null || objectDbid == null || occurredAt == null) {
            return Optional.empty();
        }
        Instant from = occurredAt.minusSeconds(toleranceSeconds);
        Instant to = occurredAt.plusSeconds(toleranceSeconds);
        String sql = "SELECT id FROM change_event WHERE status = 'PROVISIONAL' AND object_type = ? "
                + "AND object_dbid = ? AND operation = ? AND occurred_at >= ? AND occurred_at <= ? "
                + "ORDER BY ABS(strftime('%s', occurred_at) - ?) ASC LIMIT 1";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, objectType);
            ps.setInt(2, objectDbid);
            ps.setString(3, operation.name());
            ps.setString(4, from.toString());
            ps.setString(5, to.toString());
            ps.setLong(6, occurredAt.getEpochSecond());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(rs.getString("id"));
                }
            }
        }
        return Optional.empty();
    }

    public void mergeAuditIntoEvent(String eventId, ChangeEventRecord audit) throws SQLException {
        Optional<ChangeEventRecord> existing = findById(eventId);
        if (existing.isEmpty()) {
            insertChange(audit);
            return;
        }
        String update = "UPDATE change_event SET status = ?, user_name = ?, user_application = ?, user_host = ?, "
                + "user_tenant = ?, tenant = ?, occurred_at = ? WHERE id = ?";
        try (PreparedStatement ps = connection.prepareStatement(update)) {
            ps.setString(1, ChangeStatus.CONFIRMED.name());
            ps.setString(2, firstNonNull(audit.userName, existing.get().userName));
            ps.setString(3, firstNonNull(audit.userApplication, existing.get().userApplication));
            ps.setString(4, firstNonNull(audit.userHost, existing.get().userHost));
            ps.setString(5, firstNonNull(audit.userTenant, existing.get().userTenant));
            ps.setString(6, firstNonNull(audit.tenant, existing.get().tenant));
            ps.setString(7, audit.occurredAt != null ? audit.occurredAt.toString() : existing.get().occurredAt.toString());
            ps.setString(8, eventId);
            ps.executeUpdate();
        }
        mergeDetails(eventId, existing.get().changes, audit.changes);
        for (ChangeEventRecord.SourceReference ref : audit.sources) {
            String insertSource = "INSERT OR IGNORE INTO source_ref(event_id, source, source_key) VALUES (?,?,?)";
            try (PreparedStatement ps = connection.prepareStatement(insertSource)) {
                ps.setString(1, eventId);
                ps.setString(2, ref.source.name());
                ps.setString(3, ref.sourceKey);
                ps.executeUpdate();
            }
        }
    }

    private void mergeDetails(
            String eventId,
            List<ChangeEventRecord.PropertyChange> existing,
            List<ChangeEventRecord.PropertyChange> fromAudit) throws SQLException {
        java.util.Map<String, ChangeEventRecord.PropertyChange> byPath = new java.util.HashMap<>();
        for (ChangeEventRecord.PropertyChange c : existing) {
            byPath.put(c.path, c);
        }
        for (ChangeEventRecord.PropertyChange audit : fromAudit) {
            ChangeEventRecord.PropertyChange prior = byPath.get(audit.path);
            if (prior == null) {
                insertDetail(eventId, audit);
                continue;
            }
            String oldVal = firstNonNull(audit.oldValue, prior.oldValue);
            String newVal = firstNonNull(audit.newValue, prior.newValue);
            updateDetail(eventId, audit.path, oldVal, newVal);
        }
    }

    private void insertDetail(String eventId, ChangeEventRecord.PropertyChange change) throws SQLException {
        String sql = "INSERT INTO change_detail(event_id, path, old_value, new_value) VALUES (?,?,?,?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, eventId);
            ps.setString(2, change.path);
            ps.setString(3, change.oldValue);
            ps.setString(4, change.newValue);
            ps.executeUpdate();
        }
    }

    private void updateDetail(String eventId, String path, String oldVal, String newVal) throws SQLException {
        String sql = "UPDATE change_detail SET old_value = ?, new_value = ? WHERE event_id = ? AND path = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, oldVal);
            ps.setString(2, newVal);
            ps.setString(3, eventId);
            ps.setString(4, path);
            ps.executeUpdate();
        }
    }

    public boolean auditFileAlreadyImported(String sha256) throws SQLException {
        String sql = "SELECT 1 FROM audit_import_file WHERE sha256 = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, sha256);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public void recordAuditFile(String fileName, String sha256, int eventsImported, String status)
            throws SQLException {
        String sql = "INSERT OR REPLACE INTO audit_import_file(sha256, file_name, imported_at, status, "
                + "events_imported) VALUES (?,?,?,?,?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, sha256);
            ps.setString(2, fileName);
            ps.setString(3, Instant.now().toString());
            ps.setString(4, status);
            ps.setInt(5, eventsImported);
            ps.executeUpdate();
        }
    }

    public void setLastBackfill(String source, Instant when) throws SQLException {
        String sql = "UPDATE ingest_state SET last_backfill_at = ? WHERE source = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, when.toString());
            ps.setString(2, source);
            ps.executeUpdate();
        }
    }

    private static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    public List<ObjectKey> listKnownObjectKeys() throws SQLException {
        String sql = "SELECT DISTINCT object_type, object_dbid FROM change_event WHERE object_dbid IS NOT NULL "
                + "UNION SELECT object_type, object_dbid FROM object_snapshot";
        List<ObjectKey> keys = new ArrayList<>();
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                ObjectKey k = new ObjectKey();
                k.objectType = rs.getString("object_type");
                k.objectDbid = rs.getInt("object_dbid");
                keys.add(k);
            }
        }
        return keys;
    }

    public static final class ObjectKey {
        public String objectType;
        public int objectDbid;
    }

    public SearchResult search(ChangeSearchQuery query) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT id, occurred_at, operation, object_type, object_dbid, object_name, "
                        + "tenant, user_name, user_application, status FROM change_event WHERE 1=1");
        List<Object> params = new ArrayList<>();

        appendFilter(sql, params, "occurred_at >= ?", query.from);
        appendFilter(sql, params, "occurred_at <= ?", query.to);
        appendFilter(sql, params, "object_type = ?", query.objectType);
        appendFilter(sql, params, "tenant = ?", query.tenant);
        appendFilter(sql, params, "LOWER(object_name) LIKE ?", like(query.objectName));
        appendFilter(sql, params, "LOWER(user_name) LIKE ?", like(query.user));
        appendFilter(sql, params, "LOWER(user_application) LIKE ?", like(query.application));
        appendFilter(sql, params, "operation = ?", query.operation);
        appendFilter(sql, params, "status = ?", query.status);
        if (query.freeText != null && !query.freeText.isEmpty()) {
            sql.append(" AND (LOWER(object_name) LIKE ? OR LOWER(object_type) LIKE ? OR LOWER(user_name) LIKE ?)");
            String pattern = like(query.freeText);
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        if (query.cursor != null) {
            sql.append(" AND (occurred_at < ? OR (occurred_at = ? AND id < ?))");
            params.add(query.cursorOccurredAt);
            params.add(query.cursorOccurredAt);
            params.add(query.cursorId);
        }

        sql.append(" ORDER BY occurred_at DESC, id DESC LIMIT ?");
        params.add(query.limit + 1);

        List<ChangeSummary> rows = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql.toString())) {
            bindParams(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ChangeSummary summary = new ChangeSummary();
                    summary.id = rs.getString("id");
                    summary.occurredAt = Instant.parse(rs.getString("occurred_at"));
                    summary.operation = rs.getString("operation");
                    summary.objectType = rs.getString("object_type");
                    summary.objectDbid = rs.getInt("object_dbid");
                    summary.objectName = rs.getString("object_name");
                    summary.tenant = rs.getString("tenant");
                    summary.userName = rs.getString("user_name");
                    summary.userApplication = rs.getString("user_application");
                    summary.status = rs.getString("status");
                    rows.add(summary);
                }
            }
        }

        String nextCursor = null;
        if (rows.size() > query.limit) {
            ChangeSummary last = rows.remove(rows.size() - 1);
            nextCursor = last.occurredAt.toString() + "|" + last.id;
        }

        return new SearchResult(rows, nextCursor);
    }

    public Optional<ChangeEventRecord> findById(String id) throws SQLException {
        String sql = "SELECT * FROM change_event WHERE id = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                ChangeEventRecord record = mapEvent(rs);
                record.changes = loadDetails(id);
                record.sources = loadSources(id);
                return Optional.of(record);
            }
        }
    }

    public StatusSnapshot status() throws SQLException {
        StatusSnapshot snap = new StatusSnapshot();
        String sql = "SELECT source, connection_state, last_event_at, last_disconnect_at, last_backfill_at, detail "
                + "FROM ingest_state";
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                SourceStatus src = new SourceStatus();
                src.source = rs.getString("source");
                src.connectionState = rs.getString("connection_state");
                String lastEvent = rs.getString("last_event_at");
                if (lastEvent != null) {
                    src.lastEventAt = Instant.parse(lastEvent);
                }
                String disconnect = rs.getString("last_disconnect_at");
                if (disconnect != null) {
                    src.lastDisconnectAt = Instant.parse(disconnect);
                }
                String backfill = rs.getString("last_backfill_at");
                if (backfill != null) {
                    src.lastBackfillAt = Instant.parse(backfill);
                }
                src.detail = rs.getString("detail");
                snap.sources.add(src);
            }
        }
        return snap;
    }

    public void updateIngestState(String source, String connectionState, Instant lastEvent, String detail)
            throws SQLException {
        String sql = "UPDATE ingest_state SET connection_state = ?, last_event_at = COALESCE(?, last_event_at), "
                + "detail = COALESCE(?, detail) WHERE source = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, connectionState);
            ps.setString(2, lastEvent != null ? lastEvent.toString() : null);
            ps.setString(3, detail);
            ps.setString(4, source);
            ps.executeUpdate();
        }
    }

    public void markDisconnect(String source, Instant when) throws SQLException {
        String sql = "UPDATE ingest_state SET connection_state = 'DISCONNECTED', last_disconnect_at = ? "
                + "WHERE source = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, when.toString());
            ps.setString(2, source);
            ps.executeUpdate();
        }
    }

    public void saveObjectSnapshot(
            String objectType,
            int objectDbid,
            Integer tenantDbid,
            String objectName,
            String snapshotJson) throws SQLException {
        String sql = "INSERT INTO object_snapshot(object_type, object_dbid, tenant_dbid, object_name, snapshot_json, "
                + "updated_at) VALUES (?,?,?,?,?,?) ON CONFLICT(object_type, object_dbid) DO UPDATE SET "
                + "tenant_dbid = excluded.tenant_dbid, object_name = excluded.object_name, "
                + "snapshot_json = excluded.snapshot_json, updated_at = excluded.updated_at";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, objectType);
            ps.setInt(2, objectDbid);
            setInteger(ps, 3, tenantDbid);
            ps.setString(4, objectName);
            ps.setString(5, snapshotJson);
            ps.setString(6, Instant.now().toString());
            ps.executeUpdate();
        }
    }

    public Optional<String> loadObjectSnapshot(String objectType, int objectDbid) throws SQLException {
        String sql = "SELECT snapshot_json FROM object_snapshot WHERE object_type = ? AND object_dbid = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, objectType);
            ps.setInt(2, objectDbid);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.ofNullable(rs.getString(1));
                }
            }
        }
        return Optional.empty();
    }

    private List<ChangeEventRecord.PropertyChange> loadDetails(String eventId) throws SQLException {
        List<ChangeEventRecord.PropertyChange> list = new ArrayList<>();
        String sql = "SELECT path, old_value, new_value FROM change_detail WHERE event_id = ? ORDER BY id";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new ChangeEventRecord.PropertyChange(
                            rs.getString("path"),
                            rs.getString("old_value"),
                            rs.getString("new_value")));
                }
            }
        }
        return list;
    }

    private List<ChangeEventRecord.SourceReference> loadSources(String eventId) throws SQLException {
        List<ChangeEventRecord.SourceReference> list = new ArrayList<>();
        String sql = "SELECT source, source_key FROM source_ref WHERE event_id = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ChangeEventRecord.SourceReference ref = new ChangeEventRecord.SourceReference();
                    ref.source = ChangeSource.valueOf(rs.getString("source"));
                    ref.sourceKey = rs.getString("source_key");
                    list.add(ref);
                }
            }
        }
        return list;
    }

    private ChangeEventRecord mapEvent(ResultSet rs) throws SQLException {
        ChangeEventRecord record = new ChangeEventRecord();
        record.id = rs.getString("id");
        record.occurredAt = Instant.parse(rs.getString("occurred_at"));
        record.operation = ChangeOperation.valueOf(rs.getString("operation"));
        record.objectType = rs.getString("object_type");
        record.objectDbid = rs.getInt("object_dbid");
        record.objectName = rs.getString("object_name");
        record.tenant = rs.getString("tenant");
        record.tenantDbid = rs.getInt("tenant_dbid");
        if (rs.wasNull()) {
            record.tenantDbid = null;
        }
        record.userName = rs.getString("user_name");
        record.userApplication = rs.getString("user_application");
        record.userHost = rs.getString("user_host");
        record.userTenant = rs.getString("user_tenant");
        record.status = ChangeStatus.valueOf(rs.getString("status"));
        record.ingestedAt = Instant.parse(rs.getString("ingested_at"));
        return record;
    }

    private static void setInteger(PreparedStatement ps, int index, Integer value) throws SQLException {
        if (value == null) {
            ps.setNull(index, java.sql.Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static void appendFilter(StringBuilder sql, List<Object> params, String clause, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof String && ((String) value).isEmpty()) {
            return;
        }
        sql.append(" AND ").append(clause);
        params.add(value);
    }

    private static String like(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        return "%" + value.toLowerCase(Locale.ROOT) + "%";
    }

    private static void bindParams(PreparedStatement ps, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            Object p = params.get(i);
            if (p instanceof Integer) {
                ps.setInt(i + 1, (Integer) p);
            } else {
                ps.setString(i + 1, String.valueOf(p));
            }
        }
    }

    @Override
    public void close() throws SQLException {
        connection.close();
    }

    public static final class ChangeSearchQuery {
        public String from;
        public String to;
        public String objectType;
        public String tenant;
        public String objectName;
        public String user;
        public String application;
        public String operation;
        public String status;
        public String freeText;
        public String cursor;
        public String cursorOccurredAt;
        public String cursorId;
        public int limit = 50;
    }

    public static final class ChangeSummary {
        public String id;
        public Instant occurredAt;
        public String operation;
        public String objectType;
        public int objectDbid;
        public String objectName;
        public String tenant;
        public String userName;
        public String userApplication;
        public String status;
    }

    public static final class SearchResult {
        public final List<ChangeSummary> items;
        public final String nextCursor;

        public SearchResult(List<ChangeSummary> items, String nextCursor) {
            this.items = items;
            this.nextCursor = nextCursor;
        }
    }

    public static final class StatusSnapshot {
        public List<SourceStatus> sources = new ArrayList<>();
        public boolean sdkDisconnected;
        public String environment;
        public String databasePath;
        public String configServerEndpoint;
    }

    public static final class SourceStatus {
        public String source;
        public String connectionState;
        public Instant lastEventAt;
        public Instant lastDisconnectAt;
        public Instant lastBackfillAt;
        public String detail;
    }
}