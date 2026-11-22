package com.altoid.ingest.audit;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public final class AuditXmlParser implements Iterable<AuditEntryDto> {
    private final List<AuditEntryDto> entries;

    public AuditXmlParser(InputStream in) throws Exception {
        this.entries = parse(in);
    }

    @Override
    public Iterator<AuditEntryDto> iterator() {
        return entries.iterator();
    }

    public int size() {
        return entries.size();
    }

    private static List<AuditEntryDto> parse(InputStream in) throws Exception {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        XMLStreamReader reader = factory.createXMLStreamReader(in);
        List<AuditEntryDto> list = new ArrayList<>();
        AuditEntryDto current = null;
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                String local = reader.getLocalName();
                if (isAuditEntry(local)) {
                    current = new AuditEntryDto();
                    current.id = attr(reader, "id");
                    current.operationType = firstAttr(reader, "operation_type", "operationType");
                    current.operationTime = firstAttr(reader, "operation_time", "operationTime");
                    current.objectType = firstAttr(reader, "object_type", "objectType");
                    current.objectDbid = parseInt(firstAttr(reader, "object_dbid", "objectDbid"));
                    current.objectName = firstAttr(reader, "object", "object_name", "objectName");
                    current.userName = firstAttr(reader, "user_name", "userName");
                    current.host = firstAttr(reader, "host");
                    current.application = firstAttr(reader, "application");
                    current.userTenant = firstAttr(reader, "user_tenant", "userTenant");
                    current.tenant = firstAttr(reader, "tenant");
                } else if (isHistoryRecord(local) && current != null) {
                    AuditEntryDto.HistoryRecord hr = new AuditEntryDto.HistoryRecord();
                    hr.formerValue = firstAttr(reader, "former_value", "formerValue");
                    hr.action = firstAttr(reader, "action");
                    current.history.add(hr);
                }
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                if (isAuditEntry(reader.getLocalName()) && current != null) {
                    list.add(current);
                    current = null;
                }
            }
        }
        reader.close();
        return list;
    }

    private static boolean isAuditEntry(String local) {
        return local != null && local.equalsIgnoreCase("CfgAuditEntry");
    }

    private static boolean isHistoryRecord(String local) {
        return local != null && local.equalsIgnoreCase("CfgHistoryRecord");
    }

    private static String attr(XMLStreamReader reader, String name) {
        return reader.getAttributeValue(null, name);
    }

    private static String firstAttr(XMLStreamReader reader, String... names) {
        for (String n : names) {
            String v = reader.getAttributeValue(null, n);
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