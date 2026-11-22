package com.altoid.web;

import com.altoid.config.MonitorConfig;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.handler.AbstractHandler;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Serves index.html with the configured default theme embedded for first paint (no flash).
 */
public final class IndexHandler extends AbstractHandler {
    private final String defaultTheme;
    private volatile String cachedHtml;

    public IndexHandler(MonitorConfig.UiConfig ui) {
        this.defaultTheme = MonitorConfig.UiConfig.normalizeTheme(ui.defaultTheme);
    }

    @Override
    public void handle(
            String target,
            Request baseRequest,
            HttpServletRequest request,
            HttpServletResponse response) throws IOException, ServletException {
        if (!"/".equals(target) && !"/index.html".equals(target)) {
            return;
        }
        if (!"GET".equalsIgnoreCase(request.getMethod()) && !"HEAD".equalsIgnoreCase(request.getMethod())) {
            return;
        }
        baseRequest.setHandled(true);
        if ("HEAD".equalsIgnoreCase(request.getMethod())) {
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentType("text/html; charset=UTF-8");
            return;
        }
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("text/html; charset=UTF-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(loadHtml());
    }

    private String loadHtml() throws IOException {
        String html = cachedHtml;
        if (html != null) {
            return html;
        }
        try (InputStream in = IndexHandler.class.getResourceAsStream("/static/index.html")) {
            if (in == null) {
                throw new IOException("index.html not found");
            }
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            html = raw.replace("{{DEFAULT_THEME}}", defaultTheme);
            cachedHtml = html;
            return html;
        }
    }
}