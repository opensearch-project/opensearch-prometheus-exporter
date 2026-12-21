/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.prometheus.benchmark;

import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CompareResultsTests {

    @Test
    public void testSeparatedRoundsAreAChange() {
        assertEquals("**lower**", CompareResults.verdict(List.of(10.0, 11.0, 12.0), List.of(7.0, 8.0, 9.0), false));
        assertEquals("**higher**", CompareResults.verdict(List.of(7.0, 8.0, 9.0), List.of(10.0, 11.0, 12.0), false));
    }

    @Test
    public void testOverlappingRoundsAreNoise() {
        assertEquals("no clear change", CompareResults.verdict(List.of(10.0, 11.0, 12.0), List.of(8.0, 9.0, 10.5), false));
    }

    @Test
    public void testTinyDifferenceIsNoChange() {
        assertEquals("no clear change",
                CompareResults.verdict(List.of(100.0, 100.0, 100.0), List.of(100.5, 100.5, 100.5), false));
    }

    @Test
    public void testTooFewRounds() {
        assertEquals("too few rounds", CompareResults.verdict(List.of(10.0, 11.0), List.of(1.0, 2.0), false));
        assertEquals("**lower**", CompareResults.verdict(List.of(10.0), List.of(5.0), true));
    }

    @Test
    public void testReport() {
        String report = CompareResults.report(
                Map.of("SMALL | full | time, ms", List.of(10.0, 11.0, 12.0)),
                Map.of("SMALL | full | time, ms", List.of(5.0, 5.5, 6.0)));
        assertTrue(report, report.contains("| SMALL | full | time, ms | 11.00 | 5.50 | -50.0% | 18.2% | **lower** |"));
    }
}
