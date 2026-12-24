# Proposal: Separating Configuration from Client State in the Java SDK

- [Proposal: Separating Configuration from Client State in the Java SDK](#proposal-separating-configuration-from-client-state-in-the-java-sdk)
  - [Background](#background)
  - [Proposal](#proposal)
    - [Why a second `LHConfig`?](#why-a-second-lhconfig)
    - [Using `LHClient`](#using-lhclient)
  - [Backwards Compatibility](#backwards-compatibility)
    - [Migrating in 1.x](#migrating-in-1x)
    - [Possible Changes in 2.0](#possible-changes-in-20)

Author: Jacob Snarr

## Background

We recently ran into a race condition in the Java SDK where two Task Workers sharing an `LHConfig` could generate different Worker IDs. After a restart, Tasks could sit waiting for a Worker that was no longer polling.

We fixed the race in [#2618](https://github.com/littlehorse-enterprises/littlehorse/pull/2618) by synchronizing access to the defaults in `LHConfig`. We needed a lock because `config.getTaskWorkerId()` generates an ID and writes it back to the config if the user hasn't supplied one.

This stuck out to some members of the open source team here at LittleHorse. Why does a config object need synchronization? This was the first clue that `LHConfig` was taking on too much responsibility.

`LHConfig` also caches gRPC channels and manages the OAuth client and token refreshes. When we pass the same config to two Workers, we end up sharing connections that our application has no way to close.

## Proposal

We should be able to reuse the same configuration throughout an application and decide which parts of it share connections to LittleHorse.

I propose introducing a second `LHConfig` alongside a new `LHClient` in `io.littlehorse.sdk.client`. We'd keep the existing `io.littlehorse.sdk.common.config.LHConfig` intact throughout 1.x.

- The new `LHConfig` would hold an immutable copy of the client and Worker settings, including defaults and any type adapter or interceptor registrations.
- `LHClient` would be a thread-safe client that owns the gRPC channels, OAuth token cache and default Worker ID. We could open several independent clients with the same `LHConfig`.

We can implement [#2636](https://github.com/littlehorse-enterprises/littlehorse/issues/2636) in the Java SDK and test utilities without changing protobuf or the LH Server.

### Why a second `LHConfig`?

We could wait until 2.0 to make the existing `LHConfig` immutable and move its stub methods to `LHClient`. To upgrade, we'd also need compatible versions of any libraries that call those methods or modify the config through a subclass.

Introducing a second `LHConfig` in 1.x lets us migrate our application one piece at a time. We could start using `LHClient` in our own code while a library we depend on still calls `config.getBlockingStub()` on the original `LHConfig`.

We'll have to maintain both classes during the transition, and code that uses both in one file will need to qualify one of them with its package name.

### Using `LHClient`

Today, `new LHTaskWorker(tasks, name, config)` gets its gRPC stub by calling `config.getBlockingStub()`. Since the new `LHConfig` won't manage connections, I propose adding two factory methods so we can pass a client to the Worker directly.

- `LHClient.open(config)` creates a client that the application is responsible for closing.
- `LHTaskWorker.newWorker(tasks, name, client)` creates a Worker that uses the supplied client and leaves it open when the Worker stops.

I prefer a separate factory here because adding a constructor that takes an `LHClient` would make some existing calls ambiguous when Java has to infer the type of the third argument.

Suppose we've registered the `greet` and `send-email` TaskDefs and `tasks` implements both Task methods. We could run both Workers on the same client until our application signals the `shutdown` latch.

```java
LHConfig config = LHConfig.newBuilder().loadFromEnvVariables().build();

try (LHClient client = LHClient.open(config);
        LHTaskWorker greet = LHTaskWorker.newWorker(tasks, "greet", client);
        LHTaskWorker email = LHTaskWorker.newWorker(tasks, "send-email", client)) {
    greet.start();
    email.start();
    shutdown.await();
}
```

Closing the client cancels outstanding RPCs for both Workers. Since `LHClient` implements `AutoCloseable`, we declare it first in the `try` block so Java closes it last.

Unless we set `LHW_TASK_WORKER_ID`, the client generates one default Worker ID for its lifetime. Both Workers can use it because they poll for different TaskDefs. To run a second `greet` Worker concurrently, we'd give it a different ID with `LHTaskWorker.newWorker(tasks, "greet", id, client)`.

A framework that manages our Workers could also manage their client. For example, [`lh-quarkus`](https://github.com/littlehorse-enterprises/lh-quarkus) is a separate project that uses the LittleHorse Java SDK to [start and stop Task Workers](https://github.com/littlehorse-enterprises/lh-quarkus/blob/88282bccb55c404e7b0acd077f3e69d27843350d/extensions/littlehorse-quarkus/runtime/src/main/java/io/littlehorse/quarkus/runtime/LHRecorder.java#L126-L144) for Quarkus applications.

Today the extension [gets its gRPC stub from `LHConfig`](https://github.com/littlehorse-enterprises/lh-quarkus/blob/88282bccb55c404e7b0acd077f3e69d27843350d/extensions/littlehorse-quarkus/runtime/src/main/java/io/littlehorse/quarkus/runtime/LHExternalBeans.java#L93-L99) but has no way to close the underlying channels. It could provide an injectable `LHClient` and close it after the Workers stop, including when Quarkus reloads the application during development.

## Backwards Compatibility

### Migrating in 1.x

Existing applications can continue using the original `LHConfig` and all APIs that accept it without recompiling. To migrate a Worker, we'd import `LHConfig` from `io.littlehorse.sdk.client`, build it from the same settings and pass it to `LHClient.open(config)`.

| Today | With the new Java client |
| --- | --- |
| `new LHConfig()` | `LHConfig.newBuilder().loadFromEnvVariables().build()` |
| `config.getBlockingStub()` | `client.getBlockingStub()` |
| `config.getTaskDef(name)` | `client.getTaskDef(name)` |
| `new LHTaskWorker(tasks, name, config)` | `LHTaskWorker.newWorker(tasks, name, client)` |
| `config.getTaskWorkerId()` to find a Worker's ID | `worker.getTaskWorkerId()` |
| `workflow.registerWfSpec(config)` | Pass the config when creating the Workflow, then call `workflow.registerWfSpec(client.getBlockingStub())`. |

The new `config.getTaskWorkerId()` returns an `Optional<String>` that's empty if we didn't set `LHW_TASK_WORKER_ID`, even after the client has generated an ID.

Today, `registerWfSpec(config)` can pick up custom type adapters from the config. Switching to a gRPC stub without supplying those adapters when we create the Workflow can silently change the types in the compiled WfSpec.

We want to keep the convenience of `Workflow.newWorkflow(name, fn, config)`, including the ability to compile Workflows offline. The factory name is still open because overloading `newWorkflow()` with the new `LHConfig` makes some existing calls ambiguous.

### Possible Changes in 2.0

Before deprecating the original `LHConfig` and the APIs that accept it, we'll document and test migration paths for subclasses, framework integrations and test utilities.

If we remove those APIs in 2.0, users who still depend on them will have to migrate and recompile. Anyone who migrated in 1.x can keep using the same classes and imports.
