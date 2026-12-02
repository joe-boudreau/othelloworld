#!/usr/bin/env bash

set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

reference_image=othelloworld:reference-v3-2026-12-01
candidate_image=othelloworld:benchmark
reference_weights=weights/v3_evaluator/weights_v3.json

candidates=(
  'v1|'
  'v2|weights/v2_evaluator/weights_v1.json'
  'v2|weights/v2_evaluator/weights_v2.json'
  'v2|weights/v2_evaluator/weights_v3_candidate.json'
  'v3|weights/v3_evaluator/weights_v1.json'
  'v3|weights/v3_evaluator/weights_v2.json'
  'v3|weights/v3_evaluator/weights_v3.json'
  'v3|weights/v3_evaluator/weights_v4_candidate-alpha-1.json'
)

for image in "$reference_image" "$candidate_image"; do
  if ! docker image inspect "$image" >/dev/null; then
    printf 'Cannot find local benchmark image %s. Check that Docker is running and the image is available.\n' "$image" >&2
    exit 1
  fi
done

for weights in "$reference_weights" "${candidates[@]#*|}"; do
  if [[ -n "$weights" && ! -r "$weights" ]]; then
    printf 'Cannot read weights file %s.\n' "$weights" >&2
    exit 1
  fi
done

common_args=(
  benchmark
  "--p1-worker-image=$reference_image"
  "--p1-weights=$reference_weights"
  --p1-evaluator-version=v3
  --p1-algorithm=negamax-alpha-beta
  "--p2-worker-image=$candidate_image"
  --p2-algorithm=negamax-alpha-beta
  --max-move-time-ms=10
  --worker-cpus=1
  --worker-memory-mib=512
)

for index in "${!candidates[@]}"; do
  IFS='|' read -r evaluator weights <<< "${candidates[index]}"
  printf '\n[%d/%d] Reference V3 vs %s (%s)\n' \
    "$((index + 1))" "${#candidates[@]}" "$evaluator" "${weights:-built-in evaluator}"
  args=("${common_args[@]}" "--p2-evaluator-version=$evaluator")
  if [[ -n "$weights" ]]; then
    args+=("--p2-weights=$weights")
  fi
  ./gradlew "${args[@]}"
done
