# Dependency fixes in pom.xml

What the POM overrides, pins, excludes and bans, and why. Scanner: Sonatype.

## Versions

| Component | Version | Note |
|---|---|---|
| Spring Boot | 4.2.0 | latest |
| Java | 21 | required by Hive 4.2 ([code migration](code-migration.md#1-hiveconf-class-file-has-wrong-version-650)) |
| Tomcat | **11.0.29** (override) | Boot 4.2.0 ships 11.0.27, flagged by Sonatype |
| Hadoop | 3.5.0 | all Hadoop jars pinned to it |
| Hive | 4.2.1 | `hive-jdbc`, `hive-metastore`, `hive-exec`, `hive-cli` |
| HCatalog (`hive-hcatalog-core`) | **4.2.0** | no 4.2.1 published; its Hive jars pinned to 4.2.1 |
| Oozie (`oozie-client`) | 5.2.1 | last release, the project is retired |
| Spark (`spark-core`, `spark-sql`, Scala 2.13) | 4.3.0 | to confirm whether the real project uses it |

## Overriding a version managed by Spring Boot

```xml
<tomcat.version>11.0.29</tomcat.version>
```

- Works only when the POM **inherits** `spring-boot-starter-parent`. With `spring-boot-dependencies` imported as a BOM,
  properties don't apply: import the library's own BOM before Boot's, or pin the artifacts.
- Stay on the same line (11.0.x): patch bumps are supported, other minors are not.
- **Remove it** when Boot ships the fix (Boot ≥ 4.2.1 is expected to): a forgotten override can later *downgrade* the
  library.
- The CI smoke test checks `Starting Servlet engine: [Apache Tomcat/11.0.29]`: update it with the override.

## Keeping one version per library: dependencyManagement

Hive and HCatalog bring other Hive and Hadoop jars at older versions (Hive 4.2.0, Hadoop 3.4.1, and `hadoop-auth`
**2.6.0** from 2014 via `oozie-client`). Neither Hive nor Hadoop publishes a BOM, and importing Hive's parent POM would
also override Boot's third-party versions, so `<dependencyManagement>` pins each one:

- Hive → `${hive.version}`: `hive-service`, `hive-llap-server`, `hive-llap-common:tests`, `hive-hplsql`
- Hadoop → `${hadoop.version}`: `hadoop-auth`, `hadoop-hdfs`, `hadoop-archives`, `hadoop-registry`,
  `hadoop-yarn-registry`, `hadoop-yarn-server-{common,resourcemanager,applicationhistoryservice,web-proxy}`

Check: `mvn dependency:tree | grep -E "org.apache.(hive|hadoop)"` should show a single version for each.

## Exclusions

**Rule:** when a jar can arrive through several direct dependencies, exclude on its managed entry in
`<dependencyManagement>`: Maven then applies it on every path. An exclusion on one direct dependency stops working as
soon as another path becomes the nearest (seen when `hive-cli` became direct).

| Excluded | Brought by | Why |
|---|---|---|
| `reload4j`, `slf4j-reload4j` | `hadoop-client`, `hadoop-auth` (managed), HCatalog | Log4j 1 fork: we log through Log4j 2 |
| `slf4j-log4j12` | HCatalog | SLF4J 1 binding to Log4j 1 |
| `log4j-slf4j-impl` | `hive-jdbc`, `hive-metastore`, `hive-exec` | SLF4J 1.x binding: we use `log4j-slf4j2-impl` |
| `slf4j-simple` | `oozie-client` | second SLF4J provider: it won and the app's logs bypassed Log4j 2 |
| `org.eclipse.jetty:apache-jsp` | `hive-service` (managed) | Jetty 9 JSP + Tomcat 8.5 Jasper copies: registers as Tomcat's JULI logger, needs a Jetty 9 class missing under Boot's Jetty 12, so **Tomcat failed to start** (`NoClassDefFoundError: org/eclipse/jetty/util/log/Log`) |

Kept on purpose: `log4j-1.2-api` (via `hive-exec`). It is Log4j 2's bridge for the old `org.apache.log4j` API, which
Hive still calls; `LoggingBackendTest` checks those classes come from the bridge, not from Log4j 1.

## Enforcer bans

`maven-enforcer-plugin` fails the build if any of these come back, on any path: Log4j 1, reload4j, Logback,
`spring-boot-starter-logging`, the SLF4J 1 API and bindings, other SLF4J providers (`slf4j-simple`, `slf4j-jdk14`,
`slf4j-nop`), `org.eclipse.jetty:apache-jsp`, `org.mortbay.jasper:*`. It also requires a single version of each
SLF4J / Log4j artifact.

## Sonatype findings: how to decide

1. **ID:** `CVE-…` is public; `sonatype-…` is Sonatype's own research, sometimes with no fixed version at all (then a
   waiver is the only way out).
2. **Recommended version** in the report: if it exists, override or pin to it.
3. **Dependency path:** decides between a version override (Boot-managed), a `dependencyManagement` pin, or an
   exclusion (not needed at all).
4. **Exploit conditions:** if they don't apply, waive it, scoped to this application, component and version, with an
   expiry date.

Fat jars (`hive-exec` by default) bundle copies of other libraries: Sonatype sees them, but exclusions and overrides
can't change them. The usual fix is `hive-exec` with the `core` classifier plus the real dependencies.
