package com.altoid.ingest.sdk;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class ObjectCache {
    private final ConcurrentHashMap<Key, CachedObject> cache = new ConcurrentHashMap<>();

    public Optional<CachedObject> get(String objectType, int objectDbid) {
        return Optional.ofNullable(cache.get(new Key(objectType, objectDbid)));
    }

    public void put(CachedObject object) {
        cache.put(new Key(object.objectType, object.objectDbid), object);
    }

    public void remove(String objectType, int objectDbid) {
        cache.remove(new Key(objectType, objectDbid));
    }

    public static final class CachedObject {
        public final String objectType;
        public final int objectDbid;
        public String objectName;
        public final Map<String, String> properties;

        public CachedObject(
                String objectType,
                int objectDbid,
                String objectName,
                Map<String, String> properties) {
            this.objectType = objectType;
            this.objectDbid = objectDbid;
            this.objectName = objectName;
            this.properties = properties != null
                    ? Collections.unmodifiableMap(new HashMap<>(properties))
                    : Collections.emptyMap();
        }
    }

    private static final class Key {
        private final String objectType;
        private final int objectDbid;

        private Key(String objectType, int objectDbid) {
            this.objectType = objectType;
            this.objectDbid = objectDbid;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Key)) {
                return false;
            }
            Key key = (Key) o;
            return objectDbid == key.objectDbid && objectType.equals(key.objectType);
        }

        @Override
        public int hashCode() {
            return 31 * objectType.hashCode() + objectDbid;
        }
    }
}