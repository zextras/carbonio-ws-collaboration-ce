// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.migration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zextras.carbonio.chats.core.config.MessageDispatcherCredentials;
import com.zextras.carbonio.chats.core.migration.scripts.V1_4_3__backfill_one_to_one_roster;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.Configuration;
import org.flywaydb.core.api.migration.Context;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class BackfillOneToOneRosterIT {

  @Container
  private static final PostgreSQLContainer<?> wscDb =
      new PostgreSQLContainer<>("postgres:16")
          .withDatabaseName("carbonio-ws-collaboration-db")
          .withUsername("carbonio-ws-collaboration-db")
          .withPassword("password");

  @Container
  private static final PostgreSQLContainer<?> messageDispatcherDb =
      new PostgreSQLContainer<>("postgres:16")
          .withDatabaseName("carbonio-message-dispatcher-db")
          .withUsername("carbonio-message-dispatcher-db")
          .withPassword("password");

  private static HikariDataSource wscDataSource;

  @BeforeAll
  static void setupSchemas() {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(wscDb.getJdbcUrl());
    config.setUsername(wscDb.getUsername());
    config.setPassword(wscDb.getPassword());
    wscDataSource = new HikariDataSource(config);

    Flyway.configure()
        .cleanDisabled(false)
        .locations("classpath:migration/ce")
        .schemas("chats")
        .dataSource(wscDataSource)
        .validateMigrationNaming(true)
        .target("1.4.1")
        .load()
        .migrate();

    try (Connection conn = messageDispatcherDb.createConnection("");
        Statement stmt = conn.createStatement()) {
      stmt.execute(
          """
          CREATE TABLE rosterusers (
            server       VARCHAR(250) NOT NULL,
            username     VARCHAR(250) NOT NULL,
            jid          TEXT         NOT NULL,
            nick         TEXT         NOT NULL,
            subscription CHAR(1)      NOT NULL,
            ask          CHAR(1)      NOT NULL,
            askmessage   TEXT         NOT NULL,
            created_at   TIMESTAMP    NOT NULL DEFAULT now(),
            PRIMARY KEY (server, username, jid)
          )
          """);
    } catch (SQLException e) {
      throw new RuntimeException(e);
    }
  }

  @AfterEach
  void cleanUp() throws SQLException {
    try (Connection conn = wscDataSource.getConnection();
        Statement stmt = conn.createStatement()) {
      stmt.execute("TRUNCATE chats.subscription CASCADE; TRUNCATE chats.room CASCADE;");
    }
    try (Connection conn = messageDispatcherDb.createConnection("");
        Statement stmt = conn.createStatement()) {
      stmt.execute("DELETE FROM rosterusers");
    }
  }

  private void insertRoom(String roomId, String type) throws SQLException {
    try (Connection conn = wscDataSource.getConnection();
        PreparedStatement stmt =
            conn.prepareStatement(
                "INSERT INTO chats.room(id,name,type,created_at,updated_at) VALUES(?,?,?,?,?)")) {
      stmt.setString(1, roomId);
      stmt.setString(2, "Test room");
      stmt.setString(3, type);
      stmt.setTimestamp(4, Timestamp.from(Instant.now()));
      stmt.setTimestamp(5, Timestamp.from(Instant.now()));
      stmt.executeUpdate();
    }
  }

  private void insertSubscription(String roomId, String userId, boolean temporary)
      throws SQLException {
    try (Connection conn = wscDataSource.getConnection();
        PreparedStatement stmt =
            conn.prepareStatement(
                "INSERT INTO chats.subscription(user_id,room_id,temporary,created_at,updated_at)"
                    + " VALUES(?,?,?,?,?)")) {
      stmt.setString(1, userId);
      stmt.setString(2, roomId);
      stmt.setBoolean(3, temporary);
      stmt.setTimestamp(4, Timestamp.from(Instant.now()));
      stmt.setTimestamp(5, Timestamp.from(Instant.now()));
      stmt.executeUpdate();
    }
  }

  private void createRoom(String roomId, String type, String... users) throws SQLException {
    insertRoom(roomId, type);
    for (String user : users) {
      insertSubscription(roomId, user, "TEMPORARY".equals(type));
    }
  }

  private void insertRoster(String user, String other, String nick, String subscription, String ask)
      throws SQLException {
    try (Connection conn = messageDispatcherDb.createConnection("");
        PreparedStatement stmt =
            conn.prepareStatement(
                "INSERT INTO rosterusers(server,username,jid,nick,subscription,ask,askmessage)"
                    + " VALUES('carbonio',?,?,?,?,?,'')")) {
      stmt.setString(1, user);
      stmt.setString(2, other + "@carbonio");
      stmt.setString(3, nick);
      stmt.setString(4, subscription);
      stmt.setString(5, ask);
      stmt.executeUpdate();
    }
  }

  private record RosterRow(String nick, String subscription, String ask) {}

  private RosterRow readRoster(String user, String other) throws SQLException {
    try (Connection conn = messageDispatcherDb.createConnection("");
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT nick, subscription, ask FROM rosterusers"
                    + " WHERE server = 'carbonio' AND username = ? AND jid = ?")) {
      stmt.setString(1, user);
      stmt.setString(2, other + "@carbonio");
      try (ResultSet rs = stmt.executeQuery()) {
        return rs.next() ? new RosterRow(rs.getString(1), rs.getString(2), rs.getString(3)) : null;
      }
    }
  }

  private int countRoster() throws SQLException {
    try (Connection conn = messageDispatcherDb.createConnection("");
        Statement stmt = conn.createStatement();
        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM rosterusers")) {
      rs.next();
      return rs.getInt(1);
    }
  }

  private void runMigration(MessageDispatcherCredentials credentials) throws Exception {
    V1_4_3__backfill_one_to_one_roster migration =
        new V1_4_3__backfill_one_to_one_roster(credentials);
    try (Connection wscConn = wscDataSource.getConnection()) {
      migration.migrate(
          new Context() {
            @Override
            public Configuration getConfiguration() {
              return null;
            }

            @Override
            public Connection getConnection() {
              return wscConn;
            }
          });
    }
  }

  private void runMigration() throws Exception {
    runMigration(
        new MessageDispatcherCredentials(
            messageDispatcherDb.getHost(),
            messageDispatcherDb.getMappedPort(5432),
            messageDispatcherDb.getDatabaseName(),
            messageDispatcherDb.getUsername(),
            messageDispatcherDb.getPassword()));
  }

  private void assertMutual(String a, String b) throws SQLException {
    for (RosterRow row : new RosterRow[] {readRoster(a, b), readRoster(b, a)}) {
      assertTrue(row != null);
      assertEquals("B", row.subscription());
      assertEquals("N", row.ask());
    }
  }

  @Test
  @DisplayName("1:1 without roster rows gets both directions as B")
  void insertsMissingRows() throws Exception {
    createRoom("room-a", "ONE_TO_ONE", "user-a1", "user-a2");

    runMigration();

    assertMutual("user-a1", "user-a2");
    assertEquals("", readRoster("user-a1", "user-a2").nick());
    assertEquals(2, countRoster());
  }

  @Test
  @DisplayName("1:1 with one-way rows is upgraded to mutual B")
  void upgradesOneWayRows() throws Exception {
    createRoom("room-b", "ONE_TO_ONE", "user-b1", "user-b2");
    insertRoster("user-b1", "user-b2", "", "T", "N");
    insertRoster("user-b2", "user-b1", "", "F", "N");

    runMigration();

    assertMutual("user-b1", "user-b2");
    assertEquals(2, countRoster());
  }

  @Test
  @DisplayName("1:1 already mutual is left untouched, nick included")
  void leavesMutualRowsUntouched() throws Exception {
    createRoom("room-c", "ONE_TO_ONE", "user-c1", "user-c2");
    insertRoster("user-c1", "user-c2", "Custom nick", "B", "N");
    insertRoster("user-c2", "user-c1", "Other nick", "B", "N");

    runMigration();

    assertEquals("Custom nick", readRoster("user-c1", "user-c2").nick());
    assertEquals("Other nick", readRoster("user-c2", "user-c1").nick());
    assertMutual("user-c1", "user-c2");
    assertEquals(2, countRoster());
  }

  @Test
  @DisplayName("group room members get no roster rows")
  void ignoresGroupRooms() throws Exception {
    createRoom("room-d", "GROUP", "user-d1", "user-d2", "user-d3");

    runMigration();

    assertEquals(0, countRoster());
  }

  @Test
  @DisplayName("temporary room members get no roster rows")
  void ignoresTemporaryRooms() throws Exception {
    createRoom("room-e", "TEMPORARY", "user-e1", "user-e2");

    runMigration();

    assertEquals(0, countRoster());
  }

  @Test
  @DisplayName("1:1 with a single subscription row is ignored")
  void ignoresOneToOneWithSingleMember() throws Exception {
    createRoom("room-f", "ONE_TO_ONE", "user-f1");

    runMigration();

    assertEquals(0, countRoster());
  }

  @Test
  @DisplayName("skips gracefully when credentials are unavailable")
  void skipsWhenCredentialsUnavailable() throws Exception {
    createRoom("room-g", "ONE_TO_ONE", "user-g1", "user-g2");

    runMigration(new MessageDispatcherCredentials("localhost", 5432, null, null, null));

    assertEquals(0, countRoster());
  }

  @Test
  @DisplayName("skips gracefully when the message-dispatcher DB is unreachable")
  void skipsWhenDispatcherUnreachable() throws Exception {
    createRoom("room-i", "ONE_TO_ONE", "user-i1", "user-i2");

    runMigration(
        new MessageDispatcherCredentials(
            "localhost", 1, "db", messageDispatcherDb.getUsername(), "password"));

    assertEquals(0, countRoster());
  }

  @Test
  @DisplayName("running the migration twice is idempotent")
  void isIdempotent() throws Exception {
    createRoom("room-h1", "ONE_TO_ONE", "user-h1", "user-h2");
    createRoom("room-h2", "ONE_TO_ONE", "user-h3", "user-h4");
    insertRoster("user-h3", "user-h4", "", "T", "N");

    runMigration();
    runMigration();

    assertMutual("user-h1", "user-h2");
    assertMutual("user-h3", "user-h4");
    assertEquals(4, countRoster());
  }

  @Test
  @DisplayName("more than one batch of pairs is fully backfilled")
  void backfillsMultipleBatches() throws Exception {
    int pairs = 1100;
    try (Connection conn = wscDataSource.getConnection()) {
      conn.setAutoCommit(false);
      try (PreparedStatement room =
              conn.prepareStatement(
                  "INSERT INTO chats.room(id,name,type,created_at,updated_at)"
                      + " VALUES(?,'r','ONE_TO_ONE',now(),now())");
          PreparedStatement sub =
              conn.prepareStatement(
                  "INSERT INTO chats.subscription(user_id,room_id,created_at,updated_at)"
                      + " VALUES(?,?,now(),now())")) {
        for (int i = 0; i < pairs; i++) {
          room.setString(1, "bulk-room-" + i);
          room.addBatch();
          for (String user : new String[] {"bulk-" + i + "-a", "bulk-" + i + "-b"}) {
            sub.setString(1, user);
            sub.setString(2, "bulk-room-" + i);
            sub.addBatch();
          }
        }
        room.executeBatch();
        sub.executeBatch();
      }
      conn.commit();
    }

    runMigration();

    assertEquals(pairs * 2, countRoster());
    assertMutual("bulk-0-a", "bulk-0-b");
    assertMutual("bulk-1099-a", "bulk-1099-b");
  }
}
