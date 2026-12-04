package io.littlehorse.canary.infra;

import io.javalin.Javalin;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class WebServer {

    private final int webPort;
    private final List<WebServiceBinder> services = new ArrayList<>();

    public WebServer(final int webPort) {
        this.webPort = webPort;
    }

    public void addService(final WebServiceBinder service) {
        services.add(service);
    }

    public void addServices(final WebServiceBinder... services) {
        for (final WebServiceBinder service : services) {
            addService(service);
        }
    }

    public void start() {
        final Javalin server = Javalin.create(config -> {
            final WebServiceRegistry registry = new WebServiceRegistry(config.routes);
            services.forEach(service -> service.bindTo(registry));
        });
        ShutdownHook.add("Web Server", server::stop);
        server.start(webPort);
        log.info("Web Server Started");
    }
}
