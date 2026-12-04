# Gateway

[简体中文](README.md) | **English**

The gateway routes each request to its service by prefix and forwards the full path unchanged. The local setup does not implement authentication or service discovery.

- IDEA entry point: `com.nwpu.taobay.gateway.GatewayApplication`.
- Port: 8080 by default; override with SERVER_PORT.
- Implemented endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl gateway -am package`.
- [Service ownership and pending interfaces](../../docs/service-map.en.md).
