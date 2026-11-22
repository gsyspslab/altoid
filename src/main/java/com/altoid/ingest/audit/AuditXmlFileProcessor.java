package com.altoid.ingest.audit;

import com.altoid.config.MonitorConfig;
import com.altoid.ingest.ChangeEventIngestor;
import com.altoid.model.ChangeEventRecord;
import com.altoid.store.ChangeStore;
import com.altoid.web.ActivityLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;

public final class AuditXmlFileProcessor {
    private static final Logger LOG = LoggerFactory.getLogger(AuditXmlFileProcessor.class);

    private final ChangeEventIngestor ingestor;
    private final ChangeStore store;
    private final AuditXmlNormalizer normalizer;
    private final Path incomingDir;
    private final Path processedDir;
    private final Path failedDir;

    public AuditXmlFileProcessor(
            MonitorConfig configRoot,
            ChangeEventIngestor ingestor,
            ChangeStore store) {
        this.ingestor = ingestor;
        this.store = store;
        this.normalizer = new AuditXmlNormalizer(configRoot.monitor.csTimeZone);
        Path drop = Path.of(configRoot.monitor.auditXml.dropDir);
        if (drop.getFileName() != null && "incoming".equalsIgnoreCase(drop.getFileName().toString())) {
            incomingDir = drop;
            processedDir = drop.getParent().resolve("processed");
            failedDir = drop.getParent().resolve("failed");
        } else {
            incomingDir = drop.resolve("incoming");
            processedDir = drop.resolve("processed");
            failedDir = drop.resolve("failed");
        }
    }

    public void ensureDirectories() throws java.io.IOException {
        Files.createDirectories(incomingDir);
        Files.createDirectories(processedDir);
        Files.createDirectories(failedDir);
    }

    public Path incomingDirectory() {
        return incomingDir;
    }

    public ProcessResult processPath(Path file) {
        String fileName = file.getFileName().toString();
        try {
            byte[] bytes = Files.readAllBytes(file);
            return processBytes(bytes, fileName, true, file);
        } catch (Exception e) {
            LOG.error("Failed to process audit file {}", fileName, e);
            try {
                moveToFailed(file);
            } catch (Exception moveEx) {
                LOG.warn("Could not move file to failed/", moveEx);
            }
            return ProcessResult.failed(fileName, e.getMessage());
        }
    }

    public ProcessResult processUpload(InputStream in, String fileName) throws Exception {
        byte[] bytes = in.readAllBytes();
        Path save = incomingDir.resolve(sanitize(fileName));
        Files.write(save, bytes);
        return processBytes(bytes, fileName, false, save);
    }

    private ProcessResult processBytes(byte[] bytes, String logicalName, boolean moveFile, Path sourceFile)
            throws Exception {
        String sha = sha256(bytes);
        boolean fileRescan = store.auditFileAlreadyImported(sha);
        if (fileRescan) {
            LOG.info("Audit file {} re-processed (sha256 {}); refreshing known audit entries",
                    logicalName, sha.substring(0, 12));
        }

        int imported = 0;
        int skipped = 0;
        try (InputStream in = new java.io.ByteArrayInputStream(bytes)) {
            AuditXmlDomParser parser = new AuditXmlDomParser(in);
            for (AuditEntryDto entry : parser) {
                ChangeEventRecord record = normalizer.toChangeEvent(entry);
                if (ingestor.ingest(record)) {
                    imported++;
                } else {
                    skipped++;
                }
            }
        }

        store.recordAuditFile(logicalName, sha, imported, "OK");
        store.updateIngestState(
                "AUDIT_XML",
                "IDLE",
                Instant.now(),
                "Imported " + imported + " events from " + logicalName);
        store.setLastBackfill("AUDIT_XML", Instant.now());

        if (moveFile && sourceFile != null) {
            moveToProcessed(sourceFile);
        }

        LOG.info("Audit XML {}: {} events imported/refreshed, {} skipped", logicalName, imported, skipped);
        String summary = fileRescan
                ? "Re-processed audit XML " + logicalName + " (" + imported + " refreshed, " + skipped + " skipped)"
                : "Ingested audit XML " + logicalName + " (" + imported + " events, " + skipped + " skipped)";
        ActivityLog.get().append("info", summary);
        return new ProcessResult(logicalName, imported, skipped, fileRescan, null);
    }

    private void moveToProcessed(Path file) throws java.io.IOException {
        Path target = processedDir.resolve(file.getFileName());
        Files.move(file, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private void moveToFailed(Path file) throws java.io.IOException {
        Path target = failedDir.resolve(file.getFileName());
        Files.move(file, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private static String sha256(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static String sanitize(String name) {
        if (name == null || name.isEmpty()) {
            return "upload-" + Instant.now().toEpochMilli() + ".xml";
        }
        return name.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    public static final class ProcessResult {
        public final String fileName;
        public final int imported;
        public final int skipped;
        public final boolean duplicate;
        public final String error;

        ProcessResult(String fileName, int imported, int skipped, boolean duplicate, String error) {
            this.fileName = fileName;
            this.imported = imported;
            this.skipped = skipped;
            this.duplicate = duplicate;
            this.error = error;
        }

        static ProcessResult duplicate(String fileName) {
            return new ProcessResult(fileName, 0, 0, true, null);
        }

        static ProcessResult failed(String fileName, String error) {
            return new ProcessResult(fileName, 0, 0, false, error);
        }
    }
}