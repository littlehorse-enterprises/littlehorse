# Proposal: Separating SDK Configuration from Client State

- [Proposal: Separating SDK Configuration from Client State](#proposal-separating-sdk-configuration-from-client-state)
  - [Background](#background)
  - [Proposal](#proposal)
  - [Java SDK](#java-sdk)
    - [Why a second `LHConfig`?](#why-a-second-lhconfig)
    - [Using `LHClient`](#using-lhclient)
  - [Backwards Compatibility in the Java SDK](#backwards-compatibility-in-the-java-sdk)
    - [Migrating in 1.x](#migrating-in-1x)
    - [Possible Changes in 2.0](#possible-changes-in-20)

Author: Jacob Snarr

## Background

We recently ran into a race condition in the Java SDK where two Task Workers sharing an `LHConfig` could generate different Worker IDs. After a restart, Tasks could sit waiting for a Worker that was no longer polling.

We fixed the race in [#2618](https://github.com/littlehorse-enterprises/littlehorse/pull/2618) by synchronizing access to the defaults in `LHConfig`. We needed a lock because `config.getTaskWorkerId()` generates an ID and writes it back to the config if the user hasn't supplied one.

This stuck out to some members of the open source team here at LittleHorse. Why does a config object need synchronization? This was the first clue that `LHConfig` was taking on too much responsibility.

`LHConfig` also caches gRPC channels and manages the OAuth client and token refreshes. When we pass the same config to two Workers, we end up sharing connections that our application has no way to close.

The Go, Python and .NET SDKs also cache gRPC connections on `LHConfig`. In JavaScript, `config.close()` closes all the transports cached for RPC clients, while Task Workers already open and close their own transports.

## Proposal

We should be able to reuse the same configuration throughout an application and decide which parts of it share connections to LittleHorse.

I propose that each SDK should let us open multiple clients from the same immutable configuration. Each client would own its connections and any runtime state it creates, such as cached OAuth tokens. We could share a client across several Workers or close one client without interrupting Workers using another.

While the design applies across SDKs, this proposal only covers Java's public API and migration path. We'll address the other SDKs individually.

## Java SDK

I'd start with [#2636](https://github.com/littlehorse-enterprises/littlehorse/issues/2636) in the Java SDK and test utilities. We can do this without changing protobuf or the LH Server.

We'd introduce a second `LHConfig` alongside a new `LHClient` in `io.littlehorse.sdk.client` and keep the existing `io.littlehorse.sdk.common.config.LHConfig` intact throughout 1.x.

- The new `LHConfig` would hold an immutable copy of the client and Worker settings, including defaults and any type adapter or interceptor registrations.
- `LHClient` would be a thread-safe client that owns the gRPC channels, OAuth token cache and default Worker ID. We could open several independent clients with the same `LHConfig`.

### Why a second `LHConfig`?

We could wait until 2.0 to make the existing `LHConfig` immutable and move its stub methods to `LHClient`. To upgrade, we'd also need compatible versions of any libraries that call those methods or modify the config through a subclass.

Introducing a second `LHConfig` in 1.x lets us migrate our application one piece at a time. We could start using `LHClient` in our own code while a library we depend on still calls `config.getBlockingStub()` on the original `LHConfig`.

We'll have to maintain both classes during the transition, and code that uses both in one file will need to qualify one of them with its package name.

### Using `LHClient`

Today, each Task Worker gets its gRPC stub by calling `config.getBlockingStub()`. With the new `LHConfig`, we'd open an `LHClient` and pass it to the Workers that should share its connections.

Suppose we've registered the `greet` and `send-email` TaskDefs and `tasks` implements both Task methods. We could run both Workers on the same client until our application signals the `shutdown` latch.

```java
LHConfig config = LHConfig.newBuilder().loadFromEnvVariables().build();

try (LHClient client = LHClient.open(config);
        LHTaskWorker greet = new LHTaskWorker(tasks, "greet", client);
        LHTaskWorker email = new LHTaskWorker(tasks, "send-email", client)) {
    greet.start();
    email.start();
    shutdown.await();
}
```

> The example uses an `LHTaskWorker` constructor overload for illustration. While outside the scope of this proposal, I'd prefer to introduce a static factory method `LHTaskWorker.newWorker(tasks, name, client)` to standardize our SDK conventions for creating new objects and avoid introducing ambiguous constructor calls.

Closing a Worker leaves the client open for the other Worker, but closing the client cancels outstanding RPCs for both. Since `LHClient` implements `AutoCloseable`, we declare it first in the `try` block so Java closes it last.

Unless we set `LHW_TASK_WORKER_ID`, the client generates one default Worker ID for its lifetime. Both Workers can use it because they poll for different TaskDefs. To run two `greet` Workers concurrently on this client, we'd override the default ID for one of them.

A framework that manages our Workers could also manage their client. For example, [`lh-quarkus`](https://github.com/littlehorse-enterprises/lh-quarkus) is a separate project that uses the LittleHorse Java SDK to [start and stop Task Workers](https://github.com/littlehorse-enterprises/lh-quarkus/blob/88282bccb55c404e7b0acd077f3e69d27843350d/extensions/littlehorse-quarkus/runtime/src/main/java/io/littlehorse/quarkus/runtime/LHRecorder.java#L126-L144) for Quarkus applications.

Today the extension [gets its gRPC stub from `LHConfig`](https://github.com/littlehorse-enterprises/lh-quarkus/blob/88282bccb55c404e7b0acd077f3e69d27843350d/extensions/littlehorse-quarkus/runtime/src/main/java/io/littlehorse/quarkus/runtime/LHExternalBeans.java#L93-L99) but has no way to close the underlying channels. It could provide an injectable `LHClient` and close it after the Workers stop, including when Quarkus reloads the application during development.

## Backwards Compatibility in the Java SDK

### Migrating in 1.x

Existing applications can continue using the original `LHConfig` and all APIs that accept it without recompiling. To migrate a Worker, we'd import `LHConfig` from `io.littlehorse.sdk.client`, build it from the same settings and pass it to `LHClient.open(config)`.

| Today | With the new Java client |
| --- | --- |
| `new LHConfig()` | `LHConfig.newBuilder().loadFromEnvVariables().build()` |
| `config.getBlockingStub()` | `client.getBlockingStub()` |
| `config.getTaskDef(name)` | `client.getTaskDef(name)` |
| `new LHTaskWorker(tasks, name, config)` | Pass the shared `LHClient` when creating the Worker. |
| `config.getTaskWorkerId()` to find a Worker's ID | `worker.getTaskWorkerId()` |
| `workflow.registerWfSpec(config)` | Pass the config when creating the Workflow, then call `workflow.registerWfSpec(client.getBlockingStub())`. |

The new `config.getTaskWorkerId()` returns an `Optional<String>` that's empty if we didn't set `LHW_TASK_WORKER_ID`, even after the client has generated an ID.

Today, `registerWfSpec(config)` can pick up custom type adapters from the config. Switching to a gRPC stub without supplying those adapters when we create the Workflow can silently change the types in the compiled WfSpec.

We want to keep the convenience of `Workflow.newWorkflow(name, fn, config)`, including the ability to compile Workflows offline. The factory name is still open because overloading `newWorkflow()` with the new `LHConfig` makes some existing calls ambiguous.

### Possible Changes in 2.0

Before deprecating the original `LHConfig` and the APIs that accept it, we'll document and test migration paths for subclasses, framework integrations and test utilities.

If we remove those APIs in 2.0, users who still depend on them will have to migrate and recompile. Anyone who migrated in 1.x can keep using the same classes and imports.
