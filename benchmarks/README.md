# Benchmarks

These benchmarks show whether a change makes a scrape slower, bigger or more memory hungry. There are two kinds:

| Script | What it measures | Needs |
| --- | --- | --- |
| `compare.sh` | Building the response from generated statistics: time, allocated memory, size | JDK |
| `compare-cluster.sh` | Whole scrapes of a cluster, and small searches with and without scrapes | JDK, Docker, OpenSearch Benchmark |

Start with `compare.sh`. It is faster and shows smaller changes. Use `compare-cluster.sh` too if you change the requests to the
cluster, the threads that do the work, or the settings.

## Compare how the response is built

```bash
benchmarks/compare.sh main HEAD --scenario medium
```

This builds both commits in temporary worktrees, measures them in turns and prints a Markdown table that you can paste into a
pull request. Commit your change first, uncommitted changes are not measured. Both commits must contain this module.

By default it measures the whole response. Add `--benchmark .` to measure every phase, which takes about four times as long.

Close other programs and keep a laptop plugged in. Run `benchmarks/compare.sh --help` for all options.

### Reading the result

- **Noise** is the distance between the lowest and the highest round of the same version.
- **Verdict** says `lower` or `higher` only if no round of one version overlaps with the other, and the difference is at least
  1%. For every result in the table, lower is better.
- **Allocated** memory of `render` can differ a lot between rounds on versions that build the text as a `String`: the order of the
  metrics differs between JVMs, and with it how the buffer grows. Use `full` to compare memory.
- Compare only results from the same run. Absolute numbers depend on the machine and do not predict production performance.

To check your machine, compare a version with itself: `benchmarks/compare.sh HEAD HEAD`. Every verdict should be
`no clear change`.

## Compare scrapes of a cluster

Install [OpenSearch Benchmark](https://github.com/opensearch-project/opensearch-benchmark) 2.5. It needs Python 3.10, 3.11 or
3.13:

```bash
python3.13 -m venv ~/osb && ~/osb/bin/pip install opensearch-benchmark==2.5.0
OPENSEARCH_BENCHMARK=~/osb/bin/opensearch-benchmark benchmarks/compare-cluster.sh main HEAD
```

The script starts two nodes in Docker on port 19200, creates the indices once, and then restarts the nodes with one version of the
plugin after the other. It removes the containers and their data at the end. Docker needs about 6 GB of memory. Both versions must
be built for the same version of OpenSearch, but only the current checkout needs this module.

| Result | What it measures |
| --- | --- |
| `scrape` | One scrape per second while nothing else is running, compressed like those of Prometheus |
| `search-alone` | Small searches, 200 per second, without scrapes |
| `search-while-scraping` | The same searches during one scrape per second. Compare it with `search-alone` of the same version |
| `scrape-while-searching` | The scrapes during these searches |

Searches that fail, for example because the scrapes use too much memory, are reported as `failed, %`. This row is left out if
nothing failed. If more than 10% of the requests of a round failed, its times are not used: a rejected request is very fast.

One scrape per second is much more often than usual. It gives enough results in a short time, but it also puts more load on the
cluster than a normal Prometheus server.

Use `--setting` to measure other settings, for example `--setting prometheus.indices=false`. See
`benchmarks/compare-cluster.sh --help` for all options.

## Benchmarks and scenarios of `compare.sh`

| Benchmark | What it measures |
| --- | --- |
| `full` | The whole response including its conversion to bytes, the same code as in a real scrape |
| `register` | Creating the catalog and registering all metrics |
| `registerAndUpdate` | The same, and setting the values. The update alone is `registerAndUpdate` minus `register` |
| `render` | Writing the text of metrics that are already set |

| Scenario | Indices | Nodes in the response | Settings |
| --- | ---: | ---: | --- |
| `small` | 100 | 1 | defaults |
| `medium` | 1,000 | 1 | defaults |
| `large` | 5,000 | 1 | defaults |
| `no-indices` | 1,000 | 1 | `prometheus.indices: false` |
| `shards` | 1,000 | 1 | `prometheus.shards: true` |
| `all-nodes` | 100 | 3 | `prometheus.nodes.filter: _all` |

Every index has one primary and one replica shard.

## Find out what is expensive

Run JMH directly to use its profilers:

```bash
./gradlew :benchmarks:installDist
java -cp "benchmarks/build/install/benchmarks/lib/*" org.openjdk.jmh.Main full -p scenario=MEDIUM -prof gc
java -cp "benchmarks/build/install/benchmarks/lib/*" org.openjdk.jmh.Main full -p scenario=MEDIUM -prof jfr
```

The second command writes a Java Flight Recorder file that JDK Mission Control can open.

## Maintenance

- `ScrapeInput` calls constructors of OpenSearch classes that can change in any release. If it no longer compiles after an
  upgrade of OpenSearch, adapt the arguments there.
- If a new metric reads a section of the statistics that `ScrapeInput` leaves empty, add it there. Otherwise the benchmarks do
  not see its cost.
- A new benchmark needs `@Benchmark` and a class name that ends with `Benchmark`. A response of OpenSearch must not be reused
  between scrapes, see `ScrapeInput.newResponse()`.
