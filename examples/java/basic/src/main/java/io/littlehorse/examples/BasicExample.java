package io.littlehorse.examples;

import io.littlehorse.sdk.common.config.LHConfig;
import io.littlehorse.sdk.wfsdk.WfRunVariable;
import io.littlehorse.sdk.wfsdk.Workflow;
import io.littlehorse.sdk.worker.LHTaskWorker;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Properties;

/*
 * This is a simple example, which does two things:
 * 1. Declare an "input-name" variable of type String
 * 2. Pass that variable into the execution of the "greet" task.
 */
public class BasicExample {

    public static Workflow getWorkflow(LHConfig config) {
        return Workflow.newWorkflow(
                "example-basic",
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
        // Build once so registration and the worker reuse the channel for the same endpoint.
        LHConfig config =
                LHConfig.newBuilder().loadFromProperties(getConfigProps()).build();
        Workflow workflow = getWorkflow(config);
        LHTaskWorker worker = getTaskWorker(config);

        worker.registerTaskDef();
        workflow.registerWfSpec(config.getBlockingStub());
        worker.start();
    }
}
