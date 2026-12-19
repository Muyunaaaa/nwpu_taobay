# Backend development

[简体中文](README.md) | **English**

Use JDK 17 or 21. Open the repository in IDEA, link this directory’s pom.xml, reload Maven and use the same JDK for the project and Maven runner. Run the following commands from backend; the first build needs network access.

## Run product first

Run ProductApplication in IDEA and open http://localhost:9114/actuator/health. Expect UP. Product does not require the gateway or Docker to run its health endpoint. Changes can be deployed without restarting other modules. See the [service directory](../docs/service-map.en.md) for ports.

```powershell
.\mvnw.cmd -pl services/product -am package
java -jar services/product/target/product-service-0.0.1-SNAPSHOT.jar
```

To test and package everything, run `.\mvnw.cmd package`. On Linux or macOS use `sh ./mvnw`. The parent is not runnable; each Dockerfile copies its module’s JAR from target, so package before building images.

## Inside a module

Production classes live under src/main/java/com/nwpu/taobay, beneath the application root package. src/main/resources/application.yml holds the service name, port and local settings. HTTP health tests live in src/test/java and start the application on a random port.

Auth and user require database passwords and a reachable MySQL database at runtime. Product, multishop, and RBAC enable database-backed features through optional profiles. Database tests in these five services use temporary MySQL 8.4 instances; auth session and slider tests also use Redis. Testcontainers starts these dependencies and requires a working Docker-compatible container runtime without loading deploy/.env. See the [test guide](../tests/README.en.md).

## Gateway

GatewayApplication listens on port 8080 and forwards ten path prefixes unchanged. Override product’s destination with PRODUCT_URL. The gateway health endpoint reports its own state, not the health of all downstream services. Not all path families are implemented; missing APIs can return 404. Member and merchant APIs enforce authentication within their services. Platform identity, full permissions, and production gateway protection still need work; do not expose the local gateway publicly.
