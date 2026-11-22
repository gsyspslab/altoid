package com.altoid.ingest.sdk;

import com.altoid.model.ChangeEventRecord;
import com.genesyslab.platform.applicationblocks.com.CfgObject;
import com.genesyslab.platform.applicationblocks.com.ConfigException;
import com.genesyslab.platform.applicationblocks.com.ICfgObject;
import com.genesyslab.platform.applicationblocks.com.objects.CfgACE;
import com.genesyslab.platform.applicationblocks.com.objects.CfgACEID;
import com.genesyslab.platform.applicationblocks.com.objects.CfgACL;
import com.genesyslab.platform.configuration.protocol.types.CfgObjectType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Reads and diffs object ACL / account permissions after Configuration Server updates.
 */
public final class CfgAclSupport {
    private static final Logger LOG = LoggerFactory.getLogger(CfgAclSupport.class);
    private static final String PREFIX = "permissions/";

    private CfgAclSupport() {}

    public static Map<String, String> readFlattenedAcl(ICfgObject object, ObjectNameResolver resolver) {
        Map<String, String> flat = new TreeMap<>();
        if (!(object instanceof CfgObject)) {
            return flat;
        }
        try {
            CfgACL acl = ((CfgObject) object).retrieveACL();
            if (acl == null || acl.getACEs() == null) {
                return flat;
            }
            for (CfgACE ace : acl.getACEs()) {
                if (ace == null) {
                    continue;
                }
                String path = acePath(ace);
                if (path == null) {
                    continue;
                }
                int mask = ace.getAccessMask() != null ? ace.getAccessMask() : 0;
                flat.put(path, formatAccessMaskHuman(mask));
            }
        } catch (ConfigException e) {
            LOG.debug("retrieveACL failed for {}:{} — {}",
                    object.getObjectType(), object.getObjectDbid(), e.getMessage());
        }
        return flat;
    }

    public static List<ChangeEventRecord.PropertyChange> diffPermissions(
            Map<String, String> prior,
            Map<String, String> current,
            ObjectNameResolver resolver) {
        Map<String, String> oldAcl = prefixMap(prior);
        Map<String, String> newAcl = new TreeMap<>(current);
        TreeSet<String> keys = new TreeSet<>();
        keys.addAll(oldAcl.keySet());
        keys.addAll(newAcl.keySet());

        List<ChangeEventRecord.PropertyChange> list = new ArrayList<>();
        for (String path : keys) {
            String oldV = emptyToNull(oldAcl.get(path));
            String newV = emptyToNull(newAcl.get(path));
            if (Objects.equals(oldV, newV)) {
                continue;
            }
            list.add(new ChangeEventRecord.PropertyChange(path, oldV, newV));
        }
        return list;
    }

    public static Map<String, String> prefixMap(Map<String, String> properties) {
        Map<String, String> out = new TreeMap<>();
        if (properties == null) {
            return out;
        }
        for (Map.Entry<String, String> e : properties.entrySet()) {
            if (e.getKey() != null && e.getKey().startsWith(PREFIX)) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    private static String acePath(CfgACE ace) {
        CfgACEID id = ace.getID();
        if (id == null || id.getDBID() == null) {
            return null;
        }
        CfgObjectType type = id.getType();
        String typeName = type != null ? String.valueOf(type) : "Unknown";
        return PREFIX + simplifyType(typeName) + "/" + id.getDBID();
    }

    public static String labelPathForKey(String path, ObjectNameResolver resolver) {
        return labelPath(path, resolver);
    }

    private static String labelPath(String path, ObjectNameResolver resolver) {
        if (path == null || !path.startsWith(PREFIX)) {
            return path;
        }
        String rest = path.substring(PREFIX.length());
        int slash = rest.indexOf('/');
        if (slash < 0) {
            return path;
        }
        String typePart = rest.substring(0, slash);
        String dbidPart = rest.substring(slash + 1);
        if (!dbidPart.matches("\\d+")) {
            return path;
        }
        try {
            CfgObjectType type = CfgObjectType.valueOf("CFG" + typePart);
            int dbid = Integer.parseInt(dbidPart);
            String account = resolver.resolve(type, dbid);
            return "permissions › " + account;
        } catch (RuntimeException e) {
            return "permissions › " + typePart + " #" + dbidPart;
        }
    }

    private static String simplifyType(String cfgObjectTypeName) {
        String n = cfgObjectTypeName;
        if (n.startsWith("CFG")) {
            n = n.substring(3);
        }
        return n;
    }

    /** Human-readable rights for UI (mask integer is a bit field, not a DBID). */
    public static String formatAccessMaskHuman(int mask) {
        List<String> parts = maskRights(mask);
        if (parts.isEmpty()) {
            return mask == 0 ? "None" : "Custom (mask " + mask + ")";
        }
        return String.join(", ", parts);
    }

    public static String formatAccessMaskTooltip(int mask) {
        List<String> parts = maskRights(mask);
        if (parts.isEmpty()) {
            return "Access mask " + mask;
        }
        return "Access mask " + mask + ": " + String.join(", ", parts);
    }

    private static List<String> maskRights(int mask) {
        List<String> parts = new ArrayList<>();
        if ((mask & 1) != 0) {
            parts.add("Read");
        }
        if ((mask & 2) != 0) {
            parts.add("Write");
        }
        if ((mask & 4) != 0) {
            parts.add("Create");
        }
        if ((mask & 8) != 0) {
            parts.add("Delete");
        }
        if ((mask & 16) != 0) {
            parts.add("Execute");
        }
        if ((mask & 32) != 0) {
            parts.add("View");
        }
        if ((mask & 64) != 0) {
            parts.add("Modify");
        }
        return parts;
    }

    private static String emptyToNull(String v) {
        if (v == null || v.isEmpty()) {
            return null;
        }
        return v;
    }
}