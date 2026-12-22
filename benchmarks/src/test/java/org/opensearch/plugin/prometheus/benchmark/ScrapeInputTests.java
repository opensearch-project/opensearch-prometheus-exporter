/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus.benchmark;

import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Checks that the generated statistics reach the response, otherwise the benchmarks would measure too little. */
public class ScrapeInputTests {

    @Test
    public void testIndexMetrics() throws IOException {
        String text = ResponseSize.response(Scenario.SMALL);
        // 8 series per index, and 81 for each of the contexts "total" and "primaries"
        assertEquals(Scenario.SMALL.indices * 170L, count(text, "opensearch_index_"));
        assertTrue(text.contains("opensearch_cluster_status{"));
        assertTrue(text.contains("opensearch_jvm_mem_heap_used_bytes{"));
        assertTrue(text.contains("opensearch_action_requests_total{"));
    }

    @Test
    public void testOptionalMetrics() throws IOException {
        assertEquals(0, count(ResponseSize.response(Scenario.NO_INDICES), "opensearch_index_"));
        // 3 metrics for each of the 2 copies of a shard
        assertEquals(Scenario.SHARDS.indices * 6L, count(ResponseSize.response(Scenario.SHARDS), "opensearch_index_shard_"));
        assertEquals(3, count(ResponseSize.response(Scenario.ALL_NODES), "opensearch_jvm_mem_heap_used_bytes{"));
    }

    @Test
    public void testResponseIsNotReused() {
        ScrapeInput input = new ScrapeInput(Scenario.SMALL);
        assertFalse(input.newResponse().getIndicesStats() == input.newResponse().getIndicesStats());
    }

    private static long count(String text, String prefix) {
        // "index_shards_number" is a metric of the index, "index_shard_" are the metrics of the shards
        return text.lines().filter(line -> line.startsWith(prefix)).count();
    }
}
