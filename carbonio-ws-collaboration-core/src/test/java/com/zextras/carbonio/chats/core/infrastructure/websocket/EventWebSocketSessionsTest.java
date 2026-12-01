// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.websocket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zextras.carbonio.chats.core.annotations.UnitTest;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@UnitTest
class EventWebSocketSessionsTest {

  private static final String USER_A = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
  private static final String USER_B = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";

  private SessionPingManager pingManager;
  private EventWebSocketSessions sessions;

  @BeforeEach
  void setUp() {
    pingManager = mock(SessionPingManager.class);
    sessions = new EventWebSocketSessions(pingManager);
  }

  private Session newOpenSession(String id) {
    return newOpenSession(id, USER_A);
  }

  private Session newOpenSession(String id, String userId) {
    Session s = mock(Session.class);
    RemoteEndpoint.Async async = mock(RemoteEndpoint.Async.class);
    Map<String, Object> userProps = new HashMap<>();
    userProps.put(EventWebSocketSessions.USER_ID_PROPERTY, userId);
    when(s.getUserProperties()).thenReturn(userProps);
    when(s.getId()).thenReturn(id);
    when(s.isOpen()).thenReturn(true);
    when(s.getAsyncRemote()).thenReturn(async);
    return s;
  }

  @Test
  void add_storesSession_andStartsPing() {
    Session s = newOpenSession("sid-1");

    sessions.add(s);

    assertTrue(sessions.isOpen("sid-1"));
    verify(pingManager).start(s);
  }

  @Test
  void userIdOf_readsTheUserIdFromTheUserProperties() {
    assertEquals(USER_A, EventWebSocketSessions.userIdOf(newOpenSession("sid-1", USER_A)));
  }

  @Test
  void userIdOf_withoutTheProperty_isNull() {
    Session s = mock(Session.class);
    when(s.getUserProperties()).thenReturn(new HashMap<>());

    assertNull(EventWebSocketSessions.userIdOf(s));
  }

  @Test
  void aSessionWithoutUser_isStoredAndRemovedWithoutAUserIndex() {
    Session s = mock(Session.class);
    when(s.getUserProperties()).thenReturn(new HashMap<>());
    when(s.getId()).thenReturn("anonymous");
    when(s.isOpen()).thenReturn(true);

    sessions.add(s);

    assertTrue(sessions.get("anonymous").isPresent());
    assertTrue(sessions.remove("anonymous"));
  }

  @Test
  void remove_removesSession_andStopsPing() {
    Session s = newOpenSession("sid-2");
    sessions.add(s);

    assertTrue(sessions.remove("sid-2"));

    verify(pingManager).stop("sid-2");
    assertFalse(sessions.remove("sid-2"));
  }

  @Test
  void broadcast_sendsToOpenSessions() {
    Session a = newOpenSession("a");
    Session b = newOpenSession("b");
    sessions.add(a);
    sessions.add(b);

    sessions.broadcast("hello");

    verify(a.getAsyncRemote()).sendText("hello");
    verify(b.getAsyncRemote()).sendText("hello");
  }

  @Test
  void broadcast_triesEverySession_evenWhenSendingFails() {
    Session a = newOpenSession("a");
    Session b = newOpenSession("b");
    sessions.add(a);
    sessions.add(b);
    RemoteEndpoint.Async toA = a.getAsyncRemote();
    RemoteEndpoint.Async toB = b.getAsyncRemote();
    doThrow(new IllegalStateException("closing")).when(toA).sendText("hello");
    doThrow(new IllegalStateException("closing")).when(toB).sendText("hello");

    sessions.broadcast("hello");

    verify(toA).sendText("hello");
    verify(toB).sendText("hello");
  }

  @Test
  void broadcast_skipsClosedSessions() {
    Session a = newOpenSession("a");
    Session b = newOpenSession("b");
    sessions.add(a);
    sessions.add(b);
    when(b.isOpen()).thenReturn(false);

    sessions.broadcast("hello");

    verify(a.getAsyncRemote()).sendText("hello");
    verify(b.getAsyncRemote(), never()).sendText(any(String.class));
  }

  @Test
  void broadcast_keepsClosedSessionsRegisteredUntilTheirCleanup() {
    Session closed = newOpenSession("b");
    sessions.add(closed);
    when(closed.isOpen()).thenReturn(false);

    sessions.broadcast("hello");

    verify(pingManager, never()).stop("b");
    assertTrue(sessions.remove("b"));
  }

  @Test
  void isOpen_trueForAddedOpenSession_falseAfterRemove() {
    sessions.add(newOpenSession("sid-4"));

    assertTrue(sessions.isOpen("sid-4"));

    sessions.remove("sid-4");

    assertFalse(sessions.isOpen("sid-4"));
  }

  @Test
  void isOpen_falseForClosedOrUnknownSession() {
    Session s = newOpenSession("sid-5");
    sessions.add(s);
    when(s.isOpen()).thenReturn(false);

    assertFalse(sessions.isOpen("sid-5"));
    assertFalse(sessions.isOpen("unknown"));
  }

  @Test
  void openSessionUserIds_mapsOnlyOpenSessionsToTheirUsers() {
    Session a = newOpenSession("a", USER_A);
    Session b = newOpenSession("b", USER_B);
    Session c = newOpenSession("c", USER_A);
    sessions.add(a);
    sessions.add(b);
    sessions.add(c);
    when(b.isOpen()).thenReturn(false);

    assertEquals(Map.of("a", USER_A, "c", USER_A), sessions.openSessionUserIds());
  }

  @Test
  void sessionsOf_returnsOnlyThatUsersSessions() {
    Session a1 = newOpenSession("a1", USER_A);
    Session a2 = newOpenSession("a2", USER_A);
    Session b1 = newOpenSession("b1", USER_B);
    sessions.add(a1);
    sessions.add(a2);
    sessions.add(b1);

    assertEquals(Set.of(a1, a2), Set.copyOf(sessions.sessionsOf(USER_A)));
  }

  @Test
  void sessionsOf_excludesRemovedSessions() {
    Session a1 = newOpenSession("a1", USER_A);
    Session a2 = newOpenSession("a2", USER_A);
    sessions.add(a1);
    sessions.add(a2);

    sessions.remove("a1");

    assertEquals(Set.of(a2), Set.copyOf(sessions.sessionsOf(USER_A)));
  }

  @Test
  void sessionsOf_excludesClosedSessions() {
    Session a1 = newOpenSession("a1", USER_A);
    Session a2 = newOpenSession("a2", USER_A);
    sessions.add(a1);
    sessions.add(a2);
    when(a1.isOpen()).thenReturn(false);

    assertEquals(Set.of(a2), Set.copyOf(sessions.sessionsOf(USER_A)));
  }

  @Test
  void sessionsOf_userWithoutSessions_isEmpty() {
    sessions.add(newOpenSession("a1", USER_A));
    sessions.remove("a1");

    assertTrue(sessions.sessionsOf(USER_A).isEmpty());
    assertTrue(sessions.sessionsOf(USER_B).isEmpty());
  }

  @Test
  void get_returnsOpenSessionById() {
    Session a1 = newOpenSession("a1", USER_A);
    sessions.add(a1);

    assertEquals(Optional.of(a1), sessions.get("a1"));
    assertTrue(sessions.get("unknown").isEmpty());
  }

  @Test
  void get_closedSession_isEmpty() {
    Session a1 = newOpenSession("a1", USER_A);
    sessions.add(a1);
    when(a1.isOpen()).thenReturn(false);

    assertTrue(sessions.get("a1").isEmpty());
  }
}
