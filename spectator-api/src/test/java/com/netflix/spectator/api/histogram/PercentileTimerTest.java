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
import com.netflix.spectator.api.ExpiringRegistry;
import com.netflix.spectator.api.ManualClock;
import com.netflix.spectator.api.Registry;
import com.netflix.spectator.api.Timer;
import com.netflix.spectator.api.Spectator;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

public class PercentileTimerTest {

  private Registry newRegistry() {
    return new DefaultRegistry(Clock.SYSTEM, k -> null);
  }

  private void checkPercentiles(PercentileTimer t, int start) {
    for (int i = 0; i < 100_000; ++i) {
      t.record(i, TimeUnit.MILLISECONDS);
    }
    for (int i = start; i <= 100; ++i) {
      double expected = (double) i;
      double threshold = 0.15 * expected + 1e-12;
      Assertions.assertEquals(expected, t.percentile(i), threshold);
    }
  }

  @Test
  public void percentile() {
    Registry r = newRegistry();
    PercentileTimer t = PercentileTimer.get(r, r.createId("test"));
    checkPercentiles(t, 0);
  }

  @Test
  public void builderWithThreshold() {
    Registry r = newRegistry();
    PercentileTimer t = PercentileTimer.builder(r)
        .withName("test")
        .withRange(10, 100, TimeUnit.SECONDS)
        .build();
    checkPercentiles(t, 10);
  }

  @Test
  public void builderWithThresholdDuration() {
    Registry r = newRegistry();
    PercentileTimer t = PercentileTimer.builder(r)
        .withName("test")
        .withRange(Duration.ZERO, Duration.ofSeconds(100))
        .build();
    checkPercentiles(t, 0);
  }

  private void checkValue(PercentileTimer t1, PercentileTimer t2, double expected) {
    Assertions.assertEquals(expected, t1.percentile(99.0), expected / 5.0);
    Assertions.assertEquals(expected, t2.percentile(99.0), expected / 5.0);
  }

  @Test
  public void builderWithDifferentThresholds() {
    Registry r = newRegistry();
    PercentileTimer t1 = PercentileTimer.builder(r)
        .withName("test")
        .withRange(10, 50, TimeUnit.SECONDS)
        .build();
    PercentileTimer t2 = PercentileTimer.builder(r)
        .withName("test")
        .withRange(100, 200, TimeUnit.SECONDS)
        .build();

    t1.record(5, TimeUnit.SECONDS);
    checkValue(t1, t2, 10.0);

    t1.record(500, TimeUnit.SECONDS);
    checkValue(t1, t2, 50.0);

    t2.record(5, TimeUnit.SECONDS);
    checkValue(t1, t2, 100.0);

    t2.record(500, TimeUnit.SECONDS);
    checkValue(t1, t2, 200.0);
  }

  @Test
  public void expiration() {
    ManualClock clock = new ManualClock();
    ExpiringRegistry r = new ExpiringRegistry(clock);
    PercentileTimer t = PercentileTimer.builder(r)
        .withName("test")
        .build();

    Assertions.assertFalse(t.hasExpired());
    t.record(5, TimeUnit.SECONDS);
    Assertions.assertEquals(1, r.timer("test").count());

    clock.setWallTime(1);
    Assertions.assertTrue(t.hasExpired());
    r.removeExpiredMeters();
    Assertions.assertNull(r.state().get(t.id()));

    t.record(5, TimeUnit.SECONDS);
    Assertions.assertFalse(t.hasExpired());
    Assertions.assertEquals(1, r.timer("test").count());
  }

  @Test
  public void expirationGlobalRegistry() {
    ManualClock clock = new ManualClock();
    ExpiringRegistry r = new ExpiringRegistry(clock);
    Spectator.globalRegistry().removeAll();
    Spectator.globalRegistry().add(r);
    PercentileTimer t = PercentileTimer.builder(Spectator.globalRegistry())
        .withName("test")
        .build();

    Assertions.assertFalse(t.hasExpired());
    t.record(5, TimeUnit.SECONDS);
    Assertions.assertEquals(1, r.timer("test").count());

    clock.setWallTime(1);
    Assertions.assertTrue(t.hasExpired());
    r.removeExpiredMeters();
    Assertions.assertNull(r.state().get(t.id()));

    t.record(5, TimeUnit.SECONDS);
    Assertions.assertFalse(t.hasExpired());
    Assertions.assertEquals(1, r.timer("test").count());
  }

  private long bucketCount(Registry r, String name) {
    return r.counters()
        .filter(c -> c.id().name().equals(name))
        .mapToLong(Counter::count)
        .sum();
  }

  private void checkNegativeAmountIgnored(Registry r) {
    PercentileTimer t = PercentileTimer.get(r, r.createId("test"));
    t.record(-5, TimeUnit.SECONDS);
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
      Registry r, PercentileTimer t1, PercentileTimer t2) {
    Assertions.assertEquals(t1.count(), t2.count());
    Assertions.assertEquals(t1.count(), bucketCount(r, t1.id().name()));
    Assertions.assertEquals(t2.count(), bucketCount(r, t2.id().name()));
    for (int i = 0; i <= 100; ++i) {
      Assertions.assertEquals(t1.percentile(i), t2.percentile(i), 1e-12);
    }
  }

  private void checkBatchRecord(Registry r, long min, long max) {
    PercentileTimer t1 = PercentileTimer.builder(r)
        .withName("single")
        .withRange(min, max, TimeUnit.SECONDS)
        .build();
    PercentileTimer t2 = PercentileTimer.builder(r)
        .withName("batch")
        .withRange(min, max, TimeUnit.SECONDS)
        .build();

    long[] amounts = {-5L, 0L, 0L, 0L, 500L, -1L};
    for (long amount : amounts) {
      t1.record(amount, TimeUnit.MILLISECONDS);
    }
    t2.record(amounts, amounts.length, TimeUnit.MILLISECONDS);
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
    PercentileTimer single = PercentileTimer.builder(r)
        .withName("single").withRange(10, 1000, TimeUnit.MILLISECONDS).build();
    PercentileTimer batch = PercentileTimer.builder(r)
        .withName("batch").withRange(10, 1000, TimeUnit.MILLISECONDS).build();
    long[] amounts = new long[2049];
    for (int i = 0; i < amounts.length - 1; ++i) {
      amounts[i] = i % 17 == 0 ? -1L : i;
      single.record(amounts[i], TimeUnit.MILLISECONDS);
    }
    batch.record(amounts, amounts.length - 1, TimeUnit.MILLISECONDS);
    Assertions.assertEquals(single.totalTime(), batch.totalTime());
    checkBatchMatchesSingle(r, single, batch);
  }

  private void checkBatchRecordPartial(Registry r, int n, int expected) {
    PercentileTimer t1 = PercentileTimer.get(r, r.createId("single"));
    PercentileTimer t2 = PercentileTimer.get(r, r.createId("batch"));

    long[] amounts = {0L, -1L, 500L, 0L, 1000L, -2000L};
    final int limit = Math.min(n, amounts.length);
    for (int i = 0; i < limit; ++i) {
      t1.record(amounts[i], TimeUnit.MILLISECONDS);
    }
    t2.record(amounts, n, TimeUnit.MILLISECONDS);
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
    PercentileTimer t1 = PercentileTimer.get(r, r.createId("single"));
    PercentileTimer t2 = PercentileTimer.get(r, r.createId("batch"));

    long[] amounts = {0L, -1L, 0L, 500L, 0L, 42L, -7L};
    try (Timer.BatchUpdater b = t2.batchUpdater(3)) {
      for (long amount : amounts) {
        t1.record(amount, TimeUnit.MILLISECONDS);
        b.record(amount, TimeUnit.MILLISECONDS);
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
