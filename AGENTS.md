# Development workflow

This repository is a Minecraft 1.20.1 Fabric project. Java and Gradle packaging must use `./dev.ps1` from the repository root so the Windows Java 17 and proxy setup is applied.

At the end of a development task, run `./dev.ps1 build` unless the task already uses a packaging command. Packaging commands automatically build with the next patch version and persist the version only after a successful Gradle run. The default development build omits the embedded offline browser bundle when no verified runtime input is available. The current version is stored in `gradle.properties` as `mod_version=x.y.z`.

Examples:

- `./dev.ps1 build` builds the newest version and updates `mod_version` after success.
- `./dev.ps1 releaseZip` builds the newest version and creates the distribution archive.
- `./dev.ps1 runClient` launches the development client without consuming a version.

After packaging, verify the generated artifact under `build/libs` and report its exact version.

