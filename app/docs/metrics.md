# Metrics

Scraped from `GET /internal/metrics`, published to Prometheus by the sidecar `expose` path on port
21510 (Consul meta `prom_port`, tag `prometheus-exporter`). The `carbonio-proxy` and
`carbonio-docs-editor` intentions deny `/internal`, so the endpoint is not reachable through the
public proxy or from the editor. Every series carries `service="carbonio-docs-connector"`.

The endpoint negotiates the format with the `Accept` header: a Prometheus scrape (text 0.0.4, which
is also what Prometheus 3's default `Accept` gets) receives `text/plain; version=0.0.4`; a request
without `Accept` or with `*/*` receives OpenMetrics (`application/openmetrics-text`, `_total` on the
sample lines only, body ending with `# EOF`). Series names are the same in both.

The counters are in-memory, per instance, start at 0 on every boot and every series exists from
startup. Each one is incremented only after the work it counts succeeded.

## Usage

docs-connector defines no usage gauges: usage comes from the counters below, read over the dashboard
range with `increase()` (or `rate()`). Distinct users cannot be derived from counters and are not
reported. `carbonio.metrics.usage.refresh-interval` is still set because the extension requires it
at build time.

## Counters

| Metric | Labels | Counted when |
| ------ | ------ | ------------ |
| `carbonio_docs_opens_total` | `type` (`document`, `spreadsheet`, `presentation`), `mode` (`edit`, `read_only`) | `GET /files/open/{nodeId}` produced the editor URL (answer 200 or 307). `type` comes from the mime type of the node. `mode` is `read_only` exactly when `permission=readonly` is in the URL: no write permission, a version was requested, or the owner is over quota; otherwise `edit`. Not counted: 403 (file too large), 404, 503 and any exception. 6 series |
| `carbonio_docs_creations_total` | `type` (`document`, `spreadsheet`, `presentation`), `format` (`odf`, `ooxml`) | `POST /files/create` uploaded the blank template to Files (answer 200). `LIBRE_*` is `odf`, `MS_*` is `ooxml`. Not counted: 404 and 422. 6 series |
| `carbonio_docs_saves_total` | `kind` (`overwrite`, `version`) | Files accepted the upload of `POST /wopi/{nodeId}/contents`. `overwrite` when the editor sent `X-COOL-WOPI-IsAutosave: true` (Files overwrites the current version), `version` otherwise. It is counted even if the later read of the node fails and the answer is 424. Not counted: a refused upload (413 over quota, 424), a missing node |

A WOPI save is counted per request, so one editing session produces many `overwrite` and few
`version` samples.

## Unexpected exceptions

| Metric | Labels | Meaning |
| ------ | ------ | ------- |
| `carbonio_unexpected_exceptions_total` | `api` (`rest`), `call`, `exception` | Exceptions no resource handled, turned into a plain 500 by the generic REST exception mapper. `call` is `<METHOD> <route template>`, the same template as the `uri` label of `http_server_requests_seconds_*` (for example `POST /wopi/{nodeId}/contents`); `UNKNOWN` when the route is unknown. `exception` is the simple class name of the exception that reached the mapper, after a one-level unwrap of its cause. The stack is logged at ERROR; message and stack are never exported. A series appears at its first occurrence (it is not created at startup) |

`WebApplicationException` keeps its own response and is not counted, so an unknown route (404), a
malformed path parameter or a wrong method (405) are not counted. The more specific built-in mappers
(request validation, JSON parsing, security) still win over the generic one and keep their status.

## Library metrics

- HTTP server: `http_server_requests_seconds_*` by `method`, `uri` (route template), `status`, `outcome`.
- Process: `process_resident_memory_bytes`, `process_virtual_memory_bytes` and the Quarkus JVM and
  system binders; the service runs as a native image, so some JVM series (JIT, class loading) are absent.

## Aggregation

The counters are per instance: sum them across instances with `sum(increase(<metric>[$__range]))` or
`sum(rate(...))`, for example `sum(increase(carbonio_docs_opens_total[$__range])) by (type, mode)`. A counter restarts at 0 when the process restarts, which `increase` handles.
