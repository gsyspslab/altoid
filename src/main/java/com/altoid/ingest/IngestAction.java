package com.altoid.ingest;

import com.altoid.model.ChangeEventRecord;

public final class IngestAction {
    public enum Type {
        INSERT,
        MERGE,
        REFRESH,
        SKIP
    }

    public final Type type;
    public final ChangeEventRecord record;
    public final String mergeIntoEventId;

    private IngestAction(Type type, ChangeEventRecord record, String mergeIntoEventId) {
        this.type = type;
        this.record = record;
        this.mergeIntoEventId = mergeIntoEventId;
    }

    public static IngestAction skip() {
        return new IngestAction(Type.SKIP, null, null);
    }

    public static IngestAction insert(ChangeEventRecord record) {
        return new IngestAction(Type.INSERT, record, null);
    }

    public static IngestAction merge(String existingEventId, ChangeEventRecord auditRecord) {
        return new IngestAction(Type.MERGE, auditRecord, existingEventId);
    }

    public static IngestAction refresh(String existingEventId, ChangeEventRecord auditRecord) {
        return new IngestAction(Type.REFRESH, auditRecord, existingEventId);
    }
}