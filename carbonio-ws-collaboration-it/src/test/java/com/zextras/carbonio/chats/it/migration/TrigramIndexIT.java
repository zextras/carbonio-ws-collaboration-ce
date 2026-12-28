// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.migration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zextras.carbonio.chats.core.config.module.DatabaseModule;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.ZoneId;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@DisplayName("The trigram index of the message text is created when pg_trgm is available")
class TrigramIndexIT {

  @Container
  private static final PostgreSQLContainer<?> db =
      new PostgreSQLContainer<>("postgres:16")
          .withDatabaseName("carbonio-ws-collaboration-db")
          .withUsername("carbonio-ws-collaboration-db")
          .withPassword("password");

  private static HikariDataSource dataSource;

  @BeforeAll
  static void migrate() {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(db.getJdbcUrl());
    config.setUsername(db.getUsername());
    config.setPassword(db.getPassword());
    dataSource = new HikariDataSource(config);
    Flyway.configure()
        .locations("classpath:migration/ce")
        .placeholders(Map.of("jvm_zone", DatabaseModule.migrationZone(ZoneId.systemDefault())))
        .schemas("chats")
        .dataSource(dataSource)
        .validateMigrationNaming(true)
        .load()
        .migrate();
  }

  @AfterAll
  static void close() {
    dataSource.close();
  }

  private static String queryOne(String sql) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet resultSet = statement.executeQuery(sql)) {
      return resultSet.next() ? resultSet.getString(1) : null;
    }
  }

  @Test
  @DisplayName("pg_trgm is installed in schema chats and MESSAGE_TEXT_TRGM_IDX is a GIN index")
  void trigramIndexExists() throws SQLException {
    assertEquals(
        "chats",
        queryOne(
            "SELECT n.nspname FROM pg_extension e JOIN pg_namespace n ON n.oid = e.extnamespace"
                + " WHERE e.extname = 'pg_trgm'"));
    String definition =
        queryOne(
            "SELECT indexdef FROM pg_indexes WHERE schemaname = 'chats'"
                + " AND indexname = 'message_text_trgm_idx'");
    assertEquals(
        "CREATE INDEX message_text_trgm_idx ON chats.message USING gin (text chats.gin_trgm_ops)",
        definition);
  }
}
