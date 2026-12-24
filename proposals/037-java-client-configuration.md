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
    - [Possible Changes in 2.0](#possible-changes-in-20)
  - [Alternatives](#alternatives)

Author: Jacob Snarr

## Background

We recently ran into a race condition when starting multiple Task Workers with the same `LHConfig`. If `LHW_TASK_WORKER_ID` was unset, two Workers could call `getTaskWorkerId()` at the same time and generate different IDs. Both IDs could reach the Server, but `LHConfig` kept only the last one.

If we restarted those Workers with the same `LHConfig`, both would use the ID it had saved. The Server could still have a host assigned to the other ID, leaving Tasks waiting for a Worker that was no longer polling.

We fixed the race in [#2618](https://github.com/littlehorse-enterprises/littlehorse/pull/2618) by synchronizing the lookup and initialization of default values.

**But why does calling a getter on `LHConfig` change the config in the first place?**

The host and port of an LH Server are configuration. An open gRPC channel to that Server is runtime state.

Once built, `LHConfig` should be immutable and free of runtime state. Today it stores the generated Worker ID, caches gRPC channels and holds an OAuth client and a credentials provider that caches and refreshes access tokens. Users have no way to close those channels through `LHConfig`.

## Proposed Solution

We'll split the responsibilities of `LHConfig` between two final classes in `io.littlehorse.sdk.client`.

- `LHConfig` is an immutable snapshot of the settings and their defaults, including an optional Worker ID.
- `LHClient` owns the gRPC channels and OAuth token cache. The application closes the client when it's done using those connections.

The two Workers from the example above can now share a connection without sharing an identity. If we don't configure a Worker ID, each Worker generates its own and keeps it for its lifetime.

[#2636](https://github.com/littlehorse-enterprises/littlehorse/issues/2636) tracks the Java SDK changes. No protobuf or LH Server changes are required.

### Why a second `LHConfig`?

Existing applications call `config.getBlockingStub()` without creating a client. Removing that method would break them. Storing an `LHClient` inside the existing `LHConfig` would preserve those calls, but the config would still own the connections.

Consider `getTaskWorkerId()` again. Today it returns a `String`, generating an ID if necessary. The new `LHConfig` returns an `Optional<String>` so the Worker can tell when to generate its own ID. Changing the return type in place would break applications already compiled against the SDK.

By putting the new `LHConfig` in a separate package, we can leave `io.littlehorse.sdk.common.config.LHConfig` and its subclasses alone in 1.x. Users can migrate one Worker or Workflow at a time.

### Java SDK Changes

#### `LHConfig`

```java
import io.littlehorse.sdk.client.LHConfig;

LHConfig config = LHConfig.newBuilder().loadFromEnvVariables().build();
```

- Load sources explicitly. Later values win. Each `build()` resolves defaults and captures an independent snapshot.
- `build()` validates recognized `LHC_*` and `LHW_*` settings, even without Workers. For example, a blank `LHW_TASK_WORKER_ID` fails validation. Omit it to let each Worker choose its ID.
- Incomplete mTLS or OAuth credentials and gRPC certificates with `PLAINTEXT` fail validation. The OAuth CA is independent of gRPC.
- Applications own registered adapters and interceptors. These must be thread-safe. If we adopt [Proposal 036](https://github.com/littlehorse-enterprises/littlehorse/pull/2713), both builders will support `setJsonCodec()` under the same rules.

#### `LHClient`

```java
import io.littlehorse.sdk.client.LHClient;

try (LHClient client = LHClient.open(config)) {
    var task = client.getTaskDef("greet");
}
```

- Reuse one thread-safe client across calls. Each `open(config)` creates an independent client.
- `client.getConfig()` returns the immutable `LHConfig` used to open the client.
- Both `build()` and `open()` work offline. The client reads certificates and opens channels on first use, then fetches tokens as needed.
- `getBlockingStub()`, `getAsyncStub()` and `getFutureStub()` retain the host, port and Tenant options.

### Task Workers and Workflows

Workflows can compile offline using the adapter registry. Registration and Task Workers can share a client.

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

- `LHTaskWorker.usingClient(tasks, "greet", "worker-1", client)` overrides `LHW_TASK_WORKER_ID` for one Worker. If neither supplies an ID, the Worker generates one for its lifetime. `worker.getTaskWorkerId()` returns the effective ID.
- `start()` rejects duplicate IDs for the same resolved `TaskDef` on one client. Registration alone reserves nothing. A failed start or completed shutdown releases the Worker's reservation.
- Applications coordinate explicit IDs across clients and processes. Workers sharing a client use the same settings for thread count and in-flight Tasks.

#### Shutdown

- **Close Workers first.** For Workers created with `usingClient()`, `close()` stops polling and waits up to 30 seconds for Tasks and result reports, including retries. `closeWithTimeout(Duration)` overrides the timeout, returns `void` and declares no checked exceptions.
- **On timeout**, the Worker cancels pending reports and releases its ID reservation before returning. Unreported Tasks may run again. Closing a Worker always leaves its client open.
- **Close the client last.** `LHClient` implements `AutoCloseable`. Its `public void close()` releases its resources, declares no checked exceptions and is safe to repeat.
- Closing the client early stops its Workers and cancels outstanding calls. New calls fail even through previously obtained stubs.

## Backwards Compatibility

### Migrating in 1.x

Existing applications can keep using `io.littlehorse.sdk.common.config.LHConfig` without recompiling. We preserve its constructors, builder, subclass hooks, stub methods, lazy defaults and all Worker and Workflow APIs that accept it. Legacy Workers still share one ID per config. Both `close()` and `closeWithTimeout(Duration)` shut them down without waiting for Tasks.

**Migrate Workflow creation and registration together.** A stub doesn't supply type adapters. Even when replacing `Workflow.newWorkflow(name, fn)`, pass the registry at creation. Otherwise, a UUID mapped to `INT` by an adapter could become a `STR`.

| Existing API | New API |
|--------------|---------|
| `new LHConfig()` | `LHConfig.newBuilder().loadFromEnvVariables().build()` |
| `config.getBlockingStub()`, `config.getTaskDef(name)` | `client.getBlockingStub()`, `client.getTaskDef(name)` |
| `config.getTaskWorkerId()` | `worker.getTaskWorkerId()`. The new config returns `Optional.empty()` when no ID is configured. |
| `new LHTaskWorker(tasks, name, config)` | `LHTaskWorker.usingClient(tasks, name, client)` |
| `Workflow.newWorkflow(name, fn, config)` then `registerWfSpec(config)` | `Workflow.create(name, fn, config.getTypeAdapterRegistry())` then `registerWfSpec(client.getBlockingStub())` |
| `inline.compileWorkflow(config)` | `inline.compileWithAdapters(config.getTypeAdapterRegistry())` |

- **Mixed applications.** Import one `LHConfig` and fully qualify the other. Reuse the original sources and registrations. Subclass overrides don't carry over automatically.
- **Frameworks.** `Workflow.create()` and `LHTaskWorker.usingClient()` accept an optional placeholder map. With or without an explicit Worker ID, `usingClient()` also accepts a custom `LHTaskMethodResolver` after the map. The new `LHConfig` will support `configNames()`.
- **Test utilities.** In 1.x, `@WithWorkers` keeps using legacy Workers with config injection. Tests that opt into `LHClient` injection use Workers created with `usingClient()`. The extension closes Workers before closing clients it created.

### Possible Changes in 2.0

- **Before 2.0**, deprecate the old `LHConfig` and APIs that accept it only after documenting and testing replacements for existing callers, subclasses, framework integrations and test utilities.
- **In 2.0**, we can remove those APIs or defer removal. Remaining callers must migrate and recompile if we remove them. The new classes keep their names and package either way.

## Alternatives

| Alternative | Tradeoff |
|-------------|----------|
| Make the existing `LHConfig` immutable in place. | Subclasses can change properties and override getters. Freezing those values would change their behavior. |
| Make the existing `LHConfig` closeable. | Two Workers sharing settings would still share a connection lifecycle. Closing the config for one would affect both. |
