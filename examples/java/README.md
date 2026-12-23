# LittleHorse Java Examples

Java examples for LittleHorse workflow features.

## Prerequisites

- Running LittleHorse server (see [`../README.md`](../README.md)).
- `lhctl` installed and configured.
- Java 17+.
- Gradle (`./gradlew` from repo root works).

Verify server connectivity:

```bash
lhctl whoami
```

## Running Java examples

From the repository root: (substitute `{name}` for the name of the example you want to run)

```bash
./gradlew example-{name}:run
```

The quickstart uses:

```bash
./gradlew quickstart:run
```

Most Java examples start a long-lived worker process. Keep that command running and use another terminal for `lhctl run ...`.

## Sharing an LHConfig

Each `LHConfig` has its own internal runtime for gRPC channels and OAuth tokens.
The [basic example](./basic/src/main/java/io/littlehorse/examples/BasicExample.java)
loads `~/.config/littlehorse.config` if present and passes one config to the
workflow and task worker. You can also start with the SDK defaults.

```java
var builder = LHConfig.newBuilder();
LHConfig config = builder.build();

var blocking = config.getBlockingStub();
var async = config.getAsyncStub(); // Same endpoint and channel as the blocking stub.
```

Stubs from the same config reuse one channel per host and port and share the
cached OAuth token when OAuth is enabled. Call `builder.build()` again for
independent channels and a separate token cache. Each build takes a snapshot
of the builder's settings. Existing code using `new LHConfig(props)` still works.

The [gRPC interceptor example](./grpc-interceptor/README.md) shows how to
collect metrics for both workflow registration and worker polling with one config.

## Java Example Index

- [`await-workflow-event/`](./await-workflow-event/README.md): Wait for `WorkflowEvent`.
- [`basic/`](./basic/README.md): Minimal hello-world workflow.
- [`casting/`](./casting/README.md): Type conversion/casting behavior.
- [`checkpoint-tasks/`](./checkpoint-tasks/README.md): Checkpoint task usage.
- [`child-thread/`](./child-thread/README.md): Spawn and coordinate child threads.
- `child-workflow/`: Child workflow example source (no README yet).
- [`conditionals/`](./conditionals/README.md): `if/else` workflow logic.
- [`conditionals-while/`](./conditionals-while/README.md): `while` loops in workflows.
- [`correlated-event/`](./correlated-event/README.md): Correlate events into workflows.
- [`exception-handler/`](./exception-handler/README.md): Error handling paths.
- [`expressions/`](./expressions/README.md): Expressions and variable manipulation.
- [`external-event/`](./external-event/README.md): Wait for external events.
- [`grpc-interceptor/`](./grpc-interceptor/README.md): Collect gRPC metrics across stubs and workers.
- [`hierarchical-workflow/`](./hierarchical-workflow/README.md): Hierarchical workflows.
- [`hundred-tasks/`](./hundred-tasks/README.md): High-volume task fanout example.
- [`inline-struct-placeholder/`](./inline-struct-placeholder/README.md): InlineStruct task IO with placeholders.
- [`inline-workflow/`](./inline-workflow/README.md): Register task workers and execute inline workflows with `lhctl`.
- [`interrupt-handler/`](./interrupt-handler/README.md): Interrupt handling patterns.
- [`json/`](./json/README.md): JSON variable examples.
- [`mutation/`](./mutation/README.md): Variable mutation behavior.
- [`output-topic/`](./output-topic/README.md): Output-topic event publishing.
- [`parallel-approval/`](./parallel-approval/README.md): Parallel approval flow.
- [`quickstart/`](./quickstart/README.md): KYC-style getting-started workflow.
- [`run-child-workflow/`](./run-child-workflow/README.md): Invoke child workflow.
- [`run-wf/`](./run-wf/README.md): Programmatic workflow-run operations.
- [`saga/`](./saga/README.md): Saga/compensation pattern.
- [`spawn-thread-foreach/`](./spawn-thread-foreach/README.md): Child-thread foreach fanout.
- [`struct-def/`](./struct-def/README.md): Struct definition and usage.
- [`struct-oneof/`](./struct-oneof/README.md): Mutually exclusive Struct fields.
- [`timestamp/`](./timestamp/README.md): Timestamp handling.
- [`user-tasks/`](./user-tasks/README.md): Human `UserTask` flows.
- [`variables/`](./variables/README.md): Variable declaration and assignment.
- [`wait-for-condition/`](./wait-for-condition/README.md): Blocking until condition is met.
- [`wait-for-one-of/`](./wait-for-one-of/README.md): Wait for one of several outcomes.
- [`worker-context/`](./worker-context/README.md): Access worker context metadata.
