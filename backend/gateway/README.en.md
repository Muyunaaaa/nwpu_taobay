# Gateway

[简体中文](README.md) | **English**

The gateway routes each request to its service by prefix and forwards the full path unchanged. The local setup does not implement authentication or service discovery.

The gateway disables its local `FormContentFilter` to preserve PUT/PATCH/DELETE form bodies and the original query string for the target service to validate, preventing DELETE bodies from becoming query parameters. Deploy the matching gateway and product service together for product deletion. `ProductRouteTests` checks fixed-length and streamed DELETE form forwarding.

- IDEA entry point: `com.nwpu.taobay.gateway.GatewayApplication`.
- Port: 8080 by default; override with SERVER_PORT.
- Implemented endpoint: `GET /actuator/health`.
- Build from backend: `.\mvnw.cmd -pl gateway -am package`.
- [Service ownership and pending interfaces](../../docs/service-map.en.md).
