// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.migration.scripts;

import com.zextras.carbonio.chats.core.config.MessageDispatcherCredentials;
import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Repairs the mutual MongooseIM roster subscription of ONE_TO_ONE rooms. Online/offline status in
 * Chats works only between users whose {@code rosterusers.subscription} is {@code 'B'} in both
 * directions; old 1:1 pairs may lack it or have it one-way. The message-dispatcher database cannot
 * tell room types apart, so the pairs are read from the WSC database (ONE_TO_ONE rooms with exactly
 * two subscriptions) and upserted in both directions. Rows already {@code 'B'} are left untouched;
 * group and temporary rooms are never involved.
 *
 * <p>The migration is skipped gracefully when the message-dispatcher database credentials are
 * unavailable or the database cannot be reached.
 */
public class V1_4_3__backfill_one_to_one_roster extends BaseJavaMigration {

  private static final String LOG_PREFIX = "[One-to-one roster backfill]";
  private static final String DOMAIN = "carbonio";
  private static final int BATCH_SIZE = 500;

  private final MessageDispatcherCredentials credentials;

  public V1_4_3__backfill_one_to_one_roster(MessageDispatcherCredentials credentials) {
    this.credentials = credentials;
  }

  @Override
  public void migrate(Context context) throws Exception {
    if (!credentials.isAvailable()) {
      ChatsLogger.warn(LOG_PREFIX + " message-dispatcher DB credentials not available — skipping");
      return;
    }

    try (Connection dispatcherConn =
        openMessageDispatcherConnection(
            credentials.getJdbcUrl(), credentials.getUsername(), credentials.getPassword())) {
      if (dispatcherConn == null) {
        ChatsLogger.warn(LOG_PREFIX + " Could not connect to message-dispatcher DB — skipping");
        return;
      }
      backfill(context.getConnection(), dispatcherConn);
    }
  }

  private void backfill(Connection chatsConn, Connection dispatcherConn) throws SQLException {
    List<UserPair> pairs = fetchOneToOnePairs(chatsConn);
    ChatsLogger.info(LOG_PREFIX + " " + pairs.size() + " one-to-one pairs read");

    int changed = 0;
    for (int from = 0; from < pairs.size(); from += BATCH_SIZE) {
      changed +=
          upsertBatch(
              dispatcherConn, pairs.subList(from, Math.min(from + BATCH_SIZE, pairs.size())));
    }

    ChatsLogger.info(LOG_PREFIX + " Completed: " + changed + " roster rows inserted or updated");
  }

  private List<UserPair> fetchOneToOnePairs(Connection chatsConn) throws SQLException {
    String sql =
        "SELECT MIN(s.user_id), MAX(s.user_id) FROM chats.subscription s"
            + " JOIN chats.room r ON r.id = s.room_id"
            + " WHERE r.type = 'ONE_TO_ONE'"
            + " GROUP BY s.room_id HAVING COUNT(*) = 2";
    List<UserPair> pairs = new ArrayList<>();
    try (PreparedStatement stmt = chatsConn.prepareStatement(sql)) {
      stmt.setFetchSize(BATCH_SIZE);
      try (ResultSet rs = stmt.executeQuery()) {
        while (rs.next()) {
          pairs.add(new UserPair(rs.getString(1), rs.getString(2)));
        }
      }
    }
    return pairs;
  }

  private int upsertBatch(Connection dispatcherConn, List<UserPair> pairs) throws SQLException {
    String sql =
        "INSERT INTO rosterusers(server, username, jid, nick, subscription, ask, askmessage)"
            + " VALUES (?, ?, ?, '', 'B', 'N', '')"
            + " ON CONFLICT (server, username, jid)"
            + " DO UPDATE SET subscription = 'B', ask = 'N'"
            + " WHERE rosterusers.subscription <> 'B'";
    try (PreparedStatement stmt = dispatcherConn.prepareStatement(sql)) {
      for (UserPair pair : pairs) {
        addDirection(stmt, pair.userA(), pair.userB());
        addDirection(stmt, pair.userB(), pair.userA());
      }
      int changed = 0;
      for (int count : stmt.executeBatch()) {
        if (count > 0) {
          changed += count;
        }
      }
      return changed;
    }
  }

  private void addDirection(PreparedStatement stmt, String user, String other) throws SQLException {
    stmt.setString(1, DOMAIN);
    stmt.setString(2, user);
    stmt.setString(3, other + "@" + DOMAIN);
    stmt.addBatch();
  }

  private Connection openMessageDispatcherConnection(String jdbcUrl, String user, String pass) {
    try {
      Properties props = new Properties();
      props.setProperty("user", user);
      props.setProperty("password", pass);
      props.setProperty("sslmode", "disable");
      return DriverManager.getConnection(jdbcUrl, props);
    } catch (SQLException e) {
      ChatsLogger.warn(LOG_PREFIX + " Cannot connect to message-dispatcher DB: " + e.getMessage());
      return null;
    }
  }

  private record UserPair(String userA, String userB) {}
}
