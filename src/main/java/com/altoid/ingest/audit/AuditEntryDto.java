package com.altoid.ingest.audit;

import java.util.ArrayList;
import java.util.List;

public final class AuditEntryDto {
    public String id;
    public String operationType;
    public String operationTime;
    public String objectType;
    public Integer objectDbid;
    public String objectName;
    public String userName;
    public String host;
    public String application;
    public String userTenant;
    public String tenant;
    public List<HistoryRecord> history = new ArrayList<>();

    public static final class HistoryRecord {
        public String recordId;
        public String formerValue;
        public String action;
        public org.w3c.dom.Element formerElement;
        public org.w3c.dom.Element actionElement;
    }
}