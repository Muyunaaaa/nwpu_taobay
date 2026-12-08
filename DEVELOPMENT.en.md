# Development and contribution guide

[简体中文](DEVELOPMENT.md) | **English**

[Project home](README.en.md). Follow these steps in order on your first visit.

<a id="start"></a>

## Check your environment

In Windows PowerShell:

```powershell
git --version
java -version
javac -version
```

Use JDK 17 or later, preferably JDK 21. For containers, install and start Docker Desktop. Run `docker version` to check both Client and Server, and `docker compose version` to check Compose. See [WSL releases](https://github.com/microsoft/WSL/releases) if needed. On Linux, install the corresponding packages for your distribution. The commands below target PowerShell on Windows.

## Clone the project

```powershell
git clone https://github.com/Muyunaaaa/nwpu_taobay.git
cd nwpu_taobay
```

## Repository structure

- [Backend](backend/README.en.md): the parent POM builds modules, the Maven Wrapper selects Maven, the gateway routes requests and ten independent Spring Boot services implement business operations.
- [Service ownership](docs/service-map.en.md): find the module responsible for each requirement. Original PDFs and images are in the same directory.
- [Deployment](deploy/README.en.md): Compose connects the packaged services and local infrastructure.
- [Testing](tests/README.en.md): acceptance notes; executable tests live under each module’s src/test.

## Set up IDEA

Open the repository in IntelliJ IDEA. The local setup scripts initialize deploy/.env, generate database passwords and configure the backend run environment. Do not commit this file. If editing passwords, keep the required length and use only letters and digits. Choose one approach:

1. Close IDEA and run `./scripts/dev/sync-idea-env.ps1` to configure its default Spring Boot launches. Reopen IDEA and run the application normally.
2. Run `./scripts/dev/setup-idea.ps1` to create a named **Taobay Local - XX** configuration per service. Select the generated configuration rather than the run button in the Java source.

## Build and run locally

From the repository root, build and run the product service:

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl services/product -am package
java -jar backend/services/product/target/product-service-0.0.1-SNAPSHOT.jar
```

In another terminal run `curl.exe http://localhost:9114/actuator/health`. To use Docker instead, build the JAR without launching it and run:

```powershell
docker compose -f deploy/compose.yaml up -d --build product
docker compose -f deploy/compose.yaml ps
```

For product and gateway together, use the following commands. Run the last line when you want to stop those two containers.

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl "services/product,gateway" -am package
docker compose -f deploy/compose.yaml up -d --build product gateway
docker compose -f deploy/compose.yaml stop product gateway
```

## Start a change

Create your personal branch from the remote master branch:

```powershell
git fetch origin
git switch -c xxx-dev origin/master
```

For subsequent changes, switch back to your branch and run `git fetch origin` followed by `git merge origin/master`. Do not develop directly on master.

## Run tests

The first command tests product; the second verifies the entire backend before submission.

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl services/product -am test
.\backend\mvnw.cmd -f backend/pom.xml verify
```

## Submit a contribution

Replace the paths, message and branch name in this example with your own:

```powershell
git status --short
git add -- backend/services/product
git diff --cached
git commit -m "feat(product): support product detail lookup"
git push -u origin xxx-dev
```

Open a GitHub pull request and wait for CI. If a check fails, read the failed step, fix the problem on the same branch and push again. If the workflow itself is faulty, explain why in the PR. Once checks pass, wait for maintainer review and merge.

When changing a Markdown guide, update its Chinese and English files in the same PR. Keep commands and links aligned and distinguish translated descriptions from original Chinese quotations.
