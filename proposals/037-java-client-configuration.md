# Proposal: Separating Configuration from Client State in the Java SDK

- [Proposal: Separating Configuration from Client State in the Java SDK](#proposal-separating-configuration-from-client-state-in-the-java-sdk)
  - [Background](#background)
  - [Proposal](#proposal)
    - [Using `LHClient`](#using-lhclient)
    - [Why a second `LHConfig`?](#why-a-second-lhconfig)
  - [Backwards Compatibility](#backwards-compatibility)
    - [Migrating in 1.x](#migrating-in-1x)
    - [Possible Changes in 2.0](#possible-changes-in-20)

Author: Jacob Snarr

## Background

We recently ran into a race condition in the Java SDK where two Task Workers sharing an `LHConfig` could generate different Worker IDs. After a restart, Tasks could sit waiting for a Worker that was no longer polling.

We fixed the race in [#2618](https://github.com/littlehorse-enterprises/littlehorse/pull/2618) by synchronizing access to the defaults in `LHConfig`. We needed a lock because `config.getTaskWorkerId()` generates an ID and writes it back to the config if the user hasn't supplied one.

`LHConfig` also caches gRPC channels and manages the OAuth client and token refreshes. When we pass the same config to two Workers, we end up sharing connections that our application has no way to close.

## Proposal

We should be able to reuse the same configuration throughout an application and decide which parts of it share connections to LittleHorse. To do that, we propose splitting the responsibilities of `LHConfig` between two classes in `io.littlehorse.sdk.client`.

- `LHConfig` would hold an immutable copy of the client and Worker settings, including defaults and any type adapter or interceptor registrations.
- `LHClient` would be a thread-safe client that owns the gRPC channels, OAuth token cache and default Worker ID. We could open several independent clients with the same `LHConfig`.

We can implement [#2636](https://github.com/littlehorse-enterprises/littlehorse/issues/2636) in the Java SDK and test utilities without changing protobuf or the LH Server.

### Using `LHClient`

For example, we could use one `LHClient` to run Task Workers for two registered TaskDefs, `greet` and `send-email`.

```java
LHConfig config = LHConfig.newBuilder().loadFromEnvVariables().build();

try (LHClient client = LHClient.open(config);
        LHTaskWorker greet = LHTaskWorker.usingClient(tasks, "greet", client);
        LHTaskWorker email = LHTaskWorker.usingClient(tasks, "send-email", client)) {
    greet.start();
    email.start();
    shutdown.await();
}
```

We can stop the `greet` Worker without interrupting `send-email`, but closing their shared client cancels outstanding RPCs for both Workers. Since `LHClient` implements `AutoCloseable`, declaring it first in the `try` block lets Java close it after both Workers.

Unless we set `LHW_TASK_WORKER_ID`, the client generates one default Worker ID for its lifetime. Both Workers can use it because they poll for different TaskDefs. To run a second `greet` Worker concurrently, we'd give it a different ID with `LHTaskWorker.usingClient(tasks, "greet", id, client)`.

### Why a second `LHConfig`?

We could wait until 2.0 to make the existing `LHConfig` immutable and move its stub methods to `LHClient`. Anyone who calls those methods or subclasses `LHConfig` to modify its properties would have to migrate that code as part of the upgrade.

Suppose we use a library that calls `config.getBlockingStub()` to register Workflows. Even if we were ready to migrate our Workers, we'd have to wait for that library to support 2.0 before we could use the new client.

Introducing `io.littlehorse.sdk.client.LHConfig` in 1.x lets us migrate our Workers while the library continues to use `io.littlehorse.sdk.common.config.LHConfig`. We'll have to maintain both classes during the transition, and anyone using both in the same file will need to qualify one with its package name.

## Backwards Compatibility

### Migrating in 1.x

Existing applications can continue using the original `LHConfig` and all APIs that accept it without recompiling. To migrate a Worker, we'd import `LHConfig` from `io.littlehorse.sdk.client`, build it from the same settings and pass it to `LHClient.open(config)`.

| Today | With the new Java client |
| --- | --- |
| `new LHConfig()` | `LHConfig.newBuilder().loadFromEnvVariables().build()` |
| `config.getBlockingStub()` | `client.getBlockingStub()` |
| `config.getTaskDef(name)` | `client.getTaskDef(name)` |
| `new LHTaskWorker(tasks, name, config)` | `LHTaskWorker.usingClient(tasks, name, client)` |
| `config.getTaskWorkerId()` to find a Worker's ID | `worker.getTaskWorkerId()` |
| `workflow.registerWfSpec(config)` | Pass the config when creating the Workflow, then call `workflow.registerWfSpec(client.getBlockingStub())`. |

The new `config.getTaskWorkerId()` returns an `Optional<String>` that's empty if we didn't set `LHW_TASK_WORKER_ID`, even after the client has generated an ID.

Today, `registerWfSpec(config)` can pick up custom type adapters from the config. Switching to a gRPC stub without supplying those adapters when we create the Workflow can silently change the types in the compiled WfSpec.

We want to keep the convenience of `Workflow.newWorkflow(name, fn, config)`, including the ability to compile Workflows offline. The factory name is still open because overloading `newWorkflow()` with the new `LHConfig` makes some existing calls ambiguous.

### Possible Changes in 2.0

Before deprecating the original `LHConfig` and the APIs that accept it, we'll document and test migration paths for subclasses, framework integrations and test utilities.

If we remove those APIs in 2.0, users who still depend on them will have to migrate and recompile. Anyone who migrated in 1.x can keep using the same classes and imports.
