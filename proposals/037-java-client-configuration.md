# Proposal: Separating Configuration from Client State in the Java SDK

- [Proposal: Separating Configuration from Client State in the Java SDK](#proposal-separating-configuration-from-client-state-in-the-java-sdk)
  - [Background](#background)
  - [Proposed Solution](#proposed-solution)
    - [Why a second `LHConfig`?](#why-a-second-lhconfig)
    - [Java SDK Changes](#java-sdk-changes)
      - [`LHConfig`](#lhconfig)
      - [`LHClient`](#lhclient)
    - [Task Workers and Workflows](#task-workers-and-workflows)
      - [Worker IDs](#worker-ids)
      - [Shutdown](#shutdown)
  - [Backwards Compatibility](#backwards-compatibility)
    - [Migrating in 1.x](#migrating-in-1x)
      - [Frameworks and Test Utilities](#frameworks-and-test-utilities)
    - [Possible Changes in 2.0](#possible-changes-in-20)
  - [Alternatives](#alternatives)

Author: Jacob Snarr

## Background

We recently ran into a race condition in the Java SDK when starting two Task Workers with the same `LHConfig`. If `LHW_TASK_WORKER_ID` was unset, both Workers could call `getTaskWorkerId()` and generate different IDs before either saved one to the config.

Suppose the Workers registered as `worker-a` and `worker-b`, and `worker-b` wrote its ID last. If we stopped both Workers and recreated them with that config, they'd both register as `worker-b`.

On a multi-host cluster, the Server could still assign a host to `worker-a`, leaving Tasks waiting on a Worker that had stopped polling. The Server checks for inactive Workers on each heartbeat for that `TaskDef` and removes those it hasn't heard from in at least 90 seconds.

We fixed the race in [#2618](https://github.com/littlehorse-enterprises/littlehorse/pull/2618) by synchronizing the lookup and initialization of defaults, but simply calling a getter can still modify the config.

For instance, `config.getBlockingStub()` caches a gRPC channel for the configured host and port without giving the application a way to close it. With OAuth enabled, `LHConfig` also holds the OAuth client and the credentials provider that caches and refreshes access tokens.

## Proposed Solution

To let users share an immutable configuration without also sharing connections, we'll split `LHConfig` into two final classes in `io.littlehorse.sdk.client`.

- `LHConfig` holds the application's settings and their defaults, including a Worker ID if the user configured one.
- `LHClient` owns the gRPC channels, OAuth token cache and default Worker ID. Applications close the client when they're done using its connections.

If we stop a `greet` Worker and start another using the same client's default ID, the Server can reuse the existing registration for `greet`.

We can implement [#2636](https://github.com/littlehorse-enterprises/littlehorse/issues/2636) in the Java SDK and test utilities without changing protobuf or the LH Server.

### Why a second `LHConfig`?

We could put an `LHClient` inside the existing `LHConfig` to keep `config.getBlockingStub()` working, but then the config would still own the connections.

Making `LHConfig` final would break subclasses that modify properties or override getters. Even changing the return type of `getTaskWorkerId()` from `String` to `Optional<String>` would break applications already compiled against the SDK.

By using a separate package, we can leave `io.littlehorse.sdk.common.config.LHConfig` intact throughout 1.x.

### Java SDK Changes

#### `LHConfig`

```java
import io.littlehorse.sdk.client.LHConfig;

LHConfig config = LHConfig.newBuilder().loadFromEnvVariables().build();
```

The builder loads only the sources you specify, and later values override earlier ones. For example, calling `loadFromEnvVariables()` after loading a properties file lets you override the file's `LHC_API_HOST` setting with an environment variable.

Each `build()` resolves defaults and validates all recognized `LHC_*` and `LHW_*` settings, even in applications that never start a Worker. Later changes to the builder won't affect that config.

- Leave `LHW_TASK_WORKER_ID` unset if you want a generated ID, since a blank value fails validation.
- `build()` rejects incomplete mTLS or OAuth credentials and gRPC certificates supplied with `PLAINTEXT`. The OAuth CA is independent of the gRPC settings.

Applications own their registered adapters and interceptors, which must be thread-safe since clients can share them. If we adopt [Proposal 036](https://github.com/littlehorse-enterprises/littlehorse/pull/2713), both builders will support `setJsonCodec()` under the same rules.

#### `LHClient`

```java
import io.littlehorse.sdk.client.LHClient;

try (LHClient client = LHClient.open(config)) {
    var task = client.getTaskDef("greet");
}
```

Applications can reuse a single `LHClient` across threads or open independent clients with the same `LHConfig`. Both `build()` and `open()` work offline because the client waits until first use to read certificates and open channels, then fetches OAuth tokens as needed.

- `client.getConfig()` returns the immutable `LHConfig` passed to `open()`.
- `getBlockingStub()`, `getAsyncStub()` and `getFutureStub()` still accept the host, port and Tenant options.

### Task Workers and Workflows

We can compile a Workflow offline by passing the type adapter registry to `Workflow.create()`. In this example we use one client to register the Workflow and run the `greet` Worker.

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

#### Worker IDs

Unless `LHW_TASK_WORKER_ID` supplies a default, `LHClient.open(config)` generates one random Worker ID for the lifetime of the client.

The Server groups Workers by `TaskDef`, so `greet` and `send-email` Workers can share an ID. To run a second `greet` Worker concurrently, give it a distinct ID with `LHTaskWorker.usingClient(tasks, "greet", "worker-1", client)`.

For more concurrency within one Worker, increase `LHW_NUM_WORKER_THREADS`. Workers sharing a client use the same settings for thread count and in-flight Tasks.

- `worker.getTaskWorkerId()` returns the effective ID as soon as the Worker is constructed. The new `config.getTaskWorkerId()` returns only the configured ID, or `Optional.empty()` if none was supplied.
- Users can construct a Worker and register its `TaskDef` without reserving an ID. On `start()`, the client atomically reserves the ID for the resolved `TaskDef` and rejects duplicates.
- A failed `start()` releases only the reservation it acquired, while a Worker retrying a heartbeat keeps its reservation.
- To preserve an ID across clients or process restarts, configure a stable ID per replica and stop the previous Worker before reusing its ID.

#### Shutdown

In the `try` block above, we declare the client first so Java closes the Worker while it can still report results.

- For Workers created with `usingClient()`, `close()` stops heartbeats and polling, then waits up to 30 seconds for Tasks and result reports, including retries. To change the timeout, use `closeWithTimeout(Duration)`, which returns `void` and declares no checked exceptions.
- On timeout the Worker cancels pending reports and retries. The Server may schedule an unreported Task again even if the original invocation is still running.
- Both close methods leave the client open and release the ID before returning, even on timeout. Wait for the call to return before starting a replacement. Late callbacks from the old Worker can't resume polling or reporting.

`LHClient` implements `AutoCloseable`. Its `public void close()` releases resources, declares no checked exceptions and is safe to call repeatedly. Closing the client early stops its Workers, cancels outstanding calls and prevents further calls through any of its stubs.

## Backwards Compatibility

### Migrating in 1.x

Existing applications can continue using `io.littlehorse.sdk.common.config.LHConfig` without recompiling. We'll keep its constructors, builder, subclass hooks, lazy defaults, stub methods and all Worker and Workflow APIs that accept it.

Workers created with the existing `LHConfig` still share one ID per config, and neither `close()` nor `closeWithTimeout(Duration)` waits for their Tasks to finish.

**Migrate Workflow creation and registration together.** Since a gRPC stub doesn't supply type adapters, replacing only `registerWfSpec(config)` with `registerWfSpec(client.getBlockingStub())` could turn a UUID mapped to `INT` into a `STR`. Pass the registry to `Workflow.create()` even when replacing `Workflow.newWorkflow(name, fn)`.

| Existing API | New API |
|--------------|---------|
| `new LHConfig()` | `LHConfig.newBuilder().loadFromEnvVariables().build()` |
| `config.getBlockingStub()`, `config.getTaskDef(name)` | `client.getBlockingStub()`, `client.getTaskDef(name)` |
| `config.getTaskWorkerId()` | `worker.getTaskWorkerId()` |
| `new LHTaskWorker(tasks, name, config)` | `LHTaskWorker.usingClient(tasks, name, client)` |
| `Workflow.newWorkflow(name, fn, config)` then `registerWfSpec(config)` | `Workflow.create(name, fn, config.getTypeAdapterRegistry())` then `registerWfSpec(client.getBlockingStub())` |
| `inline.compileWorkflow(config)` | `inline.compileWithAdapters(config.getTypeAdapterRegistry())` |

If both `LHConfig` classes appear in the same file, import one and fully qualify the other. Reuse the original sources and registrations, checking for subclass overrides that won't carry over.

#### Frameworks and Test Utilities

- Frameworks can still discover supported settings through `LHConfig.configNames()`.
- `Workflow.create()` and `LHTaskWorker.usingClient()` accept an optional placeholder map. With or without an explicit Worker ID, `usingClient()` also accepts a custom `LHTaskMethodResolver` after the map.
- `@WithWorkers` and `@LHTaskMethod` use legacy Workers unless the test requests an `LHClient`. Both then use that client even if the test also requests the legacy `LHConfig`. The extension closes Workers before closing any clients it created.

### Possible Changes in 2.0

Before deprecating the existing `LHConfig` and the APIs that accept it in 1.x, we'll document and test replacements for callers, subclasses, framework integrations and test utilities.

If we remove these APIs in 2.0, applications still using them will need to migrate and recompile. The new classes keep their names and package even if we defer removal.

## Alternatives

| Alternative | Tradeoff |
|-------------|----------|
| Make the existing `LHConfig` immutable. | Subclasses can modify properties and override getters, so freezing the settings would change their behavior. |
| Call the new class `LHClientConfig`. | This avoids import conflicts during migration, but `LHConfig` also covers Worker settings and offline Workflow compilation. |
| Generate an ID per Worker. | The Server could keep assigning hosts to the old ID after we replace a Worker. |
| Make `LHConfig` closeable. | Closing the config for one Worker would close the connections used by every Worker sharing it. |
