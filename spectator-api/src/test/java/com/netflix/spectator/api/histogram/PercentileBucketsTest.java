/*
 * Copyright 2014-2025 Netflix, Inc.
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
 */
package com.netflix.spectator.api.histogram;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Random;

public class PercentileBucketsTest {

  @Test
  public void indexOf() {
    Assertions.assertEquals(0, PercentileBuckets.indexOf(-1));
    Assertions.assertEquals(0, PercentileBuckets.indexOf(0));
    Assertions.assertEquals(1, PercentileBuckets.indexOf(1));
    Assertions.assertEquals(2, PercentileBuckets.indexOf(2));
    Assertions.assertEquals(3, PercentileBuckets.indexOf(3));
    Assertions.assertEquals(4, PercentileBuckets.indexOf(4));

    Assertions.assertEquals(25, PercentileBuckets.indexOf(87));

    Assertions.assertEquals(PercentileBuckets.length() - 1, PercentileBuckets.indexOf(Long.MAX_VALUE));
  }

  @Test
  public void bucketBoundaries() {
    long lower = 0;
    for (long upper : PercentileBuckets.asArray()) {
      Assertions.assertEquals(upper, PercentileBuckets.bucket(lower));
      Assertions.assertEquals(upper, PercentileBuckets.bucket(upper - 1));
      lower = upper;
    }
  }

  @Test
  public void indexOfSanityCheck() {
    Random r = new Random(42);
    for (int i = 0; i < 10000; ++i) {
      long v = r.nextLong();
      if (v < 0) {
        Assertions.assertEquals(0, PercentileBuckets.indexOf(v));
      } else {
        long b = PercentileBuckets.get(PercentileBuckets.indexOf(v));
        Assertions.assertTrue(v <= b, String.format("%d > %d", v, b));
      }
    }
  }

  @Test
  public void bucketSanityCheck() {
    Random r = new Random(42);
    for (int i = 0; i < 10000; ++i) {
      long v = r.nextLong();
      if (v < 0) {
        Assertions.assertEquals(1, PercentileBuckets.bucket(v));
      } else {
        long b = PercentileBuckets.bucket(v);
        Assertions.assertTrue(v <= b, String.format("%d > %d", v, b));
      }
    }
  }

  @Test
  public void asArray() {
    long[] values = PercentileBuckets.asArray();
    Assertions.assertEquals(PercentileBuckets.length(), values.length);
    for (int i = 0; i < values.length; ++i) {
      Assertions.assertEquals(PercentileBuckets.get(i), values[i]);
    }
  }

  @Test
  public void asArrayIsCopy() {
    long[] values = PercentileBuckets.asArray();
    values[0] = 42;
    Assertions.assertEquals(1, PercentileBuckets.get(0));
  }

  @Test
  public void map() {
    String[] values = PercentileBuckets.map(String.class, v -> String.format("%016X", v));
    Assertions.assertEquals(PercentileBuckets.length(), values.length);
    for (int i = 0; i < values.length; ++i) {
      Assertions.assertEquals(PercentileBuckets.get(i), Long.parseLong(values[i], 16));
    }
  }

  @Test
  public void percentiles() {
    long[] counts = new long[PercentileBuckets.length()];
    for (int i = 0; i < 100_000; ++i) {
      ++counts[PercentileBuckets.indexOf(i)];
    }

    double[] pcts = new double[] {0.0, 25.0, 50.0, 75.0, 90.0, 95.0, 98.0, 99.0, 99.5, 100.0};
    double[] results = new double[pcts.length];

    PercentileBuckets.percentiles(counts, pcts, results);

    double[] expected = new double[] {0.0, 25e3, 50e3, 75e3, 90e3, 95e3, 98e3, 99e3, 99.5e3, 100e3};
    double threshold = 0.1 * 100_000; // quick check, should be within 10% of total
    Assertions.assertArrayEquals(expected, results, threshold);

    // Further check each value is within 10% of actual percentile
    for (int i = 0 ; i < results.length; ++i) {
      threshold = 0.1 * expected[i] + 1e-12;
      Assertions.assertEquals(expected[i], results[i], threshold);
    }
  }

  @Test
  public void percentile() {
    long[] counts = new long[PercentileBuckets.length()];
    for (int i = 0; i < 100_000; ++i) {
      ++counts[PercentileBuckets.indexOf(i)];
    }

    double[] pcts = new double[] {0.0, 25.0, 50.0, 75.0, 90.0, 95.0, 98.0, 99.0, 99.5, 100.0};
    for (double pct : pcts) {
      double expected = pct * 1e3;
      double threshold = 0.1 * expected + 1e-12;
      Assertions.assertEquals(expected, PercentileBuckets.percentile(counts, pct), threshold);
    }
  }

  @Test
  public void percentilesDouble() {
    double[] counts = new double[PercentileBuckets.length()];
    for (int i = 0; i < 100_000; ++i) {
      // simulate it as a rate per minute
      counts[PercentileBuckets.indexOf(i)] += 1.0 / 60.0;
    }

    double[] pcts = new double[] {0.0, 25.0, 50.0, 75.0, 90.0, 95.0, 98.0, 99.0, 99.5, 100.0};
    double[] results = new double[pcts.length];

    PercentileBuckets.percentiles(counts, pcts, results);

    double[] expected = new double[] {0.0, 25e3, 50e3, 75e3, 90e3, 95e3, 98e3, 99e3, 99.5e3, 100e3};
    double threshold = 0.1 * 100_000; // quick check, should be within 10% of total
    Assertions.assertArrayEquals(expected, results, threshold);

    // Further check each value is within 10% of actual percentile
    for (int i = 0 ; i < results.length; ++i) {
      threshold = 0.1 * expected[i] + 1e-12;
      Assertions.assertEquals(expected[i], results[i], threshold);
    }
  }

  @Test
  public void percentileDouble() {
    double[] counts = new double[PercentileBuckets.length()];
    for (int i = 0; i < 100_000; ++i) {
      // simulate it as a rate per minute
      counts[PercentileBuckets.indexOf(i)] += 1.0 / 60.0;
    }

    double[] pcts = new double[] {0.0, 25.0, 50.0, 75.0, 90.0, 95.0, 98.0, 99.0, 99.5, 100.0};
    for (double pct : pcts) {
      double expected = pct * 1e3;
      double threshold = 0.1 * expected + 1e-12;
      Assertions.assertEquals(expected, PercentileBuckets.percentile(counts, pct), threshold);
    }
  }

  @Test
  public void p100WhenCumulativePercentageRoundsDown() {
    long[] counts = new long[PercentileBuckets.length()];
    counts[1] = 500_000_000_000_001L;
    Assertions.assertEquals(2.0, PercentileBuckets.percentile(counts, 100.0));
  }

  @Test
  public void p100WhenCumulativePercentageRoundsUpEarly() {
    long[] counts = new long[PercentileBuckets.length()];
    counts[1] = 1L << 53;
    counts[5] = 1;
    double[] pcts = {50.0, 100.0, 100.0};
    double[] results = new double[pcts.length];
    PercentileBuckets.percentiles(counts, pcts, results);
    Assertions.assertArrayEquals(new double[] {1.5, 6.0, 6.0}, results);

    // The last occupied bucket is still known even if the sum overflows.
    counts[1] = Long.MAX_VALUE;
    Assertions.assertEquals(6.0, PercentileBuckets.percentile(counts, 100.0));
  }

  @Test
  public void p100WhenLastWeightIsSmall() {
    double[] weights = new double[PercentileBuckets.length()];
    weights[1] = 1.0;
    weights[5] = 1e-18;
    Assertions.assertEquals(6.0, PercentileBuckets.percentile(weights, 100.0));
  }

  @Test
  public void p100WithNoSamples() {
    int n = PercentileBuckets.length();
    Assertions.assertTrue(Double.isNaN(PercentileBuckets.percentile(new long[n], 100.0)));
    Assertions.assertTrue(Double.isNaN(PercentileBuckets.percentile(new double[n], 100.0)));
  }

  @Test
  public void maxLongForP100() {
    double[] counts = new double[PercentileBuckets.length()];
    counts[128] = 0.03416666826233268;
    counts[129] = 0.031666668225079776;
    counts[130] = 0.008333333767950535;
    counts[131] = 0.005833333637565375;
    counts[132] = 0.013333334028720856;
    counts[133] = 0.015000000689178707;
    counts[134] = 0.005000000260770321;
    counts[135] = 0.006666667014360428;
    counts[136] = 0.0008333333767950535;
    counts[137] = 0.0025000001303851606;
    counts[138] = 0.0;
    counts[139] = 0.0008333333767950535;
    double v = PercentileBuckets.percentile(counts, 100.0) / 1e9;
    Assertions.assertTrue(v < 3.94);
    Assertions.assertTrue(v > 3.93);
  }
}
