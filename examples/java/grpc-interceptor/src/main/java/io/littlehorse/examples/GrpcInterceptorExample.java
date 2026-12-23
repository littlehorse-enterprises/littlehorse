package io.littlehorse.examples;

import io.javalin.Javalin;
import io.javalin.http.ContentType;
import io.littlehorse.sdk.common.config.LHConfig;
import io.littlehorse.sdk.wfsdk.WfRunVariable;
import io.littlehorse.sdk.wfsdk.Workflow;
import io.littlehorse.sdk.worker.LHTaskWorker;
import io.micrometer.core.instrument.binder.grpc.MetricCollectingClientInterceptor;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/*
 * This example shows how to plug a custom gRPC ClientInterceptor into the
 * LittleHorse Java client SDK.
 *
 * Here we use Micrometer's MetricCollectingClientInterceptor to expose gRPC client
 * metrics, and we serve them over an HTTP /metrics endpoint (via Javalin) that
 * Prometheus can scrape.
 */
public class GrpcInterceptorExample {

    private static final Logger log = LoggerFactory.getLogger(GrpcInterceptorExample.class);

    private static final int METRICS_PORT = 8080;
    private static final String METRICS_PATH = "/metrics";

    public static Workflow getWorkflow(LHConfig config) {
        return Workflow.newWorkflow(
                "example-grpc-interceptor",
                wf -> {
                    WfRunVariable theName = wf.declareStr("input-name").searchable();
                    wf.execute("greet", theName);
                },
                config);
    }

    public static Properties getConfigProps() throws IOException {
        Properties props = new Properties();
        File configPath = Path.of(System.getProperty("user.home"), ".config/littlehorse.config")
                .toFile();
        if (configPath.exists()) {
            try (var input = new FileInputStream(configPath)) {
                props.load(input);
            }
        }
        return props;
    }

    public static LHTaskWorker getTaskWorker(LHConfig config) {
        MyWorker executable = new MyWorker();
        LHTaskWorker worker = new LHTaskWorker(executable, "greet", config);

        // Gracefully shutdown
        Runtime.getRuntime().addShutdownHook(new Thread(worker::close));
        return worker;
    }

    public static void main(String[] args) throws IOException {
        // 1. Create a Micrometer registry and a gRPC client interceptor that records metrics.
        PrometheusMeterRegistry prometheusRegistry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        MetricCollectingClientInterceptor interceptor = new MetricCollectingClientInterceptor(prometheusRegistry);

        // 2. Register the interceptor once for every channel this config creates.
        LHConfig config = LHConfig.newBuilder()
                .loadFromProperties(getConfigProps())
                .addClientInterceptor(interceptor)
                .build();

        // 3. Expose the collected gRPC client metrics over an HTTP endpoint Prometheus can scrape.
        Javalin app = Javalin.create(javalinConfig -> javalinConfig.routes.get(
                METRICS_PATH, ctx -> ctx.contentType(ContentType.PLAIN).result(prometheusRegistry.scrape())));
        Runtime.getRuntime().addShutdownHook(new Thread(app::stop));
        app.start(METRICS_PORT);
        log.info("Serving Prometheus metrics at http://localhost:{}{}", METRICS_PORT, METRICS_PATH);

        // 4. Use the same config to collect metrics for registration and worker polling.
        Workflow workflow = getWorkflow(config);
        LHTaskWorker worker = getTaskWorker(config);

        worker.registerTaskDef();
        workflow.registerWfSpec(config.getBlockingStub());
        worker.start();
    }
}
