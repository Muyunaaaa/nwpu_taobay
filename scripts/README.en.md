# Development and runtime scripts

[简体中文](README.md) | **English** · [Tests](../tests/README.en.md)

Run commands from the repository root. Files in `lib/` are internal helpers loaded by entry scripts.

| Directory | Purpose | Example |
|---|---|---|
| `dev/` | Start individual services and configure IDEA | `./scripts/dev/dev.ps1 user` |
| `dev/lib/` | Shared service discovery and database environment functions | Loaded by development entry scripts |
| `registration/` | Initialize, prepare, start, inspect and stop the live SMS stack | `./scripts/registration/live-sms-stack.ps1 status` |
| `registration/lib/` | Image fallback and local Docker endpoint checks | Loaded by the stack entry script |
| `mysql/init/` | Database and Leaf segment initialization | Mounted into MySQL by Compose |

`./scripts/dev/setup-idea.ps1` generates named IDEA run configurations. `./scripts/dev/sync-idea-env.ps1` links existing configurations to the local environment file. These are alternative workflows; see the [development guide](../DEVELOPMENT.en.md).

The registration entry accepts `init`, `prepare`, `start`, `status`, `diagnose` and `stop`. Follow the [live SMS runbook](../deploy/live-sms.md). The potentially billable handset test is in `tests/manual/registration/test-live-registration.ps1`.

PowerShell files previously at the root of `scripts/` have moved; old paths are not retained as entry points. Database initialization paths, data volumes and local environment file locations are unchanged.
