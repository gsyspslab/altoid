package com.altoid.ingest.sdk;

import com.altoid.web.JsonMapper;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class ObjectSnapshotCodec {
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private ObjectSnapshotCodec() {}

    public static String encode(String name, Map<String, String> properties) {
        Map<String, Object> root = new HashMap<>();
        if (name != null) {
            root.put("name", name);
        }
        if (properties != null) {
            root.put("properties", properties);
        }
        try {
            return JsonMapper.MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            return "{}";
        }
    }

    public static Decoded decode(String json) {
        if (json == null || json.isBlank()) {
            return new Decoded(null, Collections.emptyMap());
        }
        if (!json.trim().startsWith("{")) {
            return new Decoded(null, Collections.emptyMap());
        }
        try {
            Map<String, Object> root = JsonMapper.MAPPER.readValue(json, MAP_TYPE);
            String name = root.get("name") != null ? String.valueOf(root.get("name")) : null;
            Map<String, String> props = new HashMap<>();
            Object raw = root.get("properties");
            if (raw instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) raw;
                for (Map.Entry<String, Object> e : m.entrySet()) {
                    if (e.getValue() != null) {
                        props.put(e.getKey(), String.valueOf(e.getValue()));
                    }
                }
            }
            return new Decoded(name, props);
        } catch (Exception e) {
            return new Decoded(null, Collections.emptyMap());
        }
    }

    public static final class Decoded {
        public final String name;
        public final Map<String, String> properties;

        public Decoded(String name, Map<String, String> properties) {
            this.name = name;
            this.properties = properties;
        }
    }
}