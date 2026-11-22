package com.altoid.ingest.audit;

import com.altoid.web.ActivityLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

public final class AuditXmlDirectoryPoller implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(AuditXmlDirectoryPoller.class);

    private final AuditXmlFileProcessor processor;
    private final int pollSeconds;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread thread;

    public AuditXmlDirectoryPoller(AuditXmlFileProcessor processor, int pollSeconds) {
        this.processor = processor;
        this.pollSeconds = Math.max(5, pollSeconds);
    }

    public void start() throws java.io.IOException {
        processor.ensureDirectories();
        if (!running.compareAndSet(false, true)) {
            return;
        }
        thread = new Thread(this::loop, "audit-xml-poller");
        thread.setDaemon(true);
        thread.start();
        LOG.info("Audit XML poller watching {} every {}s", processor.incomingDirectory(), pollSeconds);
    }

    private void loop() {
        while (running.get()) {
            try {
                pollOnce();
            } catch (Exception e) {
                LOG.warn("Audit directory poll error: {}", e.getMessage());
            }
            sleep(pollSeconds * 1000L);
        }
    }

    private void pollOnce() throws java.io.IOException {
        Path dir = processor.incomingDirectory();
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.xml")) {
            for (Path file : stream) {
                if (Files.isRegularFile(file)) {
                    ActivityLog.get().append("info", "Processing audit XML from drop folder: " + file.getFileName());
                    processor.processPath(file);
                }
            }
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        running.set(false);
        if (thread != null) {
            thread.interrupt();
        }
    }
}