# Benchmarks

These benchmarks show whether a change makes a scrape slower, bigger or more memory hungry. They need only a JDK.

They measure how the plugin builds the response from statistics that are already collected. They use generated statistics,
so they do **not** cover the requests to the cluster, the threads that do the work, or the effect on other traffic.

## Compare two versions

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

## Benchmarks and scenarios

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
