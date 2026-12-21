from __future__ import annotations

import unittest
from datetime import datetime
from typing import Annotated, Any, Optional
from unittest.mock import Mock

from littlehorse.exceptions import TaskSchemaMismatchException
from littlehorse.model import (
    Array,
    ScheduledTask,
    TaskDef,
    TaskStatus,
    TypeDefinition,
    VariableMutationType,
    VariableType,
    VariableValue,
    WfRunId,
)
from littlehorse.utils import extract_value, to_variable_value
from littlehorse.worker import LHConnection, LHTask, LHType, _create_task_def
from littlehorse.workflow import Workflow, WorkflowThread, to_variable_assignment


class TestArrayValues(unittest.TestCase):
    def test_round_trip(self):
        for element_type, primitive, item in [
            (int, VariableType.INT, 2**53 + 1),
            (str, VariableType.STR, "hello"),
            (float, VariableType.DOUBLE, 1.5),
            (bool, VariableType.BOOL, False),
            (bytes, VariableType.BYTES, b"data"),
            (datetime, VariableType.TIMESTAMP, datetime(2026, 1, 1)),
            (WfRunId, VariableType.WF_RUN_ID, WfRunId(id="run")),
        ]:
            for items in ([], [item]):
                with self.subTest(element_type=element_type, items=items):
                    value = to_variable_value(items, array_element_type=element_type)
                    self.assertEqual(value.WhichOneof("value"), "array")
                    self.assertEqual(
                        value.array.element_type,
                        TypeDefinition(primitive_type=primitive),
                    )
                    self.assertEqual(extract_value(value), items)

    def test_decode_native_array_without_element_metadata(self):
        value = VariableValue(array=Array(items=[VariableValue(int=42)]))
        self.assertEqual(extract_value(value), [42])

    def test_lists_still_default_to_json(self):
        self.assertEqual(to_variable_value([1, "a"]).json_arr, '[1, "a"]')

    def test_nullable_elements_keep_the_native_type(self):
        for items in ([], [None], [1, None, 3]):
            with self.subTest(items=items):
                value = to_variable_value(items, array_element_type=int | None)
                self.assertEqual(
                    value.array.element_type,
                    TypeDefinition(primitive_type=VariableType.INT),
                )
                self.assertEqual(extract_value(value), items)
        for element_type, items in (
            (int, [None]),
            (int | None, [True]),
            (int | str, []),
            (int | str | None, []),
        ):
            with self.subTest(element_type=element_type), self.assertRaises(TypeError):
                to_variable_value(items, array_element_type=element_type)

    def test_reject_wrong_element_types_even_for_bool_and_int(self):
        for value in ([1, "2"], [True], [2**63], "123"):
            with self.subTest(value=value), self.assertRaises(TypeError):
                to_variable_value(value, array_element_type=int)


class TestArrayWorkers(unittest.IsolatedAsyncioTestCase):
    def register(self, function):
        config = Mock(num_worker_threads=1)
        _create_task_def(function, "array-task", config)
        request = config.stub.return_value.PutTaskDef.call_args.args[0]
        return TaskDef(input_vars=request.input_vars, return_type=request.return_type)

    async def test_typed_input_and_return(self):
        async def echo(
            values: Annotated[list[int], LHType("numbers", masked=True)],
        ) -> list[int]:
            return values

        task_def = self.register(echo)
        param = task_def.input_vars[0]
        self.assertEqual(param.name, "numbers")
        self.assertTrue(param.type_def.masked)
        self.assertEqual(
            param.type_def.inline_array_def.array_type.primitive_type, VariableType.INT
        )
        self.assertEqual(
            task_def.return_type.return_type.inline_array_def,
            param.type_def.inline_array_def,
        )
        task = LHTask(echo, task_def)
        connection = LHConnection("localhost", Mock(num_worker_threads=1), task)
        for items in ([], [1, 2, 3]):
            scheduled = ScheduledTask()
            value = to_variable_value(items, array_element_type=int)
            scheduled.variables.add(var_name="numbers", value=value)
            report = await connection._run_task(scheduled)
            self.assertEqual(report.status, TaskStatus.TASK_SUCCESS)
            self.assertEqual(report.output, value)

    async def test_nullable_elements_round_trip_through_worker(self):
        async def echo(values: list[Optional[int]]) -> list[int | None]:
            return values

        task = LHTask(echo, self.register(echo))
        connection = LHConnection("localhost", Mock(num_worker_threads=1), task)
        value = VariableValue(
            array=Array(
                element_type=TypeDefinition(primitive_type=VariableType.INT),
                items=[VariableValue(int=1), VariableValue(), VariableValue(int=3)],
            )
        )
        scheduled = ScheduledTask()
        scheduled.variables.add(var_name="values", value=value)
        report = await connection._run_task(scheduled)
        self.assertEqual(report.status, TaskStatus.TASK_SUCCESS)
        self.assertEqual(report.output, value)

    async def test_invalid_element_rejected_before_worker_runs(self):
        calls = []

        async def consume(values: list[int]) -> int:
            calls.append(values)
            return len(values)

        task = LHTask(consume, self.register(consume))
        connection = LHConnection("localhost", Mock(num_worker_threads=1), task)
        for item in (VariableValue(), VariableValue(bool=True)):
            with self.subTest(item=item):
                scheduled = ScheduledTask()
                value = VariableValue(array=Array(items=[VariableValue(int=1), item]))
                scheduled.variables.add(var_name="values", value=value)
                with self.assertLogs(level="ERROR"):
                    report = await connection._run_task(scheduled)
                    self.assertEqual(calls, [])
                self.assertEqual(report.status, TaskStatus.TASK_FAILED)
                self.assertIn("Array element 1", report.error.message)

    async def test_registered_json_return_preserves_json_for_typed_workers(self):
        async def legacy() -> list[Any]:
            return []

        async def produces_ints() -> list[int]:
            return [1, 2]

        async def produces_objects() -> list[dict[str, int]]:
            return [{"id": 1}]

        async def produces_empty() -> list[int]:
            return []

        definition = self.register(legacy)
        for function in (produces_ints, produces_objects, produces_empty):
            with self.subTest(function=function):
                task = LHTask(function, definition)
                connection = LHConnection("localhost", Mock(num_worker_threads=1), task)
                report = await connection._run_task(ScheduledTask())
                self.assertEqual(report.status, TaskStatus.TASK_SUCCESS)
                self.assertTrue(report.output.HasField("json_arr"))
                self.assertEqual(extract_value(report.output), await function())

    def test_json_and_typed_lists_have_distinct_schemas(self):
        async def json_echo(values: list[Any]) -> list[Any]:
            return values

        async def ints(values: list[int]) -> list[int]:
            return values

        async def strings(values: list[str]) -> list[str]:
            return values

        json_task = self.register(json_echo)
        self.assertEqual(
            json_task.input_vars[0].type_def.primitive_type, VariableType.JSON_ARR
        )
        self.assertEqual(
            json_task.return_type.return_type.primitive_type, VariableType.JSON_ARR
        )
        LHTask(json_echo, json_task)
        for fn, definition in [
            (ints, json_task),
            (json_echo, self.register(ints)),
            (strings, self.register(ints)),
        ]:
            with self.assertRaises(TaskSchemaMismatchException):
                LHTask(fn, definition)

    def test_wrong_parameter_or_return_type(self):
        async def integers(items: list[int]) -> list[int]:
            return items

        async def wrong_input(items: list[str]) -> list[int]:
            return []

        async def wrong_output(items: list[int]) -> list[str]:
            return []

        definition = self.register(integers)
        for fn in (wrong_input, wrong_output):
            with self.subTest(fn=fn), self.assertRaises(TaskSchemaMismatchException):
                LHTask(fn, definition)

    async def test_mixed_output_is_a_serialization_failure(self):
        async def invalid() -> list[int]:
            return [1, False]

        async def unexpected_null() -> list[int]:
            return [1, None]

        for function in (invalid, unexpected_null):
            with self.subTest(function=function):
                task = LHTask(function, self.register(function))
                connection = LHConnection("localhost", Mock(num_worker_threads=1), task)
                with self.assertLogs(level="ERROR"):
                    report = await connection._run_task(ScheduledTask())
                self.assertEqual(report.status, TaskStatus.TASK_OUTPUT_SERDE_ERROR)


class TestArrayWorkflow(unittest.TestCase):
    def test_nullable_array_default_and_extension(self):
        def entrypoint(wf: WorkflowThread):
            values = wf.declare_array("ids", int | None, default_value=[None, 1])
            values.assign(values.extend([None]))

        spec = Workflow("test-nullable", entrypoint).compile()
        thread = spec.thread_specs[spec.entrypoint_thread_name]
        var = thread.variable_defs[0].var_def
        self.assertEqual(
            var.type_def.inline_array_def.array_type.primitive_type, VariableType.INT
        )
        self.assertEqual(extract_value(var.default_value), [None, 1])
        edge = thread.nodes["0-entrypoint-ENTRYPOINT"].outgoing_edges[0]
        rhs = edge.variable_mutations[0].rhs_assignment.expression.rhs.literal_value
        self.assertTrue(rhs.HasField("array"))
        self.assertEqual(extract_value(rhs), [None])

    def test_dynamic_index_and_removal(self):
        def entrypoint(wf: WorkflowThread):
            values = wf.declare_array("names", str, default_value=[])
            index = wf.declare_int("index")
            values.assign(
                values.remove_index(index).remove_if_present("old").extend(["new"])
            )
            wf.execute("read", values.get(index))

        spec = Workflow("test-select", entrypoint).compile()
        thread = spec.thread_specs[spec.entrypoint_thread_name]
        selector = thread.nodes["1-read-TASK"].task.variables[0].lh_path.path[0]
        self.assertEqual(selector.dynamic.variable_name, "index")
        edge = thread.nodes["0-entrypoint-ENTRYPOINT"].outgoing_edges[0]
        expr = edge.variable_mutations[0].rhs_assignment.expression
        self.assertEqual(expr.rhs.literal_value.array.items[0].str, "new")
        self.assertEqual(
            expr.lhs.expression.mutation_type, VariableMutationType.REMOVE_IF_PRESENT
        )
        self.assertEqual(
            expr.lhs.expression.lhs.expression.mutation_type,
            VariableMutationType.REMOVE_INDEX,
        )

    def test_explicit_array_literal_and_json_default(self):
        native = to_variable_value([42], array_element_type=int)
        self.assertEqual(to_variable_assignment(native).literal_value, native)
        self.assertEqual(to_variable_assignment([42]).literal_value.json_arr, "[42]")

    def test_invalid_array_definitions(self):
        for element_type, default in ((int, [True]), (Any, []), (dict, [])):
            with self.subTest(element_type=element_type), self.assertRaises(TypeError):
                Workflow(
                    "invalid", lambda wf: wf.declare_array("v", element_type, default)
                ).compile()

    def test_array_workflow(self):
        def entrypoint(wf: WorkflowThread):
            values = wf.declare_array("my-array", int).with_default([1, 2, 3])
            produced = wf.execute("produce-array")
            values.assign(values.extend(produced))
            wf.execute("consume-array", values)

        spec = Workflow("example-arrays", entrypoint).compile()
        thread = spec.thread_specs[spec.entrypoint_thread_name]
        var = thread.variable_defs[0].var_def
        self.assertEqual(
            var.type_def.inline_array_def.array_type.primitive_type, VariableType.INT
        )
        self.assertEqual(
            var.default_value, to_variable_value([1, 2, 3], array_element_type=int)
        )
        edge = thread.nodes["1-produce-array-TASK"].outgoing_edges[0]
        expr = edge.variable_mutations[0].rhs_assignment.expression
        self.assertEqual(expr.mutation_type, VariableMutationType.EXTEND)
        self.assertEqual(expr.lhs.variable_name, "my-array")
        self.assertEqual(expr.rhs.node_output.node_name, "1-produce-array-TASK")
        self.assertEqual(
            thread.nodes["2-consume-array-TASK"].task.variables[0].variable_name,
            "my-array",
        )

    def test_typed_literals_and_index(self):
        def entrypoint(wf: WorkflowThread):
            values = wf.declare_array("ids", int).required().masked()
            values.assign([])
            values.assign(values.extend([1, 2]))
            values.get(0).assign(3)
            wf.execute("read", values.get(0))
            self.assertTrue(
                to_variable_assignment(
                    values.does_contain(3)
                ).expression.lhs.literal_value.HasField("int")
            )
            self.assertTrue(
                to_variable_assignment(
                    values.is_equal_to([3])
                ).expression.rhs.literal_value.HasField("array")
            )

        spec = Workflow("test-array", entrypoint).compile()
        thread = spec.thread_specs[spec.entrypoint_thread_name]
        self.assertTrue(thread.variable_defs[0].required)
        self.assertTrue(thread.variable_defs[0].var_def.type_def.masked)
        mutations = (
            thread.nodes["0-entrypoint-ENTRYPOINT"].outgoing_edges[0].variable_mutations
        )
        self.assertEqual(
            mutations[0].rhs_assignment.literal_value,
            to_variable_value([], array_element_type=int),
        )
        self.assertEqual(
            mutations[1].rhs_assignment.expression.rhs.literal_value,
            to_variable_value([1, 2], array_element_type=int),
        )
        self.assertTrue(mutations[2].lhs_lh_path.path[0].HasField("index"))
        self.assertTrue(
            thread.nodes["1-read-TASK"]
            .task.variables[0]
            .lh_path.path[0]
            .HasField("index")
        )
