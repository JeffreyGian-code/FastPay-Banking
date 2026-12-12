# FastPay containerization Phase 3

**Handoff status.** The Docker implementation is in commit `cce5cc0` on `feat/containerization-readiness`. The local image builds and the isolated Compose stack runs. Phase 3 acceptance still depends on a successful full regression run on this candidate and review of the security scan findings. Start with [Resume here](#resume-here).

## Implementation

The starting checkout was clean at `b2cbf2db4fdb3102336c2e448805b59afc2d1fef`, the Phase 2 revision. The Maven project specifies Java 25 and Spring Boot 4.1.2. The checksum-verified Wrapper selects Maven 3.10.1. The existing Compose project is `fastpay` and uses MySQL 8.4 with `mysql-data`. The source contains Flyway V1–V4. The Phase 2 report records 244 passing tests as the baseline. The Phase 3 checks below use fresh build inputs and isolated database data.

| File | Phase 3 change |
| --- | --- |
| `Dockerfile` | Builds the executable JAR in a Java 25 JDK stage and copies the JAR into a Java 25 JRE stage. Sets a numeric runtime identity, a readiness probe and OCI version and revision metadata. |
| `.dockerignore` | Allows the Wrapper, POM and main source tree. Excludes local credentials, diagnostics, developer tooling, test outputs and prior build artifacts. |
| `compose.yaml` | Adds the backend, dependency health gating, loopback publication and runtime isolation. Retains the MySQL definition and named volume identity. |
| `pom.xml` | Gives Maven a fixed archive timestamp so ZIP entries can be reproduced across builds. |
| `.env.example`, `README.md` | Describe setup, independent credentials, both development workflows, operations, volume retention and isolated funding. |
| `CONTAINERIZATION_PHASE3_REPORT.md` | Records build and runtime evidence and the remaining release checks. |

### Base images and packaging

| Stage | Temurin tag | OCI image index digest |
| --- | --- | --- |
| Build | `25.0.5.1_2-jdk-noble` | `sha256:e1a6ad3d4280bd8c0e501c240b51c85534caf2322a2ae9156fc64ed263f3892f` |
| Runtime | `25.0.5.1_2-jre-noble` | `sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd` |

The published image indexes contain Linux amd64 and arm64/v8 manifests. The checks use Docker Desktop 4.88.1, Docker Engine 29.7.2 and Compose 5.4.0 on Linux amd64. Ubuntu Noble supplies the standard JVM environment, including Bash for the probe. Base image updates require reviewing new digests and rerunning verification. [Official Eclipse Temurin images](https://hub.docker.com/_/eclipse-temurin) · [Pinned JRE base Dockerfile](https://github.com/adoptium/containers/blob/096c19a394b8260a6e096b2a5766adbb13ed4ce1/25/jre/ubuntu/noble/Dockerfile)

The build mounts a reusable Maven cache during packaging. Source changes recompile the app while reusing eligible dependencies from the cache. The final image contains the JRE and a root-owned, mode `0444` JAR. Java runs as PID 1 through an exec-form entry point, with HotSpot's normal container detection. The runtime service uses UID and GID `10001`, a read-only root filesystem, a 64 MiB writable `/tmp` with `noexec,nosuid,nodev`, no Linux capabilities and `no-new-privileges`. Bash makes a bounded HTTP request to Actuator readiness using the installed base package. Docker applies the probe timeout. The image adds no OS packages.

The build pins its bases and Wrapper and fixes archive entry timestamps. Reproducing an artifact requires identical source bytes and resolved dependencies. The default local Docker exporter still records build metadata and provenance timestamps, which can make image identifiers differ across rebuilds. [Docker reproducible builds](https://docs.docker.com/build/building/reproducible-builds/)

### Compose and lifecycle

The default project network connects `backend` to `mysql:3306` using the Compose service name. Host clients use the backend's loopback mapping on port 8080 and the host-run app uses MySQL's loopback mapping on port 3307. MySQL's authenticated probe gates initial backend startup. Compose injects the application database user, password, JWT signing key and MPIN pepper at runtime. The root credential goes to MySQL only. Spring validates app credentials so the MySQL-only workflow can start with just the database settings.

The backend inherits the readiness probe. Liveness remains independent of MySQL. An unhealthy result updates Docker's status while the JVM can recover its database connections. The restart policy allows up to three retries for process failures. Compose gives the JVM 70 seconds for SIGTERM, allowing two 30-second Spring lifecycle phases and 10 seconds for teardown. Spring applies the timeout to each phase, so additional blocking phases or workload changes require a new stop-budget check. [Spring Boot graceful shutdown](https://docs.spring.io/spring-boot/4.1/reference/web/graceful-shutdown.html) · [Compose services reference](https://docs.docker.com/reference/compose-file/services/)

Phase 3 keeps the application API, authorization rules, migration SQL and transaction code at the Phase 2 revision. The Compose listener is local. The public production transfer POST restriction remains an ingress requirement. The developer volume `fastpay_mysql-data` stays under the original project name.

## Verification commands

Docker CLI calls used Docker Desktop's installed executable. For Compose checks a disposable project name and dynamically selected loopback ports were used. Credentials were generated for the run and passed through the environment. The commands below omit private values and use placeholders for temporary paths.

| Area | Commands executed |
| --- | --- |
| Repository | `git status --short --branch`, `git rev-parse HEAD`, `java -version`, `git diff --check` and a scoped `git diff --exit-code` for Java, migrations, tests, Wrapper files and the Windows launcher. |
| Bases and image | `docker version`, `docker compose version`, `docker buildx imagetools inspect eclipse-temurin:<tag>`, `docker build --no-cache --progress=plain …`, `docker compose build backend`, `docker image inspect`, `docker image save`, `docker run --rm --entrypoint sh …` and `docker create` / `docker cp` for JAR inspection. |
| Regression | In the pinned JDK image, `java -version`, `sh ./mvnw --version` and `sh ./mvnw -B -ntp clean verify`. The test container used the host Docker socket to start disposable sibling Testcontainers. The application image and Compose backend had no such mount. The retry used `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal` to reach the disposable published ports through Docker Desktop. [Testcontainers on Docker Desktop](https://java.testcontainers.org/supported_docker_environment/continuous_integration/dind_patterns/) |
| Compose and API | `docker compose --env-file <empty-file> -p <isolated-project> config --quiet` and `config --format json`, then `up --build --wait --wait-timeout 150`. Python made the loopback HTTP requests and used authenticated `docker compose exec -T mysql …` queries for Flyway and ledger checks. One-shot `docker compose run` commands exercised startup validation, production console restrictions and development funding. |
| Persistence and lifecycle | Scoped `docker compose up --no-deps --force-recreate --wait` for each service, `stop mysql`, `start mysql`, `stop backend`, plus `docker inspect`, `docker logs`, `docker stats --no-stream` and `docker events`. |
| Scanning | `docker scout version` and `docker scout cves --only-severity critical,high local://fastpay-backend:phase3-check`. Scout requested login. Trivy and `grype docker-archive:<path> --output json --file <path>` then used an archive produced by `docker image save`. |

## Image verification

- A clean `docker build --no-cache` compiled 45 main sources and produced a Spring Boot 4.1.2 executable JAR. The build transferred approximately 1.18 MB of context. The isolated Compose build supplied an OCI revision label with a `-dirty` suffix because the Phase 3 changes were in the working tree.
- The saved Compose image archive used manifest `sha256:2ae3b17e515913d4f3b94fcfee576547ff3baee4110540eb88ebc9339b74526b` and configuration `sha256:cd4b2f24b51bcf66cb6413d0daa2357eedeb5c5acbe7150e196c6d14f749a43b`. The Docker archive export was 246,778,368 bytes, including archive metadata.
- The two application layers contained only the root-owned `/app` directory and `/app/fastpay.jar`. The JAR was 154,443,999 bytes with SHA-256 `0c4cde502d97119420823097dfa286661209571963edc82aed97b19988a5a4f9`. Its manifest declares the Boot launcher and FastPay start class. It contains Java 25 bytecode, the current banking classes and 11 byte-matched resources including V1–V4 and the postal directory. The archive inspection found no local environment or secret-profile files, JUnit, Testcontainers or packaged Lombok. The saved image configuration had no configured application or database credentials.
- A separate BuildKit context test verified that the final `.dockerignore` admits representative Wrapper, migration, source and postal files and excludes synthetic keys, Maven settings, environment files, old JARs, test files and diagnostic dumps.
- The running candidate had the same filesystem layers as the scanned archive. Docker reported image ID `sha256:387cf2440e3098db72ac62ef1612f27f795a7f48072f0a4c07682587d34adffa` and size 246,759,336 bytes (235.3 MiB). Temurin reported Java `25.0.5.1+2`. A separate JVM invocation detected cgroup v2 and a 512 MiB test limit. The running container showed Java as PID 1, UID and GID 10001, zero effective capabilities and `NoNewPrivs=1`. The image had no `javac`, Maven, Docker client or build directory.

### Vulnerability scan

Grype 0.121.3 completed a local scan of the Docker archive using its advisory database built at 06:22 UTC on 12 December 2026. It reported **9 critical, 37 high, 129 medium, 12 low and 3 negligible matches**. These are package-to-advisory matches. One advisory can match several packages, and generic binary version matches can miss distro backports. Docker Scout required Docker Hub authentication. Trivy started a Java index download that was stopped after sustained stalls. [Grype release](https://github.com/anchore/grype/releases/tag/v0.121.3)

- Tomcat's published advisories confirm the packaged `11.0.27` is in the affected range for several findings. The scanner's critical matches include `CVE-2026-116561` and `CVE-2026-118028`. Apache ties those issues to Jakarta Authentication and RewriteValve configuration. The local app uses Spring Security and declares neither configuration. Review the full Tomcat advisory set and verify a patched dependency set before promotion. [Apache Tomcat 11 advisories](https://tomcat.apache.org/security-11.html)
- The Ubuntu packages contain `openssl` and `libssl3t64` at `3.0.13-0ubuntu3.17`. Generic matches based on `3.0.13` include `CVE-2025-15467`, which Ubuntu fixed in `3.0.13-0ubuntu3.7`. The image also contains `libc6` at `2.39-0ubuntu8.12`. Ubuntu identifies `2.39-0ubuntu8.13` as the Noble fix for `CVE-2026-136270`. Check the remaining binary matches against Ubuntu package advisories and refresh the base before production sign-off. [Ubuntu OpenSSL advisory](https://ubuntu.com/security/CVE-2025-15467) · [Ubuntu glibc security notice](https://ubuntu.com/security/notices/USN-9730-1)

## Container startup

On isolated project `fastpay-phase3-9ae0e684`, MySQL became healthy before the backend started. Docker recorded 0.70 seconds from MySQL healthy to backend start, then 20.71 seconds until backend healthy. The full cold stack reached healthy in 46.61 seconds with the image already cached, including MySQL initialization and Compose's build check. Spring reported 17.99 seconds for application startup. One idle `docker stats` sample measured 450.8 MiB of backend memory. These are single-machine local observations.

Docker Desktop began returning 500/502 errors during overlapping verification workloads. WSL showed a 3.8 GiB memory budget with its 1 GiB of swap fully used. The approved Docker Desktop restart timed out during stopping. The Docker Desktop WSL distribution was stopped, then Docker Desktop started and the Linux engine responded again. Subsequent Docker checks ran sequentially. No database volume was removed or reset.

## Application smoke results

- MySQL's authenticated probe gated the backend startup. The image applied Flyway V1–V4 to an empty schema, initialized Hibernate with schema validation enabled, and returned status-only `UP` from liveness and readiness.
- The app rejected a missing JWT key, a missing datasource password and a malformed MPIN pepper. The local developer console was available. Both `prod,dev` and `production,dev` rejected GET and HEAD for all three console assets and rejected the one-shot funding command. The default profile also rejected the funding command when explicitly enabled. The separate `dev` command funded only a synthetic account.
- Two synthetic users registered, logged in and onboarded using live policy and postal data. Each opened at zero balance. Protected reads rejected missing and tampered JWTs, and the transfer route rejected an unauthenticated request. After INR 500.00 in synthetic funding and an INR 125.50 transfer, the two customer balances were INR 374.50 and INR 125.50. History showed the expected directions. An identical idempotency replay returned the same receipt, and a changed amount on the same key returned `409`. SQL checks found two transfers total, matching incoming and outgoing totals, and all balances reconciled to opening balances plus ledger movement.

## Persistence and lifecycle

Replacing the backend and then replacing MySQL changed each container ID. MySQL reattached the original isolated named volume. The original JWTs, balances, histories, receipt replay, paired ledger entries and Flyway V1–V4 history survived both replacements.

Stopping MySQL produced readiness HTTP `503` with `DOWN` while liveness stayed at HTTP `200` with `UP`. Docker marked the backend unhealthy. After MySQL started again, the same backend process recovered and Docker returned it to healthy. The first observed `503` was 30.04 seconds after the stop command completed. The first observed `200` was 3.60 seconds after the start command completed. Ledger and replay checks passed again after recovery.

Normal idle shutdown took 0.61 seconds. Docker recorded signal 15 and exit code 143. Spring logged completion of graceful web shutdown and Hikari pool shutdown. Docker recorded no signal 9.

For the host workflow, `docker compose up -d --wait mysql` succeeded with only the database settings and the Compose backend stopped. The extracted executable ran on the host using the loopback JDBC defaults and returned the expected balance with the same token. The final isolated teardown succeeded using plain `docker compose down` and retained `fastpay-phase3-9ae0e684_mysql-data`.

## Regression results

| Attempt | Result |
| --- | --- |
| Phase 2 approved baseline | 244 passed with zero failures, errors or skips. This is historical evidence. |
| Phase 3 pinned JDK run | Maven discovered all 244 tests. Surefire reported 0 assertion failures, 96 errors and 0 skipped because the JVM could not reach Ryuk at the default Docker bridge address. |
| Phase 3 Docker Desktop host override | The retry set `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal`. Docker Desktop became unresponsive and the Docker client exited with an unexpected EOF before Maven produced the final results. |

## Resume here

1. Run the full `sh ./mvnw -B -ntp clean verify` suite in a clean source copy with Java 25 and a healthy Linux Docker engine. To match the image precisely, use the pinned Temurin JDK above. A dedicated test runner may use the host engine for sibling Testcontainers. On Docker Desktop, use `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal` if running Maven inside that test runner. Run this separately from smoke checks and scanner jobs on memory-constrained Docker Desktop. Retain the Surefire totals and the executable JAR SHA-256. All 244 tests must pass without skips. Compare the tested executable with the one extracted from the image.
2. Repeat the image smoke and lifecycle checks in a fresh Compose project if the image contents, application dependencies or base digest change. Use the isolated funding workflow in the README with private generated settings and dedicated loopback ports. Compare the users, balances, history, ledger and original token after replacing each container separately while retaining the test volume. Stop and restore MySQL while the backend runs, then record liveness, readiness, recovery and a normal SIGTERM shutdown.
3. Before production sign-off, triage the remaining Grype matches against Ubuntu and Apache advisories. Select a patched base and Tomcat dependency set where needed, then rebuild, rescan and rerun both verification suites. The current tag is a local candidate.
4. After Phase 3 review, leave the public production transfer gate in place. Phase 4 covers shutdown while requests are in flight, forced termination around a transfer commit, loss of the response after commit and same-key retry, resource limits under sustained load, and migration and restore rehearsals. The normal idle shutdown test does not cover those cases.

## Acceptance at handoff

| Criterion | Status |
| --- | --- |
| 1. Versioned image with a clean source build and security sign-off | Source build and local image hardening verified. Image promotion requires advisory triage and a patched candidate where applicable. |
| 2. Non-root runtime | Verified at runtime as UID/GID 10001. |
| 3–5. Separate services, Docker DNS and external credentials | Verified in an isolated Compose stack, including the startup dependency and backend credential scope. |
| 6. Persistence across replacement | Verified for both containers using the same isolated MySQL volume. |
| 7–8. Database recovery and normal shutdown | Verified on the running image. |
| 9. Application smoke tests | Registration, login, onboarding, authenticated and unauthorized paths, synthetic funding and transfer, history, replay and ledger passed on the actual image. |
| 10. Complete regression suite | Open. Resume with the pinned JDK and a healthy Docker engine. |
| 11. Host development workflow | MySQL-only startup and host JAR verified. The Windows launcher remains available. |
| 12. Setup and operations | Documented in the README and this handoff. |

**Phase 4 readiness.** Review this local implementation after the remaining Phase 3 gates close. Image promotion and AWS deployment require a separate review.
