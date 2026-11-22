package com.altoid;

import com.altoid.config.ConfigLoader;
import com.altoid.config.MonitorConfig;
import com.altoid.ingest.ChangeEventIngestor;
import com.altoid.ingest.Reconciler;
import com.altoid.ingest.ValueMasker;
import com.altoid.ingest.audit.AuditXmlDirectoryPoller;
import com.altoid.ingest.audit.AuditXmlFileProcessor;
import com.altoid.ingest.sdk.ObjectCache;
import com.altoid.ingest.sdk.SdkChangeListener;
import com.altoid.store.ChangeStore;
import com.altoid.web.ActivityLog;
import com.altoid.web.WebServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

public final class AltoidMain {
    private static final Logger LOG = LoggerFactory.getLogger(AltoidMain.class);

    private AltoidMain() {}

    public static void main(String[] args) throws Exception {
        Path configPath = Path.of(args.length > 0 ? args[0] : "config/altoid.yaml");
        MonitorConfig config = ConfigLoader.load(configPath);
        String envLabel = config.monitor.environment != null && !config.monitor.environment.isBlank()
                ? config.monitor.environment
                : "default";
        LOG.info("Environment: {} (config {}, db {})", envLabel, configPath, config.databasePath());
        String password = ConfigLoader.resolvePassword(config);
        if (config.monitor.configServer.enabled && password.isEmpty()) {
            LOG.warn("No Configuration Server password set (ALTOID_CS_PASSWORD). SDK connection may fail.");
        }

        try (ChangeStore store = new ChangeStore(config.databasePath())) {
            ValueMasker masker = new ValueMasker(config.monitor.masking);
            Reconciler reconciler = new Reconciler(store, config.monitor.reconcile);
            ChangeEventIngestor ingestor = new ChangeEventIngestor(store, masker, reconciler);
            ObjectCache cache = new ObjectCache();

            AuditXmlFileProcessor auditProcessor = null;
            AuditXmlDirectoryPoller auditPoller = null;
            if (config.monitor.auditXml.enabled) {
                auditProcessor = new AuditXmlFileProcessor(config, ingestor, store);
                auditProcessor.ensureDirectories();
                auditPoller = new AuditXmlDirectoryPoller(
                        auditProcessor, config.monitor.auditXml.pollSeconds);
                auditPoller.start();
                LOG.info("Audit XML drop folder: {}", auditProcessor.incomingDirectory());
            }

            SdkChangeListener sdk = new SdkChangeListener(
                    config.monitor.configServer,
                    password,
                    ingestor,
                    cache,
                    store);

            sdk.start();

            if (config.monitor.snapshot.enabled && config.monitor.snapshot.onStartup) {
                Thread starter = new Thread(() -> {
                    for (int i = 0; i < 30 && !sdk.isConnected(); i++) {
                        sleepQuiet(1000);
                    }
                    if (sdk.isConnected()) {
                        sdk.refreshKnownObjectSnapshots();
                    }
                }, "snapshot-startup");
                starter.setDaemon(true);
                starter.start();
            }

            final AuditXmlFileProcessor auditForWeb = auditProcessor;
            final AuditXmlDirectoryPoller pollerToClose = auditPoller;
            try (WebServer web = new WebServer(
                    config.monitor.http, config, store, auditForWeb, sdk)) {
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    LOG.info("Shutting down...");
                    sdk.close();
                    if (pollerToClose != null) {
                        pollerToClose.close();
                    }
                }));
                web.start();
                ActivityLog.get().append(
                        "info",
                        "altoid started [" + envLabel + "] — UI at " + web.url(config.monitor.http)
                                + " (db " + config.databasePath() + ")");
                LOG.info("altoid UI at {}", web.url(config.monitor.http));
                LOG.info("Press Ctrl-C to stop.");
                web.join();
            }
        }
    }

    private static void sleepQuiet(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}