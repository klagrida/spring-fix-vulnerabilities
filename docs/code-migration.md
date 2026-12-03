# Code migration: Hive 3 → Hive 4.2, Java 17 → 21

Compile and runtime errors met in the real project after the upgrade, and how each one was fixed. Signatures were
checked with `javap` against the real jars (Hive 3.1.3 vs 4.2.1).

| Error | Cause | Fix |
|---|---|---|
| `cannot access org.apache.hadoop.hive.conf.HiveConf` … `class file has wrong version 65.0, should be 61.0` | Hive 4.2.x is compiled for Java 21 | [Java 21](#1-hiveconf-class-file-has-wrong-version-650) |
| `package org.apache.commons.dbcp does not exist` | Hive 4 replaced Commons DBCP 1 with DBCP2 | [DBCP2](#2-package-orgapachecommonsdbcp-does-not-exist) |
| `method compact2 in interface IMetaStoreClient cannot be applied to given types` | Hive 4 takes a `CompactionRequest` | [CompactionRequest](#3-imetastoreclientcompact2-cannot-be-applied-to-given-types) |
| `package org.jboss.netty.handler.codec.http does not exist` (`HttpResponseStatus`) | Hadoop 3.4+ no longer brings Netty 3 | [JDK constant](#4-orgjbossnettyhttpresponsestatus-does-not-exist) |
| At startup: `Unable to start web server` … `NoClassDefFoundError: org/eclipse/jetty/util/log/Log` | Jetty 9's `apache-jsp` (via `hive-service`) takes over Tomcat's logging | [Exclude apache-jsp](#5-at-startup-noclassdeffounderror-orgeclipsejettyutilloglog) |

## 1. HiveConf: class file has wrong version 65.0

```
cannot access org.apache.hadoop.hive.conf.HiveConf
  bad class file: ...hive-common-4.2.1.jar(/org/apache/hadoop/hive/conf/HiveConf.class)
    class file has wrong version 65.0, should be 61.0
```

Class file version 65 is Java 21, 61 is Java 17:

| Library | Needs |
|---|---|
| Hive 4.2.0 / 4.2.1 (`hive-common`, `hive-exec`, HCatalog 4.2.0) | **Java 21** |
| Hive 4.1.0 | Java 17 |
| Hive 4.0.1 | Java 8 |
| Hadoop 3.5.0, Spark 4.3.0 | Java 17 |

**Fix:** `<java.version>21</java.version>`, build with JDK 21+, and **run** on Java 21+ wherever the app is deployed.
Compiling is not enough: on Java 17 the first Hive call fails with `UnsupportedClassVersionError`. The alternative,
staying on Java 17, means Hive 4.1.0 and losing the 4.2.x fixes.

Things to remember:

- The error appears even if your code never writes `HiveConf`: calling a Hive method whose signature mentions it is
  enough, because javac must read the class to check the call. Hence "cannot access", not "cannot find symbol".
- It depends on the JDK that runs the build, not only on the target: a JDK 25 javac with `release 17` accepted the
  same code. Reproduce it with a real JDK 17.
- A build where no code touches Hive passes on Java 17 anyway: javac and the JVM only load classes that are used.
  `HiveConfTest` exists so this sandbox really loads a Hive class.

## 2. package org.apache.commons.dbcp does not exist

| | Connection pool it brings |
|---|---|
| Hive 3.1.3 (`hive-metastore`) | `commons-dbcp` **1.4** (package `org.apache.commons.dbcp`), BoneCP, HikariCP |
| Hive 4.2.1 | `commons-dbcp2` **2.14.0** (package `org.apache.commons.dbcp2`), HikariCP |

The code used DBCP 1 classes (e.g. `BasicDataSource`) that it never declared: they came **transitively** with Hive 3.
DBCP 1.4 is from 2010 and unmaintained.

**Fix (used):** move to DBCP2 and declare `org.apache.commons:commons-dbcp2` directly. Mostly a package rename, plus:

| DBCP 1 | DBCP2 |
|---|---|
| `org.apache.commons.dbcp.*` | `org.apache.commons.dbcp2.*` |
| `setMaxActive(int)` | `setMaxTotal(int)` |
| `setMaxWait(long)` | `setMaxWait(Duration)` |
| `setRemoveAbandoned(boolean)` | `setRemoveAbandonedOnBorrow` / `setRemoveAbandonedOnMaintenance` |

Alternatives: a Spring-managed `DataSource` (HikariCP, already there through `spring-boot-starter-data-jpa`), or adding
`commons-dbcp:commons-dbcp:1.4` back (compiles, but brings back an unmaintained library: not recommended).

## 3. IMetaStoreClient.compact2 cannot be applied to given types

| | `IMetaStoreClient` |
|---|---|
| Hive 3.1.3 | `compact2(String db, String table, String partition, CompactionType type, Map<String,String> props)`, and `compact(...)` |
| Hive 4.2.1 | only `compact2(CompactionRequest request)`; the `compact(...)` methods are gone |

**Fix:** build a `CompactionRequest` (`org.apache.hadoop.hive.metastore.api`, in `hive-standalone-metastore-common`):

```java
// Hive 3
CompactionResponse response = client.compact2(db, table, partition, CompactionType.MAJOR, props);

// Hive 4
CompactionRequest request = new CompactionRequest(db, table, CompactionType.MAJOR);
if (partition != null) {
    request.setPartitionname(partition);   // unset = table-level compaction
}
if (props != null) {
    request.setProperties(props);
}
CompactionResponse response = client.compact2(request);
```

`CompactionResponse` and `CompactionType` are unchanged. Where Hive 3 took `null`, don't call the setter. Optional:
`setRunas(user)`.

Expect more of this kind: Hive 4 replaced many multi-argument metastore methods with request objects. Check the new
signature with `javap -cp <hive-standalone-metastore-client jar> org.apache.hadoop.hive.metastore.IMetaStoreClient`.

## 4. org.jboss.netty...HttpResponseStatus does not exist

`org.jboss.netty` is **Netty 3** (end of life since 2016). It came transitively with Hadoop: Hadoop 3.3.6 still
declared `netty3.version` 3.10.6.Final, Hadoop 3.4.1 and 3.5.0 no longer do.

The code only used `HttpResponseStatus.OK.getCode()` to compare with a response code. That needs no Netty at all:

```java
// before (Netty 3, gone with Hadoop 3.4+)
import org.jboss.netty.handler.codec.http.HttpResponseStatus;
if (responseCode == HttpResponseStatus.OK.getCode()) { ... }

// after: JDK constant, no dependency (preferred)
import java.net.HttpURLConnection;
if (responseCode == HttpURLConnection.HTTP_OK) { ... }

// or Spring (spring-web is already there through starter-web)
import org.springframework.http.HttpStatus;
if (responseCode == HttpStatus.OK.value()) { ... }
```

Don't switch to Netty 4's `io.netty.handler.codec.http.HttpResponseStatus` for this: Netty 4 only arrives through
Spark, so it would be one more transitive dependency to lose in a future upgrade.

## 5. At startup: NoClassDefFoundError org/eclipse/jetty/util/log/Log

The build passes, but the app doesn't start:

```
ApplicationContextException: Unable to start web server
Caused by: java.lang.ExceptionInInitializerError
    at org.springframework.boot.tomcat.TomcatWebServerFactory.createTomcat
Caused by: org.apache.juli.logging.LogConfigurationException: java.lang.reflect.InvocationTargetException
    at org.apache.juli.logging.LogFactory.getInstance
Caused by: java.lang.NoClassDefFoundError: org/eclipse/jetty/util/log/Log
    at org.eclipse.jetty.apache.jsp.JuliLog.<init>
```

`hive-service` (via `hive-cli` or `hive-hcatalog-core`) brings `org.eclipse.jetty:apache-jsp` **9.4**, JSP support
for HiveServer2's web UI, and under it `org.mortbay.jasper` 8.5 (copies of end-of-life Tomcat 8.5 code). `apache-jsp`
registers itself (`META-INF/services`) as **Tomcat's JULI logger**. Tomcat 11 loads it at startup; it needs Jetty 9's
`org.eclipse.jetty.util.log.Log`, but Spring Boot manages Jetty at **12**, where that class no longer exists.

Tests don't catch it: they don't start Tomcat. Only running the packaged JAR does (the CI smoke test here).

**Fix:** exclude it on the **managed `hive-service` entry**, so it applies on every path:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.apache.hive</groupId>
            <artifactId>hive-service</artifactId>
            <version>${hive.version}</version>
            <exclusions>
                <exclusion>
                    <groupId>org.eclipse.jetty</groupId>
                    <artifactId>apache-jsp</artifactId>
                </exclusion>
            </exclusions>
        </dependency>
    </dependencies>
</dependencyManagement>
```

and ban it in the enforcer's `bannedDependencies`, in case another path brings it:

```xml
<exclude>org.eclipse.jetty:apache-jsp</exclude>
<exclude>org.mortbay.jasper:*</exclude>
```

An exclusion on one direct dependency (e.g. only on `hive-hcatalog-core`) stops working as soon as another one, such
as a direct `hive-cli`, becomes the nearest path to `hive-service`. If it still fails, find every path with:

```bash
mvn dependency:tree -Dincludes=org.eclipse.jetty:apache-jsp,org.mortbay.jasper
```

If the stack trace does **not** go through `JuliLog`, it is another cause, for example Hadoop or Hive code calling
the Jetty 9 API at runtime with Boot's Jetty 12 on the classpath. See also [dependency fixes](dependencies.md#exclusions).

## Before the next upgrade

```bash
mvn dependency:analyze
```

**"Used undeclared dependencies"** lists the libraries your code uses but only gets transitively, like DBCP 1 and
Netty 3 here.
Each one can disappear in an upgrade: declare the ones you keep.
