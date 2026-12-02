# Fixed benchmark positions

`seed-positions.csv` is the fixed set of 1,000 positions used to compare Othello
engines. Each row contains its board, game status, stage, strength category, and
frozen-reference score. `SeedPositionsRepository` owns this CSV schema and
provides its Kotlin reader and writer.

```kotlin
val seedPositions = SeedPositionsRepository().read()
```

The set contains 600 approximately even positions and 100 positions in each of
the black, white, strong-black, and strong-white categories. It is split across
these stages:

- early: 4-12 occupied squares (334 positions)
- mid: 24-32 occupied squares (333 positions)
- late: 44-52 occupied squares (333 positions)

Candidates are generated with symmetry-reduced breadth-first search for the
early stage and reproducibly seeded exploratory V3 self-play for the mid and
late stages. Exact duplicates and all rotated/reflected equivalents are
removed. The candidates are scored from Black's perspective by deterministic
depth-7 alpha-beta search using the frozen V3 weights in `reference/v1`.

Regenerate and validate the files from the repository root with:

```shell
./gradlew generateBenchmarkPositions test
```

The expected SHA-256 for `seed-positions.csv` is:

```text
42d3b7bfe1132c7baacc02ef4665339beeab91bb395268255ecf7e44890a7cf5
```

Changing the positions, reference weights, or generation recipe should create
a new benchmark version rather than silently replacing v1.

## Calibrate category weights

`./gradlew calibrateBenchmarkWeights` plays eight games from each benchmark
seed using the frozen V3 evaluator at depth 5. Both sides use softmax move
selection with a temperature of 0.25 and reproducible random seeds.

The command writes `benchmark/reference/v1/calibration.json` with the reference
settings, input checksums, and Black wins, White wins, and draws for each
stage and strength category. Black's expected score `p` counts draws as half
a point. The category weight is `4p(1-p)`. The artifact can be reused for
future benchmark runs.

## Run the benchmark

With Docker running, build the shared worker image once for the code revision
you want to test.

```sh
docker build -t othelloworld:benchmark .
./gradlew benchmark \
  --p1-weights=weights/v3_evaluator/weights_v4_candidate-alpha-1.json \
  --p2-weights=weights/v3_evaluator/weights_v3.json \
  --max-move-time-ms=100
```

The runner starts two containers, mounts each player's weights read-only, and
sends one move request at a time over stdin/stdout. Changes to algorithms,
evaluators, or weights use the existing image. Rebuild the candidate image
when the engine or worker code changes.

`--p1-worker-image` and `--p2-worker-image` each default to
`othelloworld:benchmark`. For example,
`--p1-worker-image=othelloworld:reference-v3-2026-12-01` runs the reference
against the default candidate image, `othelloworld:benchmark`. Both images
must be available locally and support the benchmark worker protocol.

By default, each worker is capped at one CPU and 512 MiB of memory with swap
disabled and a 256 MiB Java heap. Both workers use logical CPU 0 on the Docker
host. Use `--worker-cpus` to set the CPU count for each worker and
`--worker-cpu` to set the first CPU in the range. For example,
`--worker-cpu=1 --worker-cpus=2` gives both workers logical CPUs 1 and 2,
and sets the same processor count in both JVMs. Use `--worker-memory-mib`
to change the per-worker memory cap. The heap cap is half
the selected memory limit. Both run the same warm-up positions before scoring.
Timed moves get a 250 ms response allowance beyond the configured search
budget. Fixed-depth moves have a five-minute response deadline. A failed
worker or illegal move aborts the run and triggers worker cleanup.

## Benchmark reports

Each successful benchmark run writes a matching HTML and JSON report to
`benchmark/results/`. Both use the base name
`benchmark-report-<UTC timestamp>` and contain the player evaluator versions,
weights paths, search depths, worker limits,
seed-position metadata, phase/category win-rate tables, overall outcomes, and
player summary statistics. The JSON also records each player's Docker image
reference and resolved image ID.
