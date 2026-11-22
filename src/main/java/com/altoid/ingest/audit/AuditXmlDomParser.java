package com.altoid.ingest.audit;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Parses Genesys {@code -dumpauditxml} files ({@code CfgAuditData} / {@code CfgAuditEntry}).
 */
public final class AuditXmlDomParser implements Iterable<AuditEntryDto> {
    private final List<AuditEntryDto> entries;

    public AuditXmlDomParser(InputStream in) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document doc = builder.parse(in);
        this.entries = parseDocument(doc);
    }

    @Override
    public Iterator<AuditEntryDto> iterator() {
        return entries.iterator();
    }

    public int size() {
        return entries.size();
    }

    private static List<AuditEntryDto> parseDocument(Document doc) {
        List<AuditEntryDto> list = new ArrayList<>();
        Element root = doc.getDocumentElement();
        if (root == null) {
            return list;
        }
        List<Element> entryNodes = new ArrayList<>();
        if ("CfgAuditData".equals(root.getTagName())) {
            entryNodes.addAll(elementsByTag(root, "CfgAuditEntry"));
        } else if ("CfgAuditEntry".equals(root.getTagName())) {
            entryNodes.add(root);
        } else {
            entryNodes.addAll(elementsByTag(doc, "CfgAuditEntry"));
        }

        for (Element entryEl : entryNodes) {
            AuditEntryDto entry = new AuditEntryDto();
            entry.id = attr(entryEl, "id");
            entry.operationType = firstAttr(entryEl, "operation_type", "operationType");
            entry.operationTime = firstAttr(entryEl, "operation_time", "operationTime");
            entry.objectType = firstAttr(entryEl, "object_type", "objectType");
            entry.objectDbid = parseInt(firstAttr(entryEl, "object_dbid", "objectDbid"));
            entry.objectName = firstAttr(entryEl, "object", "object_name", "objectName");
            entry.userName = firstAttr(entryEl, "user_name", "userName");
            entry.host = firstAttr(entryEl, "host");
            entry.application = firstAttr(entryEl, "application");
            entry.userTenant = firstAttr(entryEl, "user_tenant", "userTenant");
            entry.tenant = firstAttr(entryEl, "tenant");

            for (Element hr : elementsByTag(entryEl, "CfgHistoryRecord")) {
                AuditEntryDto.HistoryRecord hrDto = new AuditEntryDto.HistoryRecord();
                hrDto.recordId = attr(hr, "id");
                hrDto.formerElement = childElement(hr, "former_value");
                hrDto.actionElement = childElement(hr, "action");
                hrDto.formerValue = attr(hr, "former_value");
                hrDto.action = attr(hr, "action");
                if (hrDto.formerElement == null && hrDto.formerValue != null) {
                    hrDto.formerValue = hrDto.formerValue;
                }
                entry.history.add(hrDto);
            }
            list.add(entry);
        }
        return list;
    }

    private static List<Element> elementsByTag(Node root, String tag) {
        List<Element> out = new ArrayList<>();
        if (root instanceof Document) {
            NodeList all = ((Document) root).getElementsByTagName(tag);
            for (int i = 0; i < all.getLength(); i++) {
                out.add((Element) all.item(i));
            }
            return out;
        }
        NodeList list = ((Element) root).getElementsByTagName(tag);
        for (int i = 0; i < list.getLength(); i++) {
            Node n = list.item(i);
            if (n instanceof Element) {
                out.add((Element) n);
            }
        }
        return out;
    }

    private static Element childElement(Element parent, String localName) {
        NodeList kids = parent.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node n = kids.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && localName.equals(n.getNodeName())) {
                return (Element) n;
            }
        }
        return null;
    }

    private static String attr(Element el, String name) {
        String v = el.getAttribute(name);
        return v.isEmpty() ? null : v;
    }

    private static String firstAttr(Element el, String... names) {
        for (String n : names) {
            String v = el.getAttribute(n);
            if (v != null && !v.isEmpty()) {
                return v;
            }
        }
        return null;
    }

    private static Integer parseInt(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}