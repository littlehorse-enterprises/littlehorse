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

We recently ran into a race condition in the Java SDK where two Task Workers sharing an `LHConfig` could generate different Worker IDs. After a restart, Tasks could end up waiting for a Worker that was no longer polling.

In [#2618](https://github.com/littlehorse-enterprises/littlehorse/pull/2618) we had to synchronize what looks like a simple read of a configuration property. If the user hasn't supplied a Worker ID, `config.getTaskWorkerId()` generates one and writes it back to the config.

`LHConfig` also caches gRPC channels and, when we use OAuth, holds on to the OAuth client and the credentials provider that refreshes our access tokens. Simply passing the same config to two Workers means they share connections that the application has no way to close.

## Proposal

We should be able to configure the Java SDK once and decide which parts of our application share connections to LittleHorse. Opening or closing those connections shouldn't change anything about the configuration itself.

We propose splitting the responsibilities of `LHConfig` between two classes in `io.littlehorse.sdk.client`.

- `LHConfig` would be an immutable, stateless representation of the client and Worker settings, including their defaults and any type adapter or interceptor registrations.
- `LHClient` would manage the gRPC channels, OAuth tokens and default Worker ID for as long as the application keeps the client open.

We can implement [#2636](https://github.com/littlehorse-enterprises/littlehorse/issues/2636) in the Java SDK and test utilities without changing protobuf or the LH Server.

### Using `LHClient`

Assuming we've already registered the `greet` and `send-email` TaskDefs, we could run both Task Workers with the same `LHClient`.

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

Closing the `greet` Worker leaves the client available to `send-email`. Once both Workers have shut down, we can close the client without affecting any other clients we opened with the same config.

The client generates a default Worker ID once unless we supply `LHW_TASK_WORKER_ID`. Both Workers can use that ID because they poll for different TaskDefs, but two `greet` Workers running concurrently would need distinct IDs.

### Why a second `LHConfig`?

Users can subclass the existing `LHConfig`, modify its properties and override its getters. We could wait until 2.0 to make that class immutable and move its stub methods to `LHClient`, but then users would have to migrate all of that code as part of the upgrade.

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

- The new builder resolves defaults and validates settings when we call `build()`. An invalid Worker setting can cause an application to fail at startup even if it never starts a Worker.
- We can still compile Workflows offline by passing the config when we create the Workflow. This matters when migrating from `workflow.registerWfSpec(config)` to `workflow.registerWfSpec(client.getBlockingStub())` since the stub doesn't carry our type adapters.
- When we close a Worker created with `usingClient()`, it waits up to a configurable timeout for outstanding Tasks to finish and report their results. Workers created with the existing `LHConfig` still close without waiting.

### Possible Changes in 2.0

Before deprecating the original `LHConfig` and the APIs that accept it, we'll document and test how to migrate existing applications, including those that subclass `LHConfig` or rely on framework integrations and test utilities.

If we remove those APIs in 2.0, users who still depend on them will have to migrate and recompile. Anyone who migrated in 1.x can keep using the same classes and imports.
