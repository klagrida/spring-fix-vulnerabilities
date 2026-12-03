package com.example.logdemo.hive;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.hadoop.hive.conf.HiveConf;
import org.junit.jupiter.api.Test;

/**
 * Uses a Hive class, so javac and the JVM really load it: the dependency tree alone doesn't show that Hive 4.2 is
 * compiled for Java 21.
 */
class HiveConfTest {

    @Test
    void hiveConfIsUsable() {
        HiveConf conf = new HiveConf();
        conf.set("hive.metastore.uris", "thrift://metastore:9083");

        assertThat(conf.get("hive.metastore.uris")).isEqualTo("thrift://metastore:9083");
    }
}
