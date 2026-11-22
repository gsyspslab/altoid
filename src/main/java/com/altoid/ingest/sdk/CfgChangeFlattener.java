package com.altoid.ingest.sdk;

import com.genesyslab.platform.applicationblocks.com.CfgBase;
import com.genesyslab.platform.applicationblocks.com.CfgDelta;
import com.genesyslab.platform.applicationblocks.com.CfgObject;
import com.genesyslab.platform.applicationblocks.com.ICfgDelta;
import com.genesyslab.platform.applicationblocks.com.objects.CfgObjectID;
import com.genesyslab.platform.commons.collections.KeyValueCollection;
import com.genesyslab.platform.commons.collections.KeyValuePair;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Extracts only user-meaningful property changes from COM deltas and snapshots.
 * KeyValueCollection deltas are expanded to {@code option.<name>} style paths.
 */
public final class CfgChangeFlattener {
    private static final Set<String> SKIP_GETTERS = new HashSet<>(Set.of(
            "getClass",
            "getConfigurationService",
            "getEndpoint",
            "getParent",
            "getRawObjectData",
            "getMetaData",
            "getData",
            "isSaved",
            "getLogger",
            "lockObject",
            "hashCode",
            "toXml",
            "getObjectType",
            "getObjectDbid",
            "getDBID"
    ));

    private CfgChangeFlattener() {}

    /** Fields changed on this event (from a delta notification). */
    public static Map<String, String> extractDeltaChanges(Object delta) {
        if (delta == null) {
            return Collections.emptyMap();
        }
        Map<String, String> map = new HashMap<>();
        boolean deltaObject = isDeltaObject(delta);
        for (Method method : delta.getClass().getMethods()) {
            String getter = method.getName();
            if (!getter.startsWith("get") || SKIP_GETTERS.contains(getter) || method.getParameterCount() > 0) {
                continue;
            }
            if (getter.startsWith("retrieve")) {
                continue;
            }
            boolean slice = getter.contains("Added")
                    || getter.contains("Deleted")
                    || getter.contains("Changed");
            if (deltaObject && !slice && isFrameworkDeclaredGetter(method)) {
                continue;
            }
            if (deltaObject && "getName".equals(getter)) {
                continue;
            }
            Object value;
            try {
                value = method.invoke(delta);
            } catch (ReflectiveOperationException ex) {
                continue;
            } catch (RuntimeException ex) {
                // ConfigRuntimeException: property not present on this delta class
                continue;
            }
            if (value == null) {
                continue;
            }
            if (value instanceof KeyValueCollection) {
                if (deltaObject && !slice) {
                    continue;
                }
                handleKvDeltaGetter(getter, (KeyValueCollection) value, map);
                continue;
            }
            if (value instanceof Collection) {
                if (deltaObject && !slice) {
                    continue;
                }
                String path = decapitalize(getter.substring(3));
                if (isDbidCollection(getter)) {
                    map.put(simplifyPath(path), formatDbidCollection((Collection<?>) value));
                }
                continue;
            }
            if (deltaObject && !slice && isFrameworkDeclaredGetter(method)) {
                continue;
            }
            String path = simplifyPath(decapitalize(getter.substring(3)));
            if (shouldSkipPath(path) || isSpuriousDeltaScalar(path, value)) {
                continue;
            }
            map.put(path, CfgObjectSupport.rawString(value));
        }
        return map;
    }

  private static boolean isFrameworkDeclaredGetter(Method method) {
        Class<?> declaring = method.getDeclaringClass();
        return declaring == CfgObject.class
                || declaring == CfgDelta.class
                || declaring == CfgBase.class
                || declaring.getName().endsWith(".CfgObject")
                || declaring.getName().endsWith(".CfgDelta")
                || declaring.getName().endsWith(".CfgBase");
    }

    /** Genesys often leaves {@code folderId=0} on sparse update deltas when the folder did not change. */
    private static boolean isSpuriousDeltaScalar(String path, Object value) {
        if (path == null) {
            return false;
        }
        String p = path.toLowerCase(Locale.ROOT);
        if (!p.equals("folderid") && !p.equals("folder")) {
            return false;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() == 0;
        }
        return "0".equals(String.valueOf(value));
    }

    /** Full object state for prior-value cache (flattened options, no COM internals). */
    public static Map<String, String> extractSnapshot(Object cfgObject) {
        if (cfgObject == null) {
            return Collections.emptyMap();
        }
        Map<String, String> map = new HashMap<>();
        for (Method method : cfgObject.getClass().getMethods()) {
            String getter = method.getName();
            if (!getter.startsWith("get") || SKIP_GETTERS.contains(getter) || method.getParameterCount() > 0) {
                continue;
            }
            if (getter.startsWith("retrieve") || getter.startsWith("getAdded")
                    || getter.startsWith("getDeleted") || getter.startsWith("getChanged")) {
                continue;
            }
            if ("getName".equals(getter)) {
                continue;
            }
            Object value;
            try {
                value = method.invoke(cfgObject);
            } catch (ReflectiveOperationException ex) {
                continue;
            } catch (RuntimeException ex) {
                continue;
            }
            if (value == null) {
                continue;
            }
            if (value instanceof KeyValueCollection) {
                String section = kvSectionFromGetter(getter);
                flattenKv(section, (KeyValueCollection) value, map, false);
                continue;
            }
            String path = simplifyPath(decapitalize(getter.substring(3)));
            if (shouldSkipPath(path)) {
                continue;
            }
            if (value instanceof Collection) {
                if (isDbidCollection(getter)) {
                    map.put(path, formatDbidCollection((Collection<?>) value));
                }
                continue;
            }
            map.put(path, CfgObjectSupport.rawString(value));
        }
        String name = CfgObjectSupport.extractName(cfgObject);
        if (name != null) {
            map.put("name", name);
        }
        return map;
    }

    private static void handleKvDeltaGetter(String getter, KeyValueCollection kv, Map<String, String> map) {
        String section = kvSectionFromDeltaGetter(getter);
        boolean deleted = getter.contains("Deleted");
        boolean changed = getter.contains("Changed");
        if (deleted) {
            flattenKvDeleted(section, kv, map);
        } else {
            flattenKv(section, kv, map, changed);
        }
    }

    private static void flattenKv(
            String section, KeyValueCollection kv, Map<String, String> map, boolean changed) {
        if (kv == null) {
            return;
        }
        Enumeration<?> en = kv.getEnumeration();
        while (en.hasMoreElements()) {
            Object item = en.nextElement();
            if (!(item instanceof KeyValuePair)) {
                continue;
            }
            KeyValuePair pair = (KeyValuePair) item;
            String key = pair.getStringKey();
            if (key == null || key.isEmpty()) {
                continue;
            }
            String path = section + "." + key;
            KeyValueCollection nested = pair.getTKVValue();
            if (nested != null && !nested.isEmpty()) {
                flattenKv(section + "." + key, nested, map, changed);
                continue;
            }
            String val = pair.getValueAsString();
            map.put(path, val != null ? val : "");
        }
    }

    private static void flattenKvDeleted(String section, KeyValueCollection kv, Map<String, String> map) {
        Enumeration<?> en = kv.getEnumeration();
        while (en.hasMoreElements()) {
            Object item = en.nextElement();
            if (!(item instanceof KeyValuePair)) {
                continue;
            }
            KeyValuePair pair = (KeyValuePair) item;
            String key = pair.getStringKey();
            if (key == null || key.isEmpty()) {
                continue;
            }
            map.put(section + "." + key, "");
        }
    }

    private static String kvSectionFromGetter(String getter) {
        if (getter.contains("UserPropert")) {
            return "userProperty";
        }
        if (getter.contains("FlexiblePropert")) {
            return "flexProperty";
        }
        return "option";
    }

    private static String kvSectionFromDeltaGetter(String getter) {
        return kvSectionFromGetter(getter.replace("Added", "").replace("Deleted", "").replace("Changed", ""));
    }

    private static boolean isDbidCollection(String getter) {
        String g = getter.toLowerCase(Locale.ROOT);
        return g.contains("dbid");
    }

    private static String formatDbidCollection(Collection<?> items) {
        StringBuilder sb = new StringBuilder();
        for (Object item : items) {
            if (item instanceof Integer) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(item);
            } else if (item instanceof CfgObjectID) {
                CfgObjectID id = (CfgObjectID) item;
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(CfgObjectSupport.rawString(id));
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static boolean shouldSkipPath(String path) {
        if (path == null || path.isEmpty()) {
            return true;
        }
        String p = path.toLowerCase(Locale.ROOT);
        return p.contains("rawobject")
                || p.equals("class")
                || p.contains("configuration")
                || p.equals("endpoint")
                || p.equals("parent")
                || p.equals("metadata")
                || p.equals("data");
    }

    private static String simplifyPath(String path) {
        return path.replace("DBIDs", "Dbids").replace("DBID", "Dbid");
    }

    private static String decapitalize(String name) {
        if (name.isEmpty()) {
            return name;
        }
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    public static boolean isDeltaObject(Object obj) {
        if (obj instanceof ICfgDelta) {
            return true;
        }
        return obj != null && obj.getClass().getSimpleName().startsWith("CfgDelta");
    }
}