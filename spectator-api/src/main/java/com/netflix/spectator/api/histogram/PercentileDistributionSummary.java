/*
 * Copyright 2014-2024 Netflix, Inc.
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

import com.netflix.spectator.api.BasicTag;
import com.netflix.spectator.api.Counter;
import com.netflix.spectator.api.DistributionSummary;
import com.netflix.spectator.api.Id;
import com.netflix.spectator.api.Measurement;
import com.netflix.spectator.api.Registry;
import com.netflix.spectator.api.Statistic;
import com.netflix.spectator.api.patterns.IdBuilder;
import com.netflix.spectator.api.patterns.TagsBuilder;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Distribution summary that buckets the counts to allow for estimating percentiles. This
 * distribution summary type will track the data distribution for the summary by maintaining a
 * set of counters. The distribution can then be used on the server side to estimate percentiles
 * while still allowing for arbitrary slicing and dicing based on dimensions.
 *
 * <p><b>Percentile distribution summaries are expensive compared to basic distribution summaries
 * from the registry.</b> In particular they have a higher storage cost, worst case ~300x, to
 * maintain the data distribution. Be diligent about any additional dimensions added to percentile
 * distribution summaries and ensure they have a small bounded cardinality. In addition it is
 * highly recommended to set a threshold (see {@link Builder#withRange(long, long)}) whenever
 * possible to greatly restrict the worst case overhead.</p>
 */
public final class PercentileDistributionSummary implements DistributionSummary {

  // Precomputed values for the corresponding buckets. This is done to avoid expensive
  // String.format calls when creating new instances of a percentile variant. The
  // String.format calls uses regex internally to parse out the `%` substitutions which
  // has a lot of overhead.
  private static final String[] TAG_VALUES;

  static {
    int length = PercentileBuckets.length();
    TAG_VALUES = new String[length];
    for (int i = 0; i < length; ++i) {
      TAG_VALUES[i] = String.format("D%04X", i);
    }
  }

  /**
   * Only create a new instance of the counter if there is not a cached copy. The array for
   * keeping track of the counter per bucket is quite large (1-2k depending on pointer size)
   * and can lead to a high allocation rate if the timer is not reused in a high volume call
   * site.
   */
  private static PercentileDistributionSummary computeIfAbsent(
      Registry registry, Id id, long min, long max) {
    // Inlined:
    // Object summary = Utils.computeIfAbsent(
    //        registry.state(), id, i -> new PercentileDistributionSummary(registry, id, min, max));
    //
    // The lambda needs to capture the parameters for registry, min, and max which can lead to
    // a high allocation rate for the lambda instance.
    // The state is keyed by the normalized id so that it is consistent with the meters and
    // with other patterns such as PolledMeter. A valid id is usually its own normalized form,
    // so check it first to avoid normalizing on every lookup.
    Object summary = registry.state().get(id);
    if (summary == null) {
      Id key = registry.normalizeId(id);
      summary = (key == id) ? null : registry.state().get(key);
      if (summary == null) {
        PercentileDistributionSummary newSummary =
            new PercentileDistributionSummary(registry, id, min, max);
        summary = registry.state().putIfAbsent(key, newSummary);
        if (summary == null) {
          return newSummary;
        }
      }
    }
    return (summary instanceof PercentileDistributionSummary)
        ? ((PercentileDistributionSummary) summary).withRange(min, max)
        : new PercentileDistributionSummary(registry, id, min, max);
  }

  /**
   * Creates a distribution summary object that can be used for estimating percentiles.
   * <b>Percentile distribution summaries are expensive compared to basic distribution summaries
   * from the registry.</b> Be diligent with ensuring that any additional dimensions have a small
   * bounded cardinality. It is also highly recommended to explicitly set the threshold
   * (see {@link Builder#withRange(long, long)}) whenever possible.
   *
   * @param registry
   *     Registry to use.
   * @param id
   *     Identifier for the metric being registered.
   * @return
   *     Distribution summary that keeps track of counts by buckets that can be used to estimate
   *     the percentiles for the distribution.
   */
  public static PercentileDistributionSummary get(Registry registry, Id id) {
    return computeIfAbsent(registry, id, 0L, Long.MAX_VALUE);
  }

  /**
   * Return a builder for configuring and retrieving and instance of a percentile distribution
   * summary. If the distribution summary has dynamic dimensions, then the builder can be used
   * with the new dimensions. If the id is the same as an existing distribution summary, then it
   * will update the same underlying distribution summaries in the registry.
   */
  public static IdBuilder<Builder> builder(Registry registry) {
    return new IdBuilder<Builder>(registry) {
      @Override protected Builder createTypeBuilder(Id id) {
        return new Builder(registry, id);
      }
    };
  }

  /**
   * Helper for getting instances of a PercentileDistributionSummary.
   */
  public static final class Builder extends TagsBuilder<Builder> {

    private Registry registry;
    private Id baseId;
    private long min;
    private long max;

    /** Create a new instance. */
    Builder(Registry registry, Id baseId) {
      super();
      this.registry = registry;
      this.baseId = baseId;
      this.min = 0L;
      this.max = Long.MAX_VALUE;
    }

    /**
     * Sets the range for this summary. The range is should be the SLA boundary or
     * failure point for the activity. Explicitly setting the threshold allows us to optimize
     * for the important range of values and reduce the overhead associated with tracking the
     * data distribution.
     *
     * For example, suppose you are making a client call and the max payload size is 8mb. Setting
     * the threshold to 8mb will restrict the possible set of buckets used to those approaching
     * the boundary. So we can still detect if it is nearing failure, but percentiles
     * that are further away from the range may be inflated compared to the actual value.
     *
     * @param min
     *     Amount indicating the minimum allowed value for this summary.
     * @param max
     *     Amount indicating the maximum allowed value for this summary.
     * @return
     *     This builder instance to allow chaining of operations.
     */
    public Builder withRange(long min, long max) {
      this.min = min;
      this.max = max;
      return this;
    }

    /**
     * Create or get an instance of the percentile distribution summary with the specified
     * settings.
     */
    public PercentileDistributionSummary build() {
      final Id id = baseId.withTags(extraTags);
      return computeIfAbsent(registry, id, min, max);
    }
  }

  private final Registry registry;
  private final Id id;
  private final DistributionSummary summary;
  private final long min;
  private final long max;
  private final AtomicReferenceArray<Counter> counters;

  /** Create a new instance. */
  private PercentileDistributionSummary(Registry registry, Id id, long min, long max) {
    this(registry, id, min, max, new AtomicReferenceArray<>(PercentileBuckets.length()));
  }

  /** Create a new instance. */
  private PercentileDistributionSummary(
      Registry registry,
      Id id,
      long min,
      long max,
      AtomicReferenceArray<Counter> counters) {
    this.registry = registry;
    this.id = id;
    this.summary = registry.distributionSummary(id);
    this.min = min;
    this.max = max;
    this.counters = counters;
  }

  /** Returns a PercentileTimer limited to the specified range. */
  private PercentileDistributionSummary withRange(long min, long max) {
    return (this.min == min && this.max == max)
        ? this
        : new PercentileDistributionSummary(registry, id, min, max, counters);
  }

  @Override public Id id() {
    return id;
  }

  @Override public Iterable<Measurement> measure() {
    return Collections.emptyList();
  }

  @Override public boolean hasExpired() {
    return summary.hasExpired();
  }

  // Lazily load the counter for a given bucket. This avoids the allocation for
  // creating the id and the map lookup after the first time a given bucket is
  // accessed for a distribution summary.
  private Counter counterFor(int i) {
    Counter c = counters.get(i);
    if (c == null) {
      Id counterId = id.withTags(Statistic.percentile, new BasicTag("percentile", TAG_VALUES[i]));
      c = registry.counter(counterId);
      counters.set(i, c);
    }
    return c;
  }

  private long restrict(long amount) {
    long v = Math.min(amount, max);
    return Math.max(v, min);
  }

  private void updateBucket(long amount) {
    counterFor(PercentileBuckets.indexOf(restrict(amount))).increment();
  }

  @Override public void record(long amount) {
    // Negative amounts are dropped before updating either the summary or the buckets so
    // the summary count is consistent with the bucket counts.
    if (amount >= 0L) {
      summary.record(amount);
      updateBucket(amount);
    }
  }

  @Override public void record(long[] amounts, int n) {
    // Negative amounts are dropped before updating either the summary or the buckets so
    // the summary count is consistent with the bucket counts.
    int limit = NonNegativeAmounts.limit(amounts, n);
    final long[] values = NonNegativeAmounts.filter(amounts, limit);
    if (values != amounts) {
      limit = values.length;
    }

    summary.record(values, limit);

    // Amortize the temporary array and scan over at least two samples per bucket.
    if (limit < 2 * PercentileBuckets.length()) {
      for (int i = 0; i < limit; ++i) {
        updateBucket(values[i]);
      }
    } else {
      int[] counts = new int[PercentileBuckets.length()];
      for (int i = 0; i < limit; ++i) {
        ++counts[PercentileBuckets.indexOf(restrict(values[i]))];
      }
      for (int i = 0; i < counts.length; ++i) {
        if (counts[i] > 0) {
          counterFor(i).increment(counts[i]);
        }
      }
    }
  }

  /**
   * Computes the specified percentile for this distribution summary.
   *
   * @param p
   *     Percentile to compute, value must be {@code 0.0 <= p <= 100.0}.
   * @return
   *     An approximation of the {@code p}`th percentile in seconds.
   */
  public double percentile(double p) {
    long[] counts = new long[PercentileBuckets.length()];
    for (int i = 0; i < counts.length; ++i) {
      counts[i] = counterFor(i).count();
    }
    return PercentileBuckets.percentile(counts, p);
  }

  @Override public long count() {
    return summary.count();
  }

  @Override public long totalAmount() {
    return summary.totalAmount();
  }
}
