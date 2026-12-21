"""Collections of utils for general proposes"""

import json
from pathlib import Path
import sys
import datetime
from types import NoneType, UnionType
from typing import Any, Union, Annotated, get_args

from typing_extensions import get_origin

from littlehorse.exceptions import SerdeException
from littlehorse.model import (
    Array,
    Comparator,
    InlineArrayDef,
    TypeDefinition,
    VariableType,
    VariableValue,
    WfRunId,
)

NATIVE_PRIMITIVE_TYPES: dict[type, VariableType] = {
    str: VariableType.STR,
    int: VariableType.INT,
    float: VariableType.DOUBLE,
    bool: VariableType.BOOL,
    bytes: VariableType.BYTES,
    datetime.datetime: VariableType.TIMESTAMP,
    WfRunId: VariableType.WF_RUN_ID,
}


ArrayElementType = type | UnionType


def _resolve_array_element_type(element_type: ArrayElementType) -> tuple[type, bool]:
    """Return the primitive Python type and whether the annotation permits None."""
    primitive = element_type
    nullable = False
    if get_origin(element_type) in (Union, UnionType):
        args = get_args(element_type)
        if len(args) == 2 and NoneType in args:
            primitive = args[0] if args[1] is NoneType else args[1]
            nullable = True
    if not isinstance(primitive, type) or primitive not in NATIVE_PRIMITIVE_TYPES:
        raise TypeError(f"Unsupported LittleHorse Array element type: {element_type}")
    return primitive, nullable


def array_element_definition(element_type: ArrayElementType) -> TypeDefinition:
    # LittleHorse stores the primitive type. Nullability is a Python-side check.
    primitive, _ = _resolve_array_element_type(element_type)
    return TypeDefinition(primitive_type=NATIVE_PRIMITIVE_TYPES[primitive])


def validate_array_elements(value: Any, element_type: ArrayElementType) -> None:
    if not isinstance(value, list):
        raise TypeError(f"Expected a list for a native Array, got {type(value)}")
    primitive, nullable = _resolve_array_element_type(element_type)
    for index, item in enumerate(value):
        if item is None and nullable:
            continue
        # bool is an int subclass in Python, but BOOL and INT are distinct in LH.
        if type(item) is not primitive:
            raise TypeError(
                f"Array element {index} expected {element_type}, got {type(item)}"
            )


def array_type_definition(
    element_type: ArrayElementType, *, masked: bool = False
) -> TypeDefinition:
    return TypeDefinition(
        inline_array_def=InlineArrayDef(
            array_type=array_element_definition(element_type)
        ),
        masked=masked,
    )


def read_binary(file_path: Union[str, Path]) -> bytes:
    """Read a file to bytes.

    Args:
        file_path (Union[str, Path]): File location.

    Returns:
        bytes: File bytes.
    """
    with open(file_path, "rb") as file_input:
        return file_input.read()


def get_event_loop_is_deprecated() -> bool:
    """Verify if asyncio.get_event_loop()
    is deprecated for the current python version.

    https://docs.python.org/3/library/asyncio-eventloop.html#asyncio.get_event_loop.

    Use asyncio.run(main()).

    Returns:
        bool: True if python is greater or equal to 3.10.
    """
    return sys.version_info >= (3, 10, 0)


def to_variable_value(
    value: Any, *, array_element_type: ArrayElementType | None = None
) -> VariableValue:
    """Receives a python variable and return a VariableValue.

    Args:
        value (Any): Any value returned by a method.
        array_element_type: Native Array element type. Use T | None to allow null
            elements. Lists default to JSON when this argument is omitted.

    Returns:
        VariableValue: LH Variable.
    """

    def json_encoder(value: Any) -> Any:
        if hasattr(value, "__dict__"):
            return vars(value)
        return value

    if array_element_type is not None:
        validate_array_elements(value, array_element_type)
        array = Array(element_type=array_element_definition(array_element_type))
        for index, item in enumerate(value):
            try:
                array.items.append(to_variable_value(item))
            except (ValueError, OverflowError) as ex:
                raise TypeError(f"Invalid Array element {index}: {ex}") from ex
        return VariableValue(array=array)

    if value is None:
        return VariableValue()
    if isinstance(value, bool):
        return VariableValue(bool=value)
    if isinstance(value, str):
        return VariableValue(str=value)
    if isinstance(value, int):
        return VariableValue(int=value)
    if isinstance(value, float):
        return VariableValue(double=value)
    if isinstance(value, bytes):
        return VariableValue(bytes=value)
    if isinstance(value, WfRunId):
        return VariableValue(wf_run_id=value)
    if isinstance(value, datetime.datetime):
        return VariableValue(utc_timestamp=value)

    # Check for @lh_struct_def-decorated objects
    from littlehorse.lh_struct import is_lh_struct, serialize_to_struct

    if is_lh_struct(type(value)):
        return VariableValue(struct=serialize_to_struct(value))

    try:
        if isinstance(value, dict):
            return VariableValue(
                json_obj=json.dumps(value, default=json_encoder),
            )
        if isinstance(value, list):
            return VariableValue(
                json_arr=json.dumps(value, default=json_encoder),
            )

        return VariableValue(json_obj=json.dumps(value, default=json_encoder))
    except Exception as e:
        raise SerdeException(
            f"Error when serializing value: '{value}' of type '{type(value)}'"
        ) from e


def extract_value(lh_value: VariableValue) -> Any:
    """Receives a LH value and maps it to a python object.

    Args:
        lh_value (VariableValue): LH Value.

    Returns:
        Any: Python value.
    """
    set_oneof = lh_value.WhichOneof("value")

    if set_oneof == "str":
        return lh_value.str
    if set_oneof == "int":
        return lh_value.int
    if set_oneof == "double":
        return lh_value.double
    if set_oneof == "bytes":
        return lh_value.bytes
    if set_oneof == "bool":
        return lh_value.bool
    if set_oneof == "utc_timestamp":
        return lh_value.utc_timestamp.ToDatetime()
    if set_oneof == "wf_run_id":
        return lh_value.wf_run_id
    if set_oneof is None:
        return None

    if set_oneof == "array":
        return [extract_value(item) for item in lh_value.array.items]

    if set_oneof == "struct":
        # Return the struct as a dict (field_name -> value)
        from littlehorse.lh_struct import _extract_struct_to_dict

        return _extract_struct_to_dict(lh_value.struct)

    try:
        if set_oneof == "json_obj":
            return json.loads(lh_value.json_obj)
        if set_oneof == "json_arr":
            return json.loads(lh_value.json_arr)
    except Exception as e:
        raise SerdeException(f"Error when deserializing {lh_value}") from e

    # VariableType.NULL
    return None


VARIABLE_TYPE_TO_TYPE_MAP = {
    VariableType.JSON_OBJ: dict[str, Any],
    VariableType.JSON_ARR: list[Any],
    VariableType.DOUBLE: float,
    VariableType.BOOL: bool,
    VariableType.STR: str,
    VariableType.INT: int,
    VariableType.BYTES: bytes,
    VariableType.TIMESTAMP: type(datetime.datetime),
    VariableType.WF_RUN_ID: type(WfRunId),
}


def to_type(lh_type: VariableType) -> type:
    """Receives a LH type and return a python type.

    Args:
        lh_type (VariableType): LH Type.

    Returns:
        Any: Python type.
    """
    type_to_return = VARIABLE_TYPE_TO_TYPE_MAP.get(lh_type)

    if type_to_return is None:
        raise ValueError("VariableType not found")

    return type_to_return


TYPE_TO_VARIABLE_TYPE_MAP = {
    value: key for key, value in VARIABLE_TYPE_TO_TYPE_MAP.items()
}


def to_variable_type(python_type: type) -> VariableType:
    """Receives a python type and return a LH Type.

    Args:
        python_type (type): Type.

    Returns:
        VariableType: LH TYpe.
    """
    type_to_return = TYPE_TO_VARIABLE_TYPE_MAP.get(python_type)
    if get_origin(python_type) is Annotated:
        return to_variable_type(get_args(python_type)[0])

    if type_to_return is None:
        raise ValueError(f"Type {python_type} not supported")

    return type_to_return


NEGATE_COMPARATOR_MAP = {
    Comparator.LESS_THAN: Comparator.GREATER_THAN_EQ,
    Comparator.GREATER_THAN_EQ: Comparator.LESS_THAN,
    Comparator.GREATER_THAN: Comparator.LESS_THAN_EQ,
    Comparator.LESS_THAN_EQ: Comparator.GREATER_THAN,
    Comparator.IN: Comparator.NOT_IN,
    Comparator.NOT_IN: Comparator.IN,
    Comparator.EQUALS: Comparator.NOT_EQUALS,
    Comparator.NOT_EQUALS: Comparator.EQUALS,
}


def negate_comparator(comparator: Comparator) -> Comparator:
    """Negates a comparator:

    Comparator.LESS_THAN => Comparator.GREATER_THAN_EQ
    Comparator.GREATER_THAN_EQ => Comparator.LESS_THAN
    Comparator.GREATER_THAN => Comparator.LESS_THAN_EQ
    Comparator.LESS_THAN_EQ => Comparator.GREATER_THAN
    Comparator.IN => Comparator.NOT_IN
    Comparator.NOT_IN => Comparator.IN
    Comparator.EQUALS => Comparator.NOT_EQUALS
    Comparator.NOT_EQUALS => Comparator.EQUALS

    Args:
        comparator (Comparator):Comparator

    Returns:
        Comparator: Comparator.
    """
    negation = NEGATE_COMPARATOR_MAP.get(comparator)
    if negation is None:
        raise ValueError("Comparator not found")
    return negation
