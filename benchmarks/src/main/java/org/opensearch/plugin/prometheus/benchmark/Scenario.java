/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus.benchmark;

/**
 * The named situations in which a scrape is measured. Cluster level benchmarks should use the same names and sizes.
 */
public enum Scenario {
    SMALL(100, 1, true, false),
    MEDIUM(1_000, 1, true, false),
    LARGE(5_000, 1, true, false),
    /** prometheus.indices: false */
    NO_INDICES(1_000, 1, false, false),
    /** prometheus.shards: true */
    SHARDS(1_000, 1, true, true),
    /** prometheus.nodes.filter: _all */
    ALL_NODES(100, 3, true, false);

    final int indices;
    final int nodes;
    final boolean indexMetrics;
    final boolean shardMetrics;

    Scenario(int indices, int nodes, boolean indexMetrics, boolean shardMetrics) {
        this.indices = indices;
        this.nodes = nodes;
        this.indexMetrics = indexMetrics;
        this.shardMetrics = shardMetrics;
    }
}
