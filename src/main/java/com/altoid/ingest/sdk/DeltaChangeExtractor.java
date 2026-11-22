package com.altoid.ingest.sdk;

import com.altoid.model.ChangeEventRecord;
import com.altoid.model.ChangeOperation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class DeltaChangeExtractor {
    private DeltaChangeExtractor() {}

    public static List<ChangeEventRecord.PropertyChange> buildPropertyChanges(
            ChangeOperation operation,
            Object payload,
            Map<String, String> priorProperties,
            ObjectNameResolver resolver) {
        List<ChangeEventRecord.PropertyChange> changes = new ArrayList<>();

        if (operation == ChangeOperation.DELETE) {
            if (payload != null) {
                changes.add(new ChangeEventRecord.PropertyChange(
                        "object",
                        displayName(priorProperties, payload),
                        null));
            }
            return changes;
        }

        Map<String, String> deltaFields;
        if (CfgChangeFlattener.isDeltaObject(payload)) {
            deltaFields = CfgChangeFlattener.extractDeltaChanges(payload);
        } else {
            deltaFields = CfgChangeFlattener.extractSnapshot(payload);
        }

        if (deltaFields.isEmpty() && payload != null && operation != ChangeOperation.CREATE) {
            return changes;
        }

        Map<String, String> sorted = new TreeMap<>(deltaFields);
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            String path = e.getKey();
            if (isNoisePath(path)) {
                continue;
            }
            String newRaw = e.getValue();
            String oldRaw = priorProperties != null ? priorProperties.get(path) : null;
            if (isSpuriousFolderChange(path, oldRaw, newRaw)) {
                continue;
            }

            if (operation == ChangeOperation.CREATE) {
                if (newRaw == null || newRaw.isEmpty()) {
                    continue;
                }
                changes.add(new ChangeEventRecord.PropertyChange(
                        path,
                        null,
                        resolver.formatPropertyValue(path, displayNew(newRaw))));
                continue;
            }

            String oldDisp = displayPrevious(oldRaw, resolver, path);
            String newDisp = formatNew(newRaw, resolver, path);

            if (Objects.equals(oldDisp, newDisp)) {
                continue;
            }

            changes.add(new ChangeEventRecord.PropertyChange(path, oldDisp, newDisp));
        }

        if (changes.isEmpty() && operation == ChangeOperation.UPDATE) {
            String name = CfgObjectSupport.extractName(payload);
            if (name != null) {
                String oldName = priorProperties != null ? priorProperties.get("name") : null;
                if (!Objects.equals(oldName, name)) {
                    changes.add(new ChangeEventRecord.PropertyChange(
                            "name",
                            resolver.formatPropertyValue("name", oldName),
                            name));
                }
            }
        }
        return changes;
    }

    private static String displayPrevious(String oldRaw, ObjectNameResolver resolver, String path) {
        if (oldRaw == null || oldRaw.isEmpty()) {
            return null;
        }
        return resolver.formatPropertyValue(path, oldRaw);
    }

    private static String formatNew(String newRaw, ObjectNameResolver resolver, String path) {
        if (newRaw == null || newRaw.isEmpty()) {
            return "(removed)";
        }
        return resolver.formatPropertyValue(path, displayNew(newRaw));
    }

    private static String displayNew(String newRaw) {
        return newRaw;
    }

    private static String displayName(Map<String, String> prior, Object payload) {
        if (prior != null && prior.get("name") != null) {
            return prior.get("name");
        }
        return CfgObjectSupport.extractName(payload);
    }

    private static boolean isNoisePath(String path) {
        if (path == null) {
            return true;
        }
        String p = path.toLowerCase();
        return p.contains("rawobject")
                || p.equals("class")
                || p.contains("configurationservice")
                || p.endsWith("dbid") && path.equals("dbid");
    }

    /** Drop folderId flips between {@code 0} and a real DBID on non-folder updates. */
    static boolean isSpuriousFolderChange(String path, String oldRaw, String newRaw) {
        if (path == null) {
            return false;
        }
        String p = path.toLowerCase();
        if (!p.equals("folderid") && !p.equals("folder")) {
            return false;
        }
        boolean oldZero = isZeroish(oldRaw);
        boolean newZero = isZeroish(newRaw);
        return oldZero != newZero;
    }

    private static boolean isZeroish(String raw) {
        if (raw == null || raw.isEmpty()) {
            return true;
        }
        if ("0".equals(raw.trim())) {
            return true;
        }
        return "#0".equals(raw.trim());
    }
}