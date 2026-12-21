#!/usr/bin/env bash
#
# SPDX-License-Identifier: Apache-2.0
#
# The OpenSearch Contributors require contributions made to
# this file be licensed under the Apache-2.0 license or a
# compatible open source license.
#
# Compares two versions of the plugin with the JMH benchmarks and prints a Markdown table, see README.md.

set -euo pipefail

usage() {
    cat <<'USAGE'
Usage: benchmarks/compare.sh BASE CHANGE [--scenario NAMES] [--rounds N] [--benchmark REGEX] [--output DIR]

  BASE, CHANGE   commits, branches or tags; both must contain the benchmarks module
  --scenario     comma separated: SMALL, MEDIUM, LARGE, NO_INDICES, SHARDS, ALL_NODES (default: MEDIUM)
  --rounds       how many times each version is measured (default: 5, at least 3 for a verdict)
  --benchmark    regular expression of the benchmarks to run (default: the whole response; '.' for all)
  --output       where to keep the raw results (default: benchmarks/build/compare/<time>)
USAGE
    exit "${1:-1}"
}

[[ "${1:-}" == "-h" || "${1:-}" == "--help" ]] && usage 0
[[ $# -ge 2 ]] || usage
base_ref=$1 change_ref=$2
shift 2
scenario=MEDIUM rounds=5 benchmark='\.full$'
root=$(git -C "$(dirname "${BASH_SOURCE[0]}")" rev-parse --show-toplevel)
output="$root/benchmarks/build/compare/$(date +%Y%m%d-%H%M%S)"
while [[ $# -gt 0 ]]; do
    [[ $# -ge 2 ]] || usage
    case $1 in
        --scenario) scenario=$(tr '[:lower:]-' '[:upper:]_' <<< "$2") ;;
        --rounds) rounds=$2 ;;
        --benchmark) benchmark=$2 ;;
        --output) output=$2 ;;
        *) usage ;;
    esac
    shift 2
done

java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
mkdir -p "$output"
output=$(cd "$output" && pwd)
work=$(mktemp -d)
cleanup() {
    for version in base change; do
        git -C "$root" worktree remove --force "$work/$version" > /dev/null 2>&1 || true
    done
    rm -rf "$work"
}
trap cleanup EXIT

if [[ -n "$(git -C "$root" status --porcelain -- src benchmarks)" ]]; then
    echo "Note: uncommitted changes are not measured, only commits are." >&2
fi

build() {
    local version=$1 ref=$2 commit
    commit=$(git -C "$root" rev-parse --verify --short "$ref^{commit}")
    echo "Building $version: $ref ($commit)" >&2
    git -C "$root" worktree add --quiet --detach "$work/$version" "$commit"
    if [[ ! -f "$work/$version/benchmarks/build.gradle" ]]; then
        echo "$ref has no benchmarks module, so it cannot be measured." >&2
        exit 1
    fi
    (cd "$work/$version" && ./gradlew --quiet :benchmarks:installDist) > "$output/$version-build.log" 2>&1 \
        || { cat "$output/$version-build.log" >&2; exit 1; }
    echo "$ref ($commit)" > "$output/$version-ref.txt"
}

classpath() {
    echo "$work/$1/benchmarks/build/install/benchmarks/lib/*"
}

build base "$base_ref"
build change "$change_ref"

for version in base change; do
    # shellcheck disable=SC2086
    "$java" -Xmx4g -cp "$(classpath $version)" org.opensearch.plugin.prometheus.benchmark.ResponseSize ${scenario//,/ } \
        > "$output/$version-size.txt"
done

# The versions alternate, and so does the one that goes first, so that a slow change of the machine
# (temperature, other programs) affects both of them.
for ((round = 1; round <= rounds; round++)); do
    order="base change"
    ((round % 2)) || order="change base"
    for version in $order; do
        echo "Round $round of $rounds: $version" >&2
        "$java" -cp "$(classpath $version)" org.openjdk.jmh.Main "$benchmark" -p "scenario=$scenario" \
            -prof gc -foe true -rf json -rff "$output/$version-$round.json" > "$output/$version-$round.log" 2>&1 \
            || { tail -50 "$output/$version-$round.log" >&2; exit 1; }
    done
done

{
    echo "Base: $(cat "$output/base-ref.txt"), change: $(cat "$output/change-ref.txt"), rounds: $rounds"
    echo "$("$java" -version 2>&1 | sed -n 2p), $(uname -sm)"
    echo
    "$java" -cp "$(classpath change)" org.opensearch.plugin.prometheus.benchmark.CompareResults "$output"
} | tee "$output/report.md"
echo "Raw results: $output" >&2
