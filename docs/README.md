# Documentation

The documentation for the LittleHorse Server can be found on [our website](https://littlehorse.io/docs/server).

## Scheduled task counts after upgrading

The server automatically rebuilds `CountTaskRun` counts from stored TaskRuns as Kafka Streams
assigns partitions. No separate repair step is required. Queue counts may be temporarily
unavailable during a rolling upgrade or while a partition rebuilds after reassignment.
