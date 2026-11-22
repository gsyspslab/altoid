package com.altoid.ingest.audit;

import com.altoid.model.ChangeEventRecord;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AuditUpdateXmlFlattener {
    private static final XMLInputFactory XML = createFactory();

    private AuditUpdateXmlFlattener() {}

    private static XMLInputFactory createFactory() {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        return factory;
    }

    public static List<ChangeEventRecord.PropertyChange> fromHistory(String former, String action) {
        Map<String, String> oldMap = flatten(former);
        Map<String, String> newMap = flatten(action);
        Set<String> keys = new HashSet<>();
        keys.addAll(oldMap.keySet());
        keys.addAll(newMap.keySet());
        List<String> sorted = new ArrayList<>(keys);
        Collections.sort(sorted);
        List<ChangeEventRecord.PropertyChange> list = new ArrayList<>();
        for (String key : sorted) {
            String oldV = emptyToNull(oldMap.get(key));
            String newV = emptyToNull(newMap.get(key));
            if (oldV == null && newV == null) {
                continue;
            }
            list.add(new ChangeEventRecord.PropertyChange(key, oldV, newV));
        }
        if (list.isEmpty()) {
            if (former != null && !former.isBlank()) {
                list.add(new ChangeEventRecord.PropertyChange("(former)", trim(former), null));
            }
            if (action != null && !action.isBlank()) {
                list.add(new ChangeEventRecord.PropertyChange("(new)", null, trim(action)));
            }
        }
        return list;
    }

    private static Map<String, String> flatten(String xmlOrText) {
        Map<String, String> map = new HashMap<>();
        if (xmlOrText == null || xmlOrText.isBlank()) {
            return map;
        }
        String trimmed = trim(xmlOrText);
        if (!trimmed.startsWith("<")) {
            map.put("(value)", trimmed);
            return map;
        }
        try {
            XMLStreamReader reader = XML.createXMLStreamReader(new StringReader(trimmed));
            String currentPath = null;
            StringBuilder text = new StringBuilder();
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    currentPath = simplifyElementName(reader.getLocalName());
                    text.setLength(0);
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                    text.append(reader.getText().trim());
                } else if (event == XMLStreamConstants.END_ELEMENT && currentPath != null) {
                    if (text.length() > 0) {
                        map.put(currentPath, text.toString());
                    }
                    currentPath = null;
                }
            }
            reader.close();
        } catch (Exception e) {
            map.put("(value)", trimmed);
        }
        return map;
    }

    private static String simplifyElementName(String local) {
        if (local == null) {
            return null;
        }
        String n = local;
        if (n.startsWith("Cfg") && n.endsWith("Update")) {
            n = n.substring(3, n.length() - 6);
        } else if (n.startsWith("Cfg")) {
            n = n.substring(3);
        }
        if (n.isEmpty()) {
            return local;
        }
        return Character.toLowerCase(n.charAt(0)) + n.substring(1);
    }

    private static String trim(String s) {
        String t = s.trim();
        if (t.length() >= 2 && t.startsWith("[") && t.endsWith("]")) {
            return t.substring(1, t.length() - 1).trim();
        }
        return t;
    }

    private static String emptyToNull(String v) {
        if (v == null || v.isEmpty()) {
            return null;
        }
        return v;
    }
}