## Running GrpcInterceptorExample

This example shows how to configure a custom gRPC `ClientInterceptor` for the
LittleHorse Java client SDK.

Register the interceptor once on the builder. In
[`GrpcInterceptorExample.java`](./src/main/java/io/littlehorse/examples/GrpcInterceptorExample.java),
the worker and the blocking stub used to register the workflow share one `LHConfig`.

```java
PrometheusMeterRegistry prometheusRegistry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
MetricCollectingClientInterceptor interceptor = new MetricCollectingClientInterceptor(prometheusRegistry);

LHConfig config = LHConfig.newBuilder()
        .loadFromProperties(getConfigProps())
        .addClientInterceptor(interceptor)
        .build();
```

The constructor `new LHConfig(props, interceptor)` also works.
If the worker polls a different host or port, the SDK creates a separate channel
with the same interceptor. Micrometer records calls on both channels, even when
`LHC_GRPC_RESOURCE_EXHAUSTED_RETRY` is `false`. Javalin serves the metrics for
Prometheus to scrape.

> **Note:** This example starts a Javalin web server on port `8080` and serves the
> metrics at `/metrics`. Make sure that port `8080` is free before running it.

Let's run the example in `GrpcInterceptorExample.java`:

```
./gradlew example-grpc-interceptor:run
```

In another terminal, use `lhctl` to run the workflow:

```
# Here, we specify that the "input-name" variable = "Obi-Wan"
lhctl run example-grpc-interceptor input-name Obi-Wan
```

After running the workflow, scrape the metrics endpoint to see the collected
gRPC client metrics:

```
curl http://localhost:8080/metrics
```

The output will include `grpc.client.*` metrics tagged by service, method,
method type, and status code.

