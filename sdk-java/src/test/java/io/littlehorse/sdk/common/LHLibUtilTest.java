package io.littlehorse.sdk.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.google.protobuf.Timestamp;
import io.littlehorse.sdk.common.adapter.LHIntegerAdapter;
import io.littlehorse.sdk.common.adapter.LHJsonObjAdapter;
import io.littlehorse.sdk.common.adapter.LHStringAdapter;
import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.exception.LHSerdeException;
import io.littlehorse.sdk.common.internal.LHValueMapper;
import io.littlehorse.sdk.common.proto.Array;
import io.littlehorse.sdk.common.proto.InlineMapDef;
import io.littlehorse.sdk.common.proto.InlineStruct;
import io.littlehorse.sdk.common.proto.Struct;
import io.littlehorse.sdk.common.proto.StructDefId;
import io.littlehorse.sdk.common.proto.StructField;
import io.littlehorse.sdk.common.proto.TaskRunId;
import io.littlehorse.sdk.common.proto.TypeDefinition;
import io.littlehorse.sdk.common.proto.VariableType;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.common.proto.WfRunId;
import io.littlehorse.sdk.worker.LHStructDef;
import io.littlehorse.sdk.worker.LHStructField;
import io.littlehorse.sdk.worker.LHStructIgnore;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

public class LHLibUtilTest {
    @LHStructDef("record-address")
    public record AddressForWrite(String street) {}

    @LHStructDef("record-address")
    record PackageAddress(String street) {}

    @LHStructDef("record-address")
    private record PrivateAddress(String street) {}

    @Test
    void doesNotBypassPrivateRecordConstructorAccess() {
        var value = LHLibUtil.objToVarVal(new AddressForWrite("Main"));
        assertThatThrownBy(() -> LHLibUtil.varValToObj(value, PrivateAddress.class))
                .isInstanceOfSatisfying(LHSerdeException.class, failure -> assertThat(failure.getParent())
                        .isInstanceOf(IllegalAccessException.class));
    }

    @Test
    void readsPackagePrivateRecordInOriginalPackage() {
        var value = LHLibUtil.objToVarVal(new AddressForWrite("Main"));
        assertThat(LHLibUtil.varValToObj(value, PackageAddress.class)).isEqualTo(new PackageAddress("Main"));
    }

    @Test
    void rejectsNonArrayValuesInsteadOfReturningAnEmptyNativeArray() {
        var mapper = new LHValueMapper(LHTypeAdapterRegistry.empty(), Map.of());
        for (var value : List.of(
                VariableValue.getDefaultInstance(),
                VariableValue.newBuilder().setStr("text").build())) {
            assertThatThrownBy(() -> mapper.deserializeNativeArray(value, String[].class))
                    .isInstanceOf(LHSerdeException.class)
                    .hasMessageContaining("expected ARRAY");
        }
    }

    @Test
    void shouldParseParentWfRunId() {
        String child = "anakin";
        String parent = "obi-wan";
        String grandparent = "qui-gon";

        WfRunId quiGon = WfRunId.newBuilder().setId(grandparent).build();
        WfRunId obiWan =
                WfRunId.newBuilder().setId(parent).setParentWfRunId(quiGon).build();
        WfRunId anakin =
                WfRunId.newBuilder().setId(child).setParentWfRunId(obiWan).build();

        String anakinStr = LHLibUtil.wfRunIdToString(anakin);
        Assertions.assertThat(anakinStr).isEqualTo(grandparent + "_" + parent + "_" + child);

        // Darth vader is Anakin but re-constructed
        WfRunId darthVader = LHLibUtil.wfRunIdFromString(anakinStr);
        Assertions.assertThat(darthVader.getId()).isEqualTo(child);
        Assertions.assertThat(darthVader.getParentWfRunId().getId()).isEqualTo(parent);
        Assertions.assertThat(darthVader.getParentWfRunId().getParentWfRunId().getId())
                .isEqualTo(grandparent);
    }

    @Test
    void shouldToStringWfRunIdWhenNoParent() {
        String idStr = "asdfasdf";
        WfRunId id = WfRunId.newBuilder().setId(idStr).build();
        Assertions.assertThat(LHLibUtil.wfRunIdToString(id)).isEqualTo(idStr);

        String taskGuid = "task-guid";
        TaskRunId taskRunid =
                TaskRunId.newBuilder().setWfRunId(id).setTaskGuid(taskGuid).build();
        Assertions.assertThat(LHLibUtil.taskRunIdToString(taskRunid)).isEqualTo(idStr + "/" + taskGuid);
    }

    @Test
    void shouldIncludeParentWfRunidOnToString() {
        String parentId = "parent";
        String childId = "child";
        WfRunId id = WfRunId.newBuilder()
                .setId(childId)
                .setParentWfRunId(WfRunId.newBuilder().setId(parentId))
                .build();

        Assertions.assertThat(LHLibUtil.wfRunIdToString(id)).isEqualTo(parentId + "_" + childId);
    }

    @Test
    void shouldConvertJavaStringArrayClassToLHJsonArr() {
        Assertions.assertThat(LHLibUtil.javaClassToLHVarType(String[].class)).isEqualTo(VariableType.JSON_ARR);
    }

    @Test
    void shouldConvertJavaPojoArrayClassToLHJsonArr() {
        Assertions.assertThat(LHLibUtil.javaClassToLHVarType(Book[].class)).isEqualTo(VariableType.JSON_ARR);
    }

    @Test
    void shouldConvertJavaPojoClassToLHJsonObj() {
        Assertions.assertThat(LHLibUtil.javaClassToLHVarType(Book.class)).isEqualTo(VariableType.JSON_OBJ);
    }

    @Test
    void shouldConvertUUIDToString() {
        UUID uuid = UUID.randomUUID();

        VariableValue varVal = LHLibUtil.objToVarVal(uuid);

        Assertions.assertThat(varVal.getStr()).isEqualTo(uuid.toString());
    }

    @Test
    void validateMapToStringObjectConversion() {
        UUID uuid = UUID.fromString("fc03087-d265-11e7-b8c6-83e29cd24f4c");

        Map<String, Object> myMap = new HashMap<String, Object>();
        myMap.put("key1", 1); // Integer
        myMap.put("key2", 2.0); // Float
        myMap.put("key3", "three"); // String
        myMap.put("key4", true); // String
        myMap.put("key5", Map.of("four", 5.0)); // Map
        myMap.put("key6", List.of(6, uuid)); // List with UUID

        VariableValue varVal = LHLibUtil.objToVarVal(myMap);

        Assertions.assertThat(varVal.getJsonObj())
                .isEqualTo(
                        "{\"key1\":1,\"key2\":2.0,\"key5\":{\"four\":5.0},\"key6\":[6,\"0fc03087-d265-11e7-b8c6-83e29cd24f4c\"],\"key3\":\"three\",\"key4\":true}");
    }

    @Test
    void validateListToStringArrayConversion() {
        List<Object> list = new ArrayList<Object>();
        list.add("item1"); // String
        list.add(2); // Integer
        list.add(3.0); // Float
        list.add(Map.of("4", 5)); // Map
        list.add(List.of(6, "7")); // List

        VariableValue varVal = LHLibUtil.objToVarVal(list);

        Assertions.assertThat(varVal.getJsonArr()).isEqualTo("[\"item1\",2,3.0,{\"4\":5},[6,\"7\"]]");
    }

    @Test
    void validatePojoToStringObjectConversion() {
        VariableValue varVal = LHLibUtil.objToVarVal(getTestBook());

        Assertions.assertThat(varVal.getJsonObj())
                .isEqualTo(
                        "{\"title\":\"Frankenstein\",\"soldUnits\":3000000,\"cost\":9.99,\"genres\":[\"Classic\",\"Horror\",\"Science Fiction\"],\"isBestseller\":true,\"additionalAttributes\":{\"Published Year\":\"1818\",\"ISBN\":\"9780141439471\",\"Author\":\"Mary Shelley\"}}");
    }

    @Test
    void readsTimestampWithThePrecisionOfEachTargetType() {
        Instant instant = Instant.parse("2020-01-02T03:04:05.123456789Z");
        var timestamp = Timestamp.newBuilder()
                .setSeconds(instant.getEpochSecond())
                .setNanos(instant.getNano())
                .build();
        var value = VariableValue.newBuilder().setUtcTimestamp(timestamp).build();

        assertThat(LHLibUtil.varValToObj(value, Timestamp.class)).isEqualTo(timestamp);
        assertThat(LHLibUtil.varValToObj(value, Instant.class)).isEqualTo(instant);
        assertThat(LHLibUtil.varValToObj(value, LocalDateTime.class))
                .isEqualTo(LocalDateTime.ofInstant(instant, ZoneId.systemDefault()));
        assertThat(LHLibUtil.varValToObj(value, java.sql.Timestamp.class))
                .isEqualTo(new java.sql.Timestamp(instant.toEpochMilli()));
        assertThat(LHLibUtil.varValToObj(value, Date.class)).isEqualTo(Date.from(instant));
    }

    @Test
    void objToVarValFromInstantSetsUtcTimestamp() {
        Instant now = Instant.now();
        VariableValue val = LHLibUtil.objToVarVal(now);
        Assertions.assertThat(val.getValueCase()).isEqualTo(VariableValue.ValueCase.UTC_TIMESTAMP);
        Assertions.assertThat(val.getUtcTimestamp().getSeconds()).isEqualTo(now.getEpochSecond());
    }

    @Test
    void objToVarValFromDateSetsUtcTimestamp() {
        Date currentDate = new Date();
        VariableValue val = LHLibUtil.objToVarVal(currentDate);
        Assertions.assertThat(val.getValueCase()).isEqualTo(VariableValue.ValueCase.UTC_TIMESTAMP);
        Assertions.assertThat(val.getUtcTimestamp().getSeconds()).isEqualTo(currentDate.getTime() / 1000);
    }

    @Test
    void gsonInstantAndDateSerializeDeserialize() {
        Instant now = Instant.parse("2020-01-02T03:04:05.123Z");
        String instantJson = LHLibUtil.LH_GSON.toJson(now);
        Instant parsed = LHLibUtil.LH_GSON.fromJson(instantJson, Instant.class);
        Assertions.assertThat(parsed).isEqualTo(now);

        Date currentDate = Date.from(now);
        String dateJson = LHLibUtil.LH_GSON.toJson(currentDate);
        Date parsedDate = LHLibUtil.LH_GSON.fromJson(dateJson, Date.class);
        Assertions.assertThat(parsedDate.getTime()).isEqualTo(currentDate.getTime());
    }

    @Test
    void shouldRejectOverflowingIntButPreserveLong() {
        VariableValue value = VariableValue.newBuilder().setInt(4_294_967_297L).build();

        assertThat(LHLibUtil.varValToObj(value, long.class)).isEqualTo(value.getInt());
        assertThat(LHLibUtil.varValToObj(value, Long.class)).isEqualTo(value.getInt());
        assertThatThrownBy(() -> LHLibUtil.varValToObj(value, int.class)).isInstanceOf(LHSerdeException.class);
        assertThatThrownBy(() -> LHLibUtil.varValToObj(value, Integer.class)).isInstanceOf(LHSerdeException.class);
    }

    @Test
    void shouldRejectOverflowingIntBeforeCallingAdapter() {
        LHIntegerAdapter<?> adapter = mock(LHIntegerAdapter.class);
        when(adapter.getVariableType()).thenReturn(VariableType.INT);
        LHTypeAdapterRegistry registry = LHTypeAdapterRegistry.from(Map.of(UUID.class, adapter));
        VariableValue value = VariableValue.newBuilder().setInt(4_294_967_297L).build();

        assertThatThrownBy(() -> LHLibUtil.varValToObj(value, UUID.class, registry))
                .isInstanceOf(LHSerdeException.class);
        verify(adapter, never()).fromInteger(anyInt());
    }

    @Test
    void shouldUseRegisteredTypeAdapterForSerializationAndDeserialization() {
        LHStringAdapter<UUID> uuidAdapter = new LHStringAdapter<UUID>() {
            @Override
            public String toString(UUID src) {
                return src.toString();
            }

            @Override
            public UUID fromString(String src) {
                return UUID.fromString(src);
            }

            @Override
            public Class<UUID> getTypeClass() {
                return UUID.class;
            }
        };

        UUID uuid = UUID.randomUUID();
        LHTypeAdapterRegistry typeAdapterRegistry = LHTypeAdapterRegistry.from(Map.of(UUID.class, uuidAdapter));

        VariableValue serialized = LHLibUtil.objToVarVal(uuid, typeAdapterRegistry);
        Object deserialized = LHLibUtil.varValToObj(serialized, UUID.class, typeAdapterRegistry);

        Assertions.assertThat(serialized.getValueCase()).isEqualTo(VariableValue.ValueCase.STR);
        Assertions.assertThat(serialized.getStr()).isEqualTo(uuid.toString());
        Assertions.assertThat(deserialized).isEqualTo(uuid);
    }

    @Test
    void shouldUseDeclaredReturnTypeAdapterWhenSerializing() {
        LHStringAdapter<UUID> uuidAdapter = new LHStringAdapter<UUID>() {
            @Override
            public String toString(UUID src) {
                return src.toString();
            }

            @Override
            public UUID fromString(String src) {
                return UUID.fromString(src);
            }

            @Override
            public Class<UUID> getTypeClass() {
                return UUID.class;
            }
        };

        UUID uuid = UUID.randomUUID();
        LHTypeAdapterRegistry typeAdapterRegistry = LHTypeAdapterRegistry.from(Map.of(UUID.class, uuidAdapter));
        VariableValue serialized = LHLibUtil.objToVarVal(uuid, UUID.class, typeAdapterRegistry);

        Assertions.assertThat(serialized.getValueCase()).isEqualTo(VariableValue.ValueCase.STR);
        Assertions.assertThat(serialized.getStr()).isEqualTo(uuid.toString());
    }

    @Test
    void shouldUseTypeAdapterInsideStructFields() {
        LHStringAdapter<UUID> uuidAdapter = new LHStringAdapter<UUID>() {
            @Override
            public String toString(UUID src) {
                return src.toString();
            }

            @Override
            public UUID fromString(String src) {
                return UUID.fromString(src);
            }

            @Override
            public Class<UUID> getTypeClass() {
                return UUID.class;
            }
        };

        UUID uuid = UUID.randomUUID();
        AdapterStruct original = new AdapterStruct();
        original.setName("test-name");
        original.setId(uuid);
        LHTypeAdapterRegistry typeAdapterRegistry = LHTypeAdapterRegistry.from(Map.of(UUID.class, uuidAdapter));

        VariableValue serialized = LHLibUtil.objToVarVal(original, typeAdapterRegistry);
        AdapterStruct deserialized =
                (AdapterStruct) LHLibUtil.varValToObj(serialized, AdapterStruct.class, typeAdapterRegistry);

        Assertions.assertThat(serialized.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        Assertions.assertThat(serialized
                        .getStruct()
                        .getStruct()
                        .getFieldsMap()
                        .get("id")
                        .getValue()
                        .getValueCase())
                .isEqualTo(VariableValue.ValueCase.STR);
        Assertions.assertThat(serialized
                        .getStruct()
                        .getStruct()
                        .getFieldsMap()
                        .get("id")
                        .getValue()
                        .getStr())
                .isEqualTo(uuid.toString());
        Assertions.assertThat(deserialized.getName()).isEqualTo("test-name");
        Assertions.assertThat(deserialized.getId()).isEqualTo(uuid);
    }

    @Test
    void shouldDeserializeInlineStructFromStructVariableValue() {
        InlineStruct inlineStruct = InlineStruct.newBuilder()
                .putFields(
                        "name",
                        StructField.newBuilder()
                                .setValue(VariableValue.newBuilder().setStr("Luke"))
                                .build())
                .build();

        VariableValue wrappedValue = VariableValue.newBuilder()
                .setStruct(Struct.newBuilder()
                        .setStructDefId(StructDefId.newBuilder().setName("customer"))
                        .setStruct(inlineStruct))
                .build();

        Object deserialized = LHLibUtil.varValToObj(wrappedValue, InlineStruct.class);
        Assertions.assertThat(deserialized).isEqualTo(inlineStruct);
    }

    @Test
    void shouldSerializeInlineStructWithProvidedStructDefId() {
        InlineStruct inlineStruct = InlineStruct.newBuilder()
                .putFields(
                        "email",
                        StructField.newBuilder()
                                .setValue(VariableValue.newBuilder().setStr("leia@rebellion.example"))
                                .build())
                .build();

        VariableValue wrappedValue = LHLibUtil.inlineStructToVarVal(
                inlineStruct, StructDefId.newBuilder().setName("customer").build());

        Assertions.assertThat(wrappedValue.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        Assertions.assertThat(wrappedValue.getStruct().getStructDefId().getName())
                .isEqualTo("customer");
        Assertions.assertThat(wrappedValue.getStruct().getStruct()).isEqualTo(inlineStruct);
    }

    @Test
    void shouldSerializeArrayAsNativeLHArrayWhenRequested() {
        Long[] numbers = new Long[] {1L, 2L, 3L};

        VariableValue val = LHLibUtil.objToVarValAsNativeArray(numbers, Long[].class, LHTypeAdapterRegistry.empty());

        Assertions.assertThat(val.getValueCase()).isEqualTo(VariableValue.ValueCase.ARRAY);
        Assertions.assertThat(val.getArray().getItemsCount()).isEqualTo(3);
        Assertions.assertThat(val.getArray().getItems(0).getInt()).isEqualTo(1L);
        Assertions.assertThat(val.getArray().getItems(1).getInt()).isEqualTo(2L);
        Assertions.assertThat(val.getArray().getItems(2).getInt()).isEqualTo(3L);
    }

    @Test
    void shouldFailNativeArraySerializationForNonArrayDeclaredType() {
        Long[] numbers = new Long[] {1L};

        Assertions.assertThatThrownBy(
                        () -> LHLibUtil.objToVarValAsNativeArray(numbers, Long.class, LHTypeAdapterRegistry.empty()))
                .isInstanceOf(io.littlehorse.sdk.common.exception.LHSerdeException.class)
                .hasMessageContaining("must be a Java array type");
    }

    @Test
    void shouldDeserializeNativeLHArrayToJavaArray() {
        VariableValue nativeArray = VariableValue.newBuilder()
                .setArray(Array.newBuilder()
                        .addItems(VariableValue.newBuilder().setInt(7L))
                        .addItems(VariableValue.newBuilder().setInt(9L)))
                .build();

        Object out = LHLibUtil.varValToObj(nativeArray, Long[].class, LHTypeAdapterRegistry.empty());

        Assertions.assertThat((Long[]) out).containsExactly(7L, 9L);
    }

    private Book getTestBook() {
        String title = "Frankenstein";
        int soldUnits = 3000000;
        double cost = 9.99;

        List<String> genres = List.of("Classic", "Horror", "Science Fiction");

        Boolean isBestseller = true;

        Map<String, String> additionalAttributes = new HashMap<>();
        additionalAttributes.put("Author", "Mary Shelley");
        additionalAttributes.put("Published Year", "1818");
        additionalAttributes.put("ISBN", "9780141439471");

        return new Book(title, soldUnits, cost, genres, isBestseller, additionalAttributes);
    }

    private class Book {
        private String title;
        private int soldUnits;
        private double cost;
        private List<String> genres;
        private Boolean isBestseller;
        private Map<String, String> additionalAttributes;

        public Book(
                String title,
                int soldUnits,
                double cost,
                List<String> genres,
                Boolean isBestseller,
                Map<String, String> additionalAttributes) {
            this.title = title;
            this.soldUnits = soldUnits;
            this.cost = cost;
            this.genres = genres;
            this.isBestseller = isBestseller;
            this.additionalAttributes = additionalAttributes;
        }
    }

    @LHStructDef("adapter-struct")
    public static class AdapterStruct {
        private UUID id;
        private String name;

        public UUID getId() {
            return id;
        }

        public void setId(UUID id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @LHStructDef("nullable-field-struct")
    public static class NullableFieldStruct {
        // Below annotation doesn't do anything in this test but serves as documentation for the intent
        // of the field.
        @LHStructField(isNullable = true)
        private String nullableField;

        public String getNullableField() {
            return nullableField;
        }

        public void setNullableField(String nullableField) {
            this.nullableField = nullableField;
        }
    }

    public static class InlineAddress {
        private String street;

        public String getStreet() {
            return street;
        }

        public void setStreet(String street) {
            this.street = street;
        }
    }

    @Test
    void reportsMissingPojoFieldWithItsDeclaringClass() {
        var value = VariableValue.newBuilder()
                .setStruct(Struct.getDefaultInstance())
                .build();

        assertThatThrownBy(() -> LHLibUtil.varValToObj(value, InlineAddress.class))
                .isInstanceOf(LHSerdeException.class)
                .hasMessageContaining("no such field [street]")
                .hasMessageContaining(InlineAddress.class.getName());
    }

    @LHStructDef("inline-address-holder")
    public static class InlineAddressHolder {
        private InlineAddress address;
        private InlineAddress[] previousAddresses;
        private Map<String, InlineAddress> addressesByLabel;

        public InlineAddress getAddress() {
            return address;
        }

        public void setAddress(InlineAddress address) {
            this.address = address;
        }

        public InlineAddress[] getPreviousAddresses() {
            return previousAddresses;
        }

        public void setPreviousAddresses(InlineAddress[] previousAddresses) {
            this.previousAddresses = previousAddresses;
        }

        public Map<String, InlineAddress> getAddressesByLabel() {
            return addressesByLabel;
        }

        public void setAddressesByLabel(Map<String, InlineAddress> addressesByLabel) {
            this.addressesByLabel = addressesByLabel;
        }
    }

    @Test
    void shouldSerializeNullFieldAsValueNotSet() {
        NullableFieldStruct pojo = new NullableFieldStruct();
        pojo.setNullableField(null);

        Struct struct = LHLibUtil.serializeToStruct(pojo);

        VariableValue nullableFieldVal =
                struct.getStruct().getFieldsMap().get("nullableField").getValue();

        Assertions.assertThat(nullableFieldVal.getValueCase()).isEqualTo(VariableValue.ValueCase.VALUE_NOT_SET);
    }

    @Test
    void shouldDeserializeValueNotSetFieldAsNullOnPojo() {
        // Build a Struct where 'nullableField' is present but null VALUE_NOT_SET
        VariableValue structVal = VariableValue.newBuilder()
                .setStruct(Struct.newBuilder()
                        .setStructDefId(StructDefId.newBuilder()
                                .setName("nullable-field-struct")
                                .build())
                        .setStruct(InlineStruct.newBuilder()
                                .putFields(
                                        "nullableField",
                                        StructField.newBuilder()
                                                .setValue(VariableValue.newBuilder()
                                                        .build()) // VALUE_NOT_SET
                                                .build())
                                .build())
                        .build())
                .build();

        NullableFieldStruct pojo = (NullableFieldStruct) LHLibUtil.varValToObj(structVal, NullableFieldStruct.class);

        assertThat(pojo.getNullableField()).isNull();
    }

    @Test
    void shouldSerializeAndDeserializeRecordStruct() {
        PersonRecordStruct original = new PersonRecordStruct("Leia", "Alderaan");

        VariableValue serialized = LHLibUtil.objToVarVal(original, LHTypeAdapterRegistry.empty());
        PersonRecordStruct deserialized = (PersonRecordStruct)
                LHLibUtil.varValToObj(serialized, PersonRecordStruct.class, LHTypeAdapterRegistry.empty());

        assertThat(serialized.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void shouldUseTypeAdapterInsideRecordStructFields() {
        LHStringAdapter<UUID> uuidAdapter = new LHStringAdapter<UUID>() {
            @Override
            public String toString(UUID src) {
                return src.toString();
            }

            @Override
            public UUID fromString(String src) {
                return UUID.fromString(src);
            }

            @Override
            public Class<UUID> getTypeClass() {
                return UUID.class;
            }
        };

        UUID uuid = UUID.randomUUID();
        AdapterRecordStruct original = new AdapterRecordStruct(uuid, "test-name");
        LHTypeAdapterRegistry typeAdapterRegistry = LHTypeAdapterRegistry.from(Map.of(UUID.class, uuidAdapter));

        VariableValue serialized = LHLibUtil.objToVarVal(original, typeAdapterRegistry);
        AdapterRecordStruct deserialized =
                (AdapterRecordStruct) LHLibUtil.varValToObj(serialized, AdapterRecordStruct.class, typeAdapterRegistry);

        assertThat(serialized.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        assertThat(serialized
                        .getStruct()
                        .getStruct()
                        .getFieldsMap()
                        .get("id")
                        .getValue()
                        .getValueCase())
                .isEqualTo(VariableValue.ValueCase.STR);
        assertThat(serialized
                        .getStruct()
                        .getStruct()
                        .getFieldsMap()
                        .get("id")
                        .getValue()
                        .getStr())
                .isEqualTo(uuid.toString());
        assertThat(deserialized).isEqualTo(original);
    }

    public record AddressRecord(String city, int zip) {}

    public record AddressWithGetter(String city, int zip) {
        @LHStructField(name = "town")
        public String getCity() {
            return city;
        }
    }

    @LHStructDef("customer")
    public record CustomerRecord(AddressRecord address) {}

    @Test
    void readsLegacyEmptyInlineRecord() throws Exception {
        // Customer(Address("Miami")) serialized by the pre-record-component writer at f24b9a4d5.
        byte[] legacy = java.util.HexFormat.of()
                .parseHex(
                        "5a2c0a150a08637573746f6d657210ffffffffffffffffff0112130a110a076164647265737312060a045a021200");
        assertThat(LHLibUtil.varValToObj(VariableValue.parseFrom(legacy), CustomerRecord.class))
                .isEqualTo(new CustomerRecord(new AddressRecord(null, 0)));
    }

    @Test
    void writesLegacyEmptyInlineRecord() {
        CustomerRecord customer = new CustomerRecord(new AddressRecord("Miami", 33101));
        VariableValue wire = LHLibUtil.objToVarVal(customer);
        var address = wire.getStruct().getStruct().getFieldsOrThrow("address").getValue();
        assertThat(address.getStruct().getStruct().getFieldsMap()).isEmpty();
    }

    @Test
    void writesAndReadsInlineRecordWithRenamedBeanGetter() {
        var value = new AddressWithGetter("Miami", 33101);
        assertThat(LHLibUtil.objToVarValAsStruct(
                        value, AddressWithGetter.class, LHTypeAdapterRegistry.empty(), Map.of()))
                .isEqualTo(inlineRecordWithString("town", "Miami"));
        assertThat(LHLibUtil.varValToObj(inlineRecordWithString("town", "Miami"), AddressWithGetter.class))
                .isEqualTo(new AddressWithGetter("Miami", 0));
    }

    @Test
    void readsLegacyBeanFieldsWithUnknownFields() {
        var wire = inlineRecordWithString("town", "Miami").toBuilder();
        wire.getStructBuilder().getStructBuilder().putFields("country", StructField.getDefaultInstance());
        assertThat(LHLibUtil.varValToObj(wire.build(), AddressWithGetter.class))
                .isEqualTo(new AddressWithGetter("Miami", 0));
    }

    @Test
    void readsEmptyLegacyRecordWithOnlyUnknownFields() {
        assertThat(LHLibUtil.varValToObj(inlineRecordWithString("country", "US"), AddressRecord.class))
                .isEqualTo(new AddressRecord(null, 0));
    }

    @Test
    void readsCompleteComponentRecordWithUnknownFields() {
        var wire = inlineRecordWithString("city", "Miami").toBuilder();
        wire.getStructBuilder()
                .getStructBuilder()
                .putFields(
                        "zip",
                        StructField.newBuilder()
                                .setValue(VariableValue.newBuilder().setInt(33101))
                                .build())
                .putFields(
                        "town",
                        StructField.newBuilder()
                                .setValue(VariableValue.newBuilder().setStr("old name"))
                                .build())
                .putFields("country", StructField.getDefaultInstance());
        assertThat(LHLibUtil.varValToObj(wire.build(), AddressWithGetter.class))
                .isEqualTo(new AddressWithGetter("Miami", 33101));
    }

    @Test
    void rejectsPartialInlineRecordThatMatchesNeitherFormat() {
        assertThatThrownBy(() -> LHLibUtil.varValToObj(inlineRecordWithString("city", "Miami"), AddressRecord.class))
                .isInstanceOf(LHSerdeException.class)
                .hasMessageContaining("expected field [zip]");
    }

    private static VariableValue inlineRecordWithString(String name, String value) {
        StructField field = StructField.newBuilder()
                .setValue(VariableValue.newBuilder().setStr(value))
                .build();
        return VariableValue.newBuilder()
                .setStruct(
                        Struct.newBuilder().setStruct(InlineStruct.newBuilder().putFields(name, field)))
                .build();
    }

    @LHStructDef("person-record-struct")
    public record PersonRecordStruct(String name, String address) {}

    @LHStructDef("nullable-record-struct")
    public record NullableRecordStruct(@LHStructField(isNullable = true) String nullableField) {}

    @LHStructDef("adapter-record-struct")
    public record AdapterRecordStruct(UUID id, String name) {}

    @LHStructDef("record-map-holder")
    public record RecordMapHolder(Map<String, InlineAddress> addresses) {}

    @LHStructDef("record-array-holder")
    public record RecordArrayHolder(InlineAddress[] addresses) {}

    @LHStructDef("ignored-record-struct")
    public record IgnoredRecordStruct(
            String name,
            @LHStructIgnore String internalId,
            @LHStructIgnore boolean booleanValue,
            @LHStructIgnore byte byteValue,
            @LHStructIgnore char charValue,
            @LHStructIgnore short shortValue,
            @LHStructIgnore int intValue,
            @LHStructIgnore long longValue,
            @LHStructIgnore float floatValue,
            @LHStructIgnore double doubleValue) {}

    @Test
    void shouldRoundTripNullFieldInsideRecord() {
        NullableRecordStruct original = new NullableRecordStruct(null);

        VariableValue serialized = LHLibUtil.objToVarVal(original);
        NullableRecordStruct deserialized =
                (NullableRecordStruct) LHLibUtil.varValToObj(serialized, NullableRecordStruct.class);

        VariableValue nullableField = serialized
                .getStruct()
                .getStruct()
                .getFieldsOrThrow("nullableField")
                .getValue();
        assertThat(nullableField.getValueCase()).isEqualTo(VariableValue.ValueCase.VALUE_NOT_SET);
        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void shouldRoundTripTypedMapInsideRecordStruct() {
        InlineAddress address = new InlineAddress();
        address.setStreet("Main St");
        RecordMapHolder original = new RecordMapHolder(Map.of("home", address));

        VariableValue serialized = LHLibUtil.objToVarVal(original);
        RecordMapHolder deserialized = (RecordMapHolder) LHLibUtil.varValToObj(serialized, RecordMapHolder.class);

        assertThat(deserialized.addresses().get("home")).isInstanceOf(InlineAddress.class);
        assertThat(deserialized.addresses().get("home").getStreet()).isEqualTo("Main St");
    }

    @Test
    void shouldRoundTripInlineStructArrayInsideRecord() {
        InlineAddress address = new InlineAddress();
        address.setStreet("Main St");
        RecordArrayHolder original = new RecordArrayHolder(new InlineAddress[] {address});

        VariableValue serialized = LHLibUtil.objToVarVal(original);
        RecordArrayHolder deserialized = (RecordArrayHolder) LHLibUtil.varValToObj(serialized, RecordArrayHolder.class);

        VariableValue arrayValue =
                serialized.getStruct().getStruct().getFieldsOrThrow("addresses").getValue();
        assertThat(arrayValue.getValueCase()).isEqualTo(VariableValue.ValueCase.ARRAY);
        assertThat(arrayValue.getArray().getItems(0).getStruct().hasStructDefId())
                .isFalse();
        assertThat(deserialized.addresses()).hasSize(1);
        assertThat(deserialized.addresses()[0].getStreet()).isEqualTo("Main St");
    }

    @Test
    void shouldUseJavaDefaultsForIgnoredRecordComponents() {
        IgnoredRecordStruct original =
                new IgnoredRecordStruct("Leia", "internal-123", true, (byte) 1, 'x', (short) 2, 3, 4L, 5.0f, 6.0d);

        VariableValue serialized = LHLibUtil.objToVarVal(original);
        IgnoredRecordStruct deserialized =
                (IgnoredRecordStruct) LHLibUtil.varValToObj(serialized, IgnoredRecordStruct.class);

        assertThat(serialized.getStruct().getStruct().getFieldsMap()).containsOnlyKeys("name");
        assertThat(deserialized)
                .isEqualTo(new IgnoredRecordStruct("Leia", null, false, (byte) 0, '\0', (short) 0, 0, 0L, 0.0f, 0.0d));
    }

    @Test
    void shouldRoundTripInlinePojoFieldsAndArrayElements() throws LHSerdeException {
        InlineAddress address = new InlineAddress();
        address.setStreet("Main St");
        InlineAddressHolder holder = new InlineAddressHolder();
        holder.setAddress(address);
        holder.setPreviousAddresses(new InlineAddress[] {address});
        holder.setAddressesByLabel(Map.of("home", address));

        Struct struct = LHLibUtil.serializeToStruct(holder);
        VariableValue nestedAddress =
                struct.getStruct().getFieldsMap().get("address").getValue();
        VariableValue arrayAddress = struct.getStruct()
                .getFieldsMap()
                .get("previousAddresses")
                .getValue()
                .getArray()
                .getItems(0);
        VariableValue mapAddress = struct.getStruct()
                .getFieldsMap()
                .get("addressesByLabel")
                .getValue()
                .getMap()
                .getEntries(0)
                .getValue();

        assertThat(nestedAddress.getStruct().hasStructDefId()).isFalse();
        assertThat(arrayAddress.getStruct().hasStructDefId()).isFalse();
        assertThat(mapAddress.getStruct().hasStructDefId()).isFalse();

        InlineAddressHolder result = (InlineAddressHolder) LHLibUtil.varValToObj(
                VariableValue.newBuilder().setStruct(struct).build(), InlineAddressHolder.class);
        assertThat(result.getAddress().getStreet()).isEqualTo("Main St");
        assertThat(result.getPreviousAddresses()[0].getStreet()).isEqualTo("Main St");
        assertThat(result.getAddressesByLabel().get("home").getStreet()).isEqualTo("Main St");
    }

    @Test
    void shouldSerializeMapAsNativeLHMapWhenRequested() {
        Map<String, Long> items = Map.of("apples", 3L, "bananas", 5L);

        InlineMapDef mapType = InlineMapDef.newBuilder()
                .setKeyType(TypeDefinition.newBuilder().setPrimitiveType(VariableType.STR))
                .setValueType(TypeDefinition.newBuilder().setPrimitiveType(VariableType.INT))
                .build();

        VariableValue val = LHLibUtil.objToVarValAsNativeMap(items, mapType, LHTypeAdapterRegistry.empty());

        Assertions.assertThat(val.getValueCase()).isEqualTo(VariableValue.ValueCase.MAP);
        Assertions.assertThat(val.getMap().hasMapType()).isTrue();
        Assertions.assertThat(val.getMap().getMapType()).isEqualTo(mapType);
        Assertions.assertThat(val.getMap().getEntriesCount()).isEqualTo(2);

        Map<String, Long> roundTripped = new HashMap<>();
        for (io.littlehorse.sdk.common.proto.Map.Entry entry : val.getMap().getEntriesList()) {
            roundTripped.put(entry.getKey().getStr(), entry.getValue().getInt());
        }
        Assertions.assertThat(roundTripped).containsEntry("apples", 3L).containsEntry("bananas", 5L);
    }

    @Test
    void shouldFailNativeMapSerializationForNonMapObject() {
        Assertions.assertThatThrownBy(
                        () -> LHLibUtil.objToVarValAsNativeMap("not-a-map", null, LHTypeAdapterRegistry.empty()))
                .isInstanceOf(LHSerdeException.class)
                .hasMessageContaining("java.util.Map");
    }

    @Test
    void shouldDeserializeNativeLHMapToJavaMap() {
        VariableValue nativeMap = VariableValue.newBuilder()
                .setMap(io.littlehorse.sdk.common.proto.Map.newBuilder()
                        .addEntries(io.littlehorse.sdk.common.proto.Map.Entry.newBuilder()
                                .setKey(VariableValue.newBuilder().setStr("x"))
                                .setValue(VariableValue.newBuilder().setInt(10L)))
                        .addEntries(io.littlehorse.sdk.common.proto.Map.Entry.newBuilder()
                                .setKey(VariableValue.newBuilder().setStr("y"))
                                .setValue(VariableValue.newBuilder().setInt(20L))))
                .build();

        @SuppressWarnings("unchecked")
        Map<Object, Object> out =
                (Map<Object, Object>) LHLibUtil.varValToObj(nativeMap, Map.class, LHTypeAdapterRegistry.empty());

        Assertions.assertThat(out).containsEntry("x", 10L).containsEntry("y", 20L);
    }

    @Test
    void onlyAppliesObjectAdapterWhenMapValueTypeIsExplicit() {
        String json = "{\"name\":\"Ada\"}";
        LHJsonObjAdapter<?> adapter = mock(LHJsonObjAdapter.class);
        when(adapter.getVariableType()).thenReturn(VariableType.JSON_OBJ);
        doReturn("adapted").when(adapter).fromJsonObj(json);
        var registry = LHTypeAdapterRegistry.from(Map.of(Object.class, adapter));
        var nativeMap = VariableValue.newBuilder()
                .setMap(io.littlehorse.sdk.common.proto.Map.newBuilder()
                        .addEntries(io.littlehorse.sdk.common.proto.Map.Entry.newBuilder()
                                .setKey(VariableValue.newBuilder().setStr("customer"))
                                .setValue(VariableValue.newBuilder().setJsonObj(json))))
                .build();

        assertThat(LHLibUtil.varValToObj(nativeMap, Map.class, registry))
                .isEqualTo(Map.of("customer", Map.of("name", "Ada")));
        assertThat(LHLibUtil.varValToNativeMap(nativeMap, String.class, Object.class, registry, Map.of()))
                .containsEntry("customer", "adapted");
    }

    @Test
    void shouldSerializeNullMapAsValueNotSet() {
        VariableValue val = LHLibUtil.objToVarValAsNativeMap(null, null, LHTypeAdapterRegistry.empty());
        Assertions.assertThat(val.getValueCase()).isEqualTo(VariableValue.ValueCase.VALUE_NOT_SET);
    }

    @LHStructDef("${company}-customer")
    public static class PlaceholderCustomer {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @Test
    void shouldResolvePlaceholdersWhenSerializingStructToStruct() {
        PlaceholderCustomer pojo = new PlaceholderCustomer();
        pojo.setName("Alice");

        Struct struct = LHLibUtil.serializeToStruct(pojo, LHTypeAdapterRegistry.empty(), Map.of("company", "acme"));

        Assertions.assertThat(struct.getStructDefId().getName()).isEqualTo("acme-customer");
        Assertions.assertThat(
                        struct.getStruct().getFieldsMap().get("name").getValue().getStr())
                .isEqualTo("Alice");
    }

    @Test
    void shouldResolvePlaceholdersWhenSerializingStructViaObjToVarVal() {
        PlaceholderCustomer pojo = new PlaceholderCustomer();
        pojo.setName("Bob");

        VariableValue val = LHLibUtil.objToVarVal(
                pojo, PlaceholderCustomer.class, LHTypeAdapterRegistry.empty(), Map.of("company", "acme"));

        Assertions.assertThat(val.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        Assertions.assertThat(val.getStruct().getStructDefId().getName()).isEqualTo("acme-customer");
    }

    @Test
    void shouldFailSerializingPlaceholderStructWithoutPlaceholderValues() {
        PlaceholderCustomer pojo = new PlaceholderCustomer();
        pojo.setName("Carol");

        Assertions.assertThatThrownBy(() -> LHLibUtil.serializeToStruct(pojo, LHTypeAdapterRegistry.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("company");
    }

    @Test
    void shouldRoundTripPlaceholderStructWithResolvedName() {
        PlaceholderCustomer pojo = new PlaceholderCustomer();
        pojo.setName("Dave");

        Struct struct = LHLibUtil.serializeToStruct(pojo, LHTypeAdapterRegistry.empty(), Map.of("company", "acme"));
        VariableValue structVal = VariableValue.newBuilder().setStruct(struct).build();

        PlaceholderCustomer roundTripped = (PlaceholderCustomer) LHLibUtil.varValToObj(
                structVal, PlaceholderCustomer.class, LHTypeAdapterRegistry.empty(), Map.of("company", "acme"));

        Assertions.assertThat(roundTripped.getName()).isEqualTo("Dave");
    }

    @LHStructDef("${company}-order")
    public static class PlaceholderOrder {
        private String orderId;
        private PlaceholderCustomer customer;

        public String getOrderId() {
            return orderId;
        }

        public void setOrderId(String orderId) {
            this.orderId = orderId;
        }

        public PlaceholderCustomer getCustomer() {
            return customer;
        }

        public void setCustomer(PlaceholderCustomer customer) {
            this.customer = customer;
        }
    }

    @LHStructDef("${company}-record-order")
    public record PlaceholderRecordOrder(String orderId, PlaceholderCustomer customer) {}

    @Test
    void shouldResolvePlaceholdersInNestedStruct() {
        PlaceholderCustomer customer = new PlaceholderCustomer();
        customer.setName("Frank");

        PlaceholderOrder order = new PlaceholderOrder();
        order.setOrderId("order-1");
        order.setCustomer(customer);

        Struct struct = LHLibUtil.serializeToStruct(order, LHTypeAdapterRegistry.empty(), Map.of("company", "acme"));

        // Outer struct name is resolved.
        Assertions.assertThat(struct.getStructDefId().getName()).isEqualTo("acme-order");

        // Nested struct field is itself resolved to the correct StructDefId name.
        VariableValue customerVal =
                struct.getStruct().getFieldsMap().get("customer").getValue();
        Assertions.assertThat(customerVal.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        Assertions.assertThat(customerVal.getStruct().getStructDefId().getName())
                .isEqualTo("acme-customer");
        Assertions.assertThat(customerVal
                        .getStruct()
                        .getStruct()
                        .getFieldsMap()
                        .get("name")
                        .getValue()
                        .getStr())
                .isEqualTo("Frank");
    }

    @Test
    void shouldRoundTripNestedPlaceholderStruct() {
        PlaceholderCustomer customer = new PlaceholderCustomer();
        customer.setName("Grace");

        PlaceholderOrder order = new PlaceholderOrder();
        order.setOrderId("order-2");
        order.setCustomer(customer);

        Struct struct = LHLibUtil.serializeToStruct(order, LHTypeAdapterRegistry.empty(), Map.of("company", "acme"));
        VariableValue structVal = VariableValue.newBuilder().setStruct(struct).build();

        PlaceholderOrder roundTripped = (PlaceholderOrder) LHLibUtil.varValToObj(
                structVal, PlaceholderOrder.class, LHTypeAdapterRegistry.empty(), Map.of("company", "acme"));

        Assertions.assertThat(roundTripped.getOrderId()).isEqualTo("order-2");
        Assertions.assertThat(roundTripped.getCustomer()).isNotNull();
        Assertions.assertThat(roundTripped.getCustomer().getName()).isEqualTo("Grace");
    }

    @Test
    void shouldRoundTripNestedPlaceholderStructInsideRecord() {
        PlaceholderCustomer customer = new PlaceholderCustomer();
        customer.setName("Han");
        PlaceholderRecordOrder order = new PlaceholderRecordOrder("order-3", customer);

        VariableValue serialized = LHLibUtil.objToVarVal(
                order, PlaceholderRecordOrder.class, LHTypeAdapterRegistry.empty(), Map.of("company", "acme"));
        PlaceholderRecordOrder deserialized = (PlaceholderRecordOrder) LHLibUtil.varValToObj(
                serialized, PlaceholderRecordOrder.class, LHTypeAdapterRegistry.empty(), Map.of("company", "acme"));

        assertThat(deserialized.orderId()).isEqualTo("order-3");
        assertThat(deserialized.customer().getName()).isEqualTo("Han");
    }

    @LHStructDef("customer-v2-ux")
    public record CustomerV2Ux(String id, String name, String email) {}

    @Test
    void shouldFailDeserializingPartialStructPayloadWithMissingField() {
        Struct partialStruct = Struct.newBuilder()
                .setStructDefId(StructDefId.newBuilder().setName("customer-v2-ux"))
                .setStruct(InlineStruct.newBuilder()
                        .putFields(
                                "id",
                                StructField.newBuilder()
                                        .setValue(VariableValue.newBuilder().setStr("cust-123"))
                                        .build())
                        .putFields(
                                "name",
                                StructField.newBuilder()
                                        .setValue(VariableValue.newBuilder().setStr("Alice"))
                                        .build())
                        .build())
                .build();

        VariableValue varVal =
                VariableValue.newBuilder().setStruct(partialStruct).build();

        assertThatThrownBy(() -> LHLibUtil.varValToObj(varVal, CustomerV2Ux.class))
                .isInstanceOf(LHSerdeException.class)
                .hasMessageContaining("expected field [email]")
                .hasMessageContaining("Available fields");
    }

    @Test
    void shouldDeserializePartialPayloadIfFieldIsNullable() {
        @LHStructDef("customer-nullable-ux")
        record CustomerNullableUx(String id, String name, @LHStructField(isNullable = true) String email) {}

        Struct partialStruct = Struct.newBuilder()
                .setStructDefId(StructDefId.newBuilder().setName("customer-nullable-ux"))
                .setStruct(InlineStruct.newBuilder()
                        .putFields(
                                "id",
                                StructField.newBuilder()
                                        .setValue(VariableValue.newBuilder().setStr("cust-456"))
                                        .build())
                        .putFields(
                                "name",
                                StructField.newBuilder()
                                        .setValue(VariableValue.newBuilder().setStr("Bob"))
                                        .build())
                        .build())
                .build();

        VariableValue varVal =
                VariableValue.newBuilder().setStruct(partialStruct).build();

        assertThatThrownBy(() -> LHLibUtil.varValToObj(varVal, CustomerNullableUx.class))
                .isInstanceOf(LHSerdeException.class)
                .hasMessageContaining("expected field [email]")
                .hasMessageContaining("Available fields");
    }

    @LHStructDef("person-conflicted-ux")
    public record PersonConflictedUx(
            @LHStructField(name = "fullName") String name, @LHStructField(masked = true) String ssn) {
        @Override
        @LHStructField(name = "givenName", masked = false)
        public String name() {
            return name;
        }
    }

    @Test
    void shouldPreferRecordComponentAnnotationOverAccessorAnnotation() {
        PersonConflictedUx person = new PersonConflictedUx("Alice", "123-45-6789");
        VariableValue serialized = LHLibUtil.objToVarVal(person);
        PersonConflictedUx deserialized =
                (PersonConflictedUx) LHLibUtil.varValToObj(serialized, PersonConflictedUx.class);

        assertThat(serialized.getStruct().getStruct().getFieldsMap()).containsOnlyKeys("fullName", "ssn");
        assertThat(serialized
                        .getStruct()
                        .getStruct()
                        .getFieldsOrThrow("fullName")
                        .getValue()
                        .getStr())
                .isEqualTo("Alice");
        assertThat(deserialized).isEqualTo(person);
    }

    @LHStructDef("product-ux")
    public record ProductUx(String sku, String title, double price) {}

    @Test
    void shouldProvideHelpfulErrorWhenFieldsMismatch() {
        Struct mismatchedStruct = Struct.newBuilder()
                .setStructDefId(StructDefId.newBuilder().setName("product-ux"))
                .setStruct(InlineStruct.newBuilder()
                        .putFields(
                                "product_sku",
                                StructField.newBuilder()
                                        .setValue(VariableValue.newBuilder().setStr("SKU-001"))
                                        .build())
                        .putFields(
                                "title",
                                StructField.newBuilder()
                                        .setValue(VariableValue.newBuilder().setStr("Widget"))
                                        .build())
                        .putFields(
                                "price",
                                StructField.newBuilder()
                                        .setValue(VariableValue.newBuilder().setDouble(19.99))
                                        .build())
                        .build())
                .build();

        VariableValue varVal =
                VariableValue.newBuilder().setStruct(mismatchedStruct).build();

        assertThatThrownBy(() -> LHLibUtil.varValToObj(varVal, ProductUx.class))
                .isInstanceOf(LHSerdeException.class)
                .hasMessageContaining("expected field [sku]")
                .hasMessageContaining("product_sku");
    }

    @LHStructDef("person-v1-ux")
    public record PersonV1Ux(String name, int age) {}

    @LHStructDef("person-v1-ux")
    public record PersonReorderedUx(int age, String name) {}

    @Test
    void shouldDeserializeRecordWhenComponentOrderChanges() {
        PersonV1Ux original = new PersonV1Ux("Alice", 30);
        VariableValue serialized = LHLibUtil.objToVarVal(original);
        PersonReorderedUx deserialized = (PersonReorderedUx) LHLibUtil.varValToObj(serialized, PersonReorderedUx.class);

        assertThat(deserialized).isEqualTo(new PersonReorderedUx(30, "Alice"));
    }
}
