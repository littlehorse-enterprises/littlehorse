# Proposal: Separating Configuration from Client State in the Java SDK

- [Proposal: Separating Configuration from Client State in the Java SDK](#proposal-separating-configuration-from-client-state-in-the-java-sdk)
  - [Background](#background)
  - [Proposed Solution](#proposed-solution)
    - [Java SDK Changes](#java-sdk-changes)
      - [`LHConfig`](#lhconfig)
      - [`LHClient`](#lhclient)
    - [Task Workers and Workflows](#task-workers-and-workflows)
  - [Backwards Compatibility](#backwards-compatibility)
    - [Migrating in 1.x](#migrating-in-1x)
    - [Possible Changes in 2.0](#possible-changes-in-20)
  - [Alternatives](#alternatives)

Author: Jacob Snarr

## Background

Two Task Workers may need the same connection settings and different Worker IDs. Today, sharing an `LHConfig` also shares its gRPC channels, OAuth tokens and generated Worker ID.

[#2618](https://github.com/littlehorse-enterprises/littlehorse/pull/2618) fixed a race when generating the ID. Reading `getTaskWorkerId()` can still modify the config, and users have no way to close its channels.

## Proposed Solution

We'll introduce two classes in `io.littlehorse.sdk.client` as part of [#2636](https://github.com/littlehorse-enterprises/littlehorse/issues/2636).

- **`LHConfig`** holds immutable settings.
- **`LHClient`** owns the connections and OAuth state for those settings.

This change is specific to the Java SDK. There are no changes to protobuf or the LH Server.

### Java SDK Changes

#### `LHConfig`

```java
import io.littlehorse.sdk.client.LHConfig;

LHConfig config = LHConfig.newBuilder().loadFromEnvVariables().build();
```

- The builder accepts the existing `LHC_*` and `LHW_*` settings. Load sources explicitly, in order. Later values win.
- `build()` resolves defaults and validates settings without reading certificates, opening channels or fetching tokens. Reusing the builder won't change an existing config.
- Applications own registered type adapters and interceptors. These must be thread-safe. If we adopt [Proposal 036](https://github.com/littlehorse-enterprises/littlehorse/pull/2713), both builders will support `setJsonCodec()` under the same rules.

#### `LHClient`

```java
import io.littlehorse.sdk.client.LHClient;

try (LHClient client = LHClient.open(config)) {
    var task = client.getTaskDef("greet");
}
```

- A client is thread-safe. Opening two clients with the same config gives each its own channels and OAuth state.
- `getBlockingStub()`, `getAsyncStub()` and `getFutureStub()` keep the existing host, port and Tenant options.
- `LHClient` implements `AutoCloseable`. Closing it releases its resources and prevents new calls. Repeated calls to `close()` have no effect.

### Task Workers and Workflows

We can compile a Workflow offline with its type adapters, then share one client between registration and a Task Worker.

```java
void run(LHConfig config, Object tasks, CountDownLatch shutdown) throws InterruptedException {
    Workflow workflow = Workflow.create(
            "greet-user", wf -> wf.execute("greet"), config.getTypeAdapterRegistry());

    try (LHClient client = LHClient.open(config);
            LHTaskWorker worker = LHTaskWorker.usingClient(tasks, "greet", client)) {
        worker.registerTaskDef();
        workflow.registerWfSpec(client.getBlockingStub());
        worker.start();
        shutdown.await();
    }
}
```

- **Shutdown.** The Worker closes first. It stops polling and waits for outstanding Tasks up to a timeout. It never closes the shared client.
- **Worker IDs.** Unless `LHW_TASK_WORKER_ID` is set, each Worker generates one ID for its lifetime. A client rejects a second active Worker with the same ID for the same `TaskDef`.
- **Inline Workflows.** Users can also compile an `InlineWorkflow` with the adapter registry without opening a client.

## Backwards Compatibility

### Migrating in 1.x

Existing applications can keep using `io.littlehorse.sdk.common.config.LHConfig` without recompiling. We'll preserve its constructors, builder, subclass hooks, stub methods and the Worker and Workflow APIs that accept it.

| Existing API | New API |
|--------------|---------|
| `new LHConfig()` | `LHConfig.newBuilder().loadFromEnvVariables().build()` |
| `config.getBlockingStub()` | `client.getBlockingStub()` |
| `config.getTaskWorkerId()` generates and stores one ID per config by default. | `config.getTaskWorkerId()` returns `Optional.empty()` unless explicitly configured. |
| `new LHTaskWorker(tasks, name, config)` | `LHTaskWorker.usingClient(tasks, name, client)` |
| `Workflow.newWorkflow(name, fn, config)` | `Workflow.create(name, fn, config.getTypeAdapterRegistry())` |
| `workflow.registerWfSpec(config)` | `workflow.registerWfSpec(client.getBlockingStub())` |

- Import `io.littlehorse.sdk.client.LHConfig` explicitly. Reuse the original configuration sources, adapters and interceptors. The new class is final, so subclass overrides don't carry over.
- Check settings at startup. For example, `build()` rejects gRPC certificates configured with `PLAINTEXT`.
- The new factories have distinct names so existing constructor and method calls remain unambiguous.

### Possible Changes in 2.0

- **Before 2.0**, we can deprecate the old `LHConfig` and the Worker and Workflow APIs that accept it once each has a documented replacement.
- **In 2.0**, we can remove those APIs or keep them longer. Removal would require remaining callers to migrate and recompile. The classes in `io.littlehorse.sdk.client` keep their names and package either way.

## Alternatives

| Alternative | Tradeoff |
|-------------|----------|
| Make the existing `LHConfig` immutable in place. | Subclasses can change properties and override getters. Freezing those values would change their behavior. |
| Make the existing `LHConfig` closeable. | Two Workers sharing settings would still share a connection lifecycle. Closing the config for one would affect both. |
