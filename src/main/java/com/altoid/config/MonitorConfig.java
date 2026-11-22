package com.altoid.config;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public final class MonitorConfig {
    public MonitorRoot monitor = new MonitorRoot();

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class MonitorRoot {
        /**
         * Logical environment label (e.g. {@code dev}, {@code lab}). Shown in the UI; each environment
         * should use its own database and audit directories via {@link DatabaseConfig#path} and
         * {@link AuditXmlConfig#dropDir}.
         */
        public String environment;
        public ConfigServerConfig configServer = new ConfigServerConfig();
        public HttpConfig http = new HttpConfig();
        public DatabaseConfig database = new DatabaseConfig();
        public ReconcileConfig reconcile = new ReconcileConfig();
        public String csTimeZone = "UTC";
        public int retentionDays = 400;
        public MaskingConfig masking = new MaskingConfig();
        public AuditXmlConfig auditXml = new AuditXmlConfig();
        public UiConfig ui = new UiConfig();
        public SnapshotConfig snapshot = new SnapshotConfig();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class ConfigServerConfig {
        public boolean enabled = true;
        public EndpointConfig primary = new EndpointConfig();
        public EndpointConfig backup;
        public String clientName = "default";
        public String clientAppType = "CFGSCE";
        public String user = "default";
        public boolean tls = false;
        public String trackedTypes = "ALL";
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class EndpointConfig {
        public String host = "localhost";
        public int port = 2020;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class HttpConfig {
        public String host = "127.0.0.1";
        public int port = 8080;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class DatabaseConfig {
        public String path = "data/altoid.db";
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class ReconcileConfig {
        public int matchToleranceSeconds = 10;
        public int graceMinutes = 15;
        public int backfillOverlapMinutes = 5;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class MaskingConfig {
        public List<String> keyPatterns = new ArrayList<>(List.of(
                "password", "passwd", "secret", "token", "key"));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class AuditXmlConfig {
        public boolean enabled = false;
        public String dropDir = "data/audit/incoming";
        public int pollSeconds = 60;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class SnapshotConfig {
        /** When true, snapshot refresh APIs and onStartup (if set) are allowed. */
        public boolean enabled = false;
        /** Refresh object cache from Configuration Server for objects already seen in the DB. */
        public boolean onStartup = false;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class UiConfig {
        /** Initial theme when the browser has no saved preference: {@code light} or {@code dark}. */
        public String defaultTheme = "light";

        public static String normalizeTheme(String value) {
            if (value == null) {
                return "light";
            }
            String v = value.trim().toLowerCase();
            if ("dark".equals(v)) {
                return "dark";
            }
            return "light";
        }
    }

    public Path databasePath() {
        return Path.of(monitor.database.path);
    }
}