/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus.benchmark;

import org.opensearch.common.SuppressForbidden;
import org.opensearch.plugin.prometheus.filter.PrometheusActionFilter;
import org.opensearch.plugin.prometheus.rest.PrometheusMetricsResponseBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Prints the size of the response of the given scenarios, one line each: scenario, number of series, bytes.
 */
public final class ResponseSize {
    private ResponseSize() {
    }

    @SuppressForbidden(reason = "command line tool")
    public static void main(String[] args) throws IOException {
        for (String name : args) {
            String text = response(Scenario.valueOf(name));
            System.out.printf("%s %d %d%n", name, series(text), text.getBytes(StandardCharsets.UTF_8).length);
        }
    }

    static String response(Scenario scenario) throws IOException {
        return new PrometheusMetricsResponseBuilder("opensearch_", new PrometheusActionFilter("opensearch_"))
                .build(new ScrapeInput(scenario).newResponse(), scenario.indexMetrics, scenario.shardMetrics, true).content().utf8ToString();
    }

    static long series(String text) {
        return text.lines().filter(line -> !line.isEmpty() && !line.startsWith("#")).count();
    }
}
