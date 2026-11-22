package com.altoid.ingest;

import com.altoid.config.MonitorConfig;
import com.altoid.model.ChangeEventRecord;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class ValueMasker {
    private final List<Pattern> patterns;

    public ValueMasker(MonitorConfig.MaskingConfig config) {
        patterns = new ArrayList<>();
        for (String p : config.keyPatterns) {
            patterns.add(Pattern.compile(".*" + Pattern.quote(p) + ".*", Pattern.CASE_INSENSITIVE));
        }
    }

    public void maskInPlace(ChangeEventRecord record) {
        for (ChangeEventRecord.PropertyChange change : record.changes) {
            change.oldValue = maskIfNeeded(change.path, change.oldValue);
            change.newValue = maskIfNeeded(change.path, change.newValue);
        }
    }

    public String maskIfNeeded(String path, String value) {
        if (value == null || path == null) {
            return value;
        }
        String combined = path.toLowerCase(Locale.ROOT).replace('/', '.');
        for (Pattern pattern : patterns) {
            if (pattern.matcher(combined).matches()) {
                return value.isEmpty() ? "" : "***";
            }
        }
        return value;
    }
}