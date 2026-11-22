package com.altoid.ingest.audit;

import com.altoid.model.ChangeEventRecord;
import com.altoid.model.ChangeSource;
import com.altoid.model.ChangeStatus;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AuditXmlNormalizer {
    private static final Pattern BRACKET_TIME = Pattern.compile(
            "\\[(\\d{2})/(\\d{2})/(\\d{2})\\s+(\\d{2}):(\\d{2}):(\\d{2})\\]");

    private final ZoneId zoneId;

    public AuditXmlNormalizer(String csTimeZone) {
        this.zoneId = ZoneId.of(csTimeZone != null && !csTimeZone.isEmpty() ? csTimeZone : "UTC");
    }

    public ChangeEventRecord toChangeEvent(AuditEntryDto entry) {
        ChangeEventRecord record = new ChangeEventRecord();
        record.id = UUID.randomUUID().toString();
        record.ingestedAt = Instant.now();
        record.occurredAt = parseTime(entry.operationTime);
        record.operation = AuditOperationResolver.resolve(entry);
        record.objectType = normalizeObjectType(entry.objectType);
        record.objectDbid = entry.objectDbid;
        record.objectName = entry.objectName;
        record.tenant = entry.tenant;
        record.userName = entry.userName;
        record.userApplication = entry.application;
        record.userHost = entry.host;
        record.userTenant = entry.userTenant;
        record.status = ChangeStatus.AUDIT_ONLY;
        record.changes = buildChanges(entry);
        ChangeEventRecord.SourceReference ref = new ChangeEventRecord.SourceReference();
        ref.source = ChangeSource.AUDIT_XML;
        ref.sourceKey = entry.id != null ? entry.id : UUID.randomUUID().toString();
        record.sources.add(ref);
        return record;
    }

    private List<ChangeEventRecord.PropertyChange> buildChanges(AuditEntryDto entry) {
        List<ChangeEventRecord.PropertyChange> all = new ArrayList<>();
        for (AuditEntryDto.HistoryRecord hr : entry.history) {
            if (hr.formerElement != null || hr.actionElement != null) {
                List<ChangeEventRecord.PropertyChange> hrChanges = new ArrayList<>();
                for (AuditOptionsDiff.Diff d : AuditOptionsDiff.diffOptions(
                        hr.formerElement, hr.actionElement)) {
                    hrChanges.add(new ChangeEventRecord.PropertyChange(d.path, d.oldValue, d.newValue));
                }
                if (hrChanges.isEmpty()) {
                    for (AuditOptionsDiff.Diff d : AuditObjectDiff.diffObjects(
                            hr.formerElement, hr.actionElement)) {
                        hrChanges.add(new ChangeEventRecord.PropertyChange(d.path, d.oldValue, d.newValue));
                    }
                }
                all.addAll(hrChanges);
            } else {
                all.addAll(AuditUpdateXmlFlattener.fromHistory(hr.formerValue, hr.action));
            }
        }
        return all;
    }

    private Instant parseTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return Instant.now();
        }
        Matcher m = BRACKET_TIME.matcher(raw.trim());
        if (m.find()) {
            int mm = Integer.parseInt(m.group(1));
            int dd = Integer.parseInt(m.group(2));
            int yy = Integer.parseInt(m.group(3));
            int year = yy >= 70 ? 1900 + yy : 2000 + yy;
            LocalDateTime ldt = LocalDateTime.of(
                    year, mm, dd,
                    Integer.parseInt(m.group(4)),
                    Integer.parseInt(m.group(5)),
                    Integer.parseInt(m.group(6)));
            return ldt.atZone(zoneId).toInstant();
        }
        try {
            return Instant.parse(raw.trim());
        } catch (DateTimeParseException e) {
            return Instant.now();
        }
    }

    private static String normalizeObjectType(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String t = raw.trim();
        if (!t.startsWith("CFG") && !t.startsWith("Cfg")) {
            return "CFG" + t;
        }
        return t;
    }
}