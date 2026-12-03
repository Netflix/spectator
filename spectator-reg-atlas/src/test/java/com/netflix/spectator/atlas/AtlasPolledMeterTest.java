/*
 * Copyright 2014-2026 Netflix, Inc.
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
package com.netflix.spectator.atlas;

import com.netflix.spectator.api.Id;
import com.netflix.spectator.api.ManualClock;
import com.netflix.spectator.api.NoopRegistry;
import com.netflix.spectator.api.Registry;
import com.netflix.spectator.api.patterns.PolledMeter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

/**
 * PolledMeter with ids that contain characters the Atlas registry replaces when the meter is
 * created. The bookkeeping state must use the same key as the meter.
 */
public class AtlasPolledMeterTest {

  private AtlasRegistry registry;

  @BeforeEach
  public void before() {
    AtlasConfig config = new AtlasConfig() {
      @Override public String get(String k) {
        return "atlas.enabled".equals(k) ? "false" : null;
      }

      @Override public Registry debugRegistry() {
        return new NoopRegistry();
      }
    };
    registry = new AtlasRegistry(new ManualClock(), config);
  }

  @AfterEach
  public void after() {
    PolledMeter.removeAll(registry);
  }

  private Id invalidId() {
    return registry.createId("test", "task", "Source: kafka -> map");
  }

  @Test
  public void normalizeId() {
    Id id = invalidId();
    Id expected = registry.createId("test", "task", "Source__kafka_-__map");
    Assertions.assertEquals(expected, registry.normalizeId(id));
    Assertions.assertEquals(expected, registry.gauge(id).id());
  }

  @Test
  public void removeValueWithInvalidChars() {
    Id id = invalidId();
    AtomicLong value = PolledMeter.using(registry).withId(id).monitorValue(new AtomicLong(42));
    Assertions.assertEquals(1, registry.state().size());
    PolledMeter.remove(registry, id);
    Assertions.assertEquals(0, registry.state().size());
    Assertions.assertEquals(42, value.get());
  }

  @Test
  public void removeCounterWithInvalidChars() {
    Id id = invalidId();
    PolledMeter.using(registry).withId(id).monitorMonotonicCounter(new AtomicLong(42));
    Assertions.assertEquals(1, registry.state().size());
    PolledMeter.remove(registry, id);
    Assertions.assertEquals(0, registry.state().size());
  }

  @Test
  public void reRegisterAfterRemove() {
    Id id = invalidId();
    AtomicLong v1 = PolledMeter.using(registry).withId(id).monitorValue(new AtomicLong(42));
    Object before = registry.state().get(registry.normalizeId(id));
    PolledMeter.remove(registry, id);

    // A new registration should use fresh state rather than reusing the removed entry, which
    // is no longer scheduled and still references the old object
    AtomicLong v2 = PolledMeter.using(registry).withId(id).monitorValue(new AtomicLong(7));
    Object after = registry.state().get(registry.normalizeId(id));
    Assertions.assertNotNull(after);
    Assertions.assertNotSame(before, after);

    PolledMeter.update(registry);
    Assertions.assertEquals(7.0, registry.gauge(id).value(), 1e-12);
    Assertions.assertEquals(42, v1.get());
    Assertions.assertEquals(7, v2.get());
  }

  @Test
  public void idsWithSameNormalizedFormAreAggregated() {
    Id raw = invalidId();
    Id clean = registry.normalizeId(raw);
    AtomicLong v1 = PolledMeter.using(registry).withId(raw).monitorValue(new AtomicLong(1));
    AtomicLong v2 = PolledMeter.using(registry).withId(clean).monitorValue(new AtomicLong(2));
    Assertions.assertEquals(1, registry.state().size());

    PolledMeter.update(registry);
    Assertions.assertEquals(3.0, registry.gauge(clean).value(), 1e-12);

    // Either form of the id can be used to remove it
    PolledMeter.remove(registry, raw);
    Assertions.assertEquals(0, registry.state().size());
    Assertions.assertEquals(1, v1.get());
    Assertions.assertEquals(2, v2.get());
  }
}
