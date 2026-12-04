# Testing and acceptance

[简体中文](README.md) | **English**

## GitHub CI

[Backend CI](../.github/workflows/backend-ci.yml) runs for pull requests and pushes to master. **Backend verification** uses JDK 17 to build and test the entire backend. It then builds product and gateway containers from the packaged JARs and checks their HTTP health endpoints. A Maven test separately checks that the gateway preserves request paths and query parameters. CI does not publish images or deploy the marketplace.

See the [development guide](../DEVELOPMENT.en.md) for local test commands.
