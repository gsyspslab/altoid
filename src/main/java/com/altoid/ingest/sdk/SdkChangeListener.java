package com.altoid.ingest.sdk;

import com.altoid.config.MonitorConfig;
import com.altoid.ingest.ChangeEventIngestor;
import com.altoid.model.ChangeEventRecord;
import com.altoid.model.ChangeOperation;
import com.altoid.store.ChangeStore;
import com.altoid.web.ActivityLog;
import com.genesyslab.platform.applicationblocks.com.ConfigException;
import com.genesyslab.platform.applicationblocks.com.ConfEvent;
import com.genesyslab.platform.applicationblocks.com.ConfServiceFactory;
import com.genesyslab.platform.applicationblocks.com.IConfService;
import com.genesyslab.platform.applicationblocks.com.ICfgObject;
import com.genesyslab.platform.applicationblocks.com.NotificationQuery;
import com.genesyslab.platform.applicationblocks.com.Subscription;
import com.genesyslab.platform.applicationblocks.commons.Predicate;
import com.genesyslab.platform.applicationblocks.commons.broker.Subscriber;
import com.genesyslab.platform.commons.protocol.ChannelState;
import com.genesyslab.platform.commons.protocol.Endpoint;
import com.genesyslab.platform.commons.protocol.ProtocolException;
import com.genesyslab.platform.configuration.protocol.ConfServerProtocol;
import com.genesyslab.platform.configuration.protocol.types.CfgAppType;
import com.genesyslab.platform.configuration.protocol.types.CfgObjectType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SdkChangeListener implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(SdkChangeListener.class);

    private final MonitorConfig.ConfigServerConfig config;
    private final String password;
    private final ChangeEventIngestor ingestor;
    private final ObjectCache cache;
    private final ChangeStore store;

    private IConfService confService;
    private ObjectNameResolver nameResolver;
    private Subscription subscription;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread connectorThread;

    private final Subscriber<ConfEvent> subscriber = new AllConfEventsSubscriber();

    public SdkChangeListener(
            MonitorConfig.ConfigServerConfig config,
            String password,
            ChangeEventIngestor ingestor,
            ObjectCache cache,
            ChangeStore store) {
        this.config = config;
        this.password = password;
        this.ingestor = ingestor;
        this.cache = cache;
        this.store = store;
    }

    public void start() {
        if (!config.enabled) {
            LOG.info("Configuration Server SDK listener is disabled in config");
            return;
        }
        if (!running.compareAndSet(false, true)) {
            return;
        }
        connectorThread = new Thread(this::connectLoop, "sdk-listener");
        connectorThread.setDaemon(true);
        connectorThread.start();
    }

    private void connectLoop() {
        while (running.get()) {
            try {
                connectOnce();
                while (running.get() && confService != null
                        && confService.getProtocol().getState() == ChannelState.Opened) {
                    Thread.sleep(2000);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                LOG.error("SDK connection failed: {}", e.getMessage());
                try {
                    store.markDisconnect("SDK", Instant.now());
                } catch (Exception ex) {
                    LOG.warn("Could not update ingest state", ex);
                }
                ActivityLog.get().append("warn", "Configuration Server disconnected; reconnecting…");
                sleepQuiet(5000);
            } finally {
                teardown();
            }
        }
    }

    private void connectOnce() throws ConfigException, ProtocolException, InterruptedException {
        Endpoint endpoint = new Endpoint(
                "altoid-cs",
                config.primary.host,
                config.primary.port);
        ConfServerProtocol protocol = new ConfServerProtocol(endpoint);
        protocol.setClientName(config.clientName);
        protocol.setClientApplicationType(resolveAppType(config.clientAppType));
        protocol.setUserName(config.user);
        protocol.setUserPassword(password);

        confService = ConfServiceFactory.createConfService(protocol);
        nameResolver = new ObjectNameResolver(confService, cache);
        confService.register(subscriber);
        protocol.open();

        NotificationQuery query = new NotificationQuery();
        subscription = confService.subscribe(query);

        try {
            store.updateIngestState("SDK", "CONNECTED", Instant.now(), "Connected to " + endpoint);
        } catch (java.sql.SQLException e) {
            LOG.warn("Could not update ingest state", e);
        }
        LOG.info("Connected to Configuration Server at {}:{}", config.primary.host, config.primary.port);
        ActivityLog.get().append(
                "info",
                "Connected to Configuration Server at " + config.primary.host + ":" + config.primary.port);
    }

    private void onConfEvent(ConfEvent event) {
        if (confService == null || nameResolver == null) {
            return;
        }
        try {
            CfgObjectType objectTypeEnum = event.getObjectType();
            String objectType = String.valueOf(objectTypeEnum);
            int objectDbid = event.getObjectId();
            ConfEvent.EventType eventType = event.getEventType();
            ChangeOperation op = ChangeOperation.fromSdkEventType(eventType.name());

            Map<String, String> priorProperties = loadPriorProperties(objectType, objectDbid);
            Object payload = event.getCfgObject();

            List<ChangeEventRecord.PropertyChange> changes = DeltaChangeExtractor.buildPropertyChanges(
                    op, payload, priorProperties, nameResolver);

            String objectName = resolveObjectName(objectTypeEnum, objectDbid, payload, priorProperties);

            if (eventType == ConfEvent.EventType.ObjectDeleted) {
                cache.remove(objectType, objectDbid);
            } else {
                ICfgObject current = retrieveQuiet(objectTypeEnum, objectDbid);
                Map<String, String> newProperties;
                if (current != null) {
                    nameResolver.register(current);
                    objectName = firstNonEmpty(CfgObjectSupport.extractName(current), objectName);
                    newProperties = CfgChangeFlattener.extractSnapshot(current);
                    Map<String, String> acl = CfgAclSupport.readFlattenedAcl(current, nameResolver);
                    newProperties.putAll(acl);
                    if (op != ChangeOperation.CREATE) {
                        changes.addAll(CfgAclSupport.diffPermissions(priorProperties, acl, nameResolver));
                    } else if (!acl.isEmpty()) {
                        for (Map.Entry<String, String> ace : acl.entrySet()) {
                            changes.add(new ChangeEventRecord.PropertyChange(
                                    ace.getKey(), null, ace.getValue()));
                        }
                    }
                } else if (CfgChangeFlattener.isDeltaObject(payload)) {
                    newProperties = mergeProperties(priorProperties, CfgChangeFlattener.extractDeltaChanges(payload));
                } else {
                    newProperties = CfgChangeFlattener.extractSnapshot(payload);
                }
                cache.put(new ObjectCache.CachedObject(objectType, objectDbid, objectName, newProperties));
                persistSnapshot(objectType, objectDbid, objectName, newProperties);
            }

            changes = dedupePropertyChanges(changes);
            if (op == ChangeOperation.UPDATE && changes.isEmpty()) {
                LOG.trace("Skipping empty SDK update for {}:{}", objectType, objectDbid);
                return;
            }

            ChangeEventRecord record = ChangeEventRecord.provisionalSdk(
                    op, objectType, objectDbid, objectName, changes);
            // Platform SDK notifications do not carry the human operator; audit backfill supplies user later.
            record.userName = null;
            ingestor.ingest(record);
        } catch (Exception e) {
            LOG.error("Error handling ConfEvent", e);
        }
    }

    private Map<String, String> loadPriorProperties(String objectType, int objectDbid) throws java.sql.SQLException {
        Optional<ObjectCache.CachedObject> cached = cache.get(objectType, objectDbid);
        if (cached.isPresent() && !cached.get().properties.isEmpty()) {
            return new HashMap<>(cached.get().properties);
        }
        Optional<String> json = store.loadObjectSnapshot(objectType, objectDbid);
        if (json.isPresent()) {
            ObjectSnapshotCodec.Decoded decoded = ObjectSnapshotCodec.decode(json.get());
            if (!decoded.properties.isEmpty()) {
                return new HashMap<>(decoded.properties);
            }
        }
        if (cached.isPresent()) {
            return new HashMap<>(cached.get().properties);
        }
        return new HashMap<>();
    }

    private String resolveObjectName(
            CfgObjectType objectTypeEnum,
            int objectDbid,
            Object payload,
            Map<String, String> prior) {
        String fromPayload = CfgObjectSupport.extractName(payload);
        if (fromPayload != null) {
            return fromPayload;
        }
        if (prior != null && prior.containsKey("name")) {
            return prior.get("name");
        }
        String display = nameResolver.resolve(objectTypeEnum, objectDbid);
        if (display.startsWith("#")) {
            return null;
        }
        int idx = display.lastIndexOf(" (DBID ");
        return idx > 0 ? display.substring(0, idx) : display;
    }

    private ICfgObject retrieveQuiet(CfgObjectType type, int dbid) {
        try {
            return confService.retrieveObject(type, dbid);
        } catch (ConfigException e) {
            LOG.debug("retrieveObject {}:{} failed: {}", type, dbid, e.getMessage());
            return null;
        }
    }

    private static Map<String, String> mergeProperties(Map<String, String> prior, Map<String, String> delta) {
        Map<String, String> merged = new HashMap<>(prior);
        merged.putAll(delta);
        return merged;
    }

    private void persistSnapshot(
            String objectType,
            int objectDbid,
            String objectName,
            Map<String, String> properties) {
        try {
            store.saveObjectSnapshot(
                    objectType,
                    objectDbid,
                    null,
                    objectName,
                    ObjectSnapshotCodec.encode(objectName, properties));
        } catch (Exception e) {
            LOG.debug("Snapshot persist failed", e);
        }
    }

    private static List<ChangeEventRecord.PropertyChange> dedupePropertyChanges(
            List<ChangeEventRecord.PropertyChange> input) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        java.util.LinkedHashMap<String, ChangeEventRecord.PropertyChange> byPath = new java.util.LinkedHashMap<>();
        for (ChangeEventRecord.PropertyChange c : input) {
            if (c.path != null) {
                byPath.put(c.path, c);
            }
        }
        return new java.util.ArrayList<>(byPath.values());
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.isEmpty()) {
            return a;
        }
        return b;
    }

    private void teardown() {
        try {
            if (confService != null) {
                if (subscription != null) {
                    try {
                        confService.unsubscribe(subscription);
                    } catch (ConfigException e) {
                        LOG.debug("Unsubscribe failed", e);
                    }
                }
                confService.unregister(subscriber);
                if (confService.getProtocol().getState() != ChannelState.Closed) {
                    confService.getProtocol().close();
                }
                ConfServiceFactory.releaseConfService(confService);
            }
        } catch (Exception e) {
            LOG.debug("Teardown error", e);
        } finally {
            confService = null;
            nameResolver = null;
            subscription = null;
        }
    }

    private static int resolveAppType(String name) {
        try {
            return CfgAppType.valueOf(name).ordinal();
        } catch (IllegalArgumentException e) {
            LOG.warn("Unknown clientAppType {}, using CFGSCE", name);
            return CfgAppType.CFGSCE.ordinal();
        }
    }

    private static void sleepQuiet(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private final class AllConfEventsSubscriber implements Subscriber<ConfEvent> {
        @Override
        public void handle(ConfEvent event) {
            SdkChangeListener.this.onConfEvent(event);
        }

        @Override
        public Predicate<ConfEvent> getFilter() {
            return null;
        }
    }

    /**
     * Re-reads Configuration Server state for objects already present in the change store (lightweight
     * snapshot refresh, not a full config export).
     *
     * @return number of objects refreshed, or -1 if not connected
     */
    public int refreshKnownObjectSnapshots() {
        if (confService == null || confService.getProtocol().getState() != ChannelState.Opened) {
            return -1;
        }
        int count = 0;
        try {
            for (ChangeStore.ObjectKey key : store.listKnownObjectKeys()) {
                CfgObjectType type;
                try {
                    type = CfgObjectType.valueOf(key.objectType);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                ICfgObject obj = retrieveQuiet(type, key.objectDbid);
                if (obj == null) {
                    continue;
                }
                nameResolver.register(obj);
                String objectName = CfgObjectSupport.extractName(obj);
                Map<String, String> props = CfgChangeFlattener.extractSnapshot(obj);
                cache.put(new ObjectCache.CachedObject(
                        key.objectType, key.objectDbid, objectName, props));
                persistSnapshot(key.objectType, key.objectDbid, objectName, props);
                count++;
            }
        } catch (Exception e) {
            LOG.warn("Known-object snapshot refresh failed: {}", e.getMessage());
        }
        LOG.info("Refreshed {} known object snapshot(s) from Configuration Server", count);
        return count;
    }

    public boolean isConnected() {
        return confService != null && confService.getProtocol().getState() == ChannelState.Opened;
    }

    @Override
    public void close() {
        running.set(false);
        if (connectorThread != null) {
            connectorThread.interrupt();
            teardown();
        }
    }
}