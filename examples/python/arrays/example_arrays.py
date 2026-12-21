import asyncio
import logging
from pathlib import Path

import littlehorse
from littlehorse.config import LHConfig
from littlehorse.worker import LHTaskWorker
from littlehorse.workflow import Workflow, WorkflowThread

logging.basicConfig(level=logging.INFO)


def get_config() -> LHConfig:
    config = LHConfig()
    config_path = Path.home() / ".config" / "littlehorse.config"
    if config_path.exists():
        config.load(config_path)
    return config


def get_workflow() -> Workflow:
    def entrypoint(wf: WorkflowThread) -> None:
        values = wf.declare_array("my-array", int).with_default([1, 2, 3])
        produced = wf.execute("produce-array")
        values.assign(values.extend(produced))
        wf.execute("consume-array", values)

    return Workflow("example-arrays", entrypoint)


async def produce_array() -> list[int]:
    logging.info("Producing an Array of integers")
    return [7, 8, 9]


async def consume_array(arr: list[int]) -> str:
    logging.info("Consuming Array: %s", arr)
    return f"consumed:{arr}"


async def main() -> None:
    config = get_config()
    littlehorse.create_task_def(produce_array, "produce-array", config)
    littlehorse.create_task_def(consume_array, "consume-array", config)
    littlehorse.create_workflow_spec(get_workflow(), config)

    await littlehorse.start(
        LHTaskWorker(produce_array, "produce-array", config),
        LHTaskWorker(consume_array, "consume-array", config),
    )


if __name__ == "__main__":
    asyncio.run(main())
