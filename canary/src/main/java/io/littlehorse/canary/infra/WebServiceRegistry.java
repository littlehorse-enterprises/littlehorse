package io.littlehorse.canary.infra;

import io.javalin.config.RoutesConfig;
import io.javalin.http.Handler;

public class WebServiceRegistry {

    private final RoutesConfig routes;

    public WebServiceRegistry(final RoutesConfig routes) {
        this.routes = routes;
    }

    public void get(final String path, final Handler handler) {
        routes.get(path, handler);
    }
}
