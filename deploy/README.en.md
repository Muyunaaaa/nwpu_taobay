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
