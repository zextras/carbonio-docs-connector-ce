# Default Configuration

## Sidecar Config

Overridable by `/etc/zextras/service-discover/carbonio-docs-connector.env`, one `KEY=value` per line.
Invalid values are ignored and the default is used.
The service-discover hcl is generated from a packaged template by `carbonio-docs-connector-setup`, which applies the changes: do not edit the hcl by hand.

| Key | Default | Description |
| --- | ------- | ----------- |
| `CHECK_TIMEOUT` | `1s` | Timeout of the Consul health check |
| `CHECK_INTERVAL` | `5s` | Interval between two Consul health checks |

## Logging Config

Logs are visible by default with `journalctl -u carbonio-docs-connector`.

Overridable by `/etc/carbonio/docs-connector/config.properties`

| Key | Default | Description |
| --- | ------- | ----------- |
| `quarkus.log.level` | `INFO` | Root log level: OFF, FATAL, ERROR, WARN, INFO, DEBUG, TRACE or ALL |
| `quarkus.log.console.format` | `%d{yyyy-MM-dd HH:mm:ss,SSS} %-5p [%c] (%t) %s%e%n` | Format of the console lines (journald); %d{...} sets the date and time |
| `quarkus.log.file.enabled` | `false` | Enables the log file |
| `quarkus.log.file.path` | `quarkus.log` | Path of the log file; must be absolute and writable by the user the service runs as, e.g. /var/log/carbonio/docs-connector/docs-connector.log; the relative default resolves against / and cannot be written |
| `quarkus.log.file.format` | `%d{yyyy-MM-dd HH:mm:ss,SSS} %h %N[%i] %-5p [%c{3.}] (%t) %s%e%n` | Format of the log file lines; %d{...} sets the date and time |
| `quarkus.log.file.rotation.max-file-size` | `10M` | Size at which the log file is rotated |
| `quarkus.log.file.rotation.max-backup-index` | `5` | Number of rotated log files kept |

## Networking Config

Overridable by `/etc/carbonio/docs-connector/config.properties`

| Key | Default | Description |
| --- | ------- | ----------- |
| `carbonio.files.host` | `127.78.0.13` | Host of the carbonio-files upstream (sidecar) |
| `carbonio.files.port` | `20000` | Port of the carbonio-files upstream (sidecar) |
| `carbonio.metrics.usage.refresh-interval` | `1h` | Refresh interval of every usage gauge. Read at startup: change it and restart. Quarkus duration such as 1h, 30m or PT6H, at least one second. Required when the service defines usage gauges |
| `carbonio.service-discover.host` | `127.0.0.1` | Host of the local Consul agent |
| `carbonio.service-discover.port` | `8500` | HTTP port of the local Consul agent |
| `carbonio.service.host` | `127.78.0.13` | Address the HTTP server of the service binds to |
| `carbonio.service.port` | `10000` | Port the HTTP server of the service listens on |
| `carbonio.user-management.host` | `127.78.0.13` | Host of the carbonio-user-management upstream (sidecar) |
| `carbonio.user-management.port` | `20001` | Port of the carbonio-user-management upstream (sidecar) |
| `carbonio.wopi.host` | `127.78.0.12` | Host carbonio-docs-editor uses to reach the WOPI API of this service (sidecar address) |
| `carbonio.wopi.port` | `20000` | Port carbonio-docs-editor uses to reach the WOPI API of this service (sidecar address) |

## Application Config

Overridable by Consul KV

| Key | Default | If not set | Description |
| --- | ------- | ---------- | ----------- |
| `carbonio-docs-connector/max-file-size-in-mb/document` | `50` |  | Max document file size, in MB |
| `carbonio-docs-connector/max-file-size-in-mb/presentation` | `100` |  | Max presentation file size, in MB |
| `carbonio-docs-connector/max-file-size-in-mb/spreadsheet` | `10` |  | Max spreadsheet file size, in MB |
| `carbonio-docs-connector/server/idle-timeout` | *(not set)* | Quarkus default: 30 minutes | Idle HTTP connection timeout, in seconds |
| `carbonio-docs-connector/server/max-connections` | *(not set)* | Quarkus default: no limit | Max concurrent HTTP connections accepted by the server |
| `carbonio-docs-connector/server/max-threads` | *(not set)* | Quarkus default: max(8 x CPUs, 200) | Max threads of the Quarkus worker pool that runs blocking HTTP endpoints and GraphQL; service-specific pools are not affected |
| `carbonio-docs-connector/server/queue-size` | *(not set)* | Quarkus default: unbounded | Max requests queued waiting for a Quarkus worker thread; service-specific pools are not affected |

