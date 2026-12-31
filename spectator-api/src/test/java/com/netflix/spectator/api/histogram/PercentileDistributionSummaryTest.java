/*
 * Copyright 2014-2019 Netflix, Inc.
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

import com.netflix.spectator.api.Clock;
import com.netflix.spectator.api.Counter;
import com.netflix.spectator.api.DefaultRegistry;
import com.netflix.spectator.api.DistributionSummary;
import com.netflix.spectator.api.Registry;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class PercentileDistributionSummaryTest {

  private Registry newRegistry() {
    return new DefaultRegistry(Clock.SYSTEM, k -> null);
  }

  private void checkPercentiles(PercentileDistributionSummary t, int start) {
    for (int i = 0; i < 100_000; ++i) {
      t.record(i);
    }
    for (int i = start; i <= 100; ++i) {
      double expected = i * 1000.0;
      double threshold = 0.15 * expected + 1e-12;
      Assertions.assertEquals(expected, t.percentile(i), threshold);
    }
  }

  @Test
  public void percentile() {
    Registry r = newRegistry();
    PercentileDistributionSummary t = PercentileDistributionSummary.get(r, r.createId("test"));
    checkPercentiles(t, 0);
  }

  @Test
  public void builder() {
    Registry r = newRegistry();
    PercentileDistributionSummary t = PercentileDistributionSummary.builder(r)
        .withName("test")
        .build();
    checkPercentiles(t, 0);
  }

  @Test
  public void builderWithThreshold() {
    Registry r = newRegistry();
    PercentileDistributionSummary t = PercentileDistributionSummary.builder(r)
        .withName("test")
        .withRange(25_000, 100_000)
        .build();
    checkPercentiles(t, 25);
  }

  private void checkValue(PercentileDistributionSummary t1, PercentileDistributionSummary t2, double expected) {
    Assertions.assertEquals(expected, t1.percentile(99.0), expected / 5.0);
    Assertions.assertEquals(expected, t2.percentile(99.0), expected / 5.0);
  }

  @Test
  public void builderWithDifferentThresholds() {
    Registry r = newRegistry();
    PercentileDistributionSummary t1 = PercentileDistributionSummary.builder(r)
        .withName("test")
        .withRange(10, 50)
        .build();
    PercentileDistributionSummary t2 = PercentileDistributionSummary.builder(r)
        .withName("test")
        .withRange(100, 200)
        .build();

    t1.record(5);
    checkValue(t1, t2, 10.0);

    t1.record(500);
    checkValue(t1, t2, 50.0);

    t2.record(5);
    checkValue(t1, t2, 100.0);

    t2.record(500);
    checkValue(t1, t2, 200.0);
  }

  private long bucketCount(Registry r, String name) {
    return r.counters()
        .filter(c -> c.id().name().equals(name))
        .mapToLong(Counter::count)
        .sum();
  }

  private void checkNegativeAmountIgnored(Registry r) {
    PercentileDistributionSummary t = PercentileDistributionSummary.get(r, r.createId("test"));
    t.record(-5);
    Assertions.assertEquals(0, t.count());
    Assertions.assertEquals(0, bucketCount(r, "test"));
  }

  @Test
  public void negativeAmountIgnored() {
    checkNegativeAmountIgnored(newRegistry());
  }

  @Test
  public void negativeAmountIgnoredNegativeCountingRegistry() {
    checkNegativeAmountIgnored(new NegativeCountingRegistry());
  }

  private void checkBatchMatchesSingle(
      Registry r, PercentileDistributionSummary t1, PercentileDistributionSummary t2) {
    Assertions.assertEquals(t1.count(), t2.count());
    Assertions.assertEquals(t1.count(), bucketCount(r, t1.id().name()));
    Assertions.assertEquals(t2.count(), bucketCount(r, t2.id().name()));
    for (int i = 0; i <= 100; ++i) {
      Assertions.assertEquals(t1.percentile(i), t2.percentile(i), 1e-12);
    }
  }

  private void checkBatchRecord(Registry r, long min, long max) {
    PercentileDistributionSummary t1 = PercentileDistributionSummary.builder(r)
        .withName("single")
        .withRange(min, max)
        .build();
    PercentileDistributionSummary t2 = PercentileDistributionSummary.builder(r)
        .withName("batch")
        .withRange(min, max)
        .build();

    long[] amounts = {-5L, 0L, 0L, 0L, 500L, -1L};
    for (long amount : amounts) {
      t1.record(amount);
    }
    t2.record(amounts, amounts.length);
    Assertions.assertEquals(4, t2.count());
    checkBatchMatchesSingle(r, t1, t2);
  }

  @Test
  public void batchRecordMatchesSingleRecord() {
    checkBatchRecord(newRegistry(), 10, 1000);
  }

  @Test
  public void batchRecordMatchesSingleRecordDefaultRange() {
    checkBatchRecord(newRegistry(), 0, Long.MAX_VALUE);
  }

  @Test
  public void batchRecordMatchesSingleRecordNegativeCountingRegistry() {
    checkBatchRecord(new NegativeCountingRegistry(), 10, 1000);
  }

  @Test
  public void largeBatchMatchesSingleRecord() {
    Registry r = newRegistry();
    PercentileDistributionSummary single = PercentileDistributionSummary.builder(r)
        .withName("single").withRange(10, 1000).build();
    PercentileDistributionSummary batch = PercentileDistributionSummary.builder(r)
        .withName("batch").withRange(10, 1000).build();
    long[] amounts = new long[2049];
    for (int i = 0; i < amounts.length - 1; ++i) {
      amounts[i] = i % 17 == 0 ? -1L : i;
      single.record(amounts[i]);
    }
    batch.record(amounts, amounts.length - 1);
    Assertions.assertEquals(single.totalAmount(), batch.totalAmount());
    checkBatchMatchesSingle(r, single, batch);
  }

  private void checkBatchRecordPartial(Registry r, int n, int expected) {
    PercentileDistributionSummary t1 = PercentileDistributionSummary.get(r, r.createId("single"));
    PercentileDistributionSummary t2 = PercentileDistributionSummary.get(r, r.createId("batch"));

    long[] amounts = {0L, -1L, 500L, 0L, 1000L, -2000L};
    final int limit = Math.min(n, amounts.length);
    for (int i = 0; i < limit; ++i) {
      t1.record(amounts[i]);
    }
    t2.record(amounts, n);
    Assertions.assertEquals(expected, t2.count());
    checkBatchMatchesSingle(r, t1, t2);
  }

  @Test
  public void batchRecordPartial() {
    checkBatchRecordPartial(newRegistry(), 3, 2);
    checkBatchRecordPartial(new NegativeCountingRegistry(), 3, 2);
  }

  @Test
  public void batchRecordNegativeN() {
    checkBatchRecordPartial(newRegistry(), -1, 0);
    checkBatchRecordPartial(new NegativeCountingRegistry(), -1, 0);
  }

  @Test
  public void batchRecordLargeN() {
    checkBatchRecordPartial(newRegistry(), 100, 4);
    checkBatchRecordPartial(new NegativeCountingRegistry(), 100, 4);
  }

  private void checkBatchUpdater(Registry r) throws Exception {
    PercentileDistributionSummary t1 = PercentileDistributionSummary.get(r, r.createId("single"));
    PercentileDistributionSummary t2 = PercentileDistributionSummary.get(r, r.createId("batch"));

    long[] amounts = {0L, -1L, 0L, 500L, 0L, 42L, -7L};
    try (DistributionSummary.BatchUpdater b = t2.batchUpdater(3)) {
      for (long amount : amounts) {
        t1.record(amount);
        b.record(amount);
      }
    }
    Assertions.assertEquals(5, t2.count());
    checkBatchMatchesSingle(r, t1, t2);
  }

  @Test
  public void batchUpdaterMatchesSingleRecord() throws Exception {
    checkBatchUpdater(newRegistry());
    checkBatchUpdater(new NegativeCountingRegistry());
  }
}
