package com.altoid.ingest.sdk;

import com.genesyslab.platform.applicationblocks.com.ConfigException;
import com.genesyslab.platform.applicationblocks.com.IConfService;
import com.genesyslab.platform.applicationblocks.com.ICfgObject;
import com.genesyslab.platform.applicationblocks.com.objects.CfgObjectID;
import com.genesyslab.platform.configuration.protocol.types.CfgObjectType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves DBIDs and CfgObjectID values to human-readable names via the object cache and Configuration Server.
 */
public final class ObjectNameResolver {
    private static final Logger LOG = LoggerFactory.getLogger(ObjectNameResolver.class);
    private static final Pattern DBID_IN_TEXT = Pattern.compile(
            "(?:DBID|dbid|object_dbid)\\s*[=:]?\\s*(\\d+)", Pattern.CASE_INSENSITIVE);

    private final IConfService confService;
    private final ObjectCache cache;
    private final ConcurrentHashMap<Integer, String> dbidOnlyNames = new ConcurrentHashMap<>();

    public ObjectNameResolver(IConfService confService, ObjectCache cache) {
        this.confService = confService;
        this.cache = cache;
    }

    public String formatPropertyValue(String path, String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        if (raw.contains(":")) {
            int colon = raw.indexOf(':');
            String prefix = raw.substring(0, colon);
            String suffix = raw.substring(colon + 1);
            if (suffix.matches("\\d+")) {
                try {
                    CfgObjectType type = CfgObjectType.valueOf(prefix);
                    int dbid = Integer.parseInt(suffix);
                    return resolve(type, dbid);
                } catch (IllegalArgumentException ignored) {
                    // not a type prefix
                }
            }
        }
        if (path != null && isLikelyDbidProperty(path)) {
            if (raw.matches("\\d+")) {
                int dbid = Integer.parseInt(raw);
                CfgObjectType hint = hintTypeFromPath(path);
                if (hint != null) {
                    return resolve(hint, dbid);
                }
                return resolveDbidOnly(dbid);
            }
        }
        Matcher m = DBID_IN_TEXT.matcher(raw);
        StringBuffer sb = new StringBuffer();
        boolean found = false;
        while (m.find()) {
            found = true;
            int dbid = Integer.parseInt(m.group(1));
            CfgObjectType hint = path != null ? hintTypeFromPath(path) : null;
            String replacement = hint != null ? resolve(hint, dbid) : resolveDbidOnly(dbid);
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        if (found) {
            m.appendTail(sb);
            return sb.toString();
        }
        return raw;
    }

    public String resolve(CfgObjectType type, int dbid) {
        String typeName = String.valueOf(type);
        return cache.get(typeName, dbid)
                .map(c -> displayName(c.objectName, dbid))
                .orElseGet(() -> lookupAndCache(type, dbid, typeName));
    }

    public String resolveDbidOnly(int dbid) {
        return dbidOnlyNames.computeIfAbsent(dbid, id -> {
            for (CfgObjectType type : commonTypes()) {
                String name = lookupQuiet(type, id);
                if (name != null) {
                    cache.put(new ObjectCache.CachedObject(
                            String.valueOf(type), id, name, Collections.emptyMap()));
                    return displayName(name, id);
                }
            }
            return "#" + id;
        });
    }

    public void register(ICfgObject obj) {
        if (obj == null) {
            return;
        }
        String name = CfgObjectSupport.extractName(obj);
        if (name != null) {
            cache.put(new ObjectCache.CachedObject(
                    String.valueOf(obj.getObjectType()),
                    obj.getObjectDbid(),
                    name,
                    Collections.emptyMap()));
            dbidOnlyNames.put(obj.getObjectDbid(), displayName(name, obj.getObjectDbid()));
        }
    }

    public void register(CfgObjectID id) {
        if (id == null || id.getDBID() == null || id.getType() == null) {
            return;
        }
        String name = CfgObjectSupport.extractName(id);
        if (name == null) {
            lookupAndCache(id.getType(), id.getDBID(), String.valueOf(id.getType()));
        } else {
            cache.put(new ObjectCache.CachedObject(
                    String.valueOf(id.getType()), id.getDBID(), name, Collections.emptyMap()));
        }
    }

    private String lookupAndCache(CfgObjectType type, int dbid, String typeName) {
        String name = lookupQuiet(type, dbid);
        if (name != null) {
            cache.put(new ObjectCache.CachedObject(typeName, dbid, name, Collections.emptyMap()));
            dbidOnlyNames.put(dbid, displayName(name, dbid));
            return displayName(name, dbid);
        }
        return "#" + dbid;
    }

    private String lookupQuiet(CfgObjectType type, int dbid) {
        try {
            ICfgObject obj = confService.retrieveObject(type, dbid);
            return CfgObjectSupport.extractName(obj);
        } catch (ConfigException e) {
            LOG.trace("Could not resolve {} dbid {}: {}", type, dbid, e.getMessage());
            return null;
        }
    }

    private static String displayName(String name, int dbid) {
        if (name == null || name.isEmpty()) {
            return "#" + dbid;
        }
        return name + " (DBID " + dbid + ")";
    }

    private static boolean isLikelyDbidProperty(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        return p.contains("dbid") || p.contains("link");
    }

    private static CfgObjectType hintTypeFromPath(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.contains("application")) {
            return CfgObjectType.CFGApplication;
        }
        if (p.contains("person") || p.contains("user")) {
            return CfgObjectType.CFGPerson;
        }
        if (p.contains("tenant")) {
            return CfgObjectType.CFGTenant;
        }
        if (p.contains("switch")) {
            return CfgObjectType.CFGSwitch;
        }
        if (p.contains("dn") || p.contains("extension")) {
            return CfgObjectType.CFGDN;
        }
        if (p.contains("skill") || p.contains("agentgroup")) {
            return CfgObjectType.CFGAgentGroup;
        }
        if (p.contains("folder")) {
            return CfgObjectType.CFGFolder;
        }
        return null;
    }

    private static CfgObjectType[] commonTypes() {
        return new CfgObjectType[] {
            CfgObjectType.CFGApplication,
            CfgObjectType.CFGPerson,
            CfgObjectType.CFGTenant,
            CfgObjectType.CFGFolder,
            CfgObjectType.CFGDN,
            CfgObjectType.CFGSwitch,
            CfgObjectType.CFGAgentGroup,
        };
    }
}