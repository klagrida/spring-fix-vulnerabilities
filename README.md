# spring-fix-vulnerabilities

A sandbox for reproducing and fixing dependency vulnerabilities (Hadoop, Hive, Oozie, Spark…) outside the real
project, on a small Spring Boot app.

It starts from the `boot4-upgrade` branch of [log4j-migration](https://github.com/klagrida/log4j-migration), which
documents how the app got here (Log4j 1 → Log4j 2, then Spring Boot 2.7 → 4).

📖 Notes from fixing the real project:

- [Code migration](docs/code-migration.md): compile and runtime errors after Hive 3 → 4.2 / Java 21 (`HiveConf` class version,
  DBCP → DBCP2, `IMetaStoreClient.compact2`, Netty 3 `HttpResponseStatus`), the Jetty `NoClassDefFoundError` at startup, and their fixes.
- [Dependency fixes](docs/dependencies.md): what `pom.xml` overrides, pins, excludes and bans, and how to decide on a
  Sonatype finding.

## Stack

- Spring Boot **4.2.0**, Java **21+** (Hive 4.2 is compiled for Java 21)
- Spring MVC on embedded **Tomcat 11.0.29**: Boot 4.2.0 ships 11.0.27, flagged by Sonatype, so `pom.xml` overrides
  `tomcat.version`. Remove the override once Boot ships Tomcat ≥ 11.0.29, or it would downgrade Tomcat.
- SLF4J 2 → `log4j-slf4j2-impl` → **Log4j 2.26.1**, configured in `log4j2-spring.xml`
- Spring Data JPA + Hibernate 7 on PostgreSQL, schema managed by Flyway (`src/main/resources/db/migration`)
- Lombok
- Big-data stack, latest releases: Hadoop **3.5.0** (`hadoop-client`; the Hadoop jars that Hive and Oozie bring at
  older versions are pinned to 3.5.0 in `dependencyManagement`), Hive **4.2.1** (`hive-jdbc`,
  `hive-metastore`, `hive-exec`, `hive-cli`; `hive-hcatalog-core` **4.2.0**, the latest published, with its Hive jars pinned to
  4.2.1 in `dependencyManagement`), Oozie **5.2.1** (`oozie-client`), Spark **4.3.0** (`spark-core`/`spark-sql`,
  Scala 2.13). Their logging backends are excluded (reload4j, `slf4j-reload4j`, `log4j-slf4j-impl`,
  `slf4j-simple`); Hive's Log4j 1 API calls go to Log4j 2 through the `log4j-1.2-api` bridge. Jetty 9's
  `apache-jsp` (HiveServer2 web UI) is excluded on the managed `hive-service` entry, so on every path, and banned: it takes over Tomcat's JULI logging and Tomcat fails
  to start.

## What's in it

- `CustomerService` logs through the SLF4J API (DEBUG/INFO/WARN with exception, MDC `traceId`).
- `log4j2-spring.xml` with three appenders:
  - `CONSOLE` – `Console`
  - `FILE` – `RollingFile` → `logs/app.log`
  - `DB` – custom `DatabaseLogAppender` (a Log4j 2 `@Plugin`): inserts events **that have an MDC `traceId`** into
    the `app_log` table and ignores the others (they are still in the file)
- `DataSourceConnector` gives the appender Spring's `DataSource` once the app has started.
- `maven-enforcer-plugin` fails the build if Log4j 1, reload4j, Logback, `spring-boot-starter-logging`, the SLF4J 1 API/binding, another SLF4J provider, duplicate
  dependencies or diverging logging versions come back.

## Build & test

```bash
mvn verify
```

13 tests run against a **real PostgreSQL** (zonky embedded-postgres binaries, no Docker needed). Requires JDK 21+
(tested on 21 and 25).

`mvn verify` also runs `spotless:check` (Spotless 3.12.0: unused imports, import order, trailing whitespace, final
newline, sorted POM). On a violation, run `mvn spotless:apply`.

## Run

Needs a PostgreSQL database (defaults: `localhost:5432/logdemo`, user/password `logdemo`):

```bash
mvn -DskipTests package
DB_URL=jdbc:postgresql://localhost:5432/logdemo DB_USER=logdemo DB_PASSWORD=logdemo \
  java -jar target/spring-fix-vulnerabilities-1.0.0-SNAPSHOT.jar
```

The demo runner logs its lines, then Tomcat keeps the app running on port 8080: stop it with Ctrl+C.

## CI

`.github/workflows/ci.yml`:

- **test** – `mvn verify` on Java 21 and 25 (embedded PostgreSQL).
- **smoke** – runs the JAR on Java 21 for 60 s against a `postgres:17` service container and checks that it runs
  Tomcat 11.0.29, the console output,
  `logs/app.log` and the rows written to `app_log`.
