package com.altoid.ingest.sdk;

import com.genesyslab.platform.applicationblocks.com.ICfgObject;
import com.genesyslab.platform.applicationblocks.com.objects.CfgObjectID;

import java.lang.reflect.Method;
import java.util.Map;

public final class CfgObjectSupport {
    private CfgObjectSupport() {}

    public static String extractName(Object cfg) {
        if (cfg == null) {
            return null;
        }
        try {
            Method getName = cfg.getClass().getMethod("getName");
            Object name = getName.invoke(cfg);
            if (name != null) {
                String s = String.valueOf(name).trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        } catch (ReflectiveOperationException ignored) {
            // many structure types have no name
        }
        if (cfg instanceof ICfgObject) {
            Object prop = ((ICfgObject) cfg).getProperty("name");
            if (prop != null) {
                return String.valueOf(prop);
            }
        }
        return null;
    }

    public static Map<String, String> snapshotProperties(Object cfg) {
        if (CfgChangeFlattener.isDeltaObject(cfg)) {
            return CfgChangeFlattener.extractDeltaChanges(cfg);
        }
        return CfgChangeFlattener.extractSnapshot(cfg);
    }

    public static String rawString(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof CfgObjectID) {
            CfgObjectID id = (CfgObjectID) value;
            Integer dbid = id.getDBID();
            String type = id.getType() != null ? String.valueOf(id.getType()) : "?";
            return type + ":" + (dbid != null ? dbid : "?");
        }
        return String.valueOf(value);
    }

    private static String decapitalize(String name) {
        if (name.isEmpty()) {
            return name;
        }
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }
}