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
package com.netflix.spectator.ipc;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.netflix.spectator.api.BasicTag;
import com.netflix.spectator.api.DefaultRegistry;
import com.netflix.spectator.api.DistributionSummary;
import com.netflix.spectator.api.ManualClock;
import com.netflix.spectator.api.NoopRegistry;
import com.netflix.spectator.api.Registry;
import com.netflix.spectator.api.Utils;
import com.netflix.spectator.api.patterns.CardinalityLimiters;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.io.IOException;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertSame;

public class IpcLogEntryTest {

  private final ManualClock clock = new ManualClock();
  private final ObjectMapper mapper = new ObjectMapper();
  private final IpcLogEntry entry = new IpcLogEntry(clock);

  @BeforeEach
  public void before() {
    clock.setWallTime(0L);
    clock.setMonotonicTime(0L);
    entry.reset();
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> toMap(IpcLogEntry entry) {
    try {
      return (Map<String, Object>) mapper.readValue(entry.toString(), Map.class);
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  @Test
  public void startTime() {
    long expected = 1234567890L;
    clock.setWallTime(expected);
    long actual = (int) entry
        .markStart()
        .convert(this::toMap)
        .get("start");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void startTimeOnlyComputedLatency() {
    long expected = 157;
    long t = 1234567890L;
    clock.setMonotonicTime(TimeUnit.MILLISECONDS.toNanos(t));
    entry.markStart();
    clock.setMonotonicTime(TimeUnit.MILLISECONDS.toNanos(t + expected));
    double actual = (double) entry
        .convert(this::toMap)
        .get("latency");
    Assertions.assertEquals(expected / 1000.0, actual, 1e-12);
  }

  @Test
  public void latency() {
    long expected = 157L;
    double actual = (double) entry
        .withLatency(expected, TimeUnit.MILLISECONDS)
        .convert(this::toMap)
        .get("latency");
    Assertions.assertEquals(expected / 1000.0, actual, 1e-12);
  }

  @Test
  public void latencyAndStart() {
    long expected = 157L;
    long t = 1234567890L;
    clock.setWallTime(t);
    entry.markStart();
    clock.setWallTime(t + expected + 42);
    double actual = (double) entry
        .withLatency(expected, TimeUnit.MILLISECONDS)
        .convert(this::toMap)
        .get("latency");
    Assertions.assertEquals(expected / 1000.0, actual, 1e-12);
  }

  @Test
  public void owner() {
    String expected = "runtime";
    String actual = (String) entry
        .withOwner(expected)
        .convert(this::toMap)
        .get("owner");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void standardProtocol() {
    String expected = IpcProtocol.http_2.value();
    String actual = (String) entry
        .withProtocol(IpcProtocol.http_2)
        .convert(this::toMap)
        .get("protocol");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void customProtocol() {
    String expected = "nflx-proto";
    String actual = (String) entry
        .withProtocol(expected)
        .convert(this::toMap)
        .get("protocol");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void status() {
    String expected = IpcStatus.cancelled.value();
    String actual = (String) entry
        .withStatus(IpcStatus.cancelled)
        .convert(this::toMap)
        .get("status");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void statusDetail() {
    String expected = "connection_failed";
    String actual = (String) entry
        .withStatusDetail(expected)
        .convert(this::toMap)
        .get("statusDetail");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void exceptionClass() {
    IOException io = new IOException("host not found exception");
    String expected = "java.io.IOException";
    String actual = (String) entry
        .withException(io)
        .convert(this::toMap)
        .get("exceptionClass");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void exceptionMessage() {
    String expected = "host not found exception";
    IOException io = new IOException(expected);
    String actual = (String) entry
        .withException(io)
        .convert(this::toMap)
        .get("exceptionMessage");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void attempt() {
    String expected = IpcAttempt.third_up.value();
    String actual = (String) entry
        .withAttempt(7)
        .convert(this::toMap)
        .get("attempt");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void attemptFinal() {
    String expected = IpcAttemptFinal.is_true.value();
    String actual = (String) entry
        .withAttemptFinal(true)
        .convert(this::toMap)
        .get("attemptFinal");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void vip() {
    String expected = "www:7001";
    String actual = (String) entry
        .withVip(expected)
        .convert(this::toMap)
        .get("vip");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void endpoint() {
    String expected = "/api/v1/test";
    String actual = (String) entry
        .withEndpoint(expected)
        .convert(this::toMap)
        .get("endpoint");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void endpointViaUri() {
    String path = "/api/v1/1234567890";
    String actual = (String) entry
        .withUri(URI.create(path))
        .convert(this::toMap)
        .get("endpoint");
    Assertions.assertEquals("_api_v1_-", actual);
  }

  @Test
  public void endpointViaUri404() {
    String path = "/api/v1/1234567890";
    String actual = (String) entry
        .withUri(URI.create(path))
        .withHttpStatus(404)
        .convert(this::toMap)
        .get("endpoint");
    Assertions.assertEquals("unknown", actual);
  }

  @Test
  public void retryUsesHeaderAfterDerivedEndpoint() {
    entry.withUri(URI.create("/orders")).withHttpStatus(503);
    Assertions.assertEquals("_orders", toMap(entry).get("endpoint"));

    entry.resetForRetry();
    entry.withHttpStatus(200).addResponseHeader(NetflixHeader.Endpoint.headerName(), "listOrders");
    Assertions.assertEquals("listOrders", toMap(entry).get("endpoint"));
  }

  @Test
  public void retryUsesNewEndpointHeader() {
    entry.withHttpStatus(503).addResponseHeader(NetflixHeader.Endpoint.headerName(), "A");
    Assertions.assertEquals("A", toMap(entry).get("endpoint"));

    entry.resetForRetry();
    entry.withHttpStatus(200).addResponseHeader(NetflixHeader.Endpoint.headerName(), "B");
    Assertions.assertEquals("B", toMap(entry).get("endpoint"));
  }

  @Test
  public void retryUsesUnknownEndpointFor404() {
    entry.withUri(URI.create("/orders")).withHttpStatus(503);
    Assertions.assertEquals("_orders", toMap(entry).get("endpoint"));

    entry.resetForRetry();
    entry.withHttpStatus(404);
    Assertions.assertEquals("unknown", toMap(entry).get("endpoint"));
  }

  @Test
  public void retryPreservesExplicitEndpoint() {
    entry.withEndpoint("x").withHttpStatus(503);
    Assertions.assertEquals("x", toMap(entry).get("endpoint"));

    entry.resetForRetry();
    entry.withHttpStatus(200).addResponseHeader(NetflixHeader.Endpoint.headerName(), "B");
    Assertions.assertEquals("x", toMap(entry).get("endpoint"));
  }

  @Test
  public void resetClearsExplicitEndpointForSubsequentRetries() {
    entry.withEndpoint("x");
    entry.reset();
    entry.resetForRetry();
    Assertions.assertEquals("unknown", toMap(entry).get("endpoint"));
  }

  @Test
  public void method() {
    String expected = IpcMethod.get.value();
    String actual = (String) entry
        .withMethod(IpcMethod.get)
        .convert(this::toMap)
        .get("method");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void customMethod() {
    String expected = "websocket";
    String actual = (String) entry
        .withHttpMethod(expected)
        .convert(this::toMap)
        .get("method");
    Assertions.assertEquals("unknown", actual);
  }

  @Test
  public void parseHttpMethod() {
    Assertions.assertEquals(IpcMethod.get, IpcLogEntry.parseHttpMethod("GET"));
    Assertions.assertEquals(IpcMethod.get, IpcLogEntry.parseHttpMethod("get"));
    Assertions.assertEquals(IpcMethod.get, IpcLogEntry.parseHttpMethod("Get"));
    Assertions.assertEquals(IpcMethod.post, IpcLogEntry.parseHttpMethod("POST"));
    Assertions.assertEquals(IpcMethod.put, IpcLogEntry.parseHttpMethod("PUT"));
    Assertions.assertEquals(IpcMethod.patch, IpcLogEntry.parseHttpMethod("PATCH"));
    Assertions.assertEquals(IpcMethod.delete, IpcLogEntry.parseHttpMethod("DELETE"));
    Assertions.assertEquals(IpcMethod.options, IpcLogEntry.parseHttpMethod("OPTIONS"));
    Assertions.assertEquals(IpcMethod.query, IpcLogEntry.parseHttpMethod("QUERY"));
    Assertions.assertEquals(IpcMethod.unknown, IpcLogEntry.parseHttpMethod("HEAD"));
    Assertions.assertEquals(IpcMethod.unknown, IpcLogEntry.parseHttpMethod("TRACE"));
    Assertions.assertEquals(IpcMethod.unknown, IpcLogEntry.parseHttpMethod("CONNECT"));
    Assertions.assertEquals(IpcMethod.unknown, IpcLogEntry.parseHttpMethod(""));
    Assertions.assertEquals(IpcMethod.unknown, IpcLogEntry.parseHttpMethod(null));
  }

  @Test
  public void parseHttpMethodAllValues() {
    for (IpcMethod m : IpcMethod.values()) {
      Assertions.assertEquals(m, IpcLogEntry.parseHttpMethod(m.name()));
      Assertions.assertEquals(m, IpcLogEntry.parseHttpMethod(m.name().toUpperCase(Locale.US)));
    }
  }

  @Test
  public void clientNode() {
    String expected = "i-12345";
    String actual = (String) entry
        .withClientNode(expected)
        .convert(this::toMap)
        .get("clientNode");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void serverNode() {
    String expected = "i-12345";
    String actual = (String) entry
        .withServerNode(expected)
        .convert(this::toMap)
        .get("serverNode");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void addRequestZoneHeader() {
    Map<String, Object> map = entry
        .addRequestHeader(NetflixHeader.Zone.headerName(), "us-east-1e")
        .convert(this::toMap);
    Assertions.assertEquals("us-east-1", map.get("clientRegion"));
    Assertions.assertEquals("us-east-1e", map.get("clientZone"));
  }

  @Test
  public void addRequestZoneHeaderExplicitRegion() {
    Map<String, Object> map = entry
        .withClientRegion("us-west-1")
        .addRequestHeader(NetflixHeader.Zone.headerName(), "us-east-1e")
        .convert(this::toMap);
    Assertions.assertEquals("us-west-1", map.get("clientRegion"));
    Assertions.assertEquals("us-east-1e", map.get("clientZone"));
  }

  @Test
  public void addRequestZoneHeaderExplicitZone() {
    Map<String, Object> map = entry
        .withClientZone("us-west-1b")
        .addRequestHeader(NetflixHeader.Zone.headerName(), "us-east-1e")
        .convert(this::toMap);
    Assertions.assertEquals("us-west-1", map.get("clientRegion"));
    Assertions.assertEquals("us-west-1b", map.get("clientZone"));
  }

  @Test
  public void addResponseZoneHeader() {
    Map<String, Object> map = entry
        .addResponseHeader(NetflixHeader.Zone.headerName(), "us-east-1e")
        .convert(this::toMap);
    Assertions.assertEquals("us-east-1", map.get("serverRegion"));
    Assertions.assertEquals("us-east-1e", map.get("serverZone"));
  }

  @Test
  public void addResponseZoneHeaderExplicitRegion() {
    Map<String, Object> map = entry
        .withServerRegion("us-west-1")
        .addResponseHeader(NetflixHeader.Zone.headerName(), "us-east-1e")
        .convert(this::toMap);
    Assertions.assertEquals("us-west-1", map.get("serverRegion"));
    Assertions.assertEquals("us-east-1e", map.get("serverZone"));
  }

  @Test
  public void addResponseZoneHeaderExplicitZone() {
    Map<String, Object> map = entry
        .withServerZone("us-west-1b")
        .addResponseHeader(NetflixHeader.Zone.headerName(), "us-east-1e")
        .convert(this::toMap);
    Assertions.assertEquals("us-west-1", map.get("serverRegion"));
    Assertions.assertEquals("us-west-1b", map.get("serverZone"));
  }

  @Test
  public void addRequestAsgHeader() {
    Map<String, Object> map = entry
        .addRequestHeader(NetflixHeader.ASG.headerName(), "www-test-v011")
        .convert(this::toMap);
    Assertions.assertEquals("www", map.get("clientApp"));
    Assertions.assertEquals("www-test", map.get("clientCluster"));
    Assertions.assertEquals("www-test-v011", map.get("clientAsg"));
  }

  @Test
  public void addRequestAsgHeaderCaseSensitivty() {
    Map<String, Object> map = entry
        .addRequestHeader("netflix-asg", "www-test-v011")
        .convert(this::toMap);
    Assertions.assertEquals("www", map.get("clientApp"));
    Assertions.assertEquals("www-test", map.get("clientCluster"));
    Assertions.assertEquals("www-test-v011", map.get("clientAsg"));
  }

  @Test
  public void addRequestAsgHeaderExplicitApp() {
    Map<String, Object> map = entry
        .withClientApp("foo")
        .addRequestHeader(NetflixHeader.ASG.headerName(), "www-test-v011")
        .convert(this::toMap);
    Assertions.assertEquals("foo", map.get("clientApp"));
    Assertions.assertEquals("www-test", map.get("clientCluster"));
    Assertions.assertEquals("www-test-v011", map.get("clientAsg"));
  }

  @Test
  public void addRequestAsgHeaderExplicitCluster() {
    Map<String, Object> map = entry
        .withClientCluster("foo")
        .addRequestHeader(NetflixHeader.ASG.headerName(), "www-test-v011")
        .convert(this::toMap);
    Assertions.assertEquals("www", map.get("clientApp"));
    Assertions.assertEquals("foo", map.get("clientCluster"));
    Assertions.assertEquals("www-test-v011", map.get("clientAsg"));
  }

  @Test
  public void addRequestAsgHeaderExplicitAsg() {
    Map<String, Object> map = entry
        .withClientAsg("foo")
        .addRequestHeader(NetflixHeader.ASG.headerName(), "www-test-v011")
        .convert(this::toMap);
    Assertions.assertEquals("foo", map.get("clientApp"));
    Assertions.assertEquals("foo", map.get("clientCluster"));
    Assertions.assertEquals("foo", map.get("clientAsg"));
  }

  @Test
  public void addRequestContentLengthHeader() {
    Map<String, Object> map = entry
        .addRequestHeader("Content-Length", "123")
        .convert(this::toMap);
    Assertions.assertEquals(123, map.get("requestContentLength"));
  }

  @Test
  public void addRequestContentLengthHeaderExplicitPreferred() {
    Map<String, Object> map = entry
        .withRequestContentLength(456)
        .addRequestHeader("Content-Length", "123")
        .convert(this::toMap);
    Assertions.assertEquals(456, map.get("requestContentLength"));
  }

  @Test
  public void addRequestContentLengthHeaderInvalid() {
    Map<String, Object> map = entry
        .addRequestHeader("Content-Length", "foo")
        .convert(this::toMap);
    Assertions.assertNull(map.get("requestContentLength"));
  }

  @Test
  public void addResponseAsgHeader() {
    Map<String, Object> map = entry
        .addResponseHeader(NetflixHeader.ASG.headerName(), "www-test-v011")
        .convert(this::toMap);
    Assertions.assertEquals("www", map.get("serverApp"));
    Assertions.assertEquals("www-test", map.get("serverCluster"));
    Assertions.assertEquals("www-test-v011", map.get("serverAsg"));
  }

  @Test
  public void addResponseAsgHeaderCaseSensitivty() {
    Map<String, Object> map = entry
        .addResponseHeader("netflix-asg", "www-test-v011")
        .convert(this::toMap);
    Assertions.assertEquals("www", map.get("serverApp"));
    Assertions.assertEquals("www-test", map.get("serverCluster"));
    Assertions.assertEquals("www-test-v011", map.get("serverAsg"));
  }

  @Test
  public void addResponseAsgHeaderExplicitApp() {
    Map<String, Object> map = entry
        .withServerApp("foo")
        .addResponseHeader(NetflixHeader.ASG.headerName(), "www-test-v011")
        .convert(this::toMap);
    Assertions.assertEquals("foo", map.get("serverApp"));
    Assertions.assertEquals("www-test", map.get("serverCluster"));
    Assertions.assertEquals("www-test-v011", map.get("serverAsg"));
  }

  @Test
  public void addResponseAsgHeaderExplicitCluster() {
    Map<String, Object> map = entry
        .withServerCluster("foo")
        .addResponseHeader(NetflixHeader.ASG.headerName(), "www-test-v011")
        .convert(this::toMap);
    Assertions.assertEquals("www", map.get("serverApp"));
    Assertions.assertEquals("foo", map.get("serverCluster"));
    Assertions.assertEquals("www-test-v011", map.get("serverAsg"));
  }

  @Test
  public void addResponseAsgHeaderExplicitAsg() {
    Map<String, Object> map = entry
        .withServerAsg("foo")
        .addResponseHeader(NetflixHeader.ASG.headerName(), "www-test-v011")
        .convert(this::toMap);
    Assertions.assertEquals("foo", map.get("serverApp"));
    Assertions.assertEquals("foo", map.get("serverCluster"));
    Assertions.assertEquals("foo", map.get("serverAsg"));
  }

  @Test
  public void addRequestNodeHeader() {
    Map<String, Object> map = entry
        .addRequestHeader(NetflixHeader.Node.headerName(), "i-12345")
        .convert(this::toMap);
    Assertions.assertEquals("i-12345", map.get("clientNode"));
  }

  @Test
  public void addResponseNodeHeader() {
    Map<String, Object> map = entry
        .addResponseHeader(NetflixHeader.Node.headerName(), "i-12345")
        .convert(this::toMap);
    Assertions.assertEquals("i-12345", map.get("serverNode"));
  }

  @Test
  public void addRequestVipHeader() {
    Map<String, Object> map = entry
        .addRequestHeader(NetflixHeader.Vip.headerName(), "www:7001")
        .convert(this::toMap);
    Assertions.assertEquals("www:7001", map.get("vip"));
  }

  @Test
  public void addResponseEndpointHeader() {
    Map<String, Object> map = entry
        .addResponseHeader(NetflixHeader.Endpoint.headerName(), "/api/v1/test")
        .convert(this::toMap);
    Assertions.assertEquals("/api/v1/test", map.get("endpoint"));
  }

  @Test
  public void addResponseContentLengthHeader() {
    Map<String, Object> map = entry
        .addResponseHeader("Content-Length", "123")
        .convert(this::toMap);
    Assertions.assertEquals(123, map.get("responseContentLength"));
  }

  @Test
  public void addResponseContentLengthHeaderExplicitPreferred() {
    Map<String, Object> map = entry
        .withResponseContentLength(456)
        .addResponseHeader("Content-Length", "123")
        .convert(this::toMap);
    Assertions.assertEquals(456, map.get("responseContentLength"));
  }

  @Test
  public void addResponseContentLengthHeaderInvalid() {
    Map<String, Object> map = entry
        .addResponseHeader("Content-Length", "foo")
        .convert(this::toMap);
    Assertions.assertNull(map.get("responseContentLength"));
  }

  @Test
  public void source() {
    String expected = IpcSource.direct.value();
    String actual = (String) entry
        .withSource(IpcSource.direct)
        .convert(this::toMap).get("source");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void httpStatusOk() {
    String actual = (String) entry
        .withHttpStatus(200)
        .convert(this::toMap)
        .get("result");
    Assertions.assertEquals(IpcResult.success.value(), actual);
  }

  @Test
  public void httpStatus400() {
    String actual = (String) entry
        .withHttpStatus(400)
        .convert(this::toMap)
        .get("result");
    Assertions.assertEquals(IpcResult.failure.value(), actual);
  }

  @Test
  public void httpStatusWithExplicitResult() {
    String actual = (String) entry
        .withResult(IpcResult.failure)
        .withHttpStatus(200)
        .convert(this::toMap)
        .get("result");
    Assertions.assertEquals(IpcResult.failure.value(), actual);
  }

  @Test
  public void httpStatus429() {
    String actual = (String) entry
        .withHttpStatus(429)
        .convert(this::toMap)
        .get("status");
    Assertions.assertEquals(IpcStatus.throttled.value(), actual);
  }

  @Test
  public void httpStatus503() {
    String actual = (String) entry
        .withHttpStatus(503)
        .convert(this::toMap)
        .get("status");
    Assertions.assertEquals(IpcStatus.throttled.value(), actual);
  }

  @Test
  public void httpMethod() {
    String expected = "GET";
    String actual = (String) entry
        .withHttpMethod(expected)
        .convert(this::toMap)
        .get("method");
    Assertions.assertEquals(expected.toLowerCase(Locale.US), actual);
  }

  @Test
  public void uri() {
    String expected = "http://foo.com/api/v1/test";
    String actual = (String) entry
        .withUri(URI.create(expected))
        .convert(this::toMap)
        .get("uri");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void uriPath() {
    String expected = "http://foo.com/api/v1/test";
    String actual = (String) entry
        .withUri(URI.create(expected))
        .convert(this::toMap)
        .get("path");
    Assertions.assertEquals("/api/v1/test", actual);
  }

  @Test
  public void remoteAddress() {
    String expected = "123.45.67.89";
    String actual = (String) entry
        .withRemoteAddress(expected)
        .convert(this::toMap)
        .get("remoteAddress");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void remotePort() {
    int expected = 42;
    int actual = (int) entry
        .withRemotePort(expected)
        .convert(this::toMap)
        .get("remotePort");
    Assertions.assertEquals(expected, actual);
  }

  @SuppressWarnings("unchecked")
  @Test
  public void addTags() {
    Map<String, String> actual = (Map<String, String>) entry
        .addTag(new BasicTag("k1", "v1"))
        .addTag("k2", "v2")
        .convert(this::toMap)
        .get("additionalTags");
    Assertions.assertEquals(2, actual.size());
    Assertions.assertEquals("v1", actual.get("k1"));
    Assertions.assertEquals("v2", actual.get("k2"));
  }

  @SuppressWarnings("unchecked")
  @Test
  public void addLogTags() {
    Map<String, Object> map = entry
        .addLogTag(new BasicTag("k1", "v1"))
        .addLogTag("k2", "v2")
        .convert(this::toMap);
    Map<String, String> actual = (Map<String, String>) map.get("additionalLogTags");
    Assertions.assertEquals(2, actual.size());
    Assertions.assertEquals("v1", actual.get("k1"));
    Assertions.assertEquals("v2", actual.get("k2"));
    // Log tags must not leak into the metric tags map (empty maps are omitted from the JSON)
    Assertions.assertNull(map.get("additionalTags"));
  }

  @Test
  public void logTagsNotOnMetrics() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));
    logger.createClientEntry()
        .markStart()
        .addTag("metricTag", "a")
        .addLogTag("logTag", "b")
        .markEnd()
        .log();
    AtomicInteger count = new AtomicInteger();
    registry
        .counters()
        .filter(c -> "ipc.client.call".equals(c.id().name()))
        .forEach(c -> {
          count.incrementAndGet();
          Assertions.assertEquals("a", Utils.getTagValue(c.id(), "metricTag"));
          Assertions.assertNull(Utils.getTagValue(c.id(), "logTag"));
        });
    Assertions.assertTrue(count.get() > 0, "no ipc.client.call counters were checked");
  }

  @Test
  public void logTagsInMDC() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));
    IpcLogEntry logEntry = logger.createClientEntry()
        .addTag("metricTag", "a")
        .addLogTag("logTag", "b");
    try {
      logEntry.populateMDC();
      // Log tag is exposed via the MDC
      Assertions.assertEquals("b", MDC.get("logTag"));
      // Metric-only tags are not automatically placed in the MDC
      Assertions.assertNull(MDC.get("metricTag"));
    } finally {
      MDC.clear();
    }
  }

  @Test
  public void logTagOverridesStandardMDCKey() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));
    IpcLogEntry logEntry = logger.createClientEntry()
        .withEndpoint("standard")
        .addLogTag(IpcTagKey.endpoint.key(), "override");
    try {
      logEntry.populateMDC();
      // Explicit log tags are applied last so they take precedence over standard fields
      Assertions.assertEquals("override", MDC.get(IpcTagKey.endpoint.key()));
    } finally {
      MDC.clear();
    }
  }

  @Test
  public void regionFromZoneAWS() {
    String expected = "us-east-1";
    String actual = (String) entry
        .withClientZone(expected + "e")
        .convert(this::toMap)
        .get("clientRegion");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void regionFromZoneGCE() {
    String expected = "us-east1";
    String actual = (String) entry
        .withClientZone(expected + "-e")
        .convert(this::toMap)
        .get("clientRegion");
    Assertions.assertEquals(expected, actual);
  }

  @Test
  public void regionFromZoneUnknownShort() {
    String expected = "foo";
    String actual = (String) entry
        .withClientZone(expected)
        .convert(this::toMap)
        .get("clientRegion");
    Assertions.assertNull(actual);
  }

  @Test
  public void regionFromZoneUnknownLong() {
    String expected = "foobarbaz";
    String actual = (String) entry
        .withClientZone(expected)
        .convert(this::toMap)
        .get("clientRegion");
    Assertions.assertNull(actual);
  }

  @Test
  public void regionFromZoneAwsLocalZone() {
    String expected = "us-west-2-lax-1a";
    String actual = (String) entry
        .withClientZone(expected)
        .convert(this::toMap)
        .get("clientRegion");
    Assertions.assertEquals("us-west-2-lax-1", actual);
  }

  @SuppressWarnings("unchecked")
  @Test
  public void customHeaders() {
    List<Map<String, Object>> actual = (List<Map<String, Object>>) entry
        .addRequestHeader("foo", "bar")
        .addRequestHeader("foo", "bar2")
        .addRequestHeader("abc", "def")
        .convert(this::toMap)
        .get("requestHeaders");
    Assertions.assertEquals(3, actual.size());
  }

  @Test
  public void stringEscape() {
    for (char c = 0; c < 65535; ++c) {
      String actual = (String) entry
          .withStatusDetail("" + c)
          .convert(this::toMap)
          .get("statusDetail");
      if (actual.length() == 0) {
        Assertions.assertTrue(Character.isISOControl(c));
        Assertions.assertEquals("", actual);
      } else {
        Assertions.assertEquals("" + c, actual);
      }
      entry.reset();
    }
  }

  @Test
  public void requestContentLength() {
    long expected = 42L;
    Number actual = (Number) entry
        .withRequestContentLength(expected)
        .convert(this::toMap)
        .get("requestContentLength");
    Assertions.assertEquals(expected, actual.longValue());
  }

  @Test
  public void responseContentLength() {
    long expected = 42L;
    Number actual = (Number) entry
        .withResponseContentLength(expected)
        .convert(this::toMap)
        .get("responseContentLength");
    Assertions.assertEquals(expected, actual.longValue());
  }

  @Test
  public void keyLimiterDefault() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));
    for (int i = 0; i < 200; ++i) {
      logger.createClientEntry()
          .markStart()
          .addTag("id", Integer.toString(i))
          .markEnd()
          .log();
    }
    AtomicInteger count = new AtomicInteger();
    registry
        .counters()
        .filter(c -> "ipc.client.call".equals(c.id().name()))
        .forEach(c -> {
          count.incrementAndGet();
          String id = Utils.getTagValue(c.id(), "id");
          if (CardinalityLimiters.AUTO_ROLLUP.equals(id)) {
            Assertions.assertEquals(175, c.count());
          } else {
            Assertions.assertEquals(1, c.count());
          }
        });
    Assertions.assertEquals(26, count.get());
  }

  @Test
  public void keyLimiterCustom() {
    Map<String, String> props = Collections
        .singletonMap("spectator.ipc.cardinality-limit.id", "100");
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()), props::get);
    for (int i = 0; i < 200; ++i) {
      logger.createClientEntry()
          .markStart()
          .addTag("id", Integer.toString(i))
          .markEnd()
          .log();
    }
    AtomicInteger count = new AtomicInteger();
    registry
        .counters()
        .filter(c -> "ipc.client.call".equals(c.id().name()))
        .forEach(c -> {
          count.incrementAndGet();
          String id = Utils.getTagValue(c.id(), "id");
          if (CardinalityLimiters.AUTO_ROLLUP.equals(id)) {
            Assertions.assertEquals(100, c.count());
          } else {
            Assertions.assertEquals(1, c.count());
          }
        });
    Assertions.assertEquals(101, count.get());
  }

  @Test
  public void inflightRequests() {
    Registry registry = new DefaultRegistry(clock);
    DistributionSummary summary = registry.distributionSummary("ipc.client.inflight");
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));
    IpcLogEntry logEntry = logger.createClientEntry();

    Assertions.assertEquals(0L, summary.totalAmount());
    logEntry.markStart();
    Assertions.assertEquals(1L, summary.totalAmount());
    logEntry.markEnd();
    Assertions.assertEquals(1L, summary.totalAmount());
  }

  @Test
  public void inflightRequestsDisabled() {
    Map<String, String> props = Collections
        .singletonMap("spectator.ipc.inflight-metrics-enabled", "false");
    Registry registry = new DefaultRegistry(clock);
    DistributionSummary summary = registry.distributionSummary("ipc.client.inflight");
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()), props::get);
    IpcLogEntry logEntry = logger.createClientEntry();

    Assertions.assertEquals(0L, summary.totalAmount());
    logEntry.markStart();
    Assertions.assertEquals(0L, summary.totalAmount());
    logEntry.markEnd();
    Assertions.assertEquals(0L, summary.totalAmount());
  }

  @Test
  public void inflightRequestsMany() {
    Registry registry = new DefaultRegistry(clock);
    DistributionSummary summary = registry.distributionSummary("ipc.client.inflight");
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));

    for (int i = 0; i < 10; ++i) {
      logger.createClientEntry().markStart().markEnd();
    }
    Assertions.assertEquals((10 * 11) / 2, summary.totalAmount());
    Assertions.assertEquals(10L, summary.count());
  }

  @Test
  public void clientMetricsValidate() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));

    logger.createClientEntry()
        .withOwner("test")
        .markStart()
        .markEnd()
        .log();

    IpcMetric.validate(registry, true);
  }

  @Test
  public void clientMetricsValidateHttpSuccess() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));

    logger.createClientEntry()
        .withOwner("test")
        .markStart()
        .markEnd()
        .withHttpStatus(200)
        .withRequestContentLength(123)
        .withResponseContentLength(456)
        .log();

    IpcMetric.validate(registry, true);
  }

  @Test
  public void clientMetricsDisbled() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));

    logger.createClientEntry()
        .withOwner("test")
        .disableMetrics() // must be before markStart for inflight
        .markStart()
        .markEnd()
        .log();

    Assertions.assertEquals(0, registry.stream().count());
  }

  @Test
  public void serverMetricsValidate() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));

    logger.createServerEntry()
        .withOwner("test")
        .markStart()
        .markEnd()
        .log();

    IpcMetric.validate(registry);
  }

  @Test
  public void serverMetricsDisabled() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));

    logger.createServerEntry()
        .withOwner("test")
        .disableMetrics()
        .markStart()
        .markEnd()
        .log();

    Assertions.assertEquals(0, registry.stream().count());
  }

  @Test
  public void serverMetricsDisabledViaHeader() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));

    logger.createServerEntry()
        .withOwner("test")
        .addRequestHeader("netflix-ingress-common-ipc-metrics", "true")
        .markStart()
        .markEnd()
        .log();

    Assertions.assertEquals(0, registry.stream().count());
  }

  @Test
  public void serverMetricsDisabledReuseEntry() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));

    logger.createServerEntry()
        .withOwner("test")
        .addRequestHeader("netflix-ingress-common-ipc-metrics", "true")
        .markStart()
        .markEnd()
        .log();
    Assertions.assertEquals(0, registry.stream().count());

    logger.createServerEntry()
        .withOwner("test")
        .addRequestHeader("netflix-ingress-common-ipc-metrics", "false")
        .markStart()
        .markEnd()
        .log();
    Assertions.assertEquals(3, registry.stream().count());
  }

  @Test
  public void endpointUnknownIfNotSet() {
    Registry registry = new DefaultRegistry(clock);
    IpcLogger logger = new IpcLogger(registry, LoggerFactory.getLogger(getClass()));

    logger.createServerEntry()
        .withOwner("test")
        .markStart()
        .markEnd()
        .log();

    registry.counters().forEach(c -> {
      Assertions.assertEquals("unknown", Utils.getTagValue(c.id(), "ipc.endpoint"));
    });
  }

  @Test
  public void markNullLogger() {
    IpcLogEntry entry = new IpcLogEntry(clock)
        .withRegistry(new NoopRegistry());
    entry.markStart();
    assertSame(entry, entry.markEnd());
  }
}
