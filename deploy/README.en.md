# Local deployment

[简体中文](README.md) | **English**

Compose runs the packaged Java services and MySQL. On Windows, install and start Docker Desktop with a working WSL setup ([WSL releases](https://github.com/microsoft/WSL/releases)). Run `docker version` to check that both Client and Server respond.

## Configure the environment

Create deploy/.env before starting Compose. The [development guide](../DEVELOPMENT.en.md) describes the local setup scripts. For manual setup, choose a different random password of at least 24 letters and digits for each value. Replace every placeholder and keep the file private.

```dotenv
MYSQL_ROOT_PASSWORD=<root-password>
USER_DB_PASSWORD=<user-service-password>
AUTH_DB_PASSWORD=<auth-service-password>
```

## Start and stop

From the repository root, package the JARs first, then validate the configuration, start the containers, inspect them and stop them when finished:

```powershell
.\backend\mvnw.cmd -f backend/pom.xml package
docker compose --env-file deploy/.env -f deploy/compose.yaml config --quiet
docker compose --env-file deploy/.env -f deploy/compose.yaml up -d
docker compose --env-file deploy/.env -f deploy/compose.yaml ps
docker compose --env-file deploy/.env -f deploy/compose.yaml down
```

Linux-specific setup and production deployment are not yet documented.

## Optional registration infrastructure (translation of the Chinese README)

[Design §5.1/5.4.2 (pages 106–110)](../docs/网上商城系统--概要设计说明书.pdf#page=106) calls for Redis, Feign, biz SMS and a Meituan Leaf ID service. `compose.registration.yaml` adds Redis/Leaf and supplies service addresses, database settings and secrets for user/auth/biz. User waits for healthy dependencies. Product/gateway-only deployments do not need this override. Database fix PR #8 stays separate; the override also explicitly supplies the user database configuration needed for registration.

Add four independent random values of at least 32 letters/digits to the existing `deploy/.env`. Never commit real values:

```dotenv
LEAF_DB_PASSWORD=<leaf-database-password>
REGISTRATION_SERVICE_TOKEN=<shared-registration-service-token>
REGISTRATION_CODE_SECRET=<independent-code-hmac-secret>
LOGIN_SERVICE_TOKEN=<independent-login-service-token>
```

The local override fixes `LEAF_MEMBER_KEY` at `member`. Package the backend JARs as above, then run from the repository root:

```powershell
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml config --quiet
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml up --build -d mysql redis leaf auth user biz gateway
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml ps
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml down
```

An existing MySQL volume will not rerun initialization scripts. Before enabling Leaf for the first time, stop user and any other process writing member accounts, start MySQL with `LEAF_DB_PASSWORD`, and explicitly initialize Leaf:

```powershell
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml stop user leaf
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml up -d --wait mysql
docker compose --env-file deploy/.env -f deploy/compose.yaml -f deploy/compose.registration.yaml exec -T mysql bash /docker-entrypoint-initdb.d/02-create-leaf.sh
```

Then use the full startup command above. The script creates `taobay_leaf`, a `leaf_app` account restricted to SELECT/UPDATE on the allocation table, and the initial `member` segment. The first ID is at least 1000000 and higher than the largest existing member ID at initialization. Existing segments are never reset. The initial offset and step of 1000 are local implementation parameters, not values mandated by the PDFs. Rerunning does not change an existing database account's password; retain its original password. Backups must restore member data and Leaf allocation state together, with the allocation watermark above all issued IDs. Never delete the allocation table or reset `max_id`.

The Leaf image downloads upstream commit `86a6441d263497b9f9ee321de13422b9c63f0c06`, verifies the archive SHA-256, and compiles the unchanged `leaf-core` segment implementation and required types. The upstream license and provenance are included. Taobay supplies only a Java 17/Spring Boot 3.5 HTTP and connection-pool adapter, preserving `GET /api/segment/get/{key}`. It implements no replacement ID algorithm and enables no Snowflake/ZooKeeper components. This is a separate deployment build outside the backend Maven reactor; build it with `docker compose ... build leaf`. First builds require GitHub and Maven Central access.

Local endpoints are Redis at `127.0.0.1:6379` and Leaf at `127.0.0.1:9115`. Redis uses AOF with synchronous writes and a dedicated volume retained by ordinary `down`. Do not use `down -v` to clean active verification-code data. This configuration is for local development and provides no external Redis authentication. Production needs separate private networking, authentication/TLS and backup configuration.

The default deployment has no active sender (503). For an opt-in, single-recipient Aliyun live registration test, see [the runbook](live-sms.md). Healthy dependencies do not prove handset delivery.

## Shop account foundation (optional override)

`compose.multishop.yaml` enables the multishop `shop-db` profile and its independent database. Configure `MULTISHOP_DB_PASSWORD` and `LOGIN_SERVICE_TOKEN`, then follow the [shop service instructions](../backend/services/multishop/README.en.md#shop-staff-account-foundation-shop-db) to initialize an existing MySQL volume and start the service. This increment only provides internal credential verification; merchant login, slider verification, RBAC and external staff management endpoints remain pending. No default administrator is created.
