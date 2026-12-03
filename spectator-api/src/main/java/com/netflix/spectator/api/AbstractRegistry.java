/*
 * Copyright 2014-2021 Netflix, Inc.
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
package com.netflix.spectator.api;

import com.netflix.spectator.api.patterns.PolledMeter;
import com.netflix.spectator.impl.Cache;
import com.netflix.spectator.impl.Config;
import com.netflix.spectator.impl.Preconditions;
import com.netflix.spectator.impl.RemovableMeter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Iterator;
import java.util.Map;
import java.util.Spliterator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Base class to make it easier to implement a simple registry that only needs to customise the
 * types returned for Counter, DistributionSummary, and Timer calls.
 */
public abstract class AbstractRegistry implements Registry, AutoCloseable {

  /** Not used for this registry, always return 0. */
  private static final LongSupplier VERSION = () -> 0L;

  /** Logger instance for the class. */
  protected final Logger logger;

  private final Clock clock;
  private final RegistryConfig config;

  // Snapshot taken once at construction. It is checked on every lookup that misses the meter
  // map, and once the registry is full that is every update for an unregistered id, so it must
  // not go back to the config each time: the default RegistryConfig is backed by
  // System.getProperty, which builds a key string and hits the global Properties table on every
  // call. Reading settings once in the constructor is what the other registries already do.
  private final int maxNumberOfMeters;

  private final ConcurrentHashMap<Id, Meter> meters;
  private final ConcurrentHashMap<Id, Object> state;

  private final Cache<Id, Id> idNormalizationCache;

  // The lambdas for creating a new meter are stored as member variables to avoid
  // allocating a lambda that captures the "this" pointer on every invocation.
  private final Function<Id, Counter> counterFactory = this::newCounter;
  private final Function<Id, DistributionSummary> distSummaryFactory = this::newDistributionSummary;
  private final Function<Id, Timer> timerFactory = this::newTimer;
  private final Function<Id, Gauge> gaugeFactory = this::newGauge;
  private final Function<Id, Gauge> maxGaugeFactory = this::newMaxGauge;

  /**
   * Create a new instance.
   *
   * @param clock
   *     Clock used for performing all timing measurements.
   */
  public AbstractRegistry(Clock clock) {
    this(clock, Config.defaultConfig());
  }

  /**
   * Create a new instance.
   *
   * @param clock
   *     Clock used for performing all timing measurements.
   * @param config
   *     Configuration settings for the registry.
   */
  public AbstractRegistry(Clock clock, RegistryConfig config) {
    this.logger = LoggerFactory.getLogger(getClass());
    this.clock = clock;
    this.config = config;
    this.maxNumberOfMeters = config.maxNumberOfMeters();
    this.meters = new ConcurrentHashMap<>();
    this.state = new ConcurrentHashMap<>();
    this.idNormalizationCache = Cache.lfu(new NoopRegistry(), "spectator-id", 1000, 10000);
  }

  /**
   * Create a new counter instance for a given id.
   *
   * @param id
   *     Identifier used to lookup this meter in the registry.
   * @return
   *     New counter instance.
   */
  protected abstract Counter newCounter(Id id);

  /**
   * Create a new distribution summary instance for a given id.
   *
   * @param id
   *     Identifier used to lookup this meter in the registry.
   * @return
   *     New distribution summary instance.
   */
  protected abstract DistributionSummary newDistributionSummary(Id id);

  /**
   * Create a new timer instance for a given id.
   *
   * @param id
   *     Identifier used to lookup this meter in the registry.
   * @return
   *     New timer instance.
   */
  protected abstract Timer newTimer(Id id);

  /**
   * Create a new gauge instance for a given id.
   *
   * @param id
   *     Identifier used to lookup this meter in the registry.
   * @return
   *     New gauge instance.
   */
  protected abstract Gauge newGauge(Id id);

  /**
   * Create a new max gauge instance for a given id.
   *
   * @param id
   *     Identifier used to lookup this meter in the registry.
   * @return
   *     New gauge instance.
   */
  protected abstract Gauge newMaxGauge(Id id);

  @Override public final Clock clock() {
    return clock;
  }

  @Override public final RegistryConfig config() {
    return config;
  }

  @Override public final Id createId(String name) {
    try {
      return new DefaultId(name);
    } catch (Exception e) {
      propagate(e);
      return NoopId.INSTANCE;
    }
  }

  @Override public final Id createId(String name, Iterable<Tag> tags) {
    try {
      return new DefaultId(name, ArrayTagSet.create(tags));
    } catch (Exception e) {
      propagate(e);
      return NoopId.INSTANCE;
    }
  }

  @Override public Id createId(String name, String... tags) {
    try {
      return new DefaultId(name, ArrayTagSet.create(tags));
    } catch (Exception e) {
      propagate(e);
      return NoopId.INSTANCE;
    }
  }

  @Override public Id createId(String name, Map<String, String> tags) {
    try {
      return new DefaultId(name, ArrayTagSet.create(tags));
    } catch (Exception e) {
      propagate(e);
      return NoopId.INSTANCE;
    }
  }

  /**
   * Ensure a the id type is correct. While not recommended, nothing stops users from using a
   * custom implementation of the {@link Id} interface. This can create unexpected and strange
   * problems with the lookups failing, duplicate counters, etc. To avoid issues, this method
   * should be called to sanitize Id values coming from the user. If it is already a valid id,
   * then it will not create a new instance.
   */
  private Id normalize(Id id) {
    // For a foreign Id implementation the normalization (sort/dedup plus the subclass tag
    // constraints) is cached so that ids created in a tight loop do not repeat the work. The
    // tag fixing is done inside the cache computation so the cached value is the fully
    // normalized id and does not need to be re-checked on every lookup.
    //
    // A DefaultId is already sorted and de-duped, so it short circuits on the type and only the
    // tag fixing is applied. getOrCreate probes the meter map first for a DefaultId, so this scan
    // only runs when the original id does not already identify a registered meter.
    return (id instanceof DefaultId)
        ? normalizeTags(id)
        : idNormalizationCache.computeIfAbsent(id, i -> normalizeTags(createId(i.name(), i.tags())));
  }

  /**
   * Hook that allows subclasses to enforce backend specific constraints on the tags of an id,
   * for example replacing characters that are not permitted by the storage layer. It is called
   * before registering an id, on a lookup when the original id does not already identify a
   * registered meter, and on every call to {@link #normalizeId(Id)}, so that the meter, its
   * measurements, and related bookkeeping use the constrained form consistently. It must be
   * idempotent. Since this is on the meter lookup and creation path, implementations must be
   * cheap and should return the same id instance when no changes are needed to avoid unnecessary
   * allocations. The default implementation returns the id unchanged.
   */
  protected Id normalizeTags(Id id) {
    return id;
  }

  private void logTypeError(Id id, Class<?> desired, Class<?> found) {
    final String dtype = desired.getName();
    final String ftype = found.getName();
    final String msg = String.format("cannot access '%s' as a %s, it already exists as a %s",
      id, dtype, ftype);
    propagate(new IllegalStateException(msg));
  }

  /**
   * Whether the map is full and no further meters should be registered. The size is only a
   * bound, not a lock: concurrent callers can each see room and register, so the map can end up
   * slightly over the limit. That is the same tolerance the check has always had.
   */
  private boolean isFull() {
    return meters.size() >= maxNumberOfMeters;
  }

  @Deprecated
  @Override public void register(Meter meter) {
    PolledMeter.monitorMeter(this, meter);
  }

  @Override public ConcurrentMap<Id, Object> state() {
    return state;
  }

  @Override public final Counter counter(Id id) {
    Counter c = getOrCreate(id, Counter.class, NoopCounter.INSTANCE, counterFactory);
    return new SwapCounter(this, VERSION, c.id(), c);
  }

  @Override public final DistributionSummary distributionSummary(Id id) {
    DistributionSummary ds = getOrCreate(
        id,
        DistributionSummary.class,
        NoopDistributionSummary.INSTANCE,
        distSummaryFactory);
    return new SwapDistributionSummary(this, VERSION, ds.id(), ds);
  }

  @Override public final Timer timer(Id id) {
    Timer t = getOrCreate(id, Timer.class, NoopTimer.INSTANCE, timerFactory);
    return new SwapTimer(this, VERSION, t.id(), t);
  }

  @Override public final Gauge gauge(Id id) {
    Gauge g = getOrCreate(id, Gauge.class, NoopGauge.INSTANCE, gaugeFactory);
    return new SwapGauge(this, VERSION, g.id(), g);
  }

  @Override public final Gauge maxGauge(Id id) {
    Gauge g = getOrCreate(id, Gauge.class, NoopGauge.INSTANCE, maxGaugeFactory);
    return new SwapMaxGauge(this, VERSION, g.id(), g);
  }

  /**
   * Helper used to get or create an instance of a core meter type. This is mostly used
   * internally to this implementation, but may be useful in rare cases for creating
   * customizations based on a core type in a sub-class.
   *
   * @param id
   *     Identifier used to lookup this meter in the registry.
   * @param cls
   *     Type of the meter.
   * @param dflt
   *     Placeholder returned if there is a failure during the lookup and it is not configured
   *     to propagate, or if the registry is already at
   *     {@link RegistryConfig#maxNumberOfMeters()} and the id has no meter yet. It is returned
   *     as-is and is never stored in the registry, so the id can still get a real meter on a
   *     later call once there is room.
   * @param factory
   *     Function for creating a new instance of the meter type if one is not already available
   *     in the registry.
   * @return
   *     Instance of the meter.
   */
  @SuppressWarnings("unchecked")
  protected <T extends Meter> T getOrCreate(Id id, Class<T> cls, T dflt, Function<Id, T> factory) {
    // Typically means the user had an error with a call to createId when propagateWarnings
    // is false.
    if (id == NoopId.INSTANCE) {
      return dflt;
    }

    // Handle the normal processing and ensure exceptions are not propagated
    try {
      Preconditions.checkNotNull(id, "id");

      // A DefaultId is already sorted and de-duped. Try it as a map key before applying
      // backend-specific normalization so repeated lookups of an existing valid id do not rescan
      // its name and tags. An id that needs normalization will miss and take the existing path.
      final boolean isDefaultId = id instanceof DefaultId;
      Meter m = isDefaultId ? meters.get(id) : null;
      Id normId = id;
      if (m == null) {
        normId = normalize(id);
        // A valid DefaultId was already looked up above. Avoid repeating that lookup when the
        // normalizer returns the same instance; putIfAbsent below handles a concurrent creator.
        if (!isDefaultId || normId != id) {
          m = meters.get(normId);
        }
      }
      if (m == null) {
        // Return the placeholder without storing it. Storing one would occupy a slot for an id
        // that has no meter, and the placeholder types never expire, so cleanup could not
        // reclaim it: the map would keep growing past the limit and the id would be pinned to
        // the placeholder even once there was room again.
        if (isFull()) {
          return dflt;
        }
        final Meter tmp = factory.apply(normId);
        m = meters.putIfAbsent(normId, tmp);
        if (m == null) {
          m = tmp;
        }
      }
      if (!cls.isAssignableFrom(m.getClass())) {
        logTypeError(normId, cls, m.getClass());
        m = dflt;
      }
      return (T) m;
    } catch (Exception e) {
      propagate(e);
      return dflt;
    }
  }

  @Override public final Meter get(Id id) {
    try {
      return meters.get(normalize(id));
    } catch (Exception e) {
      propagate(e);
      return null;
    }
  }

  @Override public final Id normalizeId(Id id) {
    if (id == null || id == NoopId.INSTANCE) {
      return id;
    }
    try {
      return normalize(id);
    } catch (Exception e) {
      propagate(e);
      return id;
    }
  }

  @Override public final Iterator<Meter> iterator() {
    return new MarkingIterator(meters.values().iterator());
  }

  /**
   * Iterator that tells a meter it has been removed, for the meter types that support it.
   * Removal goes through here no matter who performs it: sub-classes such as
   * {@code AtlasRegistry} run their own cleanup pass on top of {@link #iterator()}, and
   * {@code close()} and {@code reset()} drain the map through it, so doing it here rather than
   * in each caller keeps the mark and the removal together.
   *
   * <p>Iterates the values, so there is nothing to allocate per meter, and delegates the removal
   * itself unchanged. The mark is the only thing added.</p>
   */
  private static final class MarkingIterator implements Iterator<Meter> {

    private final Iterator<Meter> delegate;
    private Meter current;

    MarkingIterator(Iterator<Meter> delegate) {
      this.delegate = delegate;
    }

    @Override public boolean hasNext() {
      return delegate.hasNext();
    }

    @Override public Meter next() {
      current = delegate.next();
      return current;
    }

    @Override public void remove() {
      // Delegated first, so the entry is gone before the meter is told: nothing can see the mark
      // and still find the meter registered. The delegate also keeps the IllegalStateException
      // behaviour for remove() before next() or a repeated remove().
      delegate.remove();
      Meter removed = current;
      // Dropped before the mark so the iterator does not pin the meter it just removed. The
      // delegate, not this field, is what enforces the IllegalStateException on a repeated
      // remove(), so clearing it here does not weaken that check.
      current = null;
      markRemoved(removed);
    }
  }

  /** Tell a meter it has been removed, if its type supports being told. */
  private static void markRemoved(Meter m) {
    if (m instanceof RemovableMeter) {
      ((RemovableMeter) m).markRemoved();
    }
  }

  @Override
  public final Spliterator<Meter> spliterator() {
    return meters.values().spliterator();
  }

  /**
   * Can be called by sub-classes to remove expired meters from the internal map.
   * The SwapMeter types that are returned will lookup a new copy on the next access.
   */
  protected void removeExpiredMeters() {
    int total = 0;
    int expired = 0;
    Iterator<Meter> it = iterator();
    while (it.hasNext()) {
      ++total;
      Meter m = it.next();
      if (m.hasExpired()) {
        ++expired;
        it.remove();
      }
    }
    logger.debug("removed {} expired meters out of {} total", expired, total);
    cleanupCachedState();
  }

  /**
   * Cleanup any expired meter patterns stored in the state. It should only be used as
   * a cache so the entry should get recreated if needed.
   */
  protected void cleanupCachedState() {
    int total = 0;
    int expired = 0;
    Iterator<Map.Entry<Id, Object>> it = state.entrySet().iterator();
    while (it.hasNext()) {
      ++total;
      Map.Entry<Id, Object> entry = it.next();
      Object obj = entry.getValue();
      if (obj instanceof Meter && ((Meter) obj).hasExpired()) {
        ++expired;
        it.remove();
      }
    }
    logger.debug("removed {} expired entries from cache out of {} total", expired, total);
  }

  /**
   * Release resources associated with the registry, stopping any background work and clearing
   * the meters. This closes any {@link AutoCloseable} values stored in the {@link #state()} map,
   * for example the background polling tasks created by
   * {@link com.netflix.spectator.api.patterns.PolledMeter}. The registry does not need to know
   * about the helpers that registered the state; anything that needs cleanup just implements
   * {@link AutoCloseable}.
   *
   * <p>Safe to call more than once.</p>
   */
  @Override public void close() {
    closeState();
  }

  /**
   * This can be called be sub-classes to reset all state for the registry. Typically this
   * should only be exposed for test registries as most users should not be able to reset the
   * state and interrupt metrics collection for the overall system.
   */
  protected void reset() {
    closeState();
  }

  /**
   * Close any {@link AutoCloseable} state values, then clear the state and meter maps. Exceptions
   * thrown while closing an individual entry are caught and logged so the remaining entries are
   * still processed. Called by both {@link #close()} and {@link #reset()}; kept private so a
   * {@code reset()} cannot trigger a sub-class override of {@code close()}.
   */
  private void closeState() {
    for (Map.Entry<Id, Object> entry : state.entrySet()) {
      Object obj = entry.getValue();
      if (obj instanceof AutoCloseable) {
        try {
          ((AutoCloseable) obj).close();
        } catch (Exception e) {
          logger.warn("exception thrown while closing registry state for [{}]", entry.getKey(), e);
        }
      }
    }
    state.clear();
    // Drained through the marking iterator rather than marked in a pass of its own, so each
    // meter is told only after its own entry is gone. Marking first and clearing afterwards
    // would leave a window where a meter reports the mark while a lookup still finds it
    // registered, which is the one thing markRemoved promises cannot happen.
    Iterator<Meter> it = iterator();
    while (it.hasNext()) {
      it.next();
      it.remove();
    }
    // Backstop for anything the drain missed. A meter registered after the weakly consistent
    // iterator has passed its bin is cleared without being marked; closing concurrently with
    // registration cannot be made exact here.
    meters.clear();
  }
}
