# Proposal: Configuring Gson in the Java SDK

- [Proposal: Configuring Gson in the Java SDK](#proposal-configuring-gson-in-the-java-sdk)
  - [Background](#background)
  - [Proposed Solution](#proposed-solution)
    - [Java SDK Changes](#java-sdk-changes)
    - [Scope and Behavior](#scope-and-behavior)
    - [Type Adapters](#type-adapters)
  - [Backwards Compatibility](#backwards-compatibility)
  - [Alternatives](#alternatives)

Author: Jacob Snarr

## Background

By default, the Java SDK uses a fixed internal Gson instance (`LHLibUtil.LH_GSON`) to read and write `JSON_OBJ` and `JSON_ARR` values for Java Tasks.

**Users currently have no way to configure that Gson instance.**

For example, consider a Task that returns a partial update to a customer's address, where omitting a field leaves it unchanged and setting it to `null` clears it:

```java
public record AddressUpdate(String addressLine2) {}

@LHTaskMethod("clear-address-line-2")
public AddressUpdate clearAddressLine2() {
    return new AddressUpdate(null);
}
```

Because Gson omits `null` fields by default, the Java SDK serializes the Task's return value as `{}` instead of `{"addressLine2":null}`. Downstream Tasks have no way to distinguish an omitted field from one that was explicitly cleared.

Today, users can register an `LHJsonObjAdapter<AddressUpdate>` that delegates to a Gson instance with `serializeNulls()` enabled. This lets users choose different serialization and deserialization rules for each type. If they want the same policy for every JSON payload, they can share that Gson instance across adapters, but they still have to register an adapter for each top-level type.

While `JSON_OBJ` and `JSON_ARR` are planned to be deprecated and removed in LittleHorse 2.0 in favor of `Struct`s (see [Proposal 002](./002-move-to-strong-typing.md)), many users still rely on JSON payloads today. Exposing Gson configuration lets them set a common policy for every JSON payload the SDK handles through Gson, including new types.

## Proposed Solution

We will expose the Java SDK's `GsonBuilder` through `LHConfig`. This covers the Java portion of [#1953](https://github.com/littlehorse-enterprises/littlehorse/issues/1953).

```java
LHConfig config = LHConfig.newBuilder()
        .loadFromEnvVariables()
        .configureGson(builder -> builder.serializeNulls().create())
        .build();
```

With this configuration, the same Task returns `{"addressLine2":null}`. The setting also applies to an address update nested in another object or included in a `JSON_ARR`. Returning `null` from a Task still produces an empty `VariableValue` (not JSON `null`).

### Java SDK Changes

We add one method to `LHConfig.LHConfigBuilder` and document its scope in the Javadoc.

```java
/**
 * Configures how Task Workers using this LHConfig read and write JSON with Gson.
 *
 * <p>This advanced setting applies only to the Java SDK. The LH Server uses its
 * own Gson configuration and may reserialize JSON differently. Before changing
 * field names or formats, check existing Workflow JSONPaths and make sure
 * Workers can still read values from earlier WfRuns.
 *
 * @param configurator receives a builder with the SDK defaults and returns the Gson to use
 * @return this builder
 */
public LHConfigBuilder configureGson(Function<GsonBuilder, Gson> configurator)
```

When we build the `LHConfig`, we call the configurator once with `LHLibUtil.LH_GSON.newBuilder()`. This gives users our existing date and timestamp adapters and the `LONG_OR_DOUBLE` number policy as a starting point.

Users can change Gson settings, register their own adapters, or return a Gson instance they already use elsewhere.

```java
LHConfig config = LHConfig.newBuilder()
        .configureGson(ignored -> applicationGson)
        .build();
```

In the latter case, the application supplies all of the defaults. Calling `configureGson` more than once replaces the previous configurator.

> [!NOTE]
> Since the new public signature includes Gson types, we would need to expose the existing Gson dependency as an `api` dependency in Gradle (rather than `implementation`).

### Scope and Behavior

The policy applies to all classes the SDK reads and writes through Gson with this `LHConfig`. Two Task Workers in the same JVM can use different policies. For example, a Worker can use `FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES` to read and write `firstName` as `first_name`, exclude sensitive fields before sending a payload to the Server, or use a custom deserializer to map incoming JSON to a Java domain object.

The LH Server uses its own Gson configuration when it reserializes JSON. Since [#1956](https://github.com/littlehorse-enterprises/littlehorse/pull/1956), the Server has enabled `serializeNulls()`, so it preserves `{"addressLine2":null}` when it reads and writes the object. Other settings can produce different results. For example, a Worker can send pretty-printed JSON, but the Server may write it back without the extra whitespace.

### Type Adapters

An `LHTypeAdapter` still determines how a particular Java class maps to a LittleHorse type. For example, if we register an `LHJsonObjAdapter<AddressUpdate>`, the adapter reads and writes the entire JSON object. We don't run its output through Gson a second time.

Suppose a Task returns a `Customer` with an `AddressUpdate` field. When the SDK passes the `Customer` to Gson, Gson handles the nested field without consulting the SDK's `LHJsonObjAdapter<AddressUpdate>`. Enabling `serializeNulls()` on the Worker preserves the nested `addressLine2` field without requiring an adapter for `Customer`.

A Gson adapter applies within JSON. For example, we can register a Gson adapter to write a customer's `Instant` field as a JSON number representing epoch milliseconds. A Task returning an `Instant` directly still returns a LittleHorse `TIMESTAMP`.

## Backwards Compatibility

If the user doesn't supply any custom configurations, we continue to use `LHLibUtil.LH_GSON` and the existing serialization path. All existing constructors and method signatures remain available. Standalone calls such as `LHLibUtil.objToVarVal(update)` and `LHVariableMapper.as(...)` continue to use the SDK defaults.

This proposal requires no changes to protobuf or the LH Server.

Changing Gson policies can break existing Workflows even if all Workers use the same configuration. If a Worker starts writing `address_line2`, an existing JSONPath of `$.addressLine2` will no longer find it. Before switching writers, users should account for existing JSONPaths and make sure readers can handle values from both old and new `WfRun`s.

## Alternatives

1. We could take a `Consumer<GsonBuilder>` instead of a `Function<GsonBuilder, Gson>`, which would save callers from calling `.create()` in the common case. However, that would prevent users from supplying an existing `Gson` instance unless we also added a separate overload (such as `gson(Gson)`). A single `Function<GsonBuilder, Gson>` handles both cases through one entry point.

2. We could expose a `serializeNulls` flag on `LHConfig`. We'd need another SDK change each time a user wanted to configure field naming, number handling, or field exclusion. Exposing the builder lets Gson define those options.

3. We could also let users replace `LHLibUtil.LH_GSON` directly. Starting a second Worker could then change how the first Worker reads its next Task.
