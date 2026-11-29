# PS-001 PlaySlot development environment check

Checked on 29 November 2026 in the Codex PowerShell session. The workspace contains engineering documentation and skills. There is no Maven project, Maven Wrapper, frontend manifest, Compose file, or Git metadata in this checkout. Tool versions and port assignments are therefore setup recommendations pending project configuration. [PlaySlot project baseline](../PROJECT-CONTEXT.md)

## Host and tool inventory

| Prerequisite | Observed state | Setup action |
|---|---|---|
| Windows and CPU | Windows 11 Home 25H2, build 26200, x64 OS and shell. Intel Core i5-8250U, eight logical processors visible to the shell. About 21 GiB free on C:. | Use x64 installers. Confirm available RAM and firmware virtualization before choosing a container runtime. [Windows release information](https://learn.microsoft.com/en-us/windows/release-health/windows11-release-information) |
| Java 21 JDK | Eclipse Temurin `21.0.12.1` is active for both `java` and `javac`. `JAVA_HOME` points to that JDK. | Ready for PlaySlot. Confirm Maven uses the same JDK after setup. |
| Other Java runtimes | Oracle JDK `15.0.1`, Oracle JDK `8u5`, and Android Studio's bundled OpenJDK `21.0.4` all report versions. Oracle JRE `8u271` is registered, but the System32 Java launcher fails to find its `jvm.cfg`. | Keep Temurin 21 first for PlaySlot builds and leave legacy installations alone. |
| Maven | `mvn` is absent from PATH and the workspace has no wrapper. | Install Apache Maven and add its `bin` directory to PATH when approved. Use the project's pinned wrapper when one is added. [Apache Maven installation](https://maven.apache.org/install.html) |
| Node.js and npm | Codex bundles Node `v24.22.3`. npm is absent from PATH, and no standalone Node installation was detected in the checked locations. | Install a Windows x64 Node.js LTS distribution with npm. Follow the frontend's version pin once available. [Node.js downloads](https://nodejs.org/en/download) |
| Git | Codex uses `2.56.0.windows.4`. Standalone Git for Windows `2.27.0.windows.1` is also installed. | Git works in Codex. Update the standalone copy if used for development outside Codex. Obtain the actual Git checkout when source control work begins. [Git for Windows installation](https://git-scm.com/install/windows) |
| WSL 2, Docker, and Compose | `wsl.exe` reports WSL is uninstalled. Docker and standalone Compose are absent from PATH. Docker Desktop was not detected in its standard install locations or in the installer registry checked. | Provision a supported Linux container environment with Docker Engine and the `docker compose` plugin. For local setup, verify virtualization and install WSL 2 after approval. Docker's published Windows requirements list Pro, Enterprise, and Education, so confirm support for this Home host before selecting Docker Desktop, or use a supported Linux development environment. [Microsoft WSL setup](https://learn.microsoft.com/en-us/windows/wsl/install) · [Docker Desktop requirements](https://docs.docker.com/desktop/setup/install/windows-install/) · [Compose installation](https://docs.docker.com/compose/install/) |
| PostgreSQL with PostGIS and Redis | `psql` and `redis-cli` are absent from PATH. No TCP listener was observed on `5432` or `6379`. Service readiness is unverified. | Run a PostgreSQL image with PostGIS and a Redis image once the project pins versions. Confirm `SELECT PostGIS_Version()` and a Redis `PING` using the running services. Native CLI installs are optional when using container clients. |
| Android tooling | Android Studio `2024.2` is installed. The SDK directory exists, but this session was denied access to its contents and could not verify ADB. `adb` is absent from PATH, and SDK environment variables are unset. | Use Android Studio's SDK Manager to verify the project's SDK platform, build-tools, platform-tools, and a device or emulator. Use the project's Gradle wrapper when available. React Native tooling applies when explicitly scoped, and local iOS builds require macOS with Xcode. [Android Studio](https://developer.android.com/studio) · [React Native environment setup](https://reactnative.dev/docs/set-up-your-environment) |

Spring Boot, Spring Security, Flyway, JUnit, Mockito, and Testcontainers are Maven dependencies once a `pom.xml` exists. React and TypeScript are frontend dependencies once a package manifest exists. Testcontainers also needs access to a working Docker API. Razorpay test access is needed for provider sandbox checks. GitHub Actions and AWS access apply to CI and deployment work. AWS CLI and Terraform are absent from PATH and are only needed locally when that work calls for them. No provider credentials or account access were inspected.

## Local TCP ports

`netstat -ano` identified listeners. Temporary exclusive binds tested the candidate ports on both IPv4 and IPv6 and released them immediately. `netsh` returned no TCP exclusion ranges. Availability is a snapshot and should be rechecked before starting services.

| Candidate use | TCP ports available at inspection |
|---|---|
| React web development or preview | `3000`, `5173`, `4173` |
| PostgreSQL host port | `5432`, `5433` |
| Redis host port | `6379`, `6380` |
| Spring Boot alternative | `8082` |
| React Native Metro if scoped | `8081` |
| Local HTTPS if needed | `8443` |

**TCP `8080` is occupied.** Both IPv4 and IPv6 have a listener and both bind attempts failed. Use `8082` for a local backend when `8080` remains occupied. These are suggested host ports pending project configuration.

## Verification after approved setup

From a fresh PowerShell session, run `java -version`, `javac -version`, `mvn -version`, `node --version`, `npm.cmd --version`, and `git --version`. Verify the container server and Compose with `docker version`, `docker info`, and `docker compose version`. When application manifests and service definitions exist, verify PostGIS, Redis, and a representative Testcontainers integration test. For Android work, verify `adb version` and device or emulator availability.

No software was installed and no system settings were changed. Docker hardware readiness, Android SDK package versions, and application builds remain unverified.
