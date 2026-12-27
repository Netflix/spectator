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
package com.netflix.spectator.api.patterns;

import com.netflix.spectator.api.DefaultRegistry;
import com.netflix.spectator.api.Id;
import com.netflix.spectator.api.Registry;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToDoubleFunction;

public class PolledMeterConcurrencyTest {

  enum MeterType {
    VALUE, COUNTER
  }

  @ParameterizedTest
  @EnumSource(MeterType.class)
  @Timeout(10)
  public void concurrentRegistrationsKeepOneActiveTask(MeterType type) throws Exception {
    try (Registration race = new Registration(type)) {
      race.registerBoth();
      long active = race.polling.futures.stream().filter(future -> !future.isCancelled()).count();
      Assertions.assertEquals(1, active,
          "registrations for one id must share a single periodic task");
    }
  }

  @ParameterizedTest
  @EnumSource(MeterType.class)
  @Timeout(10)
  public void removeAllCancelsEveryTask(MeterType type) throws Exception {
    try (Registration race = new Registration(type)) {
      race.registerBoth();
      Object state = race.registry.state().get(race.id);
      PolledMeter.removeAll(race.registry);
      Assertions.assertTrue(race.registry.state().isEmpty());
      for (ScheduledFuture<?> future : race.polling.futures) {
        Assertions.assertTrue(future.isCancelled(),
            "removeAll must cancel every periodic task created for the id");
      }
      // Keep the public registry state alive while checking explicit cancellation, rather
      // than letting a garbage collection cancel an otherwise abandoned task for us.
      Assertions.assertNotNull(state);
    }
  }

  @ParameterizedTest
  @EnumSource(MeterType.class)
  @Timeout(10)
  public void bothValuesAndCleanupActionsAreRetained(MeterType type) throws Exception {
    try (Registration race = new Registration(type)) {
      race.registerBoth();
      race.stopPolling();
      race.first.set(5);
      race.second.set(8);
      PolledMeter.update(race.registry);
      if (type == MeterType.VALUE) {
        Assertions.assertEquals(13.0, race.registry.gauge(race.id).value());
      } else {
        Assertions.assertEquals(10.0, race.registry.counter(race.id).count());
      }
      PolledMeter.removeAll(race.registry);
      PolledMeter.removeAll(race.registry);
      Assertions.assertEquals(2, race.cleaned.get(),
          "each independently registered cleanup action must run once");
    }
  }

  private static final class Registration implements AutoCloseable {
    private final Registry registry = new DefaultRegistry();
    private final Id id = registry.createId("concurrent.registration");
    private final AtomicLong first = new AtomicLong(1);
    private final AtomicLong second = new AtomicLong(2);
    private final AtomicInteger cleaned = new AtomicInteger();
    private final CountDownLatch secondValuePolled = new CountDownLatch(1);
    private final PollingExecutor polling = new PollingExecutor(secondValuePolled);
    private final ExecutorService registrations = Executors.newFixedThreadPool(2);
    private final MeterType type;

    Registration(MeterType type) {
      this.type = type;
    }

    void registerBoth() throws Exception {
      Future<?> a = registrations.submit(() -> register(first));
      Assertions.assertTrue(polling.firstTaskScheduled.await(3, TimeUnit.SECONDS),
          "the first real executor call must be held before registering the second value");
      Future<?> b = registrations.submit(() -> register(second));
      a.get(5, TimeUnit.SECONDS);
      b.get(5, TimeUnit.SECONDS);
    }

    private void register(AtomicLong value) {
      ToDoubleFunction<AtomicLong> sample = number -> {
        if (number == second && Thread.currentThread().getName().startsWith("race-poller-")) {
          secondValuePolled.countDown();
        }
        return number.doubleValue();
      };
      PolledMeter.Builder builder = PolledMeter.using(registry)
          .withId(id)
          .withDelay(Duration.ofMillis(1))
          .scheduleOn(polling)
          .withCleanupAction(cleaned::incrementAndGet);
      if (type == MeterType.VALUE) {
        builder.monitorValue(value, sample);
      } else {
        builder.monitorMonotonicCounterDouble(value, sample);
      }
    }

    void stopPolling() throws InterruptedException {
      polling.shutdownNow();
      Assertions.assertTrue(polling.awaitTermination(3, TimeUnit.SECONDS),
          "all actual polling threads must terminate");
    }

    @Override public void close() throws Exception {
      try {
        PolledMeter.removeAll(registry);
        registry.close();
      } finally {
        registrations.shutdownNow();
        polling.shutdownNow();
        Assertions.assertTrue(registrations.awaitTermination(3, TimeUnit.SECONDS),
            "all registration threads must terminate");
        Assertions.assertTrue(polling.awaitTermination(3, TimeUnit.SECONDS),
            "all polling threads must terminate");
      }
    }
  }

  private static final class PollingExecutor extends ScheduledThreadPoolExecutor {
    private final AtomicInteger calls = new AtomicInteger();
    private final List<ScheduledFuture<?>> futures = new CopyOnWriteArrayList<>();
    private final CountDownLatch firstTaskScheduled = new CountDownLatch(1);
    private final CountDownLatch secondTaskScheduled = new CountDownLatch(1);
    private final CountDownLatch secondValuePolled;

    PollingExecutor(CountDownLatch secondValuePolled) {
      super(2, runnable -> new Thread(runnable, "race-poller-" + THREADS.incrementAndGet()));
      this.secondValuePolled = secondValuePolled;
      setRemoveOnCancelPolicy(true);
    }

    private static final AtomicInteger THREADS = new AtomicInteger();

    @Override public ScheduledFuture<?> scheduleWithFixedDelay(
        Runnable command, long initialDelay, long delay, TimeUnit unit) {
      int call = calls.incrementAndGet();
      ScheduledFuture<?> future = super.scheduleWithFixedDelay(command, initialDelay, delay, unit);
      futures.add(future);
      if (call == 1) {
        firstTaskScheduled.countDown();
        try {
          // This is observed by the original SDK's runnable on a real executor thread. It
          // proves the second public registration has added its value before releasing the
          // first scheduling call. A guarded second registration need not enter the executor.
          Assertions.assertTrue(secondValuePolled.await(3, TimeUnit.SECONDS),
              "the real polling task must observe both registered values");
          secondTaskScheduled.await(150, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException("interrupted while coordinating registrations", e);
        }
      } else {
        secondTaskScheduled.countDown();
      }
      return future;
    }
  }
}
