# Typed Arrays

This is the Python version of the [Java Arrays example](../../java/arrays/README.md).
The workflow starts with an `Array<INT>` named `my-array`, appends the
`[7, 8, 9]` returned by `produce-array` using `EXTEND`, and sends the result
to `consume-array`. Both workers use `list[int]` for native Array values.

Use `list[int | None]` or `list[Optional[int]]` if a worker accepts or returns
null elements. Both use the same LittleHorse `Array<INT>` schema as `list[int]`.
Python checks nullability when reading inputs and writing outputs.

When attaching to an existing task, the worker follows the registered return
type. A task registered with a `JSON_ARR` return keeps producing JSON even if
the worker declares `-> list[int]`. Use `list[Any]` to register a new JSON array task.

From `examples/python`, register the tasks and workflow and start the workers.

```sh
poetry install
poetry run python -m arrays.example_arrays
```

In another terminal, run the workflow with the default `[1, 2, 3]` or supply
an input using `lhctl`.

```sh
lhctl run example-arrays
lhctl run example-arrays my-array '[10, 20, 30]'
```

The consumer logs `[1, 2, 3, 7, 8, 9]` for the default run and
`[10, 20, 30, 7, 8, 9]` for the second run.
