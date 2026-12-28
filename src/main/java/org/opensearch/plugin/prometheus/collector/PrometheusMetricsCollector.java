/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

/*
 * Copyright [2016] [Vincent VAN HOLLEBEKE]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

/*
 * Modifications Copyright OpenSearch Contributors. See
 * GitHub history for details.
 */

package org.opensearch.plugin.prometheus.collector;

import org.opensearch.action.admin.cluster.stats.AnalysisStats;
import org.opensearch.action.admin.cluster.stats.IndexFeatureStats;
import org.opensearch.plugin.prometheus.action.ClusterStatsData;
import org.opensearch.action.admin.cluster.health.ClusterHealthResponse;
import org.opensearch.Build;
import org.opensearch.Version;
import org.opensearch.action.admin.cluster.node.stats.NodeStats;
import org.opensearch.action.admin.indices.stats.CommonStats;
import org.opensearch.action.admin.indices.stats.IndexStats;
import org.opensearch.action.admin.indices.stats.IndicesStatsResponse;
import org.opensearch.action.admin.indices.stats.ShardStats;
import org.opensearch.cluster.health.ClusterIndexHealth;
import org.opensearch.cluster.routing.ShardRouting;
import org.opensearch.cluster.node.DiscoveryNodeRole;
import org.opensearch.cluster.service.ClusterManagerThrottlingStats;
import org.opensearch.common.Nullable;
import org.opensearch.common.collect.Tuple;
import org.opensearch.common.xcontent.XContentHelper;
import org.opensearch.core.common.bytes.BytesReference;
import org.opensearch.core.xcontent.MediaTypeRegistry;
import org.opensearch.core.xcontent.ToXContent;
import org.opensearch.http.HttpStats;
import org.opensearch.indices.NodeIndicesStats;
import org.opensearch.core.indices.breaker.AllCircuitBreakerStats;
import org.opensearch.core.indices.breaker.CircuitBreakerStats;
import org.opensearch.ingest.IngestStats;
import org.opensearch.monitor.fs.FsInfo;
import org.opensearch.monitor.jvm.JvmStats;
import org.opensearch.monitor.os.OsStats;
import org.opensearch.monitor.process.ProcessStats;
import org.opensearch.script.ScriptStats;
import org.opensearch.search.backpressure.settings.SearchBackpressureMode;
import org.opensearch.search.backpressure.stats.SearchBackpressureStats;
import org.opensearch.threadpool.ThreadPoolStats;
import org.opensearch.transport.TransportStats;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.prometheus.client.Summary;

/**
 * A class that describes a Prometheus metrics collector.
 */
public class PrometheusMetricsCollector {

    private final boolean isPrometheusClusterSettings;
    private final boolean isPrometheusIndices;
    private final boolean isPrometheusShards;
    private final boolean isClusterHealth;
    private final PrometheusMetricsCatalog catalog;

    /**
     * A constructor.
     * @param catalog {@link PrometheusMetricsCatalog}
     * @param isPrometheusIndices boolean flag for index level metric
     * @param isPrometheusClusterSettings boolean flag cluster settings metrics
     */
    public PrometheusMetricsCollector(PrometheusMetricsCatalog catalog,
                                      boolean isPrometheusIndices,
                                      boolean isPrometheusClusterSettings) {
        this(catalog, isPrometheusIndices, false, isPrometheusClusterSettings);
    }

    /**
     * A constructor.
     * @param catalog {@link PrometheusMetricsCatalog}
     * @param isPrometheusIndices boolean flag for index level metric
     * @param isPrometheusShards boolean flag for shard level metric (only used when index level metrics are enabled)
     * @param isPrometheusClusterSettings boolean flag cluster settings metrics
     */
    public PrometheusMetricsCollector(PrometheusMetricsCatalog catalog,
                                      boolean isPrometheusIndices,
                                      boolean isPrometheusShards,
                                      boolean isPrometheusClusterSettings) {
        this(catalog, isPrometheusIndices, isPrometheusShards, isPrometheusClusterSettings, true);
    }

    /**
     * A constructor.
     * @param catalog {@link PrometheusMetricsCatalog}
     * @param isPrometheusIndices boolean flag for index level metric
     * @param isPrometheusShards boolean flag for shard level metric (only used when index level metrics are enabled)
     * @param isPrometheusClusterSettings boolean flag cluster settings metrics
     * @param isClusterHealth boolean flag for cluster health metrics
     */
    public PrometheusMetricsCollector(PrometheusMetricsCatalog catalog,
                                      boolean isPrometheusIndices,
                                      boolean isPrometheusShards,
                                      boolean isPrometheusClusterSettings,
                                      boolean isClusterHealth) {
        this.isPrometheusClusterSettings = isPrometheusClusterSettings;
        this.isPrometheusIndices = isPrometheusIndices;
        this.isPrometheusShards = isPrometheusShards;
        this.isClusterHealth = isClusterHealth;
        this.catalog = catalog;
    }

    /**
     * Call this method to register all the metrics that we want to capture.
     */
    public void registerMetrics() {
        catalog.registerSummaryTimer("metrics_generate_time_seconds", "Time spent while generating metrics");

        registerClusterMetrics();
        registerNodeMetrics();
        registerIndicesMetrics();
        registerPerIndexMetrics();
        registerPerShardMetrics();
        registerTransportMetrics();
        registerHTTPMetrics();
        registerThreadPoolMetrics();
        registerIngestMetrics();
        registerCircuitBreakerMetrics();
        registerScriptMetrics();
        registerProcessMetrics();
        registerJVMMetrics();
        registerOsMetrics();
        registerFsMetrics();
        registerSearchBackpressureMetrics();
        registerVersionMetrics();
        registerExporterBuildMetrics();
        registerClusterManagerThrottlingMetrics();
        registerESSettings();
        registerClusterAnalysisMetrics();
    }

    private void registerClusterMetrics() {
        catalog.registerClusterGauge("cluster_status", "Cluster status");

        catalog.registerClusterGauge("cluster_nodes_number", "Number of nodes in the cluster");
        catalog.registerClusterGauge("cluster_datanodes_number", "Number of data nodes in the cluster");

        catalog.registerClusterGauge("cluster_shards_active_percent", "Percent of active shards");
        catalog.registerClusterGauge("cluster_shards_number", "Number of shards", "type");

        catalog.registerClusterGauge("cluster_pending_tasks_number", "Number of pending tasks");
        catalog.registerClusterGauge("cluster_task_max_waiting_time_seconds", "Max waiting time for tasks");

        catalog.registerClusterGauge("cluster_is_timedout_bool", "Is the cluster timed out ?");

        catalog.registerClusterGauge("cluster_inflight_fetch_number", "Number of in flight fetches");
    }

    private void updateClusterMetrics(@Nullable ClusterHealthResponse chr) {
        if (chr != null) {
            catalog.setClusterGauge("cluster_status", chr.getStatus().value());

            catalog.setClusterGauge("cluster_nodes_number", chr.getNumberOfNodes());
            catalog.setClusterGauge("cluster_datanodes_number", chr.getNumberOfDataNodes());

            catalog.setClusterGauge("cluster_shards_active_percent", chr.getActiveShardsPercent());

            catalog.setClusterGauge("cluster_shards_number", chr.getActiveShards(), "active");
            catalog.setClusterGauge("cluster_shards_number", chr.getActivePrimaryShards(), "active_primary");
            catalog.setClusterGauge("cluster_shards_number", chr.getDelayedUnassignedShards(), "delayed_unassigned");
            catalog.setClusterGauge("cluster_shards_number", chr.getInitializingShards(), "initializing");
            catalog.setClusterGauge("cluster_shards_number", chr.getRelocatingShards(), "relocating");
            catalog.setClusterGauge("cluster_shards_number", chr.getUnassignedShards(), "unassigned");

            catalog.setClusterGauge("cluster_pending_tasks_number", chr.getNumberOfPendingTasks());
            catalog.setClusterGauge("cluster_task_max_waiting_time_seconds", chr.getTaskMaxWaitingTime().getMillis() / 1000.0);

            catalog.setClusterGauge("cluster_is_timedout_bool", chr.isTimedOut() ? 1 : 0);

            catalog.setClusterGauge("cluster_inflight_fetch_number", chr.getNumberOfInFlightFetch());
        }
    }

    private void registerNodeMetrics() {
        catalog.registerNodeGauge("node_role_bool", "Node role", "role");
    }

    private void updateNodeMetrics(Tuple<String, String> nodeInfo, NodeStats ns) {
        if (ns != null) {

            // Plugins can introduce custom node roles from 7.3.0: https://github.com/elastic/elasticsearch/pull/43175
            // TODO(lukas-vlcek): List of node roles can not be static but needs to be created dynamically.
            Map<String, Integer> roles = new HashMap<>();

            // CS-SUPPRESS-SINGLE: RegexpSingleline "master" is a valid legacy OpenSearch node role name
            roles.put("master", 0);
            // CS-ENFORCE-SINGLE
            roles.put("data", 0);
            roles.put("ingest", 0);

            for (DiscoveryNodeRole r : ns.getNode().getRoles()) {
                roles.put(r.roleName(), 1);
            }

            for (String k : roles.keySet()) {
                catalog.setNodeGauge(nodeInfo, "node_role_bool", roles.get(k), k);
            }
        }
    }

    private void registerIndicesMetrics() {
        catalog.registerNodeGauge("indices_doc_number", "Total number of documents");
        catalog.registerNodeGauge("indices_doc_deleted_number", "Number of deleted documents");

        catalog.registerNodeGauge("indices_store_size_bytes", "Store size of the indices in bytes");

        catalog.registerNodeGauge("indices_indexing_delete_count", "Count of documents deleted");
        catalog.registerNodeGauge("indices_indexing_delete_current_number", "Number of delete operations currently in progress");
        catalog.registerNodeGauge("indices_indexing_delete_time_seconds", "Time spent while deleting documents");
        catalog.registerNodeGauge("indices_indexing_index_count", "Count of documents indexed");
        catalog.registerNodeGauge("indices_indexing_index_current_number", "Number of index operations currently in progress");
        catalog.registerNodeGauge("indices_indexing_index_failed_count", "Count of failed to index documents");
        catalog.registerNodeGauge("indices_indexing_index_time_seconds", "Time spent while indexing documents");
        catalog.registerNodeGauge("indices_indexing_noop_update_count", "Count of noop document updates");
        catalog.registerNodeGauge("indices_indexing_is_throttled_bool", "Is indexing throttling ?");
        catalog.registerNodeGauge("indices_indexing_throttle_time_seconds", "Time spent while throttling");

        catalog.registerNodeGauge("indices_get_count", "Count of get commands");
        catalog.registerNodeGauge("indices_get_time_seconds", "Time spent while get commands");
        catalog.registerNodeGauge("indices_get_exists_count", "Count of existing documents when get command");
        catalog.registerNodeGauge("indices_get_exists_time_seconds", "Time spent while existing documents get command");
        catalog.registerNodeGauge("indices_get_missing_count", "Count of missing documents when get command");
        catalog.registerNodeGauge("indices_get_missing_time_seconds", "Time spent while missing documents get command");
        catalog.registerNodeGauge("indices_get_current_number", "Number of get operations currently in progress");

        catalog.registerNodeGauge("indices_search_open_contexts_number", "Number of search open contexts");
        catalog.registerNodeGauge("indices_search_fetch_count", "Count of search fetches");
        catalog.registerNodeGauge("indices_search_fetch_current_number", "Number of search fetches currently in progress");
        catalog.registerNodeGauge("indices_search_fetch_time_seconds", "Time spent while search fetches");
        catalog.registerNodeGauge("indices_search_query_count", "Count of search queries");
        catalog.registerNodeGauge("indices_search_query_current_number", "Number of search queries currently in progress");
        catalog.registerNodeGauge("indices_search_query_time_seconds", "Time spent while search queries");
        catalog.registerNodeGauge("indices_search_query_phase_failed_count", "Count of failed shard query phases");
        catalog.registerNodeGauge("indices_search_scroll_count", "Count of search scrolls");
        catalog.registerNodeGauge("indices_search_scroll_current_number", "Number of open scroll contexts");
        catalog.registerNodeGauge("indices_search_scroll_time_seconds", "Time spent while search scrolls");
        catalog.registerNodeGauge("indices_search_concurrent_query_count", "Count of search queries that use concurrent segment search");
        catalog.registerNodeGauge("indices_search_concurrent_query_current_number", "Number of search queries that use concurrent segment search currently in progress");
        catalog.registerNodeGauge("indices_search_concurrent_query_time_seconds", "Time spent on search queries that use concurrent segment search");
        catalog.registerNodeGauge("indices_search_concurrent_avg_slice_count", "Average slice count per concurrent segment search request");

        catalog.registerNodeGauge("indices_merges_current_number", "Number of merges currently in progress");
        catalog.registerNodeGauge("indices_merges_current_docs_number", "Number of documents in merges currently in progress");
        catalog.registerNodeGauge("indices_merges_current_size_bytes", "Size in bytes of merges currently in progress");
        catalog.registerNodeGauge("indices_merges_total_number", "Count of merges");
        catalog.registerNodeGauge("indices_merges_total_time_seconds", "Time spent while merging");
        catalog.registerNodeGauge("indices_merges_total_docs_count", "Count of documents merged");
        catalog.registerNodeGauge("indices_merges_total_size_bytes", "Count of bytes of merged documents");
        catalog.registerNodeGauge("indices_merges_total_stopped_time_seconds", "Time spent while merge process stopped");
        catalog.registerNodeGauge("indices_merges_total_throttled_time_seconds", "Time spent while merging when throttling");
        catalog.registerNodeGauge("indices_merges_total_auto_throttle_bytes", "Deprecated use indices_merges_total_auto_throttle_bytes_per_second");
        catalog.registerNodeGauge("indices_merges_total_auto_throttle_bytes_per_second", "Sum of merge auto throttle IO rate limits in bytes per second");

        catalog.registerNodeGauge("indices_refresh_total_count", "Count of refreshes");
        catalog.registerNodeGauge("indices_refresh_total_time_seconds", "Time spent while refreshes");
        catalog.registerNodeGauge("indices_refresh_listeners_number", "Number of refresh listeners");
        catalog.registerNodeGauge("indices_refresh_external_total_count", "Count of external refreshes");
        catalog.registerNodeGauge("indices_refresh_external_total_time_seconds", "Time spent while external refreshes");

        catalog.registerNodeGauge("indices_translog_operations_number", "Current number of translog operations");
        catalog.registerNodeGauge("indices_translog_size_bytes", "Translog size");
        catalog.registerNodeGauge("indices_translog_uncommitted_operations_number", "Current number of uncommitted translog operations");
        catalog.registerNodeGauge("indices_translog_uncommitted_size_bytes", "Translog uncommitted size");

        catalog.registerNodeGauge("indices_warmer_current_number", "Current number of warmer");
        catalog.registerNodeGauge("indices_warmer_time_seconds", "Time spent during warmers");
        catalog.registerNodeGauge("indices_warmer_count", "Counter of warmers");

        catalog.registerNodeGauge("indices_flush_total_count", "Count of flushes");
        catalog.registerNodeGauge("indices_flush_total_time_seconds", "Total time spent while flushes");

        catalog.registerNodeGauge("indices_querycache_cache_count", "Count of queries in cache");
        catalog.registerNodeGauge("indices_querycache_cache_size_bytes", "Deprecated use indices_querycache_cache_size_number");
        catalog.registerNodeGauge("indices_querycache_cache_size_number", "Number of entries in query cache");
        catalog.registerNodeGauge("indices_querycache_evictions_count", "Count of evictions in query cache");
        catalog.registerNodeGauge("indices_querycache_hit_count", "Count of hits in query cache");
        catalog.registerNodeGauge("indices_querycache_memory_size_bytes", "Memory usage of query cache");
        catalog.registerNodeGauge("indices_querycache_miss_number", "Count of misses in query cache");
        catalog.registerNodeGauge("indices_querycache_total_number", "Count of usages of query cache");

        catalog.registerNodeGauge("indices_fielddata_memory_size_bytes", "Memory usage of field data cache");
        catalog.registerNodeGauge("indices_fielddata_evictions_count", "Count of evictions in field data cache");

        catalog.registerNodeGauge("indices_percolate_count", "Count of percolates");
        catalog.registerNodeGauge("indices_percolate_current_number", "Rate of percolates");
        catalog.registerNodeGauge("indices_percolate_memory_size_bytes", "Percolate memory size");
        catalog.registerNodeGauge("indices_percolate_queries_count", "Count of queries percolated");
        catalog.registerNodeGauge("indices_percolate_time_seconds", "Time spent while percolating");

        catalog.registerNodeGauge("indices_completion_size_bytes", "Size of completion suggest statistics");

        catalog.registerNodeGauge("indices_segments_number", "Current number of segments");
        catalog.registerNodeGauge("indices_segments_memory_bytes", "Memory used by segment bitsets and the index writer and version map", "type");

        catalog.registerNodeGauge("indices_suggest_current_number", "Number of suggests currently in progress");
        catalog.registerNodeGauge("indices_suggest_count", "Count of suggests");
        catalog.registerNodeGauge("indices_suggest_time_seconds", "Time spent while making suggests");

        catalog.registerNodeGauge("indices_requestcache_memory_size_bytes", "Memory used for request cache");
        catalog.registerNodeGauge("indices_requestcache_hit_count", "Number of hits in request cache");
        catalog.registerNodeGauge("indices_requestcache_miss_count", "Number of misses in request cache");
        catalog.registerNodeGauge("indices_requestcache_evictions_count", "Number of evictions in request cache");

        catalog.registerNodeGauge("indices_recovery_current_number", "Current number of recoveries", "type");
        catalog.registerNodeGauge("indices_recovery_throttle_time_seconds", "Time spent while throttling recoveries");
    }

    private void updateIndicesMetrics(Tuple<String, String> nodeInfo, NodeIndicesStats idx) {
        if (idx != null) {
            catalog.setNodeGauge(nodeInfo,"indices_doc_number", idx.getDocs().getCount());
            catalog.setNodeGauge(nodeInfo,"indices_doc_deleted_number", idx.getDocs().getDeleted());

            catalog.setNodeGauge(nodeInfo,"indices_store_size_bytes", idx.getStore().getSizeInBytes());

            catalog.setNodeGauge(nodeInfo,"indices_indexing_delete_count", idx.getIndexing().getTotal().getDeleteCount());
            catalog.setNodeGauge(nodeInfo,"indices_indexing_delete_current_number", idx.getIndexing().getTotal().getDeleteCurrent());
            catalog.setNodeGauge(nodeInfo,"indices_indexing_delete_time_seconds",
                    idx.getIndexing().getTotal().getDeleteTime().millis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_indexing_index_count", idx.getIndexing().getTotal().getIndexCount());
            catalog.setNodeGauge(nodeInfo,"indices_indexing_index_current_number", idx.getIndexing().getTotal().getIndexCurrent());
            catalog.setNodeGauge(nodeInfo,"indices_indexing_index_failed_count", idx.getIndexing().getTotal().getIndexFailedCount());
            catalog.setNodeGauge(nodeInfo,"indices_indexing_index_time_seconds", idx.getIndexing().getTotal().getIndexTime().millis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_indexing_noop_update_count", idx.getIndexing().getTotal().getNoopUpdateCount());
            catalog.setNodeGauge(nodeInfo,"indices_indexing_is_throttled_bool", idx.getIndexing().getTotal().isThrottled() ? 1 : 0);
            catalog.setNodeGauge(nodeInfo,"indices_indexing_throttle_time_seconds",
                    idx.getIndexing().getTotal().getThrottleTime().millis() / 1000.0);

            catalog.setNodeGauge(nodeInfo,"indices_get_count", idx.getGet().getCount());
            catalog.setNodeGauge(nodeInfo,"indices_get_time_seconds", idx.getGet().getTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_get_exists_count", idx.getGet().getExistsCount());
            catalog.setNodeGauge(nodeInfo,"indices_get_exists_time_seconds", idx.getGet().getExistsTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_get_missing_count", idx.getGet().getMissingCount());
            catalog.setNodeGauge(nodeInfo,"indices_get_missing_time_seconds", idx.getGet().getMissingTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_get_current_number", idx.getGet().current());

            catalog.setNodeGauge(nodeInfo,"indices_search_open_contexts_number", idx.getSearch().getOpenContexts());
            catalog.setNodeGauge(nodeInfo,"indices_search_fetch_count", idx.getSearch().getTotal().getFetchCount());
            catalog.setNodeGauge(nodeInfo,"indices_search_fetch_current_number", idx.getSearch().getTotal().getFetchCurrent());
            catalog.setNodeGauge(nodeInfo,"indices_search_fetch_time_seconds",
                    idx.getSearch().getTotal().getFetchTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_search_query_count", idx.getSearch().getTotal().getQueryCount());
            catalog.setNodeGauge(nodeInfo,"indices_search_query_current_number", idx.getSearch().getTotal().getQueryCurrent());
            catalog.setNodeGauge(nodeInfo,"indices_search_query_time_seconds",
                    idx.getSearch().getTotal().getQueryTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_search_query_phase_failed_count", idx.getSearch().getTotal().getQueryFailedCount());
            catalog.setNodeGauge(nodeInfo,"indices_search_scroll_count", idx.getSearch().getTotal().getScrollCount());
            catalog.setNodeGauge(nodeInfo,"indices_search_scroll_current_number", idx.getSearch().getTotal().getScrollCurrent());
            catalog.setNodeGauge(nodeInfo,"indices_search_scroll_time_seconds",
                    idx.getSearch().getTotal().getScrollTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_search_concurrent_query_count", idx.getSearch().getTotal().getConcurrentQueryCount());
            catalog.setNodeGauge(nodeInfo,"indices_search_concurrent_query_current_number", idx.getSearch().getTotal().getConcurrentQueryCurrent());
            catalog.setNodeGauge(nodeInfo,"indices_search_concurrent_query_time_seconds",
                    idx.getSearch().getTotal().getConcurrentQueryTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_search_concurrent_avg_slice_count", idx.getSearch().getTotal().getConcurrentAvgSliceCount());

            catalog.setNodeGauge(nodeInfo,"indices_merges_current_number", idx.getMerge().getCurrent());
            catalog.setNodeGauge(nodeInfo,"indices_merges_current_docs_number", idx.getMerge().getCurrentNumDocs());
            catalog.setNodeGauge(nodeInfo,"indices_merges_current_size_bytes", idx.getMerge().getCurrentSizeInBytes());
            catalog.setNodeGauge(nodeInfo,"indices_merges_total_number", idx.getMerge().getTotal());
            catalog.setNodeGauge(nodeInfo,"indices_merges_total_time_seconds", idx.getMerge().getTotalTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_merges_total_docs_count", idx.getMerge().getTotalNumDocs());
            catalog.setNodeGauge(nodeInfo,"indices_merges_total_size_bytes", idx.getMerge().getTotalSizeInBytes());
            catalog.setNodeGauge(nodeInfo,"indices_merges_total_stopped_time_seconds",
                    idx.getMerge().getTotalStoppedTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_merges_total_throttled_time_seconds",
                    idx.getMerge().getTotalThrottledTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_merges_total_auto_throttle_bytes", idx.getMerge().getTotalBytesPerSecAutoThrottle());
            catalog.setNodeGauge(nodeInfo,"indices_merges_total_auto_throttle_bytes_per_second", idx.getMerge().getTotalBytesPerSecAutoThrottle());

            catalog.setNodeGauge(nodeInfo,"indices_refresh_total_count", idx.getRefresh().getTotal());
            catalog.setNodeGauge(nodeInfo,"indices_refresh_total_time_seconds", idx.getRefresh().getTotalTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_refresh_listeners_number", idx.getRefresh().getListeners());
            catalog.setNodeGauge(nodeInfo,"indices_refresh_external_total_count", idx.getRefresh().getExternalTotal());
            catalog.setNodeGauge(nodeInfo,"indices_refresh_external_total_time_seconds",
                    idx.getRefresh().getExternalTotalTimeInMillis() / 1000.0);

            catalog.setNodeGauge(nodeInfo,"indices_translog_operations_number", idx.getTranslog().estimatedNumberOfOperations());
            catalog.setNodeGauge(nodeInfo,"indices_translog_size_bytes", idx.getTranslog().getTranslogSizeInBytes());
            catalog.setNodeGauge(nodeInfo,"indices_translog_uncommitted_operations_number",
                    idx.getTranslog().getUncommittedOperations());
            catalog.setNodeGauge(nodeInfo,"indices_translog_uncommitted_size_bytes", idx.getTranslog().getUncommittedSizeInBytes());

            catalog.setNodeGauge(nodeInfo,"indices_warmer_current_number", idx.getWarmer().current());
            catalog.setNodeGauge(nodeInfo,"indices_warmer_time_seconds", idx.getWarmer().totalTimeInMillis() / 1000.0);
            catalog.setNodeGauge(nodeInfo,"indices_warmer_count", idx.getWarmer().total());

            catalog.setNodeGauge(nodeInfo,"indices_flush_total_count", idx.getFlush().getTotal());
            catalog.setNodeGauge(nodeInfo,"indices_flush_total_time_seconds", idx.getFlush().getTotalTimeInMillis() / 1000.0);

            catalog.setNodeGauge(nodeInfo,"indices_querycache_cache_count", idx.getQueryCache().getCacheCount());
            catalog.setNodeGauge(nodeInfo,"indices_querycache_cache_size_bytes", idx.getQueryCache().getCacheSize());
            catalog.setNodeGauge(nodeInfo,"indices_querycache_cache_size_number", idx.getQueryCache().getCacheSize());
            catalog.setNodeGauge(nodeInfo,"indices_querycache_evictions_count", idx.getQueryCache().getEvictions());
            catalog.setNodeGauge(nodeInfo,"indices_querycache_hit_count", idx.getQueryCache().getHitCount());
            catalog.setNodeGauge(nodeInfo,"indices_querycache_memory_size_bytes", idx.getQueryCache().getMemorySizeInBytes());
            catalog.setNodeGauge(nodeInfo,"indices_querycache_miss_number", idx.getQueryCache().getMissCount());
            catalog.setNodeGauge(nodeInfo,"indices_querycache_total_number", idx.getQueryCache().getTotalCount());

            catalog.setNodeGauge(nodeInfo,"indices_fielddata_memory_size_bytes", idx.getFieldData().getMemorySizeInBytes());
            catalog.setNodeGauge(nodeInfo,"indices_fielddata_evictions_count", idx.getFieldData().getEvictions());

            catalog.setNodeGauge(nodeInfo,"indices_completion_size_bytes", idx.getCompletion().getSizeInBytes());

            catalog.setNodeGauge(nodeInfo,"indices_segments_number", idx.getSegments().getCount());
            catalog.setNodeGauge(nodeInfo,"indices_segments_memory_bytes", idx.getSegments().getBitsetMemoryInBytes(), "bitset");
            catalog.setNodeGauge(nodeInfo,"indices_segments_memory_bytes", idx.getSegments().getIndexWriterMemoryInBytes(), "indexwriter");
            catalog.setNodeGauge(nodeInfo,"indices_segments_memory_bytes", idx.getSegments().getVersionMapMemoryInBytes(), "versionmap");

            catalog.setNodeGauge(nodeInfo,"indices_suggest_current_number", idx.getSearch().getTotal().getSuggestCurrent());
            catalog.setNodeGauge(nodeInfo,"indices_suggest_count", idx.getSearch().getTotal().getSuggestCount());
            catalog.setNodeGauge(nodeInfo,"indices_suggest_time_seconds", idx.getSearch().getTotal().getSuggestTimeInMillis() / 1000.0);

            catalog.setNodeGauge(nodeInfo,"indices_requestcache_memory_size_bytes", idx.getRequestCache().getMemorySizeInBytes());
            catalog.setNodeGauge(nodeInfo,"indices_requestcache_hit_count", idx.getRequestCache().getHitCount());
            catalog.setNodeGauge(nodeInfo,"indices_requestcache_miss_count", idx.getRequestCache().getMissCount());
            catalog.setNodeGauge(nodeInfo,"indices_requestcache_evictions_count", idx.getRequestCache().getEvictions());

            catalog.setNodeGauge(nodeInfo,"indices_recovery_current_number", idx.getRecoveryStats().currentAsSource(), "source");
            catalog.setNodeGauge(nodeInfo,"indices_recovery_current_number", idx.getRecoveryStats().currentAsTarget(), "target");
            catalog.setNodeGauge(nodeInfo,"indices_recovery_throttle_time_seconds", idx.getRecoveryStats().throttleTime().getMillis() / 1000.0);
        }
    }

    @SuppressWarnings("checkstyle:LineLength")
    private void registerPerIndexMetrics() {
        catalog.registerClusterGauge("index_status", "Index status", "index");
        catalog.registerClusterGauge("index_replicas_number", "Number of replicas", "index");
        catalog.registerClusterGauge("index_shards_number", "Number of shards", "type", "index");

        catalog.registerClusterGauge("index_doc_number", "Total number of documents", "index", "context");
        catalog.registerClusterGauge("index_doc_deleted_number", "Number of deleted documents", "index", "context");

        catalog.registerClusterGauge("index_store_size_bytes", "Store size of the indices in bytes", "index", "context");

        catalog.registerClusterGauge("index_indexing_delete_count", "Count of documents deleted", "index", "context");
        catalog.registerClusterGauge("index_indexing_delete_current_number", "Number of delete operations currently in progress", "index", "context");
        catalog.registerClusterGauge("index_indexing_delete_time_seconds", "Time spent while deleting documents", "index", "context");
        catalog.registerClusterGauge("index_indexing_index_count", "Count of documents indexed", "index", "context");
        catalog.registerClusterGauge("index_indexing_index_current_number", "Number of index operations currently in progress", "index", "context");
        catalog.registerClusterGauge("index_indexing_index_failed_count", "Count of failed to index documents", "index", "context");
        catalog.registerClusterGauge("index_indexing_index_time_seconds", "Time spent while indexing documents", "index", "context");
        catalog.registerClusterGauge("index_indexing_noop_update_count", "Count of noop document updates", "index", "context");
        catalog.registerClusterGauge("index_indexing_is_throttled_bool", "Is indexing throttling ?", "index", "context");
        catalog.registerClusterGauge("index_indexing_throttle_time_seconds", "Time spent while throttling", "index", "context");

        catalog.registerClusterGauge("index_get_count", "Count of get commands", "index", "context");
        catalog.registerClusterGauge("index_get_time_seconds", "Time spent while get commands", "index", "context");
        catalog.registerClusterGauge("index_get_exists_count", "Count of existing documents when get command", "index", "context");
        catalog.registerClusterGauge("index_get_exists_time_seconds", "Time spent while existing documents get command", "index", "context");
        catalog.registerClusterGauge("index_get_missing_count", "Count of missing documents when get command", "index", "context");
        catalog.registerClusterGauge("index_get_missing_time_seconds", "Time spent while missing documents get command", "index", "context");
        catalog.registerClusterGauge("index_get_current_number", "Number of get operations currently in progress", "index", "context");

        catalog.registerClusterGauge("index_search_open_contexts_number", "Number of search open contexts", "index", "context");
        catalog.registerClusterGauge("index_search_fetch_count", "Count of search fetches", "index", "context");
        catalog.registerClusterGauge("index_search_fetch_current_number", "Number of search fetches currently in progress", "index", "context");
        catalog.registerClusterGauge("index_search_fetch_time_seconds", "Time spent while search fetches", "index", "context");
        catalog.registerClusterGauge("index_search_query_count", "Count of search queries", "index", "context");
        catalog.registerClusterGauge("index_search_query_current_number", "Number of search queries currently in progress", "index", "context");
        catalog.registerClusterGauge("index_search_query_time_seconds", "Time spent while search queries", "index", "context");
        catalog.registerClusterGauge("index_search_query_phase_failed_count", "Count of failed shard query phases", "index", "context");
        catalog.registerClusterGauge("index_search_scroll_count", "Count of search scrolls", "index", "context");
        catalog.registerClusterGauge("index_search_scroll_current_number", "Number of open scroll contexts", "index", "context");
        catalog.registerClusterGauge("index_search_scroll_time_seconds", "Time spent while search scrolls", "index", "context");

        catalog.registerClusterGauge("index_merges_current_number", "Number of merges currently in progress", "index", "context");
        catalog.registerClusterGauge("index_merges_current_docs_number", "Number of documents in merges currently in progress", "index", "context");
        catalog.registerClusterGauge("index_merges_current_size_bytes", "Size in bytes of merges currently in progress", "index", "context");
        catalog.registerClusterGauge("index_merges_total_number", "Count of merges", "index", "context");
        catalog.registerClusterGauge("index_merges_total_time_seconds", "Time spent while merging", "index", "context");
        catalog.registerClusterGauge("index_merges_total_docs_count", "Count of documents merged", "index", "context");
        catalog.registerClusterGauge("index_merges_total_size_bytes", "Count of bytes of merged documents", "index", "context");
        catalog.registerClusterGauge("index_merges_total_stopped_time_seconds", "Time spent while merge process stopped", "index", "context");
        catalog.registerClusterGauge("index_merges_total_throttled_time_seconds", "Time spent while merging when throttling", "index", "context");
        catalog.registerClusterGauge("index_merges_total_auto_throttle_bytes", "Deprecated use index_merges_total_auto_throttle_bytes_per_second", "index", "context");
        catalog.registerClusterGauge("index_merges_total_auto_throttle_bytes_per_second", "Sum of merge auto throttle IO rate limits in bytes per second", "index", "context");

        catalog.registerClusterGauge("index_refresh_total_count", "Count of refreshes", "index", "context");
        catalog.registerClusterGauge("index_refresh_total_time_seconds", "Time spent while refreshes", "index", "context");
        catalog.registerClusterGauge("index_refresh_listeners_number", "Number of refresh listeners", "index", "context");
        catalog.registerClusterGauge("index_refresh_external_total_count", "Count of external refreshes", "index", "context");
        catalog.registerClusterGauge("index_refresh_external_total_time_seconds", "Time spent while external refreshes",
                "index", "context");

        catalog.registerClusterGauge("index_flush_total_count", "Count of flushes", "index", "context");
        catalog.registerClusterGauge("index_flush_total_time_seconds", "Total time spent while flushes", "index", "context");

        catalog.registerClusterGauge("index_querycache_cache_count", "Count of queries in cache", "index", "context");
        catalog.registerClusterGauge("index_querycache_cache_size_bytes", "Deprecated use index_querycache_cache_size_number", "index", "context");
        catalog.registerClusterGauge("index_querycache_cache_size_number", "Number of entries in query cache", "index", "context");
        catalog.registerClusterGauge("index_querycache_evictions_count", "Count of evictions in query cache", "index", "context");
        catalog.registerClusterGauge("index_querycache_hit_count", "Count of hits in query cache", "index", "context");
        catalog.registerClusterGauge("index_querycache_memory_size_bytes", "Memory usage of query cache", "index", "context");
        catalog.registerClusterGauge("index_querycache_miss_number", "Count of misses in query cache", "index", "context");
        catalog.registerClusterGauge("index_querycache_total_number", "Count of usages of query cache", "index", "context");

        catalog.registerClusterGauge("index_fielddata_memory_size_bytes", "Memory usage of field data cache", "index", "context");
        catalog.registerClusterGauge("index_fielddata_evictions_count", "Count of evictions in field data cache", "index", "context");

        // Percolator cache was removed in ES 5.x
        // See https://github.com/elastic/elasticsearch/commit/80fee8666ff5dd61ba29b175857cf42ce3b9eab9

        catalog.registerClusterGauge("index_completion_size_bytes", "Size of completion suggest statistics", "index", "context");

        catalog.registerClusterGauge("index_segments_number", "Current number of segments", "index", "context");
        catalog.registerClusterGauge("index_segments_memory_bytes", "Memory used by segment bitsets and the index writer and version map", "type", "index", "context");

        catalog.registerClusterGauge("index_suggest_current_number", "Number of suggests currently in progress", "index", "context");
        catalog.registerClusterGauge("index_suggest_count", "Count of suggests", "index", "context");
        catalog.registerClusterGauge("index_suggest_time_seconds", "Time spent while making suggests", "index", "context");

        catalog.registerClusterGauge("index_requestcache_memory_size_bytes", "Memory used for request cache", "index", "context");
        catalog.registerClusterGauge("index_requestcache_hit_count", "Number of hits in request cache", "index", "context");
        catalog.registerClusterGauge("index_requestcache_miss_count", "Number of misses in request cache", "index", "context");
        catalog.registerClusterGauge("index_requestcache_evictions_count", "Number of evictions in request cache", "index", "context");

        catalog.registerClusterGauge("index_recovery_current_number", "Current number of recoveries", "type", "index", "context");
        catalog.registerClusterGauge("index_recovery_throttle_time_seconds", "Time spent while throttling recoveries", "index", "context");

        catalog.registerClusterGauge("index_translog_operations_number", "Current number of translog operations", "index", "context");
        catalog.registerClusterGauge("index_translog_size_bytes", "Translog size", "index", "context");
        catalog.registerClusterGauge("index_translog_uncommitted_operations_number", "Current number of uncommitted translog operations", "index", "context");
        catalog.registerClusterGauge("index_translog_uncommitted_size_bytes", "Translog uncommitted size", "index", "context");

        catalog.registerClusterGauge("index_warmer_current_number", "Current number of warmer", "index", "context");
        catalog.registerClusterGauge("index_warmer_time_seconds", "Time spent during warmers", "index", "context");
        catalog.registerClusterGauge("index_warmer_count", "Counter of warmers", "index", "context");
    }

    private void updatePerIndexMetrics(@Nullable ClusterHealthResponse chr, @Nullable IndicesStatsResponse isr) {

        if (chr != null && isr != null) {
            for (Map.Entry<String, IndexStats> entry : isr.getIndices().entrySet()) {
                String indexName = entry.getKey();
                ClusterIndexHealth cih = chr.getIndices().get(indexName);
                if (cih != null) {
                    catalog.setClusterGauge("index_status", cih.getStatus().value(), indexName);
                    catalog.setClusterGauge("index_replicas_number", cih.getNumberOfReplicas(), indexName);
                    catalog.setClusterGauge("index_shards_number", cih.getActiveShards(), "active", indexName);
                    catalog.setClusterGauge("index_shards_number", cih.getNumberOfShards(), "shards", indexName);
                    catalog.setClusterGauge("index_shards_number", cih.getActivePrimaryShards(), "active_primary", indexName);
                    catalog.setClusterGauge("index_shards_number", cih.getInitializingShards(), "initializing", indexName);
                    catalog.setClusterGauge("index_shards_number", cih.getRelocatingShards(), "relocating", indexName);
                    catalog.setClusterGauge("index_shards_number", cih.getUnassignedShards(), "unassigned", indexName);
                    IndexStats indexStats = entry.getValue();
                    updatePerIndexContextMetrics(indexName, "total", indexStats.getTotal());
                    updatePerIndexContextMetrics(indexName, "primaries", indexStats.getPrimaries());
                }
            }
        }
    }

    private void registerPerShardMetrics() {
        catalog.registerClusterGauge("index_shard_doc_number", "Number of documents in the shard copy",
                "index", "shard", "primary", "nodeid");
        catalog.registerClusterGauge("index_shard_doc_deleted_number", "Number of deleted documents in the shard copy",
                "index", "shard", "primary", "nodeid");
        catalog.registerClusterGauge("index_shard_store_size_bytes", "Store size of the shard copy in bytes",
                "index", "shard", "primary", "nodeid");
    }

    private void updatePerShardMetrics(@Nullable IndicesStatsResponse isr) {
        if (isr == null) {
            return;
        }
        for (ShardStats shardStats : isr.getShards()) {
            ShardRouting routing = shardStats.getShardRouting();
            CommonStats stats = shardStats.getStats();
            if (routing == null || stats == null || routing.currentNodeId() == null) {
                continue;
            }
            String[] labels = {
                    routing.getIndexName(),
                    String.valueOf(routing.id()),
                    String.valueOf(routing.primary()),
                    routing.currentNodeId()
            };
            if (stats.getDocs() != null) {
                catalog.setClusterGauge("index_shard_doc_number", stats.getDocs().getCount(), labels);
                catalog.setClusterGauge("index_shard_doc_deleted_number", stats.getDocs().getDeleted(), labels);
            }
            if (stats.getStore() != null) {
                catalog.setClusterGauge("index_shard_store_size_bytes", stats.getStore().getSizeInBytes(), labels);
            }
        }
    }

    @SuppressWarnings("checkstyle:LineLength")
    private void updatePerIndexContextMetrics(String indexName, String context, CommonStats idx) {
        // Sections are null when their index stats flag was not requested.
        if (idx.getDocs() != null) {
            catalog.setClusterGauge("index_doc_number", idx.getDocs().getCount(), indexName, context);
            catalog.setClusterGauge("index_doc_deleted_number", idx.getDocs().getDeleted(), indexName, context);
        }

        if (idx.getStore() != null) {
            catalog.setClusterGauge("index_store_size_bytes", idx.getStore().getSizeInBytes(), indexName, context);
        }

        if (idx.getIndexing() != null) {
            catalog.setClusterGauge("index_indexing_delete_count", idx.getIndexing().getTotal().getDeleteCount(), indexName, context);
            catalog.setClusterGauge("index_indexing_delete_current_number", idx.getIndexing().getTotal().getDeleteCurrent(), indexName, context);
            catalog.setClusterGauge("index_indexing_delete_time_seconds", idx.getIndexing().getTotal().getDeleteTime().millis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_indexing_index_count", idx.getIndexing().getTotal().getIndexCount(), indexName, context);
            catalog.setClusterGauge("index_indexing_index_current_number", idx.getIndexing().getTotal().getIndexCurrent(), indexName, context);
            catalog.setClusterGauge("index_indexing_index_failed_count", idx.getIndexing().getTotal().getIndexFailedCount(), indexName, context);
            catalog.setClusterGauge("index_indexing_index_time_seconds", idx.getIndexing().getTotal().getIndexTime().millis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_indexing_noop_update_count", idx.getIndexing().getTotal().getNoopUpdateCount(), indexName, context);
            catalog.setClusterGauge("index_indexing_is_throttled_bool", idx.getIndexing().getTotal().isThrottled() ? 1 : 0, indexName, context);
            catalog.setClusterGauge("index_indexing_throttle_time_seconds", idx.getIndexing().getTotal().getThrottleTime().millis() / 1000.0, indexName, context);
        }

        if (idx.getGet() != null) {
            catalog.setClusterGauge("index_get_count", idx.getGet().getCount(), indexName, context);
            catalog.setClusterGauge("index_get_time_seconds", idx.getGet().getTimeInMillis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_get_exists_count", idx.getGet().getExistsCount(), indexName, context);
            catalog.setClusterGauge("index_get_exists_time_seconds", idx.getGet().getExistsTimeInMillis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_get_missing_count", idx.getGet().getMissingCount(), indexName, context);
            catalog.setClusterGauge("index_get_missing_time_seconds", idx.getGet().getMissingTimeInMillis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_get_current_number", idx.getGet().current(), indexName, context);
        }

        if (idx.getSearch() != null) {
            catalog.setClusterGauge("index_search_open_contexts_number", idx.getSearch().getOpenContexts(), indexName, context);
            catalog.setClusterGauge("index_search_fetch_count", idx.getSearch().getTotal().getFetchCount(), indexName, context);
            catalog.setClusterGauge("index_search_fetch_current_number", idx.getSearch().getTotal().getFetchCurrent(), indexName, context);
            catalog.setClusterGauge("index_search_fetch_time_seconds", idx.getSearch().getTotal().getFetchTimeInMillis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_search_query_count", idx.getSearch().getTotal().getQueryCount(), indexName, context);
            catalog.setClusterGauge("index_search_query_current_number", idx.getSearch().getTotal().getQueryCurrent(), indexName, context);
            catalog.setClusterGauge("index_search_query_time_seconds", idx.getSearch().getTotal().getQueryTimeInMillis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_search_query_phase_failed_count", idx.getSearch().getTotal().getQueryFailedCount(), indexName, context);
            catalog.setClusterGauge("index_search_scroll_count", idx.getSearch().getTotal().getScrollCount(), indexName, context);
            catalog.setClusterGauge("index_search_scroll_current_number", idx.getSearch().getTotal().getScrollCurrent(), indexName, context);
            catalog.setClusterGauge("index_search_scroll_time_seconds", idx.getSearch().getTotal().getScrollTimeInMillis() / 1000.0, indexName, context);
        }

        if (idx.getMerge() != null) {
            catalog.setClusterGauge("index_merges_current_number", idx.getMerge().getCurrent(), indexName, context);
            catalog.setClusterGauge("index_merges_current_docs_number", idx.getMerge().getCurrentNumDocs(), indexName, context);
            catalog.setClusterGauge("index_merges_current_size_bytes", idx.getMerge().getCurrentSizeInBytes(), indexName, context);
            catalog.setClusterGauge("index_merges_total_number", idx.getMerge().getTotal(), indexName, context);
            catalog.setClusterGauge("index_merges_total_time_seconds", idx.getMerge().getTotalTimeInMillis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_merges_total_docs_count", idx.getMerge().getTotalNumDocs(), indexName, context);
            catalog.setClusterGauge("index_merges_total_size_bytes", idx.getMerge().getTotalSizeInBytes(), indexName, context);
            catalog.setClusterGauge("index_merges_total_stopped_time_seconds", idx.getMerge().getTotalStoppedTimeInMillis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_merges_total_throttled_time_seconds", idx.getMerge().getTotalThrottledTimeInMillis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_merges_total_auto_throttle_bytes", idx.getMerge().getTotalBytesPerSecAutoThrottle(), indexName, context);
            catalog.setClusterGauge("index_merges_total_auto_throttle_bytes_per_second", idx.getMerge().getTotalBytesPerSecAutoThrottle(), indexName, context);
        }

        if (idx.getRefresh() != null) {
            catalog.setClusterGauge("index_refresh_total_count", idx.getRefresh().getTotal(), indexName, context);
            catalog.setClusterGauge("index_refresh_total_time_seconds", idx.getRefresh().getTotalTimeInMillis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_refresh_listeners_number", idx.getRefresh().getListeners(), indexName, context);
            catalog.setClusterGauge("index_refresh_external_total_count", idx.getRefresh().getExternalTotal(), indexName, context);
            catalog.setClusterGauge("index_refresh_external_total_time_seconds",
                    idx.getRefresh().getExternalTotalTimeInMillis() / 1000.0, indexName, context);
        }

        if (idx.getFlush() != null) {
            catalog.setClusterGauge("index_flush_total_count", idx.getFlush().getTotal(), indexName, context);
            catalog.setClusterGauge("index_flush_total_time_seconds", idx.getFlush().getTotalTimeInMillis() / 1000.0, indexName, context);
        }

        if (idx.getQueryCache() != null) {
            catalog.setClusterGauge("index_querycache_cache_count", idx.getQueryCache().getCacheCount(), indexName, context);
            catalog.setClusterGauge("index_querycache_cache_size_bytes", idx.getQueryCache().getCacheSize(), indexName, context);
            catalog.setClusterGauge("index_querycache_cache_size_number", idx.getQueryCache().getCacheSize(), indexName, context);
            catalog.setClusterGauge("index_querycache_evictions_count", idx.getQueryCache().getEvictions(), indexName, context);
            catalog.setClusterGauge("index_querycache_hit_count", idx.getQueryCache().getHitCount(), indexName, context);
            catalog.setClusterGauge("index_querycache_memory_size_bytes", idx.getQueryCache().getMemorySizeInBytes(), indexName, context);
            catalog.setClusterGauge("index_querycache_miss_number", idx.getQueryCache().getMissCount(), indexName, context);
            catalog.setClusterGauge("index_querycache_total_number", idx.getQueryCache().getTotalCount(), indexName, context);
        }

        if (idx.getFieldData() != null) {
            catalog.setClusterGauge("index_fielddata_memory_size_bytes", idx.getFieldData().getMemorySizeInBytes(), indexName, context);
            catalog.setClusterGauge("index_fielddata_evictions_count", idx.getFieldData().getEvictions(), indexName, context);
        }

        // Percolator cache was removed in ES 5.x
        // See https://github.com/elastic/elasticsearch/commit/80fee8666ff5dd61ba29b175857cf42ce3b9eab9

        if (idx.getCompletion() != null) {
            catalog.setClusterGauge("index_completion_size_bytes", idx.getCompletion().getSizeInBytes(), indexName, context);
        }

        if (idx.getSegments() != null) {
            catalog.setClusterGauge("index_segments_number", idx.getSegments().getCount(), indexName, context);
            catalog.setClusterGauge("index_segments_memory_bytes", idx.getSegments().getBitsetMemoryInBytes(), "bitset", indexName, context);
            catalog.setClusterGauge("index_segments_memory_bytes", idx.getSegments().getIndexWriterMemoryInBytes(), "indexwriter", indexName, context);
            catalog.setClusterGauge("index_segments_memory_bytes", idx.getSegments().getVersionMapMemoryInBytes(), "versionmap", indexName, context);
        }

        if (idx.getSearch() != null) {
            catalog.setClusterGauge("index_suggest_current_number", idx.getSearch().getTotal().getSuggestCurrent(), indexName, context);
            catalog.setClusterGauge("index_suggest_count", idx.getSearch().getTotal().getSuggestCount(), indexName, context);
            catalog.setClusterGauge("index_suggest_time_seconds", idx.getSearch().getTotal().getSuggestTimeInMillis() / 1000.0, indexName, context);
        }

        if (idx.getRequestCache() != null) {
            catalog.setClusterGauge("index_requestcache_memory_size_bytes", idx.getRequestCache().getMemorySizeInBytes(), indexName, context);
            catalog.setClusterGauge("index_requestcache_hit_count", idx.getRequestCache().getHitCount(), indexName, context);
            catalog.setClusterGauge("index_requestcache_miss_count", idx.getRequestCache().getMissCount(), indexName, context);
            catalog.setClusterGauge("index_requestcache_evictions_count", idx.getRequestCache().getEvictions(), indexName, context);
        }

        if (idx.getRecoveryStats() != null) {
            catalog.setClusterGauge("index_recovery_current_number", idx.getRecoveryStats().currentAsSource(), "source", indexName, context);
            catalog.setClusterGauge("index_recovery_current_number", idx.getRecoveryStats().currentAsTarget(), "target", indexName, context);
            catalog.setClusterGauge("index_recovery_throttle_time_seconds", idx.getRecoveryStats().throttleTime().getMillis() / 1000.0, indexName, context);
        }

        if (idx.getTranslog() != null) {
            catalog.setClusterGauge("index_translog_operations_number", idx.getTranslog().estimatedNumberOfOperations(), indexName, context);
            catalog.setClusterGauge("index_translog_size_bytes", idx.getTranslog().getTranslogSizeInBytes(), indexName, context);
            catalog.setClusterGauge("index_translog_uncommitted_operations_number", idx.getTranslog().getUncommittedOperations(), indexName, context);
            catalog.setClusterGauge("index_translog_uncommitted_size_bytes", idx.getTranslog().getUncommittedSizeInBytes(), indexName, context);
        }

        if (idx.getWarmer() != null) {
            catalog.setClusterGauge("index_warmer_current_number", idx.getWarmer().current(), indexName, context);
            catalog.setClusterGauge("index_warmer_time_seconds", idx.getWarmer().totalTimeInMillis() / 1000.0, indexName, context);
            catalog.setClusterGauge("index_warmer_count", idx.getWarmer().total(), indexName, context);
        }
    }

    private void registerTransportMetrics() {
        catalog.registerNodeGauge("transport_server_open_number", "Opened server connections");

        catalog.registerNodeGauge("transport_rx_packets_count", "Received packets");
        catalog.registerNodeGauge("transport_tx_packets_count", "Sent packets");

        catalog.registerNodeGauge("transport_rx_bytes_count", "Bytes received");
        catalog.registerNodeGauge("transport_tx_bytes_count", "Bytes sent");
    }

    private void updateTransportMetrics(Tuple<String, String> nodeInfo, TransportStats ts) {
        if (ts != null) {
            catalog.setNodeGauge(nodeInfo, "transport_server_open_number", ts.getServerOpen());

            catalog.setNodeGauge(nodeInfo, "transport_rx_packets_count", ts.getRxCount());
            catalog.setNodeGauge(nodeInfo, "transport_tx_packets_count", ts.getTxCount());

            catalog.setNodeGauge(nodeInfo, "transport_rx_bytes_count", ts.getRxSize().getBytes());
            catalog.setNodeGauge(nodeInfo, "transport_tx_bytes_count", ts.getTxSize().getBytes());
        }
    }

    private void registerHTTPMetrics() {
        catalog.registerNodeGauge("http_open_server_number", "Number of open server connections");
        catalog.registerNodeGauge("http_open_total_count", "Count of opened connections");
    }

    private void updateHTTPMetrics(Tuple<String, String> nodeInfo, HttpStats http) {
        if (http != null) {
            catalog.setNodeGauge(nodeInfo, "http_open_server_number", http.getServerOpen());
            catalog.setNodeGauge(nodeInfo, "http_open_total_count", http.getTotalOpen());
        }
    }

    private void registerThreadPoolMetrics() {
        catalog.registerNodeGauge("threadpool_threads_number", "Number of threads in thread pool", "name", "type");
        catalog.registerNodeGauge("threadpool_threads_count", "Count of threads in thread pool", "name", "type");
        catalog.registerNodeGauge("threadpool_tasks_number", "Number of tasks in thread pool", "name", "type");
    }

    private void updateThreadPoolMetrics(Tuple<String, String> nodeInfo, ThreadPoolStats tps) {
        if (tps != null) {
            for (ThreadPoolStats.Stats st : tps) {
                String name = st.getName();
                catalog.setNodeGauge(nodeInfo, "threadpool_threads_number", st.getThreads(), name, "threads");
                catalog.setNodeGauge(nodeInfo, "threadpool_threads_number", st.getActive(), name, "active");
                catalog.setNodeGauge(nodeInfo, "threadpool_threads_number", st.getLargest(), name, "largest");
                catalog.setNodeGauge(nodeInfo, "threadpool_threads_count", st.getCompleted(), name, "completed");
                catalog.setNodeGauge(nodeInfo, "threadpool_threads_count", st.getRejected(), name, "rejected");
                catalog.setNodeGauge(nodeInfo, "threadpool_tasks_number", st.getQueue(), name, "queue");
            }
        }
    }

    @SuppressWarnings("checkstyle:LineLength")
    private void registerIngestMetrics() {
        catalog.registerNodeGauge("ingest_total_count", "Ingestion total number");
        catalog.registerNodeGauge("ingest_total_time_seconds", "Ingestion total time in seconds");
        catalog.registerNodeGauge("ingest_total_current", "Ingestion total current");
        catalog.registerNodeGauge("ingest_total_failed_count", "Ingestion total failed");

        catalog.registerNodeGauge("ingest_pipeline_total_count", "Ingestion total number", "pipeline");
        catalog.registerNodeGauge("ingest_pipeline_total_time_seconds", "Ingestion total time in seconds", "pipeline");
        catalog.registerNodeGauge("ingest_pipeline_total_current", "Ingestion total current", "pipeline");
        catalog.registerNodeGauge("ingest_pipeline_total_failed_count", "Ingestion total failed", "pipeline");

        catalog.registerNodeGauge("ingest_pipeline_processor_total_count", "Ingestion total number", "pipeline", "processor");
        catalog.registerNodeGauge("ingest_pipeline_processor_total_time_seconds", "Ingestion total time in seconds", "pipeline", "processor");
        catalog.registerNodeGauge("ingest_pipeline_processor_total_current", "Ingestion total current", "pipeline", "processor");
        catalog.registerNodeGauge("ingest_pipeline_processor_total_failed_count", "Ingestion total failed", "pipeline", "processor");
    }

    @SuppressWarnings("checkstyle:LineLength")
    private void updateIngestMetrics(Tuple<String, String> nodeInfo, IngestStats is) {
        if (is != null) {
            catalog.setNodeGauge(nodeInfo, "ingest_total_count", is.getTotalStats().getCount());
            catalog.setNodeGauge(nodeInfo, "ingest_total_time_seconds", is.getTotalStats().getTotalTime() / 1000.0);
            catalog.setNodeGauge(nodeInfo, "ingest_total_current", is.getTotalStats().getCurrent());
            catalog.setNodeGauge(nodeInfo, "ingest_total_failed_count", is.getTotalStats().getFailedCount());

            for (IngestStats.PipelineStat st : is.getPipelineStats()) {
                String pipeline = st.getPipelineId();
                catalog.setNodeGauge(nodeInfo, "ingest_pipeline_total_count", st.getStats().getCount(), pipeline);
                catalog.setNodeGauge(nodeInfo, "ingest_pipeline_total_time_seconds", st.getStats().getTotalTime() / 1000.0, pipeline);
                catalog.setNodeGauge(nodeInfo, "ingest_pipeline_total_current", st.getStats().getCurrent(), pipeline);
                catalog.setNodeGauge(nodeInfo, "ingest_pipeline_total_failed_count", st.getStats().getFailedCount(), pipeline);

                List<IngestStats.ProcessorStat> pss = is.getProcessorStats().get(pipeline);
                if (pss != null) {
                    for (IngestStats.ProcessorStat ps : pss) {
                        String processor = ps.getName();
                        catalog.setNodeGauge(nodeInfo, "ingest_pipeline_processor_total_count", ps.getStats().getCount(), pipeline, processor);
                        catalog.setNodeGauge(nodeInfo, "ingest_pipeline_processor_total_time_seconds", ps.getStats().getTotalTime() / 1000.0, pipeline, processor);
                        catalog.setNodeGauge(nodeInfo, "ingest_pipeline_processor_total_current", ps.getStats().getCurrent(), pipeline, processor);
                        catalog.setNodeGauge(nodeInfo, "ingest_pipeline_processor_total_failed_count", ps.getStats().getFailedCount(), pipeline, processor);
                    }
                }
            }
        }
    }

    private void registerCircuitBreakerMetrics() {
        catalog.registerNodeGauge("circuitbreaker_estimated_bytes", "Circuit breaker estimated size", "name");
        catalog.registerNodeGauge("circuitbreaker_limit_bytes", "Circuit breaker size limit", "name");
        catalog.registerNodeGauge("circuitbreaker_overhead_ratio", "Circuit breaker overhead ratio", "name");
        catalog.registerNodeGauge("circuitbreaker_tripped_count", "Circuit breaker tripped count", "name");
    }

    private void updateCircuitBreakersMetrics(Tuple<String, String> nodeInfo, AllCircuitBreakerStats acbs) {
        if (acbs != null) {
            for (CircuitBreakerStats cbs : acbs.getAllStats()) {
                String name = cbs.getName();
                catalog.setNodeGauge(nodeInfo, "circuitbreaker_estimated_bytes", cbs.getEstimated(), name);
                catalog.setNodeGauge(nodeInfo, "circuitbreaker_limit_bytes", cbs.getLimit(), name);
                catalog.setNodeGauge(nodeInfo, "circuitbreaker_overhead_ratio", cbs.getOverhead(), name);
                catalog.setNodeGauge(nodeInfo, "circuitbreaker_tripped_count", cbs.getTrippedCount(), name);
            }
        }
    }

    private void registerScriptMetrics() {
        catalog.registerNodeGauge("script_cache_evictions_count", "Number of evictions in scripts cache");
        catalog.registerNodeGauge("script_compilations_count", "Number of scripts compilations");
    }

    private void updateScriptMetrics(Tuple<String, String> nodeInfo, ScriptStats sc) {
        if (sc != null) {
            catalog.setNodeGauge(nodeInfo, "script_cache_evictions_count", sc.getCacheEvictions());
            catalog.setNodeGauge(nodeInfo, "script_compilations_count", sc.getCompilations());
        }
    }

    private void registerProcessMetrics() {
        catalog.registerNodeGauge("process_cpu_percent", "CPU percentage used by ES process");
        catalog.registerNodeGauge("process_cpu_time_seconds", "CPU time used by ES process");

        catalog.registerNodeGauge("process_mem_total_virtual_bytes", "Memory used by ES process");

        catalog.registerNodeGauge("process_file_descriptors_open_number", "Open file descriptors");
        catalog.registerNodeGauge("process_file_descriptors_max_number", "Max file descriptors");
    }

    private void updateProcessMetrics(Tuple<String, String> nodeInfo, ProcessStats ps) {
        if (ps != null) {
            catalog.setNodeGauge(nodeInfo, "process_cpu_percent", ps.getCpu().getPercent());
            catalog.setNodeGauge(nodeInfo, "process_cpu_time_seconds", ps.getCpu().getTotal().getMillis() / 1000.0);

            catalog.setNodeGauge(nodeInfo, "process_mem_total_virtual_bytes", ps.getMem().getTotalVirtual().getBytes());

            catalog.setNodeGauge(nodeInfo, "process_file_descriptors_open_number", ps.getOpenFileDescriptors());
            catalog.setNodeGauge(nodeInfo, "process_file_descriptors_max_number", ps.getMaxFileDescriptors());
        }
    }

    private void registerJVMMetrics() {
        catalog.registerNodeGauge("jvm_uptime_seconds", "JVM uptime");
        catalog.registerNodeGauge("jvm_mem_heap_max_bytes", "Maximum used memory in heap");
        catalog.registerNodeGauge("jvm_mem_heap_used_bytes", "Memory used in heap");
        catalog.registerNodeGauge("jvm_mem_heap_used_percent", "Percentage of memory used in heap");
        catalog.registerNodeGauge("jvm_mem_nonheap_used_bytes", "Memory used apart from heap");
        catalog.registerNodeGauge("jvm_mem_heap_committed_bytes", "Committed bytes in heap");
        catalog.registerNodeGauge("jvm_mem_nonheap_committed_bytes", "Committed bytes apart from heap");

        catalog.registerNodeGauge("jvm_mem_pool_max_bytes", "Maximum usage of memory pool", "pool");
        catalog.registerNodeGauge("jvm_mem_pool_peak_max_bytes", "Maximum usage peak of memory pool", "pool");
        catalog.registerNodeGauge("jvm_mem_pool_used_bytes", "Used memory in memory pool", "pool");
        catalog.registerNodeGauge("jvm_mem_pool_peak_used_bytes", "Used memory peak in memory pool", "pool");

        catalog.registerNodeGauge("jvm_threads_number", "Number of threads");
        catalog.registerNodeGauge("jvm_threads_peak_number", "Peak number of threads");

        catalog.registerNodeGauge("jvm_gc_collection_count", "Count of GC collections", "gc");
        catalog.registerNodeGauge("jvm_gc_collection_time_seconds", "Time spent for GC collections", "gc");

        catalog.registerNodeGauge("jvm_bufferpool_number", "Number of buffer pools", "bufferpool");
        catalog.registerNodeGauge("jvm_bufferpool_total_capacity_bytes", "Total capacity provided by buffer pools",
                "bufferpool");
        catalog.registerNodeGauge("jvm_bufferpool_used_bytes", "Used memory in buffer pools", "bufferpool");

        catalog.registerNodeGauge("jvm_classes_loaded_number", "Count of loaded classes");
        catalog.registerNodeGauge("jvm_classes_total_loaded_number", "Total count of loaded classes");
        catalog.registerNodeGauge("jvm_classes_unloaded_number", "Count of unloaded classes");
    }

    private void updateJVMMetrics(Tuple<String, String> nodeInfo, JvmStats jvm) {
        if (jvm != null) {
            catalog.setNodeGauge(nodeInfo, "jvm_uptime_seconds", jvm.getUptime().getSeconds());

            catalog.setNodeGauge(nodeInfo, "jvm_mem_heap_max_bytes", jvm.getMem().getHeapMax().getBytes());
            catalog.setNodeGauge(nodeInfo, "jvm_mem_heap_used_bytes", jvm.getMem().getHeapUsed().getBytes());
            catalog.setNodeGauge(nodeInfo, "jvm_mem_heap_used_percent", jvm.getMem().getHeapUsedPercent());
            catalog.setNodeGauge(nodeInfo, "jvm_mem_nonheap_used_bytes", jvm.getMem().getNonHeapUsed().getBytes());
            catalog.setNodeGauge(nodeInfo, "jvm_mem_heap_committed_bytes", jvm.getMem().getHeapCommitted().getBytes());
            catalog.setNodeGauge(nodeInfo, "jvm_mem_nonheap_committed_bytes", jvm.getMem().getNonHeapCommitted().getBytes());

            for (JvmStats.MemoryPool mp : jvm.getMem()) {
                String name = mp.getName();
                catalog.setNodeGauge(nodeInfo, "jvm_mem_pool_max_bytes", mp.getMax().getBytes(), name);
                catalog.setNodeGauge(nodeInfo, "jvm_mem_pool_peak_max_bytes", mp.getPeakMax().getBytes(), name);
                catalog.setNodeGauge(nodeInfo, "jvm_mem_pool_used_bytes", mp.getUsed().getBytes(), name);
                catalog.setNodeGauge(nodeInfo, "jvm_mem_pool_peak_used_bytes", mp.getPeakUsed().getBytes(), name);
            }

            catalog.setNodeGauge(nodeInfo, "jvm_threads_number", jvm.getThreads().getCount());
            catalog.setNodeGauge(nodeInfo, "jvm_threads_peak_number", jvm.getThreads().getPeakCount());

            for (JvmStats.GarbageCollector gc : jvm.getGc().getCollectors()) {
                String name = gc.getName();
                catalog.setNodeGauge(nodeInfo, "jvm_gc_collection_count", gc.getCollectionCount(), name);
                catalog.setNodeGauge(nodeInfo, "jvm_gc_collection_time_seconds", gc.getCollectionTime().getMillis() / 1000.0, name);
            }

            for (JvmStats.BufferPool bp : jvm.getBufferPools()) {
                String name = bp.getName();
                catalog.setNodeGauge(nodeInfo, "jvm_bufferpool_number", bp.getCount(), name);
                catalog.setNodeGauge(nodeInfo, "jvm_bufferpool_total_capacity_bytes", bp.getTotalCapacity().getBytes(), name);
                catalog.setNodeGauge(nodeInfo, "jvm_bufferpool_used_bytes", bp.getUsed().getBytes(), name);
            }
            if (jvm.getClasses() != null) {
                catalog.setNodeGauge(nodeInfo, "jvm_classes_loaded_number", jvm.getClasses().getLoadedClassCount());
                catalog.setNodeGauge(nodeInfo, "jvm_classes_total_loaded_number", jvm.getClasses().getTotalLoadedClassCount());
                catalog.setNodeGauge(nodeInfo, "jvm_classes_unloaded_number", jvm.getClasses().getUnloadedClassCount());
            }
        }
    }

    private void registerOsMetrics() {
        catalog.registerNodeGauge("os_cpu_percent", "CPU usage in percent");

        catalog.registerNodeGauge("os_load_average_one_minute", "CPU load");
        catalog.registerNodeGauge("os_load_average_five_minutes", "CPU load");
        catalog.registerNodeGauge("os_load_average_fifteen_minutes", "CPU load");

        catalog.registerNodeGauge("os_mem_free_bytes", "Memory free");
        catalog.registerNodeGauge("os_mem_free_percent", "Memory free in percent");
        catalog.registerNodeGauge("os_mem_used_bytes", "Memory used");
        catalog.registerNodeGauge("os_mem_used_percent", "Memory used in percent");
        catalog.registerNodeGauge("os_mem_total_bytes", "Total memory size");

        catalog.registerNodeGauge("os_swap_free_bytes", "Swap free");
        catalog.registerNodeGauge("os_swap_used_bytes", "Swap used");
        catalog.registerNodeGauge("os_swap_total_bytes", "Total swap size");
    }

    private void updateOsMetrics(Tuple<String, String> nodeInfo, OsStats os) {
        if (os != null) {
            if (os.getCpu() != null) {
                catalog.setNodeGauge(nodeInfo, "os_cpu_percent", os.getCpu().getPercent());
                double[] loadAverage = os.getCpu().getLoadAverage();
                if (loadAverage != null && loadAverage.length == 3) {
                    catalog.setNodeGauge(nodeInfo, "os_load_average_one_minute", os.getCpu().getLoadAverage()[0]);
                    catalog.setNodeGauge(nodeInfo, "os_load_average_five_minutes", os.getCpu().getLoadAverage()[1]);
                    catalog.setNodeGauge(nodeInfo, "os_load_average_fifteen_minutes", os.getCpu().getLoadAverage()[2]);
                }
            }

            if (os.getMem() != null) {
                catalog.setNodeGauge(nodeInfo, "os_mem_free_bytes", os.getMem().getFree().getBytes());
                catalog.setNodeGauge(nodeInfo, "os_mem_free_percent", os.getMem().getFreePercent());
                catalog.setNodeGauge(nodeInfo, "os_mem_used_bytes", os.getMem().getUsed().getBytes());
                catalog.setNodeGauge(nodeInfo, "os_mem_used_percent", os.getMem().getUsedPercent());
                catalog.setNodeGauge(nodeInfo, "os_mem_total_bytes", os.getMem().getTotal().getBytes());
            }

            if (os.getSwap() != null) {
                catalog.setNodeGauge(nodeInfo, "os_swap_free_bytes", os.getSwap().getFree().getBytes());
                catalog.setNodeGauge(nodeInfo, "os_swap_used_bytes", os.getSwap().getUsed().getBytes());
                catalog.setNodeGauge(nodeInfo, "os_swap_total_bytes", os.getSwap().getTotal().getBytes());
            }
        }
    }

    private void registerFsMetrics() {
        catalog.registerNodeGauge("fs_total_total_bytes", "Total disk space for all mount points");
        catalog.registerNodeGauge("fs_total_available_bytes", "Available disk space for all mount points");
        catalog.registerNodeGauge("fs_total_free_bytes", "Free disk space for all mountpoints");

        catalog.registerNodeGauge("fs_path_total_bytes", "Total disk space", "path", "mount", "type");
        catalog.registerNodeGauge("fs_path_available_bytes", "Available disk space", "path", "mount", "type");
        catalog.registerNodeGauge("fs_path_free_bytes", "Free disk space", "path", "mount", "type");

        catalog.registerNodeGauge("fs_io_total_operations", "Total IO operations");
        catalog.registerNodeGauge("fs_io_total_read_operations", "Total IO read operations");
        catalog.registerNodeGauge("fs_io_total_write_operations", "Total IO write operations");
        catalog.registerNodeGauge("fs_io_total_read_bytes", "Total IO read bytes");
        catalog.registerNodeGauge("fs_io_total_write_bytes", "Total IO write bytes");
    }

    private void updateFsMetrics(Tuple<String, String> nodeInfo, FsInfo fs) {
        if (fs != null) {
            catalog.setNodeGauge(nodeInfo, "fs_total_total_bytes", fs.getTotal().getTotal().getBytes());
            catalog.setNodeGauge(nodeInfo, "fs_total_available_bytes", fs.getTotal().getAvailable().getBytes());
            catalog.setNodeGauge(nodeInfo, "fs_total_free_bytes", fs.getTotal().getFree().getBytes());

            for (FsInfo.Path fspath : fs) {
                String path = fspath.getPath();
                String mount = fspath.getMount();
                String type = fspath.getType();
                catalog.setNodeGauge(nodeInfo, "fs_path_total_bytes", fspath.getTotal().getBytes(), path, mount, type);
                catalog.setNodeGauge(nodeInfo, "fs_path_available_bytes", fspath.getAvailable().getBytes(), path, mount, type);
                catalog.setNodeGauge(nodeInfo, "fs_path_free_bytes", fspath.getFree().getBytes(), path, mount, type);
            }

            FsInfo.IoStats ioStats = fs.getIoStats();
            if (ioStats != null) {
                catalog.setNodeGauge(nodeInfo, "fs_io_total_operations", fs.getIoStats().getTotalOperations());
                catalog.setNodeGauge(nodeInfo, "fs_io_total_read_operations", fs.getIoStats().getTotalReadOperations());
                catalog.setNodeGauge(nodeInfo, "fs_io_total_write_operations", fs.getIoStats().getTotalWriteOperations());
                catalog.setNodeGauge(nodeInfo, "fs_io_total_read_bytes", fs.getIoStats().getTotalReadKilobytes() * 1024);
                catalog.setNodeGauge(nodeInfo, "fs_io_total_write_bytes", fs.getIoStats().getTotalWriteKilobytes() * 1024);
            }
        }
    }

    private void registerSearchBackpressureMetrics() {
        catalog.registerNodeGauge("search_backpressure_mode_bool", "Search backpressure mode", "mode");
        catalog.registerNodeGauge("search_backpressure_completion_count", "Search backpressure task completions", "task");
        catalog.registerNodeGauge("search_backpressure_cancellation_count", "Search backpressure cancellations", "task");
        catalog.registerNodeGauge("search_backpressure_cancellation_limit_reached_count",
                "Search backpressure cancellation limit reached count", "task");
        catalog.registerNodeGauge("search_backpressure_resource_tracker_cancellation_count",
                "Search backpressure resource tracker cancellations", "task", "tracker");
        catalog.registerNodeGauge("search_backpressure_resource_tracker_current_max_millis",
                "Search backpressure resource tracker current max time in milliseconds", "task", "tracker");
        catalog.registerNodeGauge("search_backpressure_resource_tracker_current_avg_millis",
                "Search backpressure resource tracker current average time in milliseconds", "task", "tracker");
        catalog.registerNodeGauge("search_backpressure_resource_tracker_current_max_bytes",
                "Search backpressure resource tracker current max bytes", "task", "tracker");
        catalog.registerNodeGauge("search_backpressure_resource_tracker_current_avg_bytes",
                "Search backpressure resource tracker current average bytes", "task", "tracker");
        catalog.registerNodeGauge("search_backpressure_resource_tracker_rolling_avg_bytes",
                "Search backpressure resource tracker rolling average bytes", "task", "tracker");
    }

    private void updateSearchBackpressureMetrics(Tuple<String, String> nodeInfo, @Nullable SearchBackpressureStats stats) {
        if (stats == null) {
            return;
        }

        // SearchBackpressureStats has no getters; use its Nodes Stats API representation.
        Map<?, ?> searchBackpressure;
        try {
            BytesReference content = org.opensearch.core.xcontent.XContentHelper.toXContent(
                    stats, MediaTypeRegistry.JSON, ToXContent.EMPTY_PARAMS, false);
            searchBackpressure = asMap(XContentHelper.convertToMap(content, false, MediaTypeRegistry.JSON)
                    .v2().get("search_backpressure"));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to serialize search backpressure stats for node " + nodeInfo.v2(), e);
        }
        if (searchBackpressure == null) {
            return;
        }

        for (SearchBackpressureMode mode : SearchBackpressureMode.values()) {
            catalog.setNodeGauge(nodeInfo, "search_backpressure_mode_bool",
                    mode.getName().equals(searchBackpressure.get("mode")) ? 1 : 0, mode.getName());
        }
        updateSearchBackpressureTaskMetrics(nodeInfo, "search_task", asMap(searchBackpressure.get("search_task")));
        updateSearchBackpressureTaskMetrics(nodeInfo, "search_shard_task", asMap(searchBackpressure.get("search_shard_task")));
    }

    private void updateSearchBackpressureTaskMetrics(
            Tuple<String, String> nodeInfo, String taskType, @Nullable Map<?, ?> taskStats) {
        if (taskStats == null) {
            return;
        }

        setNodeGaugeIfNumber(nodeInfo, "search_backpressure_completion_count", taskStats.get("completion_count"), taskType);
        Map<?, ?> cancellationStats = asMap(taskStats.get("cancellation_stats"));
        if (cancellationStats != null) {
            setNodeGaugeIfNumber(nodeInfo, "search_backpressure_cancellation_count",
                    cancellationStats.get("cancellation_count"), taskType);
            setNodeGaugeIfNumber(nodeInfo, "search_backpressure_cancellation_limit_reached_count",
                    cancellationStats.get("cancellation_limit_reached_count"), taskType);
        }

        // Labels come only from OpenSearch's fixed task types and resource tracker names.
        Map<?, ?> resourceTrackerStats = asMap(taskStats.get("resource_tracker_stats"));
        if (resourceTrackerStats != null) {
            for (Map.Entry<?, ?> entry : resourceTrackerStats.entrySet()) {
                if (entry.getKey() instanceof String trackerName) {
                    updateSearchBackpressureResourceTrackerMetrics(nodeInfo, taskType, trackerName, asMap(entry.getValue()));
                }
            }
        }
    }

    private void updateSearchBackpressureResourceTrackerMetrics(
            Tuple<String, String> nodeInfo, String taskType, String trackerName, @Nullable Map<?, ?> trackerStats) {
        if (trackerStats == null) {
            return;
        }

        setNodeGaugeIfNumber(nodeInfo, "search_backpressure_resource_tracker_cancellation_count",
                trackerStats.get("cancellation_count"), taskType, trackerName);
        setNodeGaugeIfNumber(nodeInfo, "search_backpressure_resource_tracker_current_max_millis",
                trackerStats.get("current_max_millis"), taskType, trackerName);
        setNodeGaugeIfNumber(nodeInfo, "search_backpressure_resource_tracker_current_avg_millis",
                trackerStats.get("current_avg_millis"), taskType, trackerName);
        setNodeGaugeIfNumber(nodeInfo, "search_backpressure_resource_tracker_current_max_bytes",
                trackerStats.get("current_max_bytes"), taskType, trackerName);
        setNodeGaugeIfNumber(nodeInfo, "search_backpressure_resource_tracker_current_avg_bytes",
                trackerStats.get("current_avg_bytes"), taskType, trackerName);
        setNodeGaugeIfNumber(nodeInfo, "search_backpressure_resource_tracker_rolling_avg_bytes",
                trackerStats.get("rolling_avg_bytes"), taskType, trackerName);
    }

    @Nullable
    private Map<?, ?> asMap(Object value) {
        return value instanceof Map<?, ?> map ? map : null;
    }

    private void setNodeGaugeIfNumber(Tuple<String, String> nodeInfo, String metric, Object value, String... labelValues) {
        if (value instanceof Number number) {
            catalog.setNodeGauge(nodeInfo, metric, number.doubleValue(), labelValues);
        }
    }

    private void registerVersionMetrics() {
        catalog.registerNodeGauge("version_info",
                "Constant 1, labelled with the version and build of the node that served the scrape (as returned by GET /)",
                "version", "distribution", "build_type", "build_hash", "build_date", "lucene_version");
    }

    /**
     * Update the version metric of the originating node, which is the node that served the scrape. The labels carry
     * the same values as the {@code GET /} API of that node.
     *
     * @param originNodeName Originating node name.
     * @param originNodeId   Originating node ID.
     * @param version        Version of the originating node.
     * @param build          Build of the originating node.
     */
    public void updateVersionMetrics(String originNodeName, String originNodeId,
                                     @Nullable Version version, @Nullable Build build) {
        if (version == null || build == null) {
            return;
        }
        catalog.setNodeGauge(new Tuple<>(originNodeName, originNodeId), "version_info", 1,
                build.getQualifiedVersion(), build.getDistribution(), build.type().displayName(),
                build.hash(), build.date(), version.luceneVersion.toString());
    }

    private void registerExporterBuildMetrics() {
        catalog.registerNodeGauge("exporter_build_info",
                "Constant 1, labelled with the version and git revision of the exporter plugin and the Java runtime version "
                        + "of the node that served the scrape",
                "version", "revision", "java_version");
    }

    /**
     * Update the exporter build metric of the originating node, which is the node that served the scrape.
     *
     * @param originNodeName Originating node name.
     * @param originNodeId   Originating node ID.
     * @param buildInfo      Build information of the exporter plugin.
     */
    public void updateExporterBuildMetrics(String originNodeName, String originNodeId, ExporterBuildInfo buildInfo) {
        catalog.setNodeGauge(new Tuple<>(originNodeName, originNodeId), "exporter_build_info", 1,
                buildInfo.getVersion(), buildInfo.getRevision(), Runtime.version().toString());
    }

    @SuppressWarnings("checkstyle:LineLength")
    private void registerESSettings() {
        catalog.registerClusterGauge("cluster_routing_allocation_disk_threshold_enabled", "Disk allocation decider is enabled");
        //
        catalog.registerClusterGauge("cluster_routing_allocation_disk_watermark_low_bytes", "Low watermark for disk usage in bytes");
        catalog.registerClusterGauge("cluster_routing_allocation_disk_watermark_high_bytes", "High watermark for disk usage in bytes");
        catalog.registerClusterGauge("cluster_routing_allocation_disk_watermark_flood_stage_bytes", "Flood stage for disk usage in bytes");
        //
        catalog.registerClusterGauge("cluster_routing_allocation_disk_watermark_low_pct", "Low watermark for disk usage in pct");
        catalog.registerClusterGauge("cluster_routing_allocation_disk_watermark_high_pct", "High watermark for disk usage in pct");
        catalog.registerClusterGauge("cluster_routing_allocation_disk_watermark_flood_stage_pct", "Flood stage watermark for disk usage in pct");
        //
        catalog.registerClusterGauge("cluster_routing_allocation_enabled",
                "Cluster shard routing allocation mode (0=all, 1=primaries, 2=new_primaries, 3=none)");
        catalog.registerClusterGauge("cluster_max_shards_per_node", "Maximum number of primary and replica shards allowed per node");
    }

    private void registerClusterAnalysisMetrics() {
        catalog.registerClusterGauge("cluster_analysis_usage_number",
                "Number of times an analysis component is used by the indices of the cluster", "kind", "name");
        catalog.registerClusterGauge("cluster_analysis_indices_number",
                "Number of indices that use an analysis component", "kind", "name");
    }

    /**
     * Exposes the "indices.analysis" statistics of the cluster stats API. The names are the types of the analysis components
     * and the names of the built-in ones, not the names that users give their own components.
     */
    private void updateClusterAnalysisMetrics(@Nullable AnalysisStats stats) {
        if (stats != null) {
            setAnalysisGauges("char_filter_type", stats.getUsedCharFilterTypes());
            setAnalysisGauges("tokenizer_type", stats.getUsedTokenizerTypes());
            setAnalysisGauges("filter_type", stats.getUsedTokenFilterTypes());
            setAnalysisGauges("analyzer_type", stats.getUsedAnalyzerTypes());
            setAnalysisGauges("built_in_char_filter", stats.getUsedBuiltInCharFilters());
            setAnalysisGauges("built_in_tokenizer", stats.getUsedBuiltInTokenizers());
            setAnalysisGauges("built_in_filter", stats.getUsedBuiltInTokenFilters());
            setAnalysisGauges("built_in_analyzer", stats.getUsedBuiltInAnalyzers());
        }
    }

    private void setAnalysisGauges(String kind, Set<IndexFeatureStats> components) {
        for (IndexFeatureStats component : components) {
            catalog.setClusterGauge("cluster_analysis_usage_number", component.getCount(), kind, component.getName());
            catalog.setClusterGauge("cluster_analysis_indices_number", component.getIndexCount(), kind, component.getName());
        }
    }

    private void registerClusterManagerThrottlingMetrics() {
        catalog.registerNodeGauge("cluster_manager_throttling_total_throttled_tasks_count",
                "Total number of cluster manager tasks throttled on this node since it started");
        catalog.registerNodeGauge("cluster_manager_throttling_throttled_tasks_per_task_type_count",
                "Number of cluster manager tasks throttled on this node since it started, per task type", "task_type");
    }

    private void updateClusterManagerThrottlingMetrics(Tuple<String, String> nodeInfo,
                                                       @Nullable ClusterManagerThrottlingStats stats) {
        if (stats == null) {
            return;
        }

        // The per task type counts cannot be enumerated through the getters of ClusterManagerThrottlingStats,
        // so (like the search backpressure stats) use its Nodes Stats API representation.
        Map<?, ?> throttling;
        try {
            BytesReference content = org.opensearch.core.xcontent.XContentHelper.toXContent(
                    stats, MediaTypeRegistry.JSON, ToXContent.EMPTY_PARAMS, false);
            throttling = asMap(XContentHelper.convertToMap(content, false, MediaTypeRegistry.JSON)
                    .v2().get("cluster_manager_throttling"));
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Failed to serialize cluster manager throttling stats for node " + nodeInfo.v2(), e);
        }
        Map<?, ?> throttlingStats = throttling == null ? null : asMap(throttling.get("stats"));
        if (throttlingStats == null) {
            return;
        }

        setNodeGaugeIfNumber(nodeInfo, "cluster_manager_throttling_total_throttled_tasks_count",
                throttlingStats.get("total_throttled_tasks"));

        // The task types are the fixed names of the cluster manager tasks that OpenSearch can throttle,
        // so the number of label values is bounded. A task type shows up only after it has been throttled.
        Map<?, ?> perTaskType = asMap(throttlingStats.get("throttled_tasks_per_task_type"));
        if (perTaskType != null) {
            for (Map.Entry<?, ?> entry : perTaskType.entrySet()) {
                if (entry.getKey() instanceof String taskType) {
                    setNodeGaugeIfNumber(nodeInfo, "cluster_manager_throttling_throttled_tasks_per_task_type_count",
                            entry.getValue(), taskType);
                }
            }
        }
    }

    @SuppressWarnings({"checkstyle:LineLength", "checkstyle:LeftCurly"})
    private void updateESSettings(@Nullable ClusterStatsData stats) {
        if (stats != null) {
            catalog.setClusterGauge("cluster_routing_allocation_disk_threshold_enabled", Boolean.TRUE.equals(stats.getThresholdEnabled()) ? 1 : 0);
            // According to Elasticsearch documentation the following settings must be set either in pct or bytes size.
            // Mixing is not allowed. We rely on Elasticsearch to do all necessary checks and we simply
            // output all those metrics that are not null. If this will lead to mixed metric then we do not
            // consider it our fault.
            if (stats.getDiskLowInBytes() != null) { catalog.setClusterGauge("cluster_routing_allocation_disk_watermark_low_bytes", stats.getDiskLowInBytes()); }
            if (stats.getDiskHighInBytes() != null) { catalog.setClusterGauge("cluster_routing_allocation_disk_watermark_high_bytes", stats.getDiskHighInBytes()); }
            if (stats.getFloodStageInBytes() != null) { catalog.setClusterGauge("cluster_routing_allocation_disk_watermark_flood_stage_bytes", stats.getFloodStageInBytes()); }
            //
            if (stats.getDiskLowInPct() != null) { catalog.setClusterGauge("cluster_routing_allocation_disk_watermark_low_pct", stats.getDiskLowInPct()); }
            if (stats.getDiskHighInPct() != null) { catalog.setClusterGauge("cluster_routing_allocation_disk_watermark_high_pct", stats.getDiskHighInPct()); }
            if (stats.getFloodStageInPct() != null) { catalog.setClusterGauge("cluster_routing_allocation_disk_watermark_flood_stage_pct", stats.getFloodStageInPct()); }
            // Default to 0 (all) when unset, matching OpenSearch's default and the ES exporter output.
            Integer shardAllocation = stats.getShardAllocation();
            catalog.setClusterGauge("cluster_routing_allocation_enabled", shardAllocation != null ? shardAllocation : 0);
            //
            if (stats.getMaxShardsPerNode() != null) { catalog.setClusterGauge("cluster_max_shards_per_node", stats.getMaxShardsPerNode()); }
        }
    }

    /**
     * Update all collected metrics from relevant response data.
     *
     * Metrics gathering requests were originated on one particular node called "originating" node.
     *
     * @param originNodeName            Originating node name.
     * @param originNodeId              Originating node ID.
     * @param clusterHealthResponse     ClusterHealthResponse
     * @param nodeStats                 NodeStats filtered using nodes filter
     * @param indicesStats              IndicesStatsResponse
     * @param clusterStatsData          ClusterStatsData
     */
    public void updateMetrics(String originNodeName, String originNodeId,
                              @Nullable ClusterHealthResponse clusterHealthResponse,
                              NodeStats[] nodeStats,
                              @Nullable IndicesStatsResponse indicesStats,
                              @Nullable ClusterStatsData clusterStatsData) {
        updateMetrics(originNodeName, originNodeId, clusterHealthResponse, nodeStats, indicesStats, clusterStatsData, null);
    }

    /**
     * Call this method to update the values of all the metrics that we want to capture.
     * @param originNodeName name of the node that serves the metrics
     * @param originNodeId id of the node that serves the metrics
     * @param clusterHealthResponse cluster health
     * @param nodeStats statistics of the nodes
     * @param indicesStats statistics of the indices
     * @param clusterStatsData selected cluster settings
     * @param analysisStats analysis statistics of the cluster, null if they are not collected
     */
    public void updateMetrics(String originNodeName, String originNodeId,
                              @Nullable ClusterHealthResponse clusterHealthResponse,
                              NodeStats[] nodeStats,
                              @Nullable IndicesStatsResponse indicesStats,
                              @Nullable ClusterStatsData clusterStatsData,
                              @Nullable AnalysisStats analysisStats) {
        Summary.Timer timer = catalog.startSummaryTimer(
                new Tuple<>(originNodeName, originNodeId),
                "metrics_generate_time_seconds");

        if (isClusterHealth) {
            updateClusterMetrics(clusterHealthResponse);
        }
        for (NodeStats s : nodeStats) {
            // For each node we create specific context and pass it to all metrics
            String nodeName = s.getNode().getName();
            String nodeID = s.getNode().getId();
            Tuple<String, String> nodeInfo = new Tuple<>(nodeName, nodeID);

            updateNodeMetrics(nodeInfo, s);
            updateIndicesMetrics(nodeInfo, s.getIndices());
            updateTransportMetrics(nodeInfo, s.getTransport());
            updateHTTPMetrics(nodeInfo, s.getHttp());
            updateThreadPoolMetrics(nodeInfo, s.getThreadPool());
            updateIngestMetrics(nodeInfo, s.getIngestStats());
            updateCircuitBreakersMetrics(nodeInfo, s.getBreaker());
            updateScriptMetrics(nodeInfo, s.getScriptStats());
            updateProcessMetrics(nodeInfo, s.getProcess());
            updateJVMMetrics(nodeInfo, s.getJvm());
            updateOsMetrics(nodeInfo, s.getOs());
            updateFsMetrics(nodeInfo, s.getFs());
            updateSearchBackpressureMetrics(nodeInfo, s.getSearchBackpressureStats());
            updateClusterManagerThrottlingMetrics(nodeInfo, s.getClusterManagerThrottlingStats());
        }
        if (isPrometheusIndices) {
            updatePerIndexMetrics(clusterHealthResponse, indicesStats);
            if (isPrometheusShards) {
                updatePerShardMetrics(indicesStats);
            }
        }
        if (isPrometheusClusterSettings) {
            updateESSettings(clusterStatsData);
        }
        updateClusterAnalysisMetrics(analysisStats);

        timer.observeDuration();
    }

    /**
     * Get the metric catalog.
     * @return The catalog
     */
    public PrometheusMetricsCatalog getCatalog() {
        return catalog;
    }

    /**
     * Returns all collected metrics as a UTF-8 plain-text string in Prometheus exposition format.
     *
     * @see PrometheusMetricsCatalog#toTextFormat()
     * @return A text representation of the catalog
     * @throws IOException If creating the text representation goes wrong
     */
    public String getTextContent() throws IOException {
        return this.catalog.toTextFormat();
    }
}
