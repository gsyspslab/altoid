package com.altoid.web;

import com.altoid.config.MonitorConfig;
import com.altoid.ingest.audit.AuditXmlFileProcessor;
import com.altoid.ingest.sdk.SdkChangeListener;
import com.altoid.store.ChangeStore;
import jakarta.servlet.MultipartConfigElement;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.ContextHandler;
import org.eclipse.jetty.server.handler.ResourceHandler;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;
import org.eclipse.jetty.util.resource.Resource;

public final class WebServer implements AutoCloseable {
    private final Server server;

    public WebServer(
            MonitorConfig.HttpConfig http,
            MonitorConfig config,
            ChangeStore store,
            AuditXmlFileProcessor auditProcessor,
            SdkChangeListener sdk) throws Exception {
        server = new Server();
        ServerConnector connector = new ServerConnector(server);
        connector.setHost(http.host);
        connector.setPort(http.port);
        server.addConnector(connector);
        ServletContextHandler api = new ServletContextHandler(ServletContextHandler.NO_SESSIONS);
        api.setContextPath("/api");
        api.addServlet(new ServletHolder(new ApiServlet(store, config, sdk)), "/*");
        if (auditProcessor != null) {
            ServletHolder holder = new ServletHolder(new AuditImportServlet(auditProcessor));
            holder.getRegistration().setMultipartConfig(new MultipartConfigElement(
                    null,
                    512 * 1024 * 1024L,
                    512 * 1024 * 1024L,
                    0));
            api.addServlet(holder, "/admin/audit/import");
        }

        IndexHandler indexHandler = new IndexHandler(config.monitor.ui);

        ContextHandler staticHandler = new ContextHandler("/");
        ResourceHandler resources = new ResourceHandler();
        resources.setDirAllowed(false);
        resources.setBaseResource(Resource.newClassPathResource("/static"));
        staticHandler.setHandler(resources);

        server.setHandler(new org.eclipse.jetty.server.handler.HandlerList(api, indexHandler, staticHandler));
    }

    public void start() throws Exception {
        server.start();
    }

    public String url(MonitorConfig.HttpConfig http) {
        String host = http.host != null ? http.host.trim() : "127.0.0.1";
        if ("0.0.0.0".equals(host) || "::".equals(host) || "*".equals(host)) {
            return "http://<host-ip>:" + http.port + "/ (all interfaces)";
        }
        return "http://" + host + ":" + http.port + "/";
    }

    public void join() throws InterruptedException {
        server.join();
    }

    @Override
    public void close() throws Exception {
        server.stop();
    }
}