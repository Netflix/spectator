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

package com.netflix.spectator.jvm;

import com.netflix.spectator.api.Counter;
import com.netflix.spectator.api.DefaultRegistry;
import com.netflix.spectator.api.Id;
import com.netflix.spectator.api.Measurement;
import com.netflix.spectator.api.Registry;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jdk.jfr.consumer.RecordingStream;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

public class JavaFlightRecorderTest {

  @SuppressFBWarnings
  public static volatile Object obj;

  @Test
  public void isSupported() {
    assertTrue(JavaFlightRecorder.isSupported());
  }

  @Test
  public void checkDefaultMeasures() throws Exception {
    Registry registry = new DefaultRegistry();
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try (var closable = JavaFlightRecorder.monitorDefaultEvents(registry, executor)) {
      // allocate rapidly to trigger a GC, black holing using the approach from
      // https://github.com/openjdk/jdk/blob/master/test/hotspot/jtreg/gc/testlibrary/Allocation.java
      for (int i = 0; i < 100; i++) {
        obj = new byte[4 * 1024 * 1024];
        obj = null;
      }
      Thread.sleep(6000);
    }
    executor.shutdownNow();

    Map<Id, Measurement> measures = registry.measurements()
      .collect(Collectors.toMap(Measurement::id, m -> m));

    Measurement classesLoaded = measures.get(Id.create("jvm.classloading.classesLoaded"));
    Measurement classesUnloaded = measures.get(Id.create("jvm.classloading.classesUnloaded"));
    assertNotEquals(null, classesLoaded);
    assertNotEquals(null, classesUnloaded);
    assertTrue(classesLoaded.value() > 3000 && classesLoaded.value() < 4000);
    assertEquals(0, classesUnloaded.value());

    Measurement compilationTime = measures.get(Id.create("jvm.compilation.compilationTime"));
    assertNotEquals(null, compilationTime);

    Measurement nonDaemonThreadCount = measures.get(Id.create("jvm.thread.threadCount").withTag("id", "non-daemon"));
    Measurement daemonThreadCount = measures.get(Id.create("jvm.thread.threadCount").withTag("id", "daemon"));
    Measurement threadsStarted = measures.get(Id.create("jvm.thread.threadsStarted"));
    assertNotEquals(null, nonDaemonThreadCount);
    assertEquals(5, nonDaemonThreadCount.value());
    assertNotEquals(null, daemonThreadCount);
    assertEquals(7, daemonThreadCount.value());
    assertNotEquals(null, threadsStarted);
    assertEquals(12, threadsStarted.value());
  }

  @Test
  public void compilationTimeTracksTotal() throws Exception {
    // The event has the total time since the JVM started, so the counter should match the
    // total reported by the most recent event, no matter how many events there have been.
    List<Long> totals = new CopyOnWriteArrayList<>();
    Registry registry = new DefaultRegistry();
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try (var closable = JavaFlightRecorder.monitorDefaultEvents(registry, executor);
         var rs = new RecordingStream()) {
      // The shortest period of the active recordings is used, so this also speeds up the
      // events for the recording being tested.
      rs.enable("jdk.CompilerStatistics").withPeriod(Duration.ofMillis(100));
      rs.onEvent("jdk.CompilerStatistics", event -> totals.add(event.getLong("totalTimeSpent")));
      rs.startAsync();

      // Trigger compilation until the total has changed several times
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
      while (new HashSet<>(totals).size() < 5 && System.nanoTime() < deadline) {
        compileNewClass();
      }
      assertTrue(new HashSet<>(totals).size() >= 5, "not enough events: " + totals);

      double expected = totals.get(totals.size() - 1) / 1000.0;
      Counter compilationTime = registry.counter("jvm.compilation.compilationTime");
      assertTrue(waitFor(() -> compilationTime.actualCount() >= expected - 1e-6),
          () -> "expected at least " + expected + ", actual " + compilationTime.actualCount());
    } finally {
      executor.shutdownNow();
    }
  }

  /** Load a new copy of a class and run a method enough for it to be compiled. */
  private static void compileNewClass() throws Exception {
    String name = HotLoop.class.getName();
    byte[] bytes;
    try (InputStream in = HotLoop.class.getResourceAsStream("JavaFlightRecorderTest$HotLoop.class")) {
      bytes = in.readAllBytes();
    }
    ClassLoader loader = new ClassLoader(null) {
      @Override protected Class<?> findClass(String n) {
        return defineClass(n, bytes, 0, bytes.length);
      }
    };
    obj = loader.loadClass(name).getMethod("run").invoke(null);
  }

  public static class HotLoop {
    public static int run() {
      int sum = 0;
      for (int i = 0; i < 20_000; ++i) {
        sum += step(i % 50);
      }
      return sum;
    }

    private static int step(int n) {
      int sum = 0;
      for (int i = 0; i < n; ++i) {
        sum += i * 31 ^ sum;
      }
      return sum;
    }
  }

  @Test
  public void registryCloseStopsJfrRecording() throws Exception {
    Registry registry = new DefaultRegistry();
    Jmx.registerStandardMXBeans(registry);

    // The flight recorder stream runs on a dedicated "spectator-jfr" executor thread.
    assertTrue(waitFor(JavaFlightRecorderTest::jfrThreadRunning),
        "spectator-jfr thread should be running after registration");

    // Closing the registry should close the recording stream and shut down the executor,
    // releasing the resources that were previously leaked.
    registry.close();

    assertTrue(waitFor(() -> !jfrThreadRunning()),
        "spectator-jfr thread should stop after registry.close()");
    assertTrue(registry.state().isEmpty(), "registry state should be cleared after close");
  }

  private static boolean jfrThreadRunning() {
    return Thread.getAllStackTraces().keySet().stream()
        .anyMatch(t -> "spectator-jfr".equals(t.getName()) && t.isAlive());
  }

  private static boolean waitFor(BooleanSupplier condition) throws InterruptedException {
    for (int i = 0; i < 50 && !condition.getAsBoolean(); ++i) {
      Thread.sleep(100);
    }
    return condition.getAsBoolean();
  }

}
