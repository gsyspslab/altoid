package com.altoid.web;

import com.altoid.ingest.audit.AuditXmlFileProcessor;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@MultipartConfig(maxFileSize = 512 * 1024 * 1024L, maxRequestSize = 512 * 1024 * 1024L)
public final class AuditImportServlet extends HttpServlet {
    private final AuditXmlFileProcessor processor;

    public AuditImportServlet(AuditXmlFileProcessor processor) {
        this.processor = processor;
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        try {
            Part part = req.getPart("file");
            if (part == null) {
                resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                writeJson(resp, "{\"error\":\"missing file part\"}");
                return;
            }
            String fileName = part.getSubmittedFileName();
            if (fileName == null || fileName.isEmpty()) {
                fileName = "upload.xml";
            }
            AuditXmlFileProcessor.ProcessResult result =
                    processor.processUpload(part.getInputStream(), fileName);
            String body = String.format(
                    "{\"fileName\":\"%s\",\"imported\":%d,\"skipped\":%d,\"duplicate\":%s}",
                    escape(result.fileName),
                    result.imported,
                    result.skipped,
                    result.duplicate);
            writeJson(resp, body);
        } catch (Exception e) {
            resp.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            writeJson(resp, "{\"error\":\"" + escape(e.getMessage()) + "\"}");
        }
    }

    private static void writeJson(HttpServletResponse resp, String body) throws IOException {
        resp.setContentType("application/json");
        resp.getWriter().write(body);
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "'");
    }
}