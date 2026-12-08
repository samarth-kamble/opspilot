# ADR 0001: Backend build foundation

- Date: 2026-12-08
- Status: Accepted; deployment approach superseded by [ADR 0002](0002-direct-microservices-foundation.md)

## Decision and evidence

Use `com.opspilot:opspilot:0.0.1-SNAPSHOT` as the root parent and aggregator,
with `pom` packaging and the following unchanged selections:

| Component | Version | Compatibility evidence |
| --- | --- | --- |
| Java | 27 | [Spring Boot requirements](https://docs.spring.io/spring-boot/system-requirements.html) state Boot 4.2.0 supports Java 17 through 27 and Maven 3.6.3 or later. |
| Spring Boot parent | 4.2.0 | [Release notes](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.2-Release-Notes). |
| Spring AI BOM | 2.1.0 | [GA announcement](https://spring.io/blog/2026/11/20/spring-ai-2-1-0-GA-available-now/) identifies Boot 4.2 as its baseline. |
| Spring Cloud BOM | 2026.0.0 | [GA announcement](https://spring.io/blog/2026/11/20/spring-cloud-2026-0-0-has-been-released/) states this release is based on Boot 4.2.0. |
| Maven | 3.10.0 | Installed version verified with `mvn --version`; pinned by the wrapper. |

The Cloud project overview's compatibility table still omits 2026.0; use the
specific GA announcement above as evidence for this release, not the older table.
Availability was checked directly against Maven Central for the
[Boot parent](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-starter-parent/4.2.0/spring-boot-starter-parent-4.2.0.pom),
[AI BOM](https://repo.maven.apache.org/maven2/org/springframework/ai/spring-ai-bom/2.1.0/spring-ai-bom-2.1.0.pom) and
[Cloud BOM](https://repo.maven.apache.org/maven2/org/springframework/cloud/spring-cloud-dependencies/2026.0.0/spring-cloud-dependencies-2026.0.0.pom).
All three returned HTTP 200. No milestone, snapshot or additional repositories
are needed for these release artifacts.

## Build responsibilities

Native Maven Multi-Module supplies standard dependency inheritance and reactor
ordering without another orchestration framework. It aligns with the agreed
Java backend and remains independent of pnpm's frontend workspaces.

The root inherits `spring-boot-starter-parent`, centralizes Java, UTF-8, BOM
versions and toolchain checks, and will aggregate only modules that actually
exist. It declares no runtime dependencies. At the time of this decision it had
no child modules; ADR 0002 registers seven independent applications.
Boot supplies compiler and test plugin management; its compiler release follows
`java.version`. Maven Enforcer 3.6.2 runs during `validate` and is inherited by
children: Java `[27,28)` and Maven `[3.10.0,3.11.0)`. The intentionally narrow
Maven range keeps builds on the verified 3.10 line; widening it requires review.

The Boot parent manages common dependencies; imported AI and Cloud BOMs manage
their respective stacks. Child modules declare only the dependencies they need,
omitting versions already managed by the parent. Avoid ad hoc transitive-version
overrides; evaluate overlapping BOM entries through the effective POM and later
module dependency trees. BOM imports do not install runtime features.

Future children inherit this root's coordinates with a suitable `relativePath`
(e.g. `../../pom.xml` for `services/<module>/pom.xml`). Add each actual module
path to the root's `modules` list when its implementation task is authorized.
Children own domain code, resources, tests and module-specific dependencies.
The original decision was to begin with a modular backend and separate AI worker
when appropriate. ADR 0002 supersedes that approach with seven independently
deployable applications, retaining the parent/child build responsibilities.

Only executable application children declare `spring-boot-maven-plugin`, opting
into Boot's managed repackage execution. The root and library children do not.

## Wrapper and maintenance

Generate the official [Maven Wrapper](https://maven.apache.org/tools/wrapper/)
with plugin 3.3.4, `-Dmaven=3.10.0 -Dtype=only-script`. Commit `mvnw`, `mvnw.cmd`
and `.mvn/wrapper/maven-wrapper.properties`; keep `mvnw` executable. The script-only
wrapper avoids a binary wrapper JAR and downloader source. The first wrapper run
needs network access to download Maven unless already cached; Maven also caches
build plugins and dependency metadata under the user's Maven home.

Java 27 is non-LTS. The [Oracle support roadmap](https://www.oracle.com/java/technologies/java-se-support-roadmap.html)
places its standard update window through March 2027. This does not constitute a
Homebrew support guarantee. Track JDK vendor updates and plan an explicit upgrade
or LTS decision before the chosen distribution stops receiving security updates.
Recheck Spring and build-tool compatibility for any change; do not silently
replace the selected Java version.

## Validation boundary

On 2026-12-08, `java --version` reported Homebrew 27.0.1.0.3; both `mvn --version`
and `./mvnw --version` reported Maven 3.10.0 on that JDK (macOS ARM64).
`./mvnw -B -ntp validate`, `./mvnw -B -ntp help:effective-pom` (output redirected
to a temporary file) and `./mvnw -B -ntp clean verify` all succeeded. Both Enforcer
rules passed. The effective POM confirmed Java release 27, compiler plugin 3.16.0,
Surefire/Failsafe 3.6.1, both selected BOMs' managed dependencies, and no active
Boot repackage execution. Maven resolved the Boot parent and both BOMs.

Initial sandboxed network and Maven cache-lock operations failed; rerunning with
approved network/cache access succeeded. These were environment restrictions,
not incompatibilities in the selected versions.

Root build validation establishes POM resolution, effective dependency/plugin
management and toolchain enforcement. It does not establish application startup,
Java source compilation, Spring AI/Ollama interoperability or runtime Spring Cloud
compatibility. At this decision's initial validation there were no application
modules or tests. Subsequent service validation is documented with ADR 0002.
