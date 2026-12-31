/*
 * Copyright 2026 Netflix, Inc.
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
package com.netflix.spectator.perf;

import com.netflix.spectator.api.DefaultRegistry;
import com.netflix.spectator.api.histogram.PercentileDistributionSummary;
import com.netflix.spectator.api.histogram.PercentileTimer;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

import java.util.Random;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
public class PercentileBatches {

  @Param({"64", "512", "1024", "4096"})
  public int size;

  private final DefaultRegistry registry = new DefaultRegistry();
  private final PercentileTimer timer = PercentileTimer.get(registry, registry.createId("timer"));
  private final PercentileDistributionSummary summary =
      PercentileDistributionSummary.get(registry, registry.createId("summary"));
  private long[] values;

  @Setup
  public void setup() {
    Random random = new Random(42);
    values = new long[size];
    for (int i = 0; i < size; ++i) {
      values[i] = random.nextInt(10000);
    }
  }

  @Benchmark
  public void recordTimer() {
    timer.record(values, size, TimeUnit.MILLISECONDS);
  }

  @Benchmark
  public void recordSummary() {
    summary.record(values, size);
  }
}
