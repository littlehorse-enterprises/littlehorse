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

When a Java Task accepts or returns a POJO or Record that is not annotated with `@LHStructDef`, the Java SDK serializes it as a `JSON_OBJ` (or `JSON_ARR` for collections) using a fixed internal Gson instance (`LHLibUtil.LH_GSON`). 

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

Today, the only workaround is to register an `LHJsonObjAdapter<AddressUpdate>` and write out `{"addressLine2":null}` manually—and repeat that for every class that needs custom serialization. Gson already lets users configure this once (along with field naming policies, number handling, and custom adapters) through `GsonBuilder`.

While `JSON_OBJ` and `JSON_ARR` are planned to be deprecated and removed in LittleHorse 2.0 in favor of `Struct`s (see [Proposal 002](./002-move-to-strong-typing.md)), many users still rely on JSON payloads today. Exposing Gson configuration gives those users full control over how their JSON is serialized and deserialized in the meantime.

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

We add one method to `LHConfig.LHConfigBuilder`:

```java
public LHConfigBuilder configureGson(Function<GsonBuilder, Gson> configurator)
```

When we build the `LHConfig`, we can call the configurator once with `LHLibUtil.LH_GSON.newBuilder()`. This gives users our existing `LH_GSON` configurations; date and timestamp adapters and `LONG_OR_DOUBLE` number policy as a starting point.

Users will be able to change any Gson setting, register their own adapters, or return a Gson instance they already use elsewhere

```java
LHConfig config = LHConfig.newBuilder()
        .configureGson(ignored -> applicationGson)
        .build();
```

In the latter case, the application supplies all of the defaults. Calling `configureGson` more than once replaces the previous configurator.

> [!NOTE]
> Since the new public signature includes Gson types, we would need to expose the existing Gson dependency as an `api` dependency in Gradle (rather than `implementation`).

### Scope and Behavior

The same policy applies to all classes serialized by Gson with this `LHConfig`. Two Task Workers in the same JVM can use different policies. For example, an application can use `FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES` to read and write `address_line2` across all of its JSON payloads without annotating each field. Writer settings on the configured `Gson`, such as pretty printing or disabling HTML escaping, also take effect.

### Type Adapters

An `LHTypeAdapter` still determines how a particular Java class maps to a LittleHorse type. For example, if we register an `LHJsonObjAdapter<AddressUpdate>`, the adapter reads and writes the entire JSON object. We don't run its output through Gson a second time.

A Gson adapter applies within JSON. For example, we can register a Gson adapter to write an `Instant` inside an address update as epoch milliseconds. A Task returning an `Instant` directly still returns a LittleHorse `TIMESTAMP`.

## Backwards Compatibility

If the user doesn't supply any custom configurations, we continue to use `LHLibUtil.LH_GSON` and the existing serialization path. All existing constructors and method signatures remain available. Standalone calls such as `LHLibUtil.objToVarVal(update)` and `LHVariableMapper.as(...)` continue to use the SDK defaults.

There are no changes to protobuf or the LH Server. The Server uses its own Gson configuration when modifying JSON in a Workflow. Enabling `serializeNulls()` on a Task Worker therefore doesn't guarantee that an explicit null survives a subsequent Workflow mutation.

For users, changing GSON policies can break existing Workflows even if all of its Workers use the same configuration. If they change a field naming policy, a JSONPath of `$.addressLine2` will no longer find `address_line2`. Before switching writers, users should account for existing JSONPaths and make sure readers can handle values from both old and new `WfRun`s.

## Alternatives

1. We could take a `Consumer<GsonBuilder>` instead of a `Function<GsonBuilder, Gson>`, which would save callers from calling `.create()` in the common case. However, that would prevent users from supplying an existing `Gson` instance unless we also added a separate overload (such as `gson(Gson)`). A single `Function<GsonBuilder, Gson>` handles both cases through one entry point.

2. We could expose a `serializeNulls` flag on `LHConfig`. We'd need another SDK change each time a user wanted to configure field naming, number handling, or field exclusion. Exposing the builder lets Gson define those options.

3. We could also let users replace `LHLibUtil.LH_GSON` directly. Starting a second Worker could then change how the first Worker reads its next Task.
