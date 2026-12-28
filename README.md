# Prometheus Exporter Plugin for OpenSearch

The [Prometheus® exporter](https://prometheus.io/docs/instrumenting/writing_exporters/) plugin for OpenSearch® exposes many OpenSearch metrics in [Prometheus format](https://prometheus.io/docs/instrumenting/exposition_formats/).

- [Preface](#preface)
- [Introduction](#introduction)
- [Compatibility Matrix](#compatibility-matrix)
- [Install or Remove Plugin](#install-or-remove-plugin)
- [Deploy Plugin into Local Maven Repository](#deploy-plugin-into-local-maven-repository)
- [Plugin Configuration](#plugin-configuration)
  - [Static settings](#static-settings) 
  - [Dynamic settings](#dynamic-settings) 
- [Usage](#usage)
  - [Use with the Security plugin](#use-with-the-security-plugin)
- [Build from Source](#build-from-source)
- [Testing](#testing)
  - [BWC Testing](#bwc-testing)
- [License](#license)
- [Trademarks & Attributions](#trademarks--attributions)

---

## Preface

This repository contains two projects that are related, but each can be used independently:

1. The first project is a Java plugin – Prometheus Exporter Plugin for OpenSearch® – this code lives in the `main` branch.
2. The second project is a Jsonnet bundle – OpenSearch® Mixin – this code lives in the `mixin` branch.

## Introduction

This plugin was started as a fork of the Prometheus exporter for Elasticsearch® by @vvanholl (it was forked in version 7.10.2.0; commit hash: 8dc7f85) utilizing [OpenSearch plugin template](https://github.com/opensearch-project/opensearch-plugin-template-java). It uses the official [Prometheus Java Simpleclient](https://github.com/prometheus/client_java/tree/simpleclient).

**Currently, the available metrics are:**

- Cluster status
- Nodes status:
    - JVM
    - Indices (global)
    - Transport
    - HTTP
    - Scripts
    - Process
    - Operating System
    - File System
    - Circuit Breaker
    - Search Backpressure
    - Version and build
- Indices status
- Shard status (opt-in, see [Shard level metrics](#shard-level-metrics))
- Exporter plugin version and git revision
- Cluster settings (notably [disk watermarks](https://docs.opensearch.org/latest/install-and-configure/configuring-opensearch/cluster-settings/#cluster-level-routing-and-allocation-settings) and the [maximum number of shards per node](https://docs.opensearch.org/latest/install-and-configure/configuring-opensearch/cluster-settings/#cluster-level-shard-block-and-task-settings) that can be updated dynamically, and the shard routing allocation mode `cluster.routing.allocation.enable` exposed as `opensearch_cluster_routing_allocation_enabled` with values `0=all`, `1=primaries`, `2=new_primaries`, `3=none`)

### Search backpressure metrics

The exporter exposes the statistics from `/_nodes/stats/search_backpressure` using the
following metrics (with the default `opensearch_` prefix). All are gauges, consistent
with the other node statistics collected by this plugin; counts are snapshots of
OpenSearch's cumulative values and reset when the node restarts.

| Metric | Additional labels | Value |
| --- | --- | --- |
| `opensearch_search_backpressure_mode_bool` | `mode` | 1 for the active mode, 0 for the others: `disabled`, `monitor_only`, `enforced` |
| `opensearch_search_backpressure_completion_count` | `task` | Completed tasks |
| `opensearch_search_backpressure_cancellation_count` | `task` | Tasks marked for cancellation |
| `opensearch_search_backpressure_cancellation_limit_reached_count` | `task` | Times the cancellation limit was reached |
| `opensearch_search_backpressure_resource_tracker_cancellation_count` | `task`, `tracker` | Tasks marked for cancellation by the tracker |
| `opensearch_search_backpressure_resource_tracker_current_max_millis` | `task`, `tracker` | Maximum current CPU or elapsed time, in milliseconds |
| `opensearch_search_backpressure_resource_tracker_current_avg_millis` | `task`, `tracker` | Average current CPU or elapsed time, in milliseconds |
| `opensearch_search_backpressure_resource_tracker_current_max_bytes` | `task`, `tracker` | Maximum current heap or native-memory usage, in bytes |
| `opensearch_search_backpressure_resource_tracker_current_avg_bytes` | `task`, `tracker` | Average current heap or native-memory usage, in bytes |
| `opensearch_search_backpressure_resource_tracker_rolling_avg_bytes` | `task`, `tracker` | Rolling average heap usage, in bytes |

Every metric also has the standard `cluster`, `cluster_uuid`, `node`, and `nodeid` labels. The `task`
label is `search_task` or `search_shard_task`. The `tracker` label is an OpenSearch
resource tracker name, such as `cpu_usage_tracker`, `elapsed_time_tracker`,
`heap_usage_tracker`, or `native_memory_usage_tracker`. Labels never contain task IDs
or query text. Only fields reported by OpenSearch are emitted: millisecond metrics
are omitted for memory trackers, and byte metrics are omitted for time trackers. Native
memory has no rolling average. Missing task or tracker statistics are omitted rather
than reported as zero. No additional exporter configuration is required.

### Version metrics

The exporter exposes the version and build of the node that served the scrape, with the
same values as the [`GET /`](https://docs.opensearch.org/latest/api-reference/) API of
that node:

| Metric | Additional labels | Value |
| --- | --- | --- |
| `opensearch_version_info` | `version`, `distribution`, `build_type`, `build_hash`, `build_date`, `lucene_version` | Always 1 |

The metric also has the standard `cluster`, `cluster_uuid`, `node`, and `nodeid` labels. It is reported
only for the node that served the scrape, whatever the [nodes filter](#nodes-filter). When
Prometheus scrapes every node, it shows the version of each node, for example to spot
nodes left behind during a rolling upgrade:

```
count by (cluster) (count by (cluster, version) (opensearch_version_info)) > 1
```

### Shard limit alert

OpenSearch rejects the creation of new shards when the cluster reaches
`cluster.max_shards_per_node` multiplied by the number of data nodes. All shards of
open indices count towards this limit, including unassigned ones. This query returns
the clusters that use more than 90% of their shard limit:

```
sum by (cluster) (
  max by (cluster, type) (opensearch_cluster_shards_number{type=~"active|initializing|unassigned"})
)
/ max by (cluster) (opensearch_cluster_max_shards_per_node * opensearch_cluster_datanodes_number)
> 0.9
```

The `max by` aggregations remove the duplicate series when Prometheus scrapes more
than one node of the same cluster.

### Exporter build metrics

The exporter exposes information about the exporter plugin itself, for the node that
served the scrape:

| Metric | Additional labels | Value |
| --- | --- | --- |
| `opensearch_exporter_build_info` | `version`, `revision`, `java_version` | Always 1 |

The metric also has the standard `cluster`, `cluster_uuid`, `node`, and `nodeid` labels. `version` is the
plugin version (such as `3.9.0.0`), `revision` is the git commit the plugin was built from
(`unknown` when built outside a git checkout), and `java_version` is the version of the Java
runtime of the node. When Prometheus scrapes every node, it shows which plugin version each
node runs, for example during a rolling upgrade.

### Cluster manager throttling metrics

The exporter exposes the statistics from `/_nodes/stats/cluster_manager_throttling` using
the following metrics (with the default `opensearch_` prefix). Like the other node
statistics they are gauges holding OpenSearch's cumulative counts, which reset when the
node restarts, so use `rate()` or `increase()` to see how many tasks were throttled over time.

| Metric | Additional labels | Value |
|--------|-------------------|-------|
| `opensearch_cluster_manager_throttling_total_throttled_tasks_count` | | Total number of throttled cluster manager tasks |
| `opensearch_cluster_manager_throttling_throttled_tasks_per_task_type_count` | `task_type` | Number of throttled cluster manager tasks per task type |

Every metric also has the standard `cluster`, `cluster_uuid`, `node`, and `nodeid` labels. The `task_type`
label is the name of a cluster manager task, such as `put-mapping`. A task type is reported
only after a task of that type has been throttled, so the per task type metric has no
series on a node where nothing was throttled. Nothing is reported for a node that does not
return throttling statistics.

Throttling happens only on the elected cluster manager, so only that node reports values other than 0. With the default
[nodes filter](#nodes-filter) (`_local`), you see them only if Prometheus scrapes the cluster manager node or every node.

## Compatibility Matrix

For the complete compatibility matrix including all supported OpenSearch versions and corresponding plugin versions, see [COMPATIBILITY.md](COMPATIBILITY.md).

## Install or Remove Plugin

You need to install the plugin on every OpenSearch node that will be scraped by Prometheus.

To **install** the plugin:

`./bin/opensearch-plugin install https://github.com/opensearch-project/opensearch-prometheus-exporter/releases/download/3.10.1.0/prometheus-exporter-3.10.1.0.zip`

To **remove** the plugin.

`./bin/opensearch-plugin remove prometheus-exporter`

For more info about plugin CLI, visit: <https://docs.opensearch.org/latest/install-and-configure/plugins/>

## Deploy Plugin into Local Maven Repository

Plugin can be deployed into local Maven repository using:

```shell
./gradlew clean build publishToMavenLocal --info
```
You can customize maven group coordinates by setting `group` property in `gradle.properties` file.

## Plugin Configuration

### Static settings

Static settings are configured in `config/opensearch.yml`.

#### Metric name prefix

All metric names share common prefix, by default set to `opensearch_`.

The value of this prefix can be customized using setting:
```
prometheus.metric_name.prefix: "opensearch_"
```

### Dynamic settings

Dynamic settings are configured in `config/opensearch.yml` but they can also be [updated](https://docs.opensearch.org/latest/api-reference/cluster-api/cluster-settings/#update-cluster-setting) at any time via REST API.

#### Index level metrics

Whether to export detailed index level metrics or not. Default value: `true`.

Detailed index level metrics can represent a lot of data and can lead to high-cardinality labels in Prometheus.
If you do not need detailed index level metrics **it is recommended to disable it** via setting:

```
prometheus.indices: false
```

#### Shard level metrics

Whether to export shard level metrics or not. Default value: `false`.

Shard level metrics are exported for every shard copy (primary and replica) of the indices selected by the
[indices filter](#indices-filter), so they can produce many more time series than index level metrics
(see [Number of time series](#number-of-time-series)).
They are only exported when [index level metrics](#index-level-metrics) are enabled as well.

To enable shard level metrics use:
```
prometheus.shards: true
```

| Metric | Value |
| --- | --- |
| `opensearch_index_shard_doc_number` | Number of documents in the shard copy |
| `opensearch_index_shard_doc_deleted_number` | Number of deleted documents in the shard copy |
| `opensearch_index_shard_store_size_bytes` | Store size of the shard copy in bytes |

Every metric has the `cluster`, `cluster_uuid`, `index`, `shard` (shard number), `primary` (`true` or `false`) and `nodeid`
(ID of the node holding the shard copy) labels.
The document count is the Lucene document count of the shard, which includes nested documents. This makes it
suitable for alerting before a shard reaches the Lucene limit of 2,147,483,519 documents per shard, for example:
```
max by (cluster, index, shard) (opensearch_index_shard_doc_number + opensearch_index_shard_doc_deleted_number) > 2e9
```

##### Number of time series

Every node returns the shard level metrics of the whole cluster, not only of its own shard copies, and all nodes
return the same label values. Index level metrics work the same way. Prometheus adds target labels such as
`instance` at scrape time, so when it scrapes N nodes it stores N copies of every series. For example, with 5,000
shard copies and 10 scraped nodes, the three shard level metrics add 150,000 series.

On large clusters, scrape the index and shard level metrics from a single target per cluster. Either scrape one
node, or a Service or load balancer, so that the `instance` label does not change. To still collect node metrics from every node,
use two scrape jobs, and drop the cluster wide index and shard level metrics in the job that scrapes every node:
```yaml
scrape_configs:
  # Node metrics from every node
  - job_name: opensearch-nodes
    metrics_path: /_prometheus/metrics
    # ... targets: every node
    metric_relabel_configs:
      - source_labels: [__name__]
        regex: opensearch_index_.*
        action: drop
  # Index and shard level metrics from one target per cluster
  - job_name: opensearch-cluster
    metrics_path: /_prometheus/metrics
    # ... target: one node, Service or load balancer
    metric_relabel_configs:
      - source_labels: [__name__]
        regex: opensearch_index_.*
        action: keep
```
Alternatively, scrape a single target with [`prometheus.nodes.filter: "_all"`](#nodes-filter) to get the node
metrics of all nodes from it as well. The [indices filter](#indices-filter) limits which indices get shard level
series. Queries that aggregate away `instance`, such as the `max by (...)` alert above, return the same result
however many nodes are scraped.

#### Cluster settings

Whether to export cluster settings metrics or not. Default value: `true`.

To disable exporting cluster settings use:
```
prometheus.cluster.settings: false
```

#### Cluster analysis statistics

Whether to export which analyzers, tokenizers, token filters and character filters the indices of the cluster use, the same
statistics as the `indices.analysis` section of the [cluster stats API](https://opensearch.org/docs/latest/api-reference/cluster-api/cluster-stats/).
Default value: `false`.

The statistics are computed from the settings and mappings of all indices, so they are off by default. The result is reused
as long as the metadata of the cluster does not change.

To enable exporting analysis statistics use:
```
prometheus.cluster.analysis: true
```

Two metrics are exported for every component, with the labels `kind` and `name`:

* `opensearch_cluster_analysis_usage_number`: how many times the component is used,
* `opensearch_cluster_analysis_indices_number`: in how many indices it is used.

The `kind` is one of `char_filter_type`, `tokenizer_type`, `filter_type`, `analyzer_type` (the types of the components
that indices define themselves, e.g. `custom`) or `built_in_char_filter`, `built_in_tokenizer`, `built_in_filter`,
`built_in_analyzer` (the names of the built-in components that are used). The names that users give their own components
are not exported.

The statistics count every index of the cluster, hidden and system indices included, as the `indices.analysis` section of the
cluster stats API does. A name can therefore come from an index that you do not use yourself, for example the system index of
a plugin. The [indices filter](#indices-filter) (`prometheus.indices_filter.*`) does not apply to these metrics.

#### Nodes filter

Metrics include statistics about individual OpenSearch nodes.
By default, only statistics from the node that received the request are included.

Prometheus exporter can be configured to include statistics from other nodes as well.
This filter is directly utilizing OpenSearch [Node filters](https://docs.opensearch.org/latest/api-reference/nodes-apis/index/#node-filters) feature.
Default value: `"_local"`.

For example to get stats for all cluster nodes from any node use settings:
```
prometheus.nodes.filter: "_all"
```

#### Indices filter

Prometheus exporter can be configured to filter indices statistics from selected indices.
To target all indices, use "" or * or _all or null.
Default value: `""`.

For example to filter indices statistics:
```
prometheus.indices_filter.selected_indices: "log-*,*log,*log*,log*-test"
```

Users can select which option for filtering indices statistics.
Default value: `"STRICT_EXPAND_OPEN_FORBID_CLOSED"`.

For example to select an option:
```
prometheus.indices_filter.selected_option: "LENIENT_EXPAND_OPEN"
```
Here is a list of indices options available for selection
```
STRICT_EXPAND_OPEN: indices options that requires every specified index to exist, expands wildcards only to open indices and allows that no indices are resolved from wildcard expressions (not returning an error).
STRICT_EXPAND_OPEN_HIDDEN: indices options that requires every specified index to exist, expands wildcards only to open indices, includes hidden indices, and allows that no indices are resolved from wildcard expressions (not returning an error).
STRICT_EXPAND_OPEN_FORBID_CLOSED: indices options that requires every specified index to exist, expands wildcards only to open indices, allows that no indices are resolved from wildcard expressions (not returning an error) and forbids the use of closed indices by throwing an error.
STRICT_EXPAND_OPEN_HIDDEN_FORBID_CLOSED: indices options that requires every specified index to exist, expands wildcards only to open indices, includes hidden indices, and allows that no indices are resolved from wildcard expressions (not returning an error) and forbids the use of closed indices by throwing an error.
STRICT_EXPAND_OPEN_FORBID_CLOSED_IGNORE_THROTTLED: indices options that requires every specified index to exist, expands wildcards only to open indices, allows that no indices are resolved from wildcard expressions (not returning an error), forbids the use of closed indices by throwing an error and ignores indices that are throttled.
STRICT_EXPAND_OPEN_CLOSED: indices option that requires every specified index to exist, expands wildcards to both open and closed indices and allows that no indices are resolved from wildcard expressions (not returning an error).
STRICT_EXPAND_OPEN_CLOSED_HIDDEN: indices option that requires every specified index to exist, expands wildcards to both open and closed indices, includes hidden indices, and allows that no indices are resolved from wildcard expressions (not returning an error).
STRICT_SINGLE_INDEX_NO_EXPAND_FORBID_CLOSED: indices option that requires each specified index or alias to exist, doesn't expand wildcards and throws error if any of the aliases resolves to multiple indices.
LENIENT_EXPAND_OPEN: indices options that ignores unavailable indices, expands wildcards only to open indices and allows that no indices are resolved from wildcard expressions (not returning an error).
LENIENT_EXPAND_OPEN_HIDDEN: indices options that ignores unavailable indices, expands wildcards to open and hidden indices, and allows that no indices are resolved from wildcard expressions (not returning an error).
LENIENT_EXPAND_OPEN_CLOSED: indices options that ignores unavailable indices, expands wildcards to both open and closed indices and allows that no indices are resolved from wildcard expressions (not returning an error).
LENIENT_EXPAND_OPEN_CLOSED_HIDDEN: indices options that ignores unavailable indices, expands wildcards to all open and closed indices and allows that no indices are resolved from wildcard expressions (not returning an error).
```

## Usage

Metrics are directly available at:

    http(s)://<opensearch-host>:9200/_prometheus/metrics

As a sample result, you get:

```
# HELP opensearch_process_mem_total_virtual_bytes Memory used by ES process
# TYPE opensearch_process_mem_total_virtual_bytes gauge
opensearch_process_mem_total_virtual_bytes{cluster="develop",node="develop01",} 3.626733568E9
# HELP opensearch_indices_indexing_is_throttled_bool Is indexing throttling ?
# TYPE opensearch_indices_indexing_is_throttled_bool gauge
opensearch_indices_indexing_is_throttled_bool{cluster="develop",node="develop01",} 0.0
# HELP opensearch_jvm_gc_collection_time_seconds Time spent for GC collections
# TYPE opensearch_jvm_gc_collection_time_seconds counter
opensearch_jvm_gc_collection_time_seconds{cluster="develop",node="develop01",gc="old",} 0.0
opensearch_jvm_gc_collection_time_seconds{cluster="develop",node="develop01",gc="young",} 0.0
# HELP opensearch_indices_requestcache_memory_size_bytes Memory used for request cache
# TYPE opensearch_indices_requestcache_memory_size_bytes gauge
opensearch_indices_requestcache_memory_size_bytes{cluster="develop",node="develop01",} 0.0
# HELP opensearch_indices_search_open_contexts_number Number of search open contexts
# TYPE opensearch_indices_search_open_contexts_number gauge
opensearch_indices_search_open_contexts_number{cluster="develop",node="develop01",} 0.0
# HELP opensearch_jvm_mem_nonheap_used_bytes Memory used apart from heap
# TYPE opensearch_jvm_mem_nonheap_used_bytes gauge
opensearch_jvm_mem_nonheap_used_bytes{cluster="develop",node="develop01",} 5.5302736E7
...
```

### Configure the Prometheus target

On your Prometheus servers, configure a new job as usual.

For example, if you have a cluster of 3 nodes:

```YAML
- job_name: opensearch
  scrape_interval: 10s
  metrics_path: "/_prometheus/metrics"
  static_configs:
  - targets:
    - node1:9200
    - node2:9200
    - node3:9200
```

Of course, you could use the service discovery service instead of a static config.

Just keep in mind that `metrics_path` must be `/_prometheus/metrics`, otherwise Prometheus will find no metric.

### Collect a subset of metrics

URL parameters limit what a single request collects, so OpenSearch only does the work for the metrics you need.
Each parameter takes a comma-separated list. Omitted parameters keep the default behavior.
`include` can only narrow what the [dynamic settings](#dynamic-settings) enable: if `prometheus.indices` is `false`,
`include=indices_stats` still returns no index level metrics.

| Parameter               | Values                                                                                                                                                                             |
|-------------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `include`               | `cluster_health`, `nodes_stats`, `indices_stats`, `cluster_settings`, `cluster_analysis`, `action_metrics`                                                                         |
| `nodes_stats_metrics`   | `indices`, `os`, `process`, `jvm`, `thread_pool`, `fs`, `transport`, `http`, `breaker`, `script`, `ingest`, `search_backpressure`, `cluster_manager_throttling`                    |
| `indices_stats_metrics` | `store`, `indexing`, `get`, `search`, `merge`, `flush`, `refresh`, `query_cache`, `fielddata`, `docs`, `warmer`, `completion`, `segments`, `translog`, `request_cache`, `recovery` |
| `indices`               | Index names or patterns, overrides `prometheus.indices_filter.selected_indices`                                                                                                    |

Unknown values are rejected with `400 Bad Request`.
`nodes_stats_metrics` and `indices_stats_metrics` have no effect when `include` omits `nodes_stats` or `indices_stats`.
`cluster_analysis` only has an effect when `prometheus.cluster.analysis` is `true`.
`indices` replaces the configured indices filter, which limits scope and is not an access control.
It is resolved with `prometheus.indices_filter.selected_option`. With the default strict option, a listed index that
does not exist fails the whole scrape; use wildcard patterns or a `LENIENT_*` option for indices that may be missing.
When splitting scrapes across jobs, include `action_metrics` in only one of them so those counters are not exported twice.

This lets you split collection across Prometheus jobs with different intervals.
Pass each list as one comma-separated string: OpenSearch keeps only the last value of a repeated query parameter,
and Prometheus sends every `params` list item as a separate parameter.

```YAML
- job_name: opensearch-nodes
  scrape_interval: 15s
  metrics_path: "/_prometheus/metrics"
  params:
    include: ["cluster_health,nodes_stats,action_metrics"]
    nodes_stats_metrics: ["jvm,os,thread_pool"]
  static_configs:
  - targets: [node1:9200]
- job_name: opensearch-indices
  scrape_interval: 5m
  metrics_path: "/_prometheus/metrics"
  params:
    include: ["indices_stats"]
    indices_stats_metrics: ["docs,store"]
    indices: ["logs-*"]
  static_configs:
  - targets: [node1:9200]
```

### Use with the Security plugin

When the [Security plugin](https://docs.opensearch.org/latest/security/) is enabled, Prometheus has to
authenticate, and the user it scrapes with needs the following permissions, for example in a role defined in
`config/opensearch-security/roles.yml` and mapped to that user:

```yaml
prometheus_exporter:
  cluster_permissions:
    - "cluster:monitor/prometheus/metrics"
    - "cluster:monitor/nodes/info"
    - "cluster:monitor/health"
    - "cluster:monitor/nodes/stats"
    - "cluster:monitor/state"
  index_permissions:
    - index_patterns:
        - "*"
      allowed_actions:
        - "indices:monitor/stats"
```

| Permission                           | Needed for                                                                  |
|--------------------------------------|-----------------------------------------------------------------------------|
| `cluster:monitor/prometheus/metrics` | every scrape                                                                |
| `cluster:monitor/nodes/info`         | every scrape                                                                |
| `cluster:monitor/health`             | the `cluster_health` and `indices_stats` groups of the `include` parameter  |
| `cluster:monitor/nodes/stats`        | `nodes_stats`                                                               |
| `cluster:monitor/state`              | `cluster_settings` and `cluster_analysis`                                   |
| `indices:monitor/stats`              | `indices_stats`                                                             |

A scrape that needs a missing permission fails (`403` without `cluster:monitor/prometheus/metrics`, `500` otherwise).
To grant fewer permissions, leave the groups that need them out with the [`include` URL parameter](#collect-a-subset-of-metrics).

The Prometheus target then needs credentials and, with TLS enabled on the HTTP layer, the CA that signed the node
certificates:

```YAML
- job_name: opensearch
  scheme: https
  metrics_path: "/_prometheus/metrics"
  basic_auth:
    username: prometheus
    password_file: /etc/prometheus/opensearch-password
  tls_config:
    ca_file: /etc/prometheus/opensearch-root-ca.pem
  static_configs:
  - targets: [node1:9200]
```

If the node certificate does not contain the host name of the target, set `server_name` in `tls_config` to a name
the certificate does contain.

#### Users with access to some indices only

The index permissions of the user decide which indices a scrape can cover. They limit only the index level
metrics: the cluster health metrics and the `indices` section of the node statistics are cluster-wide totals,
which count all indices.

How a scrape behaves when the user may not access every index depends on the
[authorization mode](https://docs.opensearch.org/latest/security/access-control/authorization-basics/) of the
Security plugin:

- With the [`v4` mode](https://docs.opensearch.org/latest/security/access-control/authorization-basics/#the-v4-authorization-mode)
  (OpenSearch 3.7 and later), which we recommend, the index level metrics cover only the indices the user may
  access, and system indices are left out. A pattern in the [`indices` URL parameter](#collect-a-subset-of-metrics)
  that matches none of them returns no index level metrics. Naming an index the user may not access, also in a
  list together with allowed ones, fails the scrape.
- With the default mode, a scrape that includes an index the user may not access fails, and by default a scrape
  covers all indices. Set the `indices` URL parameter, or `prometheus.indices_filter.selected_indices`, to patterns
  that match only indices the user may access, for example `indices: ["logs-*"]` in the `params` of the Prometheus
  target, or leave `indices_stats` out of `include`.
  With [`do_not_fail_on_forbidden`](https://docs.opensearch.org/latest/security/access-control/authorization-basics/#the-do_not_fail_on_forbidden-setting)
  set to `true`, the index level metrics cover only the indices the user may access instead.

With the default mode, a user with `indices:monitor/stats` on `*` also exports the statistics of system indices,
such as the Security plugin's own configuration index. If you do not want them in Prometheus, limit the
`index_patterns` of the role, or the indices of the scrape, to your own indices. The `v4` mode leaves system
indices out automatically.

## Build from Source

To build the plugin you need JDK 17:

```
./gradlew clean build
```
If you have doubts about the system requirements, please check the [CI.yml](.github/workflows/CI.yml) file for more information.

## Testing

Project contains:
- [integration tests](src/yamlRestTest/resources/rest-api-spec) implemented using
[rest layer](https://github.com/opensearch-project/OpenSearch/blob/main/TESTING.md#testing-the-rest-layer)
framework
- [internal cluster tests](src/test)

Complete test suite is run using:
```
./gradlew clean check
```

To run individual integration rest test file use:
```
./gradlew :yamlRestTest \
  -Dtests.method="test {yaml=/20_11_index_level_metrics_disabled/Dynamically disable index level metrics}"
```

### BWC Testing

Backward Compatibility (BWC) Testing is run manually using provided shell script:

```
./bwctest.sh
```

It is not part of `./gradlew [build|check]` task(s), but it is included in the CI workflow.

OpenSearch versions used during BWC tests use determined by properties located in `gradle.properties` file. Specifically `project.version` and `project.BWCversion`. Version of plugin deployed into `project.BWCversion` cluster is specified by `project.BWCPluginVersion` property.

In the beginning of BWC tests the actual version of plugin (`project.version`) is build using `bundlePlugin` gradle task and the `project.BWCPluginVersion` plugin is downloaded from GitHub releases. Both ZIP files are placed into `src/test/resource/org/opensearch/prometheus-exrpoter/bwc/prometheus-exporter` folder (this folder is ignored by git). 

## License

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.

## Trademarks & Attributions

Prometheus is a registered trademark of The Linux Foundation. OpenSearch is a registered trademark of Amazon Web Services. Elasticsearch is a registered trademark of Elasticsearch BV.

We gratefully thank all the contributors from the [Aiven organization](https://github.com/Aiven-Open) for their work on this project prior to its migration to the OpenSearch organization.


