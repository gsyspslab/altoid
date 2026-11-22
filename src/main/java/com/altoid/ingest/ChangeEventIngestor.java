package com.altoid.ingest;

import com.altoid.model.ChangeEventRecord;
import com.altoid.model.ChangeSource;
import com.altoid.store.ChangeStore;
import com.altoid.web.ActivityLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;

public final class ChangeEventIngestor {
    private static final Logger LOG = LoggerFactory.getLogger(ChangeEventIngestor.class);

    private final ChangeStore store;
    private final ValueMasker masker;
    private final Reconciler reconciler;

    public ChangeEventIngestor(ChangeStore store, ValueMasker masker, Reconciler reconciler) {
        this.store = store;
        this.masker = masker;
        this.reconciler = reconciler;
    }

    public boolean ingest(ChangeEventRecord record) {
        masker.maskInPlace(record);
        IngestAction action = reconciler.plan(record);
        if (action.type == IngestAction.Type.SKIP) {
            LOG.debug("Duplicate source key, skipping ingest");
            return false;
        }
        try {
            if (action.type == IngestAction.Type.INSERT) {
                store.insertChange(action.record);
            } else if (action.type == IngestAction.Type.REFRESH) {
                store.refreshAuditEvent(action.mergeIntoEventId, action.record);
            } else {
                store.mergeAuditIntoEvent(action.mergeIntoEventId, action.record);
            }
            updateIngestState(action.record);
            logIngest(action);
            return true;
        } catch (Exception e) {
            LOG.error("Failed to persist change {}", record.id, e);
            return false;
        }
    }

    private void updateIngestState(ChangeEventRecord record) throws Exception {
        if (record.sources.stream().anyMatch(s -> s.source == ChangeSource.SDK)) {
            store.updateIngestState("SDK", "CONNECTED", record.occurredAt, null);
        }
        if (record.sources.stream().anyMatch(s -> s.source == ChangeSource.AUDIT_XML)) {
            store.updateIngestState("AUDIT_XML", "IDLE", record.occurredAt, null);
        }
    }

    private void logIngest(IngestAction action) {
        ChangeEventRecord record = action.record;
        if (record == null) {
            return;
        }
        boolean fromSdk = record.sources.stream().anyMatch(s -> s.source == ChangeSource.SDK);
        boolean fromAudit = record.sources.stream().anyMatch(s -> s.source == ChangeSource.AUDIT_XML);
        String name = record.objectName != null ? record.objectName : "#" + record.objectDbid;
        String verb;
        if (action.type == IngestAction.Type.REFRESH) {
            verb = "Refreshed audit entry";
        } else if (action.type == IngestAction.Type.MERGE) {
            verb = "Matched audit to provisional change";
        } else if (fromSdk) {
            verb = "SDK event received";
        } else if (fromAudit) {
            if (action.type == IngestAction.Type.INSERT) {
                return;
            }
            verb = "Audit entry ingested";
        } else {
            verb = "Change ingested";
        }
        ActivityLog.get().append(
                "info",
                verb + ": " + record.operation + " " + name + " (" + formatType(record.objectType) + ")");
    }

    private static String formatType(String objectType) {
        if (objectType == null || objectType.isEmpty()) {
            return "unknown";
        }
        return objectType.replaceFirst("^CFG", "").replaceFirst("^Cfg", "");
    }
}