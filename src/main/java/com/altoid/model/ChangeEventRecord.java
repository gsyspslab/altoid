package com.altoid.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class ChangeEventRecord {
    public String id;
    public Instant occurredAt;
    public ChangeOperation operation;
    public String objectType;
    public Integer objectDbid;
    public String objectName;
    public String tenant;
    public Integer tenantDbid;
    public String userName;
    public String userApplication;
    public String userHost;
    public String userTenant;
    public ChangeStatus status;
    public Instant ingestedAt;
    public List<PropertyChange> changes = new ArrayList<>();
    public List<SourceReference> sources = new ArrayList<>();

    public static ChangeEventRecord provisionalSdk(
            ChangeOperation operation,
            String objectType,
            int objectDbid,
            String objectName,
            List<PropertyChange> changes) {
        ChangeEventRecord r = new ChangeEventRecord();
        r.id = UUID.randomUUID().toString();
        Instant now = Instant.now();
        r.occurredAt = now;
        r.ingestedAt = now;
        r.operation = operation;
        r.objectType = objectType;
        r.objectDbid = objectDbid;
        r.objectName = objectName;
        r.status = ChangeStatus.PROVISIONAL;
        r.changes = changes;
        SourceReference ref = new SourceReference();
        ref.source = ChangeSource.SDK;
        ref.sourceKey = objectType + ":" + objectDbid + ":" + now.toEpochMilli();
        r.sources.add(ref);
        return r;
    }

    public static final class PropertyChange {
        public String path;
        public String oldValue;
        public String newValue;

        public PropertyChange(String path, String oldValue, String newValue) {
            this.path = path;
            this.oldValue = oldValue;
            this.newValue = newValue;
        }
    }

    public static final class SourceReference {
        public ChangeSource source;
        public String sourceKey;
    }
}