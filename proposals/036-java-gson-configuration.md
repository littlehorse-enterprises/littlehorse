# Proposal: Configuring JSON Serialization in the Java SDK

- [Proposal: Configuring JSON Serialization in the Java SDK](#proposal-configuring-json-serialization-in-the-java-sdk)
  - [Motivation](#motivation)
  - [Proposed Solution](#proposed-solution)
    - [Java SDK Changes](#java-sdk-changes)
      - [`LHJsonCodec`](#lhjsoncodec)
      - [`LHConfigBuilder`](#lhconfigbuilder)
    - [Default Gson Implementation](#default-gson-implementation)
      - [Serializing Null Fields](#serializing-null-fields)
    - [Using Jackson](#using-jackson)
    - [Converting JSON to a `VariableValue`](#converting-json-to-a-variablevalue)
    - [Type Adapters and Native Types](#type-adapters-and-native-types)
  - [Backwards Compatibility](#backwards-compatibility)
  - [Testing](#testing)
    - [Standalone Tests](#standalone-tests)
    - [SDK Tests](#sdk-tests)
  - [Alternatives](#alternatives)

Author: Jacob Snarr

## Motivation

Consider a Spring Boot application that uses the same Jackson `ObjectMapper` across its REST endpoints. We've configured it to use snake case for field names, serialize dates in a specific format and omit certain fields.

What happens if a REST endpoint and a Task both return the same Record?

```java
public record AddressUpdate(String addressLine2) {}
```

For `new AddressUpdate("Apt 4")`, we get two different results.

- The REST endpoint returns `{"address_line2":"Apt 4"}`.
- The Java SDK uses its own Gson instance (`LHLibUtil.LH_GSON`) and returns `{"addressLine2":"Apt 4"}`.

We can register an `LHJsonObjAdapter<AddressUpdate>` that calls our `ObjectMapper`, but we'd have to register an adapter for each top-level type. We'd like to reuse the same mapper across all of our Tasks.

While users migrate to [Structs](./002-move-to-strong-typing.md), many still rely on `JSON_OBJ` and `JSON_ARR` for Task inputs and outputs.

## Proposed Solution

We'll add `setJsonCodec()` to `LHConfigBuilder`. In the example above, we can wrap the application's existing `ObjectMapper` in a [`JacksonCodec`](#using-jackson).

```java
LHConfig config = LHConfig.newBuilder()
        .loadFromEnvVariables()
        .setJsonCodec(new JacksonCodec(applicationMapper))
        .build();
```

The Task now returns `{"address_line2":"Apt 4"}`. A Task that takes an `AddressUpdate` as input uses the same mapper to read it. If we don't call `setJsonCodec()`, the SDK continues to use Gson.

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

#### Serializing Null Fields

We can also customize Gson without giving up the SDK's date and timestamp adapters or its `LONG_OR_DOUBLE` number policy. For example, [#1953](https://github.com/littlehorse-enterprises/littlehorse/issues/1953) covers serializing null fields.

```java
Gson gson = LHLibUtil.LH_GSON.newBuilder().serializeNulls().create();

LHConfig config = LHConfig.newBuilder()
        .loadFromEnvVariables()
        .setJsonCodec(new GsonCodec(gson))
        .build();
```

Suppose a downstream Task leaves omitted fields unchanged and clears fields set to `null`. For `new AddressUpdate(null)`, the difference matters.

- By default, the SDK writes `{}` and the address stays the same.
- With `serializeNulls()`, the SDK writes `{"addressLine2":null}` and the Task clears the second line.

Returning Java `null` from the Task still produces an empty `VariableValue`.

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

Gson remains an `implementation` dependency of the Java SDK. The SDK doesn't need a Jackson dependency.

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
- An `Instant` returned directly from a Task remains a `TIMESTAMP`. The codec controls how an `Instant` inside a JSON object is serialized.

## Backwards Compatibility

- **Existing Workers.** All existing constructors and method signatures remain available. No configuration changes are required. Standalone calls to `LHLibUtil.objToVarVal(...)` and `LHVariableMapper.as(...)` keep their defaults.
- **Workflow mutations.** There are no changes to protobuf or the LH Server. Since [#1956](https://github.com/littlehorse-enterprises/littlehorse/pull/1956), the Server's Gson configuration preserves explicit nulls when it reserializes JSON. Other settings can differ. For example, the Server may remove whitespace from pretty-printed JSON.
- **Existing `WfRun`s.** Changing `addressLine2` to `address_line2` breaks the JSONPath `$.addressLine2`. Before switching writers, update affected JSONPaths and make sure readers support both formats.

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
