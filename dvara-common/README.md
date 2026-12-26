# dvara-common

Small helpers that the gateway's planes share. Nothing here serves a request on its own: the module
provides do-nothing defaults for three MCP extension points, a condition for data-plane beans, quiet
handling of clients that hang up mid-response, an HTTP client factory that never follows redirects,
extra trusted certificate authorities for the whole JVM, and a last-success gauge for scheduled jobs.

## Classes

| Class | What it does |
| --- | --- |
| `NoOpApprovalGate` | An `ApprovalGate` that never requires approval. `evaluate` returns `NOT_REQUIRED`, `recordDecision` does nothing, and `awaitDecision` returns `approve` at once. |
| `NoOpLoopDetector` | A `LoopDetector` that always returns `NO_LOOP`. |
| `NoOpMcpSessionTracker` | An `McpSessionTracker` for a build with nowhere to track sessions: records nothing, kills nothing, finds no session, and reports every session as not killed. |
| `SchedulerHealthGauges` | Records the last successful run of each scheduled job as the gauge `gateway_scheduler_last_success_timestamp_seconds{job}` (see [Metrics](#metrics)). |
| `NoRedirects` | Builds a `ClientHttpRequestFactory` on the JDK `HttpClient` that never follows a redirect, with an optional connect and read timeout. For clients that call a caller-supplied URL (MCP servers, REST bridges, health checks, tool sync, A2A peers), so a 3xx comes back to the caller as it is instead of taking the gateway to an address the egress check would refuse. |
| `ClientDisconnectAutoConfiguration` | Registers `ClientDisconnectExceptionResolver` in every servlet application, unless another bean of that type is present. |
| `ClientDisconnectExceptionResolver` | Runs ahead of the planes' exception resolvers (`PlaneExceptionResolver.ORDER - 50`). When the exception, or anything in its cause chain, is Spring's `AsyncRequestNotUsableException` or Tomcat's `ClientAbortException`, it logs the request at DEBUG and writes nothing. Every other exception passes through unchanged. |
| `ConditionalOnDataPlane` | Registers a bean only on an application without `META-INF/dvara/control-plane.marker` on its classpath: the exact inverse of `ConditionalOnControlPlane`. |
| `TrustedCertificates` | An `EnvironmentPostProcessor` that adds the operator's certificate authorities to the JVM's default trust at start-up, before any bean is built (see [Settings](#settings)). |

`ClientDisconnectAutoConfiguration` is listed in
`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`, and
`TrustedCertificates` in `META-INF/spring.factories`, so both apply to any application with this module
on its classpath.

## Settings

| Property | Environment variable | Default | Meaning |
| --- | --- | --- | --- |
| `dvara.tls.trusted-certificates` | `DVARA_TLS_TRUSTED_CERTIFICATES` | unset | One or more PEM files, comma separated, each holding one or more certificates. They are added to the JVM's own anchors (its `cacerts`, or `javax.net.ssl.trustStore` when set), not swapped in. |

Unset, nothing changes. A file that cannot be read, or that holds no certificate, stops the start with
an error naming the file.

The added trust reaches clients that use the JVM default: the JDK's clients, `HttpsURLConnection`,
`EgressGuardedHttp` without `tls(...)`, and a client that builds its own context with
`TrustedCertificates.defaultTrustManagers()`. A client given its own trust store (a provider's or an
A2A peer's, `dvara.llm-gateway.tls.*`, `a2a.tls.*`) is unchanged.

## Metrics

| Metric | Type | Meaning |
| --- | --- | --- |
| `gateway_scheduler_last_success_timestamp_seconds{job}` | Gauge | Unix epoch seconds of the last successful run of the scheduled job `job`. |

Each scheduled job calls `SchedulerHealthGauges.markSuccess(job)` at the end of a successful run. A
job's series appears only after its first successful run, so there is no false "stalled since 1970"
before then. A job that stops running keeps its last timestamp, so a stalled job shows up with an alert
such as:

```
time() - gateway_scheduler_last_success_timestamp_seconds > N
```

where `N` is a little more than the job's interval. With no `MeterRegistry`, `markSuccess` records
nothing.
