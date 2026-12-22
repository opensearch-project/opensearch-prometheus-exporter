#!/usr/bin/env bash
#
# SPDX-License-Identifier: Apache-2.0
#
# The OpenSearch Contributors require contributions made to
# this file be licensed under the Apache-2.0 license or a
# compatible open source license.
#
# Compares two versions of the plugin on a cluster in Docker and prints a Markdown table, see README.md.

set -euo pipefail

usage() {
    cat <<'USAGE'
Usage: benchmarks/compare-cluster.sh BASE CHANGE [--indices N] [--rounds N] [--setting KEY=VALUE]... [--heap SIZE] [--output DIR]

  BASE, CHANGE   commits, branches or tags; both must be built for the same version of OpenSearch
  --indices      number of indices, each with one primary and one replica (default: 1000)
  --rounds       how many times each version is measured (default: 3, the minimum for a verdict)
  --setting      a dynamic cluster setting, for example prometheus.indices=false; can be repeated
  --heap         heap of each of the two nodes (default: 2g)
  --output       where to keep the raw results (default: benchmarks/build/compare/<time>)

Needs Docker with Compose, and opensearch-benchmark 2.5 on the PATH or in OPENSEARCH_BENCHMARK.
USAGE
    exit "${1:-1}"
}

[[ "${1:-}" == "-h" || "${1:-}" == "--help" ]] && usage 0
[[ $# -ge 2 ]] || usage
base_ref=$1 change_ref=$2
shift 2
indices=1000 rounds=3 settings=()
root=$(git -C "$(dirname "${BASH_SOURCE[0]}")" rev-parse --show-toplevel)
output="$root/benchmarks/build/compare/$(date +%Y%m%d-%H%M%S)"
export HEAP=2g PORT="${PORT:-19200}"
while [[ $# -gt 0 ]]; do
    [[ $# -ge 2 ]] || usage
    case $1 in
        --indices) indices=$2 ;;
        --rounds) rounds=$2 ;;
        --setting) settings+=("$2") ;;
        --heap) HEAP=$2 ;;
        --output) output=$2 ;;
        *) usage ;;
    esac
    shift 2
done

osb="${OPENSEARCH_BENCHMARK:-opensearch-benchmark}"
command -v "$osb" > /dev/null || { echo "opensearch-benchmark was not found, see benchmarks/README.md" >&2; exit 1; }
docker compose version > /dev/null || { echo "Docker with Compose is needed" >&2; exit 1; }
url="http://127.0.0.1:$PORT"
if curl -s -o /dev/null -m 2 "$url"; then
    echo "Port $PORT is in use, set another one in PORT" >&2
    exit 1
fi

java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
mkdir -p "$output"
output=$(cd "$output" && pwd)
work=$(mktemp -d)
export OPENSEARCH_VERSION PLUGIN_ZIP="$work/base.zip"
compose() {
    docker compose --file "$root/benchmarks/workload/docker-compose.yml" "$@" >> "$output/docker.log" 2>&1
}
cleanup() {
    [[ -z "${OPENSEARCH_VERSION:-}" ]] || compose down --volumes || true
    for version in base change; do
        git -C "$root" worktree remove --force "$work/$version" > /dev/null 2>&1 || true
    done
    rm -rf "$work"
}
trap cleanup EXIT

if [[ -n "$(git -C "$root" status --porcelain -- src)" ]]; then
    echo "Note: uncommitted changes of the plugin are not measured, only commits are." >&2
fi

build() {
    local version=$1 ref=$2 commit
    commit=$(git -C "$root" rev-parse --verify --short "$ref^{commit}")
    echo "Building $version: $ref ($commit)" >&2
    git -C "$root" worktree add --quiet --detach "$work/$version" "$commit"
    (cd "$work/$version" && ./gradlew --quiet assemble) > "$output/$version-build.log" 2>&1 \
        || { cat "$output/$version-build.log" >&2; exit 1; }
    cp "$work/$version"/build/distributions/prometheus-exporter-*.zip "$work/$version.zip"
    echo "$ref ($commit)" > "$output/$version-ref.txt"
}

opensearch_version() {
    sed -n 's/^opensearch_version *= *//p' "$work/$1/gradle.properties"
}

start() {
    local started=$SECONDS
    export PLUGIN_ZIP="$work/$1.zip"
    compose up --detach --force-recreate
    while ((SECONDS - started < 600)); do
        if curl -s -m 5 "$url/_cluster/health?wait_for_nodes=2&wait_for_status=green&timeout=3s" | grep -q '"timed_out":false'; then
            curl -sf -o /dev/null "$url/_prometheus/metrics" || { echo "The plugin does not answer" >&2; exit 1; }
            echo "  the cluster is ready after $((SECONDS - started)) seconds" >&2
            return
        fi
        sleep 1
    done
    compose logs
    echo "The cluster did not start, see $output/docker.log" >&2
    exit 1
}

benchmark() {
    local procedure=$1 name=$2 on_error=$3
    BENCHMARK_HOME="$work/osb" "$osb" run --pipeline=benchmark-only --target-hosts="127.0.0.1:$PORT" --on-error="$on_error" \
        --workload-path="$root/benchmarks/workload" --workload-params="indices:$indices" --test-procedure="$procedure" \
        --test-run-id="$name" > "$output/$name.log" 2>&1 || { tail -50 "$output/$name.log" >&2; exit 1; }
}

build base "$base_ref"
build change "$change_ref"
OPENSEARCH_VERSION=$(opensearch_version base)
if [[ "$OPENSEARCH_VERSION" != "$(opensearch_version change)" ]]; then
    echo "The versions are built for different versions of OpenSearch and cannot share a cluster" >&2
    exit 1
fi
(cd "$root" && ./gradlew --quiet :benchmarks:installDist) > "$output/benchmarks-build.log" 2>&1

echo "Creating $indices indices" >&2
start base
benchmark setup setup abort
for setting in ${settings[@]+"${settings[@]}"}; do
    curl -sf -o /dev/null -X PUT "$url/_cluster/settings" -H "Content-Type: application/json" \
        -d "{\"persistent\": {\"${setting%%=*}\": \"${setting#*=}\"}}" || { echo "Invalid setting: $setting" >&2; exit 1; }
done

# Both versions use the same indices. The nodes are restarted for every measurement, and the versions alternate.
for ((round = 1; round <= rounds; round++)); do
    order="base change"
    ((round % 2)) || order="change base"
    for version in $order; do
        echo "Round $round of $rounds: $version" >&2
        start "$version"
        # A search that is rejected during the scrapes is a result, and reported as an error rate
        benchmark measure "$version-cluster-$round" continue
        cp "$(find "$work/osb" -path "*/$version-cluster-$round/test_run.json")" "$output/$version-cluster-$round.json"
    done
done

{
    echo "Base: $(cat "$output/base-ref.txt"), change: $(cat "$output/change-ref.txt"), rounds: $rounds"
    echo "OpenSearch $OPENSEARCH_VERSION, 2 nodes with a heap of $HEAP, $(uname -sm)${settings[*]:+, ${settings[*]}}"
    echo
    "$java" -cp "$root/benchmarks/build/install/benchmarks/lib/*" \
        org.opensearch.plugin.prometheus.benchmark.CompareResults "$output"
} | tee "$output/report.md"
echo "Raw results: $output" >&2
