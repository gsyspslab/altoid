package com.altoid.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ConfigLoader {
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
            .registerModule(new JavaTimeModule());

    private ConfigLoader() {}

    public static MonitorConfig load(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            return YAML.readValue(in, MonitorConfig.class);
        }
    }

    public static String resolvePassword(MonitorConfig config) {
        String env = System.getenv("ALTOID_CS_PASSWORD");
        if (env != null && !env.isEmpty()) {
            return env;
        }
        String prop = System.getProperty("altoid.cs.password");
        if (prop != null && !prop.isEmpty()) {
            return prop;
        }
        return System.getenv().getOrDefault("GENESYS_CS_PASSWORD", "");
    }
}