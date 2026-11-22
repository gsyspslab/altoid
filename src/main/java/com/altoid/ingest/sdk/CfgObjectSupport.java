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
        String personLike = personLikeDisplayName(cfg);
        if (personLike != null) {
            return personLike;
        }
        if (CfgChangeFlattener.isDeltaObject(cfg)) {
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
        } catch (RuntimeException ignored) {
            // Genesys throws ConfigRuntimeException when a property is not in the delta schema
        }
        if (cfg instanceof ICfgObject) {
            try {
                Object prop = ((ICfgObject) cfg).getProperty("name");
                if (prop != null) {
                    return String.valueOf(prop);
                }
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }

    /** Person / agent objects expose userName or first+last, not {@code name}. */
    private static String personLikeDisplayName(Object cfg) {
        String user = invokeGetterString(cfg, "getUserName");
        if (user != null) {
            return user;
        }
        String first = invokeGetterString(cfg, "getFirstName");
        String last = invokeGetterString(cfg, "getLastName");
        if (first == null && last == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (first != null) {
            sb.append(first);
        }
        if (last != null) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(last);
        }
        String combined = sb.toString().trim();
        return combined.isEmpty() ? null : combined;
    }

    private static String invokeGetterString(Object cfg, String getter) {
        try {
            Method m = cfg.getClass().getMethod(getter);
            Object v = m.invoke(cfg);
            if (v == null) {
                return null;
            }
            String s = String.valueOf(v).trim();
            return s.isEmpty() ? null : s;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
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