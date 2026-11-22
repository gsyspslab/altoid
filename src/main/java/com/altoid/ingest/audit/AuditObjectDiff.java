package com.altoid.ingest.audit;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Scalar attribute and reference diffs from Genesys audit {@code former_value} / {@code action} trees
 * when no option {@code list_pair} deltas are present (e.g. object create/add/delete).
 */
public final class AuditObjectDiff {
    private AuditObjectDiff() {}

    public static List<AuditOptionsDiff.Diff> diffObjects(Element formerRoot, Element actionRoot) {
        List<AuditOptionsDiff.Diff> diffs = new ArrayList<>();
        diffs.addAll(diffObjectIdShortcuts(formerRoot, actionRoot));
        diffs.addAll(diffCfgAttributes(formerRoot, actionRoot));
        return diffs;
    }

    private static List<AuditOptionsDiff.Diff> diffObjectIdShortcuts(Element formerRoot, Element actionRoot) {
        Map<String, String> oldRefs = collectShortcutRefs(formerRoot);
        Map<String, String> newRefs = collectShortcutRefs(actionRoot);
        Set<String> keys = new TreeSet<>();
        keys.addAll(oldRefs.keySet());
        keys.addAll(newRefs.keySet());
        List<AuditOptionsDiff.Diff> diffs = new ArrayList<>();
        for (String path : keys) {
            String oldV = emptyToNull(oldRefs.get(path));
            String newV = emptyToNull(newRefs.get(path));
            if (equals(oldV, newV)) {
                continue;
            }
            diffs.add(new AuditOptionsDiff.Diff(path, oldV, newV));
        }
        return diffs;
    }

    private static Map<String, String> collectShortcutRefs(Element root) {
        Map<String, String> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        walkShortcutRefs(root, out);
        return out;
    }

    private static void walkShortcutRefs(Element cur, Map<String, String> out) {
        for (Element objIds : childElements(cur, "objectIDs")) {
            String blockAction = emptyToNull(objIds.getAttribute("action"));
            for (Element shortcut : childElements(objIds, null)) {
                if (!shortcut.getTagName().startsWith("Cfg")) {
                    continue;
                }
                String link = emptyToNull(shortcut.getAttribute("linkDBID"));
                if (link == null) {
                    link = emptyToNull(shortcut.getAttribute("DBID"));
                }
                String type = simplifyCfgTag(shortcut.getTagName());
                String path = "objectIDs/" + type + "/linkDBID";
                if (blockAction != null) {
                    path = path + " (" + blockAction + ")";
                }
                if (link != null) {
                    out.put(path, link);
                }
            }
        }
        for (Element child : childElements(cur, null)) {
            if ("objectIDs".equals(child.getTagName())) {
                continue;
            }
            walkShortcutRefs(child, out);
        }
    }

    private static List<AuditOptionsDiff.Diff> diffCfgAttributes(Element formerRoot, Element actionRoot) {
        Element formerPayload = findPrimaryCfgPayload(formerRoot);
        Element actionPayload = findPrimaryCfgPayload(actionRoot);
        if (formerPayload == null && actionPayload == null) {
            return List.of();
        }

        Map<String, String> oldAttrs = collectAttributes(formerPayload);
        Map<String, String> newAttrs = collectAttributes(actionPayload);
        boolean createPair = isAddDeleteCreatePair(formerRoot, actionRoot);

        Set<String> keys = new TreeSet<>();
        keys.addAll(oldAttrs.keySet());
        keys.addAll(newAttrs.keySet());

        String objectLabel = payloadLabel(actionPayload != null ? actionPayload : formerPayload);
        List<AuditOptionsDiff.Diff> diffs = new ArrayList<>();
        for (String attr : keys) {
            String path = objectLabel + "/" + attr;
            String oldV = emptyToNull(oldAttrs.get(attr));
            String newV = emptyToNull(newAttrs.get(attr));
            if (equals(oldV, newV)) {
                if (createPair && newV != null) {
                    diffs.add(new AuditOptionsDiff.Diff(path, null, newV));
                }
                continue;
            }
            diffs.add(new AuditOptionsDiff.Diff(path, oldV, newV));
        }
        return diffs;
    }

    private static boolean isAddDeleteCreatePair(Element formerRoot, Element actionRoot) {
        Element formerAction = findWrappingAction(formerRoot);
        Element actionAction = findWrappingAction(actionRoot);
        if (formerAction == null || actionAction == null) {
            return false;
        }
        return "delete".equals(formerAction.getAttribute("action"))
                && "add".equals(actionAction.getAttribute("action"));
    }

    private static Element findWrappingAction(Element root) {
        if (root == null) {
            return null;
        }
        if ("action".equals(root.getTagName()) && root.hasAttribute("action")) {
            return root;
        }
        for (Element child : childElements(root, "action")) {
            if (child.hasAttribute("action")) {
                return child;
            }
        }
        return null;
    }

    private static Element findPrimaryCfgPayload(Element root) {
        if (root == null) {
            return null;
        }
        List<Element> candidates = new ArrayList<>();
        collectCfgPayloads(root, candidates);
        if (candidates.isEmpty()) {
            return null;
        }
        for (Element el : candidates) {
            if (el.getTagName().endsWith("Update")) {
                return el;
            }
        }
        return candidates.get(0);
    }

    private static void collectCfgPayloads(Element cur, List<Element> out) {
        String tag = cur.getTagName();
        if (tag.startsWith("Cfg")
                && !tag.equals("CfgHistoryRecord")
                && !tag.equals("CfgAuditEntry")
                && !tag.equals("CfgAuditData")
                && !tag.equals("CfgApplicationShortcut")
                && !tag.equals("CfgFolderShortcut")) {
            out.add(cur);
        }
        for (Element child : childElements(cur, null)) {
            if (skipSubtree(child.getTagName())) {
                continue;
            }
            collectCfgPayloads(child, out);
        }
    }

    private static boolean skipSubtree(String tag) {
        return "options".equals(tag) || "userProperties".equals(tag);
    }

    private static Map<String, String> collectAttributes(Element payload) {
        Map<String, String> out = new LinkedHashMap<>();
        if (payload == null) {
            return out;
        }
        Set<String> skip = new LinkedHashSet<>();
        skip.add("xmlns");
        skip.add("xmlns:xsi");
        org.w3c.dom.NamedNodeMap attrs = payload.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node n = attrs.item(i);
            String name = n.getNodeName();
            if (skip.contains(name)) {
                continue;
            }
            String value = n.getNodeValue();
            if (value != null && !value.isEmpty()) {
                out.put(name, value);
            }
        }
        return out;
    }

    private static String payloadLabel(Element payload) {
        if (payload == null) {
            return "object";
        }
        return simplifyCfgTag(payload.getTagName());
    }

    private static String simplifyCfgTag(String tag) {
        if (tag == null) {
            return "object";
        }
        String n = tag;
        if (n.startsWith("Cfg") && n.endsWith("Update")) {
            n = n.substring(3, n.length() - 6);
        } else if (n.startsWith("Cfg")) {
            n = n.substring(3);
        }
        if (n.isEmpty()) {
            return tag;
        }
        return Character.toLowerCase(n.charAt(0)) + n.substring(1);
    }

    private static boolean equals(String a, String b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.equals(b);
    }

    private static List<Element> childElements(Element parent, String tagName) {
        List<Element> list = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node n = nodes.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element el = (Element) n;
            if (tagName == null || tagName.equals(el.getTagName())) {
                list.add(el);
            }
        }
        return list;
    }

    private static String emptyToNull(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        return s;
    }
}