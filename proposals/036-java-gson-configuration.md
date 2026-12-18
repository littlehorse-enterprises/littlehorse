# Proposal: Configuring JSON Serialization in the Java SDK

- [Proposal: Configuring JSON Serialization in the Java SDK](#proposal-configuring-json-serialization-in-the-java-sdk)
  - [Background](#background)
  - [Proposed Solution](#proposed-solution)
    - [Java SDK Changes](#java-sdk-changes)
      - [`LHJsonCodec`](#lhjsoncodec)
      - [`LHConfigBuilder`](#lhconfigbuilder)
    - [Default Gson Implementation](#default-gson-implementation)
    - [Using Jackson](#using-jackson)
    - [Scope and Behavior](#scope-and-behavior)
    - [Converting JSON to a `VariableValue`](#converting-json-to-a-variablevalue)
    - [Type Adapters and Native Types](#type-adapters-and-native-types)
  - [Backwards Compatibility](#backwards-compatibility)
  - [Testing](#testing)
    - [Standalone Tests](#standalone-tests)
    - [SDK Tests](#sdk-tests)
  - [Alternatives](#alternatives)

Author: Jacob Snarr

## Background

By default, the Java SDK uses a fixed internal Gson instance (`LHLibUtil.LH_GSON`) to read and write `JSON_OBJ` and `JSON_ARR` values for Java Tasks.

**Users currently have no way to configure that Gson instance.**

For example, consider a Task that returns a partial update to a customer's address, where omitting a field leaves it unchanged and setting it to `null` clears it.

```java
public record AddressUpdate(String addressLine2) {}

@LHTaskMethod("clear-address-line-2")
public AddressUpdate clearAddressLine2() {
    return new AddressUpdate(null);
}
```

Because Gson omits `null` fields by default, the Java SDK serializes the Task's return value as `{}` instead of `{"addressLine2":null}`. Downstream Tasks have no way to distinguish an omitted field from one that was explicitly cleared.

Today, users can register an `LHJsonObjAdapter<AddressUpdate>` that delegates to a Gson instance with `serializeNulls()` enabled. This lets users choose different serialization and deserialization rules for each type. If they want the same policy for every JSON payload, they can share that Gson instance across adapters, but they still have to register an adapter for each top-level type.

[Proposal 002](./002-move-to-strong-typing.md) calls for deprecating `JSON_OBJ` and `JSON_ARR` in favor of `Struct`s and removing them in LittleHorse 2.0. Many users still rely on JSON payloads today.

## Proposed Solution

We'll let users configure how the Java SDK reads and writes JSON through `LHConfig`. By default, we'll continue to use `LHLibUtil.LH_GSON`. Users can supply their own Gson instance or implement `LHJsonCodec` to use [Jackson](#using-jackson) or another JSON library.

For the example above, we can enable `serializeNulls()` while keeping the SDK's date and timestamp adapters and `LONG_OR_DOUBLE` number policy. This covers the Java portion of [#1953](https://github.com/littlehorse-enterprises/littlehorse/issues/1953).

```java
Gson gson = LHLibUtil.LH_GSON.newBuilder().serializeNulls().create();

LHConfig config = LHConfig.newBuilder()
        .loadFromEnvVariables()
        .setJsonCodec(new GsonCodec(gson))
        .build();
```

The same Task now returns `{"addressLine2":null}`. This also applies to an `AddressUpdate` nested in another object or included in a `JSON_ARR`. Returning `null` from the Task still produces an empty `VariableValue`.

### Java SDK Changes

#### `LHJsonCodec`

```java
public interface LHJsonCodec {
    String serialize(Object value) throws Exception;

    Object deserialize(String json, Type targetType) throws Exception;
}
```

Both methods use only JDK types.

- `serialize()` returns a string containing one valid JSON value. The SDK determines which field to set on the `VariableValue`.
- `deserialize()` accepts a `java.lang.reflect.Type` so we can pass along generic type information when available. For example, `List.class` alone doesn't tell Jackson that each item should be an `AddressUpdate`.

#### `LHConfigBuilder`

```java
private LHJsonCodec jsonCodec = new GsonCodec();

/**
 * Configures how Task Workers using this LHConfig read and write JSON.
 *
 * <p>This advanced setting applies only to the Java SDK. The LH Server uses its
 * own Gson configuration and may reserialize JSON differently. Before changing
 * field names or formats, check existing Workflow JSONPaths and make sure
 * Workers can still read values from earlier WfRuns.
 *
 * @param codec the thread-safe codec to use for JSON Task inputs and outputs
 * @return this builder
 */
public LHConfigBuilder setJsonCodec(LHJsonCodec codec) {
    this.jsonCodec = Objects.requireNonNull(codec);
    return this;
}
```

- Calling `setJsonCodec()` again replaces the previous codec.
- Two Workers in the same JVM can use different codecs.
- Worker threads share the codec on their `LHConfig`, so it must be thread-safe.

### Default Gson Implementation

```java
public record GsonCodec(Gson gson) implements LHJsonCodec {
    public GsonCodec() {
        this(LHLibUtil.LH_GSON);
    }

    @Override
    public String serialize(Object value) {
        if (gson == LHLibUtil.LH_GSON) {
            return gson.toJsonTree(value).toString();
        }
        return gson.toJson(value);
    }

    @Override
    public Object deserialize(String json, Type targetType) {
        return gson.fromJson(json, targetType);
    }
}
```

- **Default Gson.** We keep `toJsonTree(value).toString()` to preserve existing JSON. Switching to `toJson(value)` would change `A & B` to `A \u0026 B`.
- **User-supplied Gson.** We call `toJson(value)` so the application's settings for HTML escaping and pretty printing take effect. The application also controls date and number handling.

### Using Jackson

An application that already uses Jackson can implement `LHJsonCodec` and reuse its `ObjectMapper`.

```java
public record JacksonCodec(ObjectMapper mapper) implements LHJsonCodec {
    @Override
    public String serialize(Object value) throws Exception {
        return mapper.writeValueAsString(value);
    }

    @Override
    public Object deserialize(String json, Type targetType) throws Exception {
        return mapper.readValue(json, mapper.constructType(targetType));
    }
}
```

```java
LHConfig config = LHConfig.newBuilder()
        .loadFromEnvVariables()
        .setJsonCodec(new JacksonCodec(applicationMapper))
        .build();
```

For example, if `applicationMapper` uses snake case, a Task returning `new AddressUpdate("Apt 4")` writes `{"address_line2":"Apt 4"}`. A Task that accepts an `AddressUpdate` uses the same mapper to read it.

Gson remains an `implementation` dependency of the Java SDK. The SDK doesn't need a Jackson dependency.

### Scope and Behavior

The codec applies to all JSON Task inputs and outputs handled by this `LHConfig`, including new types, unless a registered `LHTypeAdapter` handles the conversion.

- Read and write `firstName` as `first_name`.
- Exclude sensitive fields before sending a payload to the Server.
- Use a custom deserializer to map incoming JSON to a Java domain object.

### Converting JSON to a `VariableValue`

A serializer can write a Java object as a JSON array. To decide whether to set `json_obj` or `json_arr`, we look at the JSON the codec returns.

```java
String json = codec.serialize(value);
JsonResult result = classifyJson(json);
```

Keeping `JsonResult` inside the SDK lets us change or replace it without breaking users' codecs. We can use Gson's `JsonReader.peek()` to identify the first token without building a second JSON tree.

```java
private static JsonResult classifyJson(String json) throws IOException {
    try (JsonReader reader = new JsonReader(new StringReader(json))) {
        JsonType type = switch (reader.peek()) {
            case BEGIN_OBJECT -> JsonType.OBJECT;
            case BEGIN_ARRAY -> JsonType.ARRAY;
            case NULL -> JsonType.NULL;
            case STRING, NUMBER, BOOLEAN -> JsonType.PRIMITIVE;
            default -> throw new IOException("Expected a JSON value");
        };
        return new JsonResult(json, type);
    }
}
```

- **Objects and arrays.** Store the original string in the corresponding field. Peeking at the first token doesn't validate the rest of the document.
- **Primitives and nulls.** Preserve existing behavior for the default codec. Reject a scalar from a custom codec when the Task expects an object or array.
- **Errors.** Wrap serialization, classification and deserialization failures in `LHSerdeException` with the original cause. Don't retry with the default codec.

### Type Adapters and Native Types

- For a top-level `AddressUpdate`, an `LHJsonObjAdapter<AddressUpdate>` takes precedence over the codec for both reads and writes. We don't serialize the adapter's output twice.
- If a Task returns a `Customer` containing an `AddressUpdate`, the codec handles the nested field without consulting the SDK's `LHJsonObjAdapter<AddressUpdate>`.
- An `Instant` returned directly from a Task remains a `TIMESTAMP`. A custom Gson adapter can serialize the same `Instant` inside a `Customer` as epoch milliseconds.

## Backwards Compatibility

- **Existing Workers.** All existing constructors and method signatures remain available. No configuration changes are required. Standalone calls to `LHLibUtil.objToVarVal(...)` and `LHVariableMapper.as(...)` keep their defaults.
- **Workflow mutations.** There are no changes to protobuf or the LH Server. Since [#1956](https://github.com/littlehorse-enterprises/littlehorse/pull/1956), the Server's Gson configuration preserves explicit nulls when it reserializes JSON. Other settings can differ. For example, the Server may remove whitespace from pretty-printed JSON.
- **Existing `WfRun`s.** Changing JSON policies can break existing Workflows even if all Workers use the same configuration. If a Worker starts writing `address_line2`, an existing JSONPath of `$.addressLine2` will no longer find it. Before switching writers, check existing JSONPaths and make sure readers can handle values from both old and new `WfRun`s.

## Testing

### Standalone Tests

- The Jackson codec reads and writes `address_line2` with the application's snake case policy.
- Gson with `serializeNulls()` and a default Jackson mapper both preserve explicit nulls in a `List<AddressUpdate>`. The default Gson codec still writes `{}` for an individual update.

### SDK Tests

- **End-to-end tests.** Run two Workers in the same JVM with different codecs. Check the JSON each returns, pass it to another Task and verify adapter precedence.
- **Unit tests.** Cover malformed input, native types and the default handling of timestamps, numbers and HTML escaping.

## Alternatives

| Alternative | Tradeoff |
|-------------|----------|
| Expose a `GsonBuilder` on `LHConfig`. | Users would have to reproduce their Jackson settings in Gson. |
| Add a `serializeNulls` flag. | Each new option, such as a field naming policy, would require another SDK change. |
| Return `JsonResult` from `serialize()`. | The SDK could skip reading the first token, but every codec would have to classify its own JSON and depend on `JsonResult`. |
