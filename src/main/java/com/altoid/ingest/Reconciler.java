package com.altoid.ingest;

import com.altoid.config.MonitorConfig;
import com.altoid.model.ChangeEventRecord;
import com.altoid.model.ChangeSource;
import com.altoid.model.ChangeStatus;
import com.altoid.store.ChangeStore;

import java.util.Optional;

public final class Reconciler {
    private final ChangeStore store;
    private final MonitorConfig.ReconcileConfig config;

    public Reconciler(ChangeStore store, MonitorConfig.ReconcileConfig config) {
        this.store = store;
        this.config = config;
    }

    public IngestAction plan(ChangeEventRecord record) {
        try {
            boolean fromAudit = record.sources.stream().anyMatch(s -> s.source == ChangeSource.AUDIT_XML);
            if (fromAudit) {
                for (ChangeEventRecord.SourceReference ref : record.sources) {
                    if (ref.source != ChangeSource.AUDIT_XML) {
                        continue;
                    }
                    java.util.Optional<String> existingId = store.findEventIdBySourceRef(
                            ref.source.name(), ref.sourceKey);
                    if (existingId.isPresent()) {
                        return IngestAction.refresh(existingId.get(), record);
                    }
                }
            } else {
                for (ChangeEventRecord.SourceReference ref : record.sources) {
                    if (store.sourceRefExists(ref.source.name(), ref.sourceKey)) {
                        return IngestAction.skip();
                    }
                }
            }
            if (fromAudit) {
                Optional<String> matchId = store.findProvisionalMatchId(
                        record.objectType,
                        record.objectDbid,
                        record.operation,
                        record.occurredAt,
                        config.matchToleranceSeconds);
                if (matchId.isPresent()) {
                    return IngestAction.merge(matchId.get(), record);
                }
                record.status = ChangeStatus.AUDIT_ONLY;
                return IngestAction.insert(record);
            }

            record.status = ChangeStatus.PROVISIONAL;
            return IngestAction.insert(record);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException("Reconciler store access failed", e);
        }
    }
}