package com.altoid.ingest.audit;

import com.altoid.model.ChangeOperation;
import com.altoid.web.ActivityLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Element;

/**
 * Maps Genesys {@code CfgAuditEntry/@operation_type} to {@link ChangeOperation}.
 * Documented values: 3=create, 4=update, 5=delete; 6 appears for permission/security updates (UPDATE).
 */
public final class AuditOperationResolver {
    private static final Logger LOG = LoggerFactory.getLogger(AuditOperationResolver.class);

    private AuditOperationResolver() {}

    public static ChangeOperation resolve(AuditEntryDto entry) {
        ChangeOperation fromType = mapOperationType(entry != null ? entry.operationType : null);
        if (fromType != ChangeOperation.OTHER) {
            return fromType;
        }
        ChangeOperation inferred = inferFromHistory(entry);
        if (inferred != ChangeOperation.OTHER) {
            return inferred;
        }
        if (entry != null && entry.operationType != null && !entry.operationType.isBlank()) {
            LOG.debug("Unknown audit operation_type {} for entry {}", entry.operationType, entry.id);
            ActivityLog.get().append(
                    "warn",
                    "Unknown audit operation_type "
                            + entry.operationType
                            + " on entry "
                            + entry.id
                            + " — treated as UPDATE");
        }
        return ChangeOperation.UPDATE;
    }

    static ChangeOperation mapOperationType(String opType) {
        if (opType == null || opType.isBlank()) {
            return ChangeOperation.OTHER;
        }
        String v = opType.trim();
        switch (v.toUpperCase(java.util.Locale.ROOT)) {
            case "3":
            case "CREATE":
                return ChangeOperation.CREATE;
            case "4":
            case "UPDATE":
                return ChangeOperation.UPDATE;
            case "5":
            case "DELETE":
                return ChangeOperation.DELETE;
            case "6":
                return ChangeOperation.UPDATE;
            default:
                break;
        }
        try {
            int code = Integer.parseInt(v);
            if (code == 3) {
                return ChangeOperation.CREATE;
            }
            if (code == 4) {
                return ChangeOperation.UPDATE;
            }
            if (code == 5) {
                return ChangeOperation.DELETE;
            }
            if (code == 6) {
                return ChangeOperation.UPDATE;
            }
        } catch (NumberFormatException ignored) {
            // fall through
        }
        return ChangeOperation.OTHER;
    }

    private static ChangeOperation inferFromHistory(AuditEntryDto entry) {
        if (entry == null || entry.history.isEmpty()) {
            return ChangeOperation.OTHER;
        }
        int deleteFormer = 0;
        int addAction = 0;
        int change = 0;
        int actionWithPayload = 0;

        for (AuditEntryDto.HistoryRecord hr : entry.history) {
            String formerKind = wrappingAction(hr.formerElement);
            String actionKind = wrappingAction(hr.actionElement);
            if ("delete".equals(formerKind)) {
                deleteFormer++;
            }
            if ("add".equals(actionKind)) {
                addAction++;
            }
            if ("change".equals(formerKind) || "change".equals(actionKind)) {
                change++;
            }
            if (hr.actionElement != null && hasCfgPayload(hr.actionElement)) {
                actionWithPayload++;
            }
        }

        if (addAction > 0 && deleteFormer > 0 && change == 0) {
            return ChangeOperation.CREATE;
        }
        if (deleteFormer > 0 && addAction == 0 && change == 0) {
            return ChangeOperation.DELETE;
        }
        if (change > 0 || addAction > 0 || actionWithPayload > 0) {
            return ChangeOperation.UPDATE;
        }
        return ChangeOperation.OTHER;
    }

    private static boolean hasCfgPayload(Element root) {
        if (root == null) {
            return false;
        }
        return findFirstCfg(root) != null;
    }

    private static Element findFirstCfg(Element cur) {
        String tag = cur.getTagName();
        if (tag.startsWith("Cfg")
                && !tag.equals("CfgHistoryRecord")
                && !tag.equals("CfgAuditEntry")
                && !tag.equals("CfgAuditData")) {
            return cur;
        }
        org.w3c.dom.NodeList kids = cur.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            if (kids.item(i).getNodeType() != org.w3c.dom.Node.ELEMENT_NODE) {
                continue;
            }
            Element found = findFirstCfg((Element) kids.item(i));
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static String wrappingAction(Element root) {
        if (root == null) {
            return null;
        }
        if ("action".equals(root.getTagName()) && root.hasAttribute("action")) {
            String a = root.getAttribute("action");
            return a.isEmpty() ? null : a;
        }
        org.w3c.dom.NodeList kids = root.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            if (kids.item(i).getNodeType() != org.w3c.dom.Node.ELEMENT_NODE) {
                continue;
            }
            Element child = (Element) kids.item(i);
            if ("action".equals(child.getTagName()) && child.hasAttribute("action")) {
                String a = child.getAttribute("action");
                if (!a.isEmpty()) {
                    return a;
                }
            }
        }
        return null;
    }
}