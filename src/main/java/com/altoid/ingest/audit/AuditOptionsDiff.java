package com.altoid.ingest.audit;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Port of Genesys audit {@code former_value} / {@code action} option deltas (list_pair / str_pair).
 */
public final class AuditOptionsDiff {
    private AuditOptionsDiff() {}

    public static final class Diff {
        public final String path;
        public final String oldValue;
        public final String newValue;

        public Diff(String path, String oldValue, String newValue) {
            this.path = path;
            this.oldValue = oldValue;
            this.newValue = newValue;
        }
    }

    public static List<Diff> diffOptions(Element formerRoot, Element actionRoot) {
        List<OptionsBlock> formerBlocks = findOptionsBlocks(formerRoot);
        List<OptionsBlock> actionBlocks = findOptionsBlocks(actionRoot);

        Map<String, String> formerChange = merge(
                filterBlocks(formerBlocks, "change"));
        Map<String, String> formerDelete = merge(
                filterBlocks(formerBlocks, "delete"));
        Map<String, String> formerAdd = merge(
                filterBlocks(formerBlocks, "add"));

        Map<String, String> actionChange = merge(
                filterBlocks(actionBlocks, "change"));
        Map<String, String> actionNeutral = mergeNeutral(actionBlocks);
        Map<String, String> actionForward = new HashMap<>(actionNeutral);
        actionForward.putAll(actionChange);

        List<Diff> diffs = new ArrayList<>();

        boolean bulkReplace = !formerDelete.isEmpty() && !formerAdd.isEmpty();
        if (bulkReplace) {
            Set<String> keys = new TreeSet<>();
            keys.addAll(formerDelete.keySet());
            keys.addAll(formerAdd.keySet());
            keys.addAll(actionForward.keySet());
            for (String path : keys) {
                String oldV = formerDelete.get(path);
                String newV = actionForward.get(path);
                if (equals(oldV, newV)) {
                    continue;
                }
                if (oldV == null && newV == null) {
                    continue;
                }
                diffs.add(new Diff(path, oldV, newV));
            }
            return diffs;
        }

        Set<String> allKeys = new TreeSet<>();
        allKeys.addAll(formerChange.keySet());
        allKeys.addAll(formerDelete.keySet());
        allKeys.addAll(formerAdd.keySet());
        allKeys.addAll(actionForward.keySet());

        for (String path : allKeys) {
            String oldChanged = formerChange.get(path);
            String newVal = actionChange.containsKey(path)
                    ? actionChange.get(path)
                    : actionForward.get(path);
            String deleted = formerDelete.get(path);
            String addedInFormer = formerAdd.get(path);

            if (oldChanged != null && newVal != null) {
                if (!equals(oldChanged, newVal)) {
                    diffs.add(new Diff(path, oldChanged, newVal));
                }
                continue;
            }

            if (newVal != null && oldChanged == null) {
                boolean undoStub = deleted != null && deleted.equals(newVal);
                boolean isAdd = undoStub
                        || (deleted == null && addedInFormer == null);
                if (isAdd) {
                    diffs.add(new Diff(path, null, newVal));
                } else if (deleted != null && !deleted.equals(newVal)) {
                    diffs.add(new Diff(path, deleted, newVal));
                }
                continue;
            }

            if (deleted != null && newVal == null && oldChanged == null) {
                diffs.add(new Diff(path, deleted, null));
            }
        }
        return diffs;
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

    private static Map<String, String> mergeNeutral(List<OptionsBlock> blocks) {
        Map<String, String> out = new HashMap<>();
        for (OptionsBlock b : blocks) {
            if (b.action == null || b.action.isEmpty()) {
                out.putAll(b.pairs);
            }
        }
        return out;
    }

    private static List<OptionsBlock> filterBlocks(List<OptionsBlock> blocks, String action) {
        List<OptionsBlock> out = new ArrayList<>();
        for (OptionsBlock b : blocks) {
            if (action.equals(b.action)) {
                out.add(b);
            }
        }
        return out;
    }

    private static Map<String, String> merge(List<OptionsBlock> blocks) {
        Map<String, String> out = new HashMap<>();
        for (OptionsBlock b : blocks) {
            out.putAll(b.pairs);
        }
        return out;
    }

    private static final class OptionsBlock {
        final String action;
        final Map<String, String> pairs;

        OptionsBlock(String action, Map<String, String> pairs) {
            this.action = action;
            this.pairs = pairs;
        }
    }

    private static List<OptionsBlock> findOptionsBlocks(Element root) {
        List<OptionsBlock> blocks = new ArrayList<>();
        if (root == null) {
            return blocks;
        }
        walkForOptions(root, blocks);
        return blocks;
    }

    private static void walkForOptions(Element cur, List<OptionsBlock> blocks) {
        for (Element opt : childElements(cur, "options")) {
            String action = emptyToNull(opt.getAttribute("action"));
            blocks.add(new OptionsBlock(action, collectPairsFromOptionsBlock(opt)));
        }
        for (Element child : childElements(cur, null)) {
            if ("options".equals(child.getTagName())) {
                continue;
            }
            walkForOptions(child, blocks);
        }
    }

    private static Map<String, String> collectPairsFromOptionsBlock(Element opt) {
        Map<String, String> out = new HashMap<>();
        collectPairsInListTree(opt, "options", out);
        return out;
    }

    private static void collectPairsInListTree(Element node, String pathPrefix, Map<String, String> out) {
        if (node == null) {
            return;
        }
        for (Element lp : childElements(node, "list_pair")) {
            String section = emptyToNull(lp.getAttribute("key"));
            String base = section != null ? pathPrefix + "/" + section : pathPrefix;
            for (Element sp : childElements(lp, "str_pair")) {
                String k = emptyToNull(sp.getAttribute("key"));
                String v = sp.getAttribute("value");
                if (k != null) {
                    out.put(base + "/" + k, v);
                }
            }
            for (Element nested : childElements(lp, "list_pair")) {
                collectPairsInListTree(nested, base, out);
            }
        }
        for (Element sp : childElements(node, "str_pair")) {
            String k = emptyToNull(sp.getAttribute("key"));
            String v = sp.getAttribute("value");
            if (k != null) {
                out.put(pathPrefix + "/" + k, v);
            }
        }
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