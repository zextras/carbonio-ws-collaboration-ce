// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.messaging.impl.xmpp;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zextras.carbonio.chats.core.annotations.UnitTest;
import com.zextras.carbonio.chats.core.data.entity.FileMetadata;
import com.zextras.carbonio.chats.core.exception.MessageDispatcherException;
import com.zextras.carbonio.chats.core.infrastructure.messaging.MessageDispatcherClient;
import com.zextras.carbonio.chats.core.infrastructure.messaging.impl.MessageDispatcherMongooseImpl;
import com.zextras.carbonio.chats.core.infrastructure.messaging.impl.graphql.GraphQlBody;
import com.zextras.carbonio.chats.core.infrastructure.messaging.impl.graphql.GraphQlResponse;
import com.zextras.carbonio.chats.core.infrastructure.messaging.impl.graphql.StanzaResponse;
import com.zextras.carbonio.chats.model.ForwardMessageDto;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@UnitTest
class MessageDispatcherMongooseImplTests {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  private final MessageDispatcherClient messageDispatcherClient;
  private final MessageDispatcherMongooseImpl messageDispatcherMongooseImpl;

  public MessageDispatcherMongooseImplTests() {
    this.messageDispatcherClient = mock(MessageDispatcherClient.class);
    messageDispatcherMongooseImpl =
        new MessageDispatcherMongooseImpl(messageDispatcherClient, Runnable::run);
  }

  private GraphQlResponse graphQlResponse(String json) throws Exception {
    return OBJECT_MAPPER.readValue(json, GraphQlResponse.class);
  }

  private GraphQlResponse successResponse() throws Exception {
    return graphQlResponse("{\"data\":{\"stanza\":{\"sendStanza\":{\"id\":\"s1\"}}}}");
  }

  @Nested
  @DisplayName("addUsersToContactsAsync tests")
  class AddUsersToContactsAsyncTests {

    private List<String> ids(String prefix, int count) {
      return IntStream.range(0, count).mapToObj(i -> prefix + i).toList();
    }

    private record Call(String user, List<String> contacts) {}

    private List<Call> executedCalls() {
      ArgumentCaptor<GraphQlBody> captor = ArgumentCaptor.forClass(GraphQlBody.class);
      verify(messageDispatcherClient, atLeast(0)).executeMutation(captor.capture());
      return captor.getAllValues().stream()
          .map(
              body -> {
                String query = body.getQuery();
                String user = query.split("user: \\{jid: \"")[1].split("@carbonio")[0];
                List<String> contacts = new ArrayList<>();
                Matcher matcher =
                    Pattern.compile("\\{jid: \"([^@\"]+)@carbonio\"")
                        .matcher(query.split("contacts: ")[1]);
                while (matcher.find()) {
                  contacts.add(matcher.group(1));
                }
                return new Call(user, contacts);
              })
          .toList();
    }

    @Test
    @DisplayName("Builds one subscribeToAll call with the user and the contacts")
    void addUsersToContactsAsync_singleChunkQuery() {
      messageDispatcherMongooseImpl.addUsersToContactsAsync(
          "room-1", List.of("user-1"), ids("existing-", 20));

      ArgumentCaptor<GraphQlBody> captor = ArgumentCaptor.forClass(GraphQlBody.class);
      verify(messageDispatcherClient, times(1)).executeMutation(captor.capture());
      String query = captor.getValue().getQuery();
      assertTrue(query.contains("subscribeToAll"));
      assertTrue(query.contains("user: {jid: \"user-1@carbonio\", name: \"\", groups: []}"));
      assertTrue(query.contains("{jid: \"existing-0@carbonio\", name: \"\", groups: []}"));
      assertTrue(query.contains("{jid: \"existing-19@carbonio\", name: \"\", groups: []}"));
    }

    @Test
    @DisplayName("Room creation: every pair of new members is covered exactly once")
    void addUsersToContactsAsync_creationPairs() {
      messageDispatcherMongooseImpl.addUsersToContactsAsync(
          "room-1", List.of("a", "b", "c"), List.of());

      assertEquals(
          List.of(new Call("a", List.of("b", "c")), new Call("b", List.of("c"))), executedCalls());
    }

    @Test
    @DisplayName("Member insert: 2 new and 120 existing: first new member 6x20 plus 1, second 6x20")
    void addUsersToContactsAsync_insertChunking() {
      List<String> existing = ids("e", 120);
      messageDispatcherMongooseImpl.addUsersToContactsAsync(
          "room-1", List.of("n0", "n1"), existing);

      List<Call> calls = executedCalls();
      assertEquals(
          List.of(20, 20, 20, 20, 20, 20, 1, 20, 20, 20, 20, 20, 20),
          calls.stream().map(c -> c.contacts().size()).toList());
      assertEquals(
          Stream.concat(
                  Collections.nCopies(7, "n0").stream(), Collections.nCopies(6, "n1").stream())
              .toList(),
          calls.stream().map(Call::user).toList());
      List<String> firstUser =
          calls.subList(0, 7).stream().flatMap(c -> c.contacts().stream()).toList();
      List<String> secondUser =
          calls.subList(7, 13).stream().flatMap(c -> c.contacts().stream()).toList();
      assertEquals(Stream.concat(existing.stream(), Stream.of("n1")).toList(), firstUser);
      assertEquals(existing, secondUser);
    }

    @Test
    @DisplayName("Never subscribes a user to itself and covers each pair once")
    void addUsersToContactsAsync_noSelfNoDuplicates() {
      messageDispatcherMongooseImpl.addUsersToContactsAsync(
          "room-1", ids("n", 4), List.of("e0", "e1"));

      List<Call> calls = executedCalls();
      Set<Set<String>> pairs = new HashSet<>();
      for (Call call : calls) {
        for (String contact : call.contacts()) {
          assertNotEquals(call.user(), contact);
          assertTrue(pairs.add(Set.of(call.user(), contact)));
        }
      }
      assertEquals(4 * 2 + 6, pairs.size());
    }

    @Test
    @DisplayName("Does nothing when there is nobody to subscribe to")
    void addUsersToContactsAsync_noContacts() {
      messageDispatcherMongooseImpl.addUsersToContactsAsync("room-1", List.of("a"), List.of());
      messageDispatcherMongooseImpl.addUsersToContactsAsync("room-1", List.of(), List.of("a"));

      verify(messageDispatcherClient, never()).executeMutation(any());
    }

    @Test
    @DisplayName("A failing chunk is not propagated and the remaining chunks and members go on")
    void addUsersToContactsAsync_failureInMiddleChunkContinues() {
      when(messageDispatcherClient.executeMutation(any()))
          .thenReturn(null)
          .thenThrow(new RuntimeException("boom"))
          .thenReturn(null);

      assertDoesNotThrow(
          () ->
              messageDispatcherMongooseImpl.addUsersToContactsAsync(
                  "room-1", List.of("n0", "n1"), ids("e", 120)));

      assertEquals(
          List.of(20, 20, 20, 20, 20, 20, 1, 20, 20, 20, 20, 20, 20),
          executedCalls().stream().map(c -> c.contacts().size()).toList());
    }

    @Test
    @DisplayName("A rejection of the first task is not propagated and nothing is executed")
    void addUsersToContactsAsync_rejectedExecution() {
      MessageDispatcherMongooseImpl rejecting =
          new MessageDispatcherMongooseImpl(
              messageDispatcherClient,
              task -> {
                throw new RejectedExecutionException("full");
              });

      assertDoesNotThrow(
          () -> rejecting.addUsersToContactsAsync("room-1", List.of("a", "b"), List.of()));

      verify(messageDispatcherClient, never()).executeMutation(any());
    }

    private MessageDispatcherMongooseImpl queuedImpl(Deque<Runnable> queue) {
      return new MessageDispatcherMongooseImpl(messageDispatcherClient, queue::addLast);
    }

    @Test
    @DisplayName("Enqueues a single task per call and executes nothing until it runs")
    void addUsersToContactsAsync_singleTask() {
      Deque<Runnable> queue = new ArrayDeque<>();

      queuedImpl(queue).addUsersToContactsAsync("room-1", ids("n", 5), ids("e", 5));

      assertEquals(1, queue.size());
      verify(messageDispatcherClient, never()).executeMutation(any());
    }

    @Test
    @DisplayName("Chunk boundaries: 19, 20 and 21 contacts need 1, 1 and 2 calls")
    void addUsersToContactsAsync_chunkBoundaries() {
      for (int contacts : List.of(19, 20, 21, 40, 41)) {
        org.mockito.Mockito.clearInvocations(messageDispatcherClient);
        messageDispatcherMongooseImpl.addUsersToContactsAsync(
            "room-1", List.of("n"), ids("e", contacts));
        assertEquals(
            (contacts + 19) / 20, executedCalls().size(), "calls for " + contacts + " contacts");
        assertTrue(executedCalls().stream().allMatch(c -> c.contacts().size() <= 20));
      }
    }

    @Test
    @DisplayName(
        "Each task performs exactly one chunk and re-submits a continuation while work remains")
    void addUsersToContactsAsync_oneChunkPerTask() {
      Deque<Runnable> queue = new ArrayDeque<>();
      queuedImpl(queue).addUsersToContactsAsync("room-1", List.of("n"), ids("e", 45));

      int[] expectedSizes = {20, 20, 5};
      for (int step = 0; step < expectedSizes.length; step++) {
        assertEquals(1, queue.size());
        queue.pollFirst().run();
        assertEquals(step + 1, executedCalls().size());
        assertEquals(expectedSizes[step], executedCalls().get(step).contacts().size());
      }
      assertTrue(queue.isEmpty());
    }

    @Test
    @DisplayName("Two concurrent events take turns chunk by chunk")
    void addUsersToContactsAsync_twoEventsInterleave() {
      Deque<Runnable> queue = new ArrayDeque<>();
      MessageDispatcherMongooseImpl queued = queuedImpl(queue);
      queued.addUsersToContactsAsync("room-A", List.of("a"), ids("ea", 60));
      queued.addUsersToContactsAsync("room-B", List.of("b"), ids("eb", 40));

      while (!queue.isEmpty()) {
        queue.pollFirst().run();
      }

      assertEquals(
          List.of("a", "b", "a", "b", "a"), executedCalls().stream().map(Call::user).toList());
      assertEquals(
          List.of(20, 20, 20, 20, 20),
          executedCalls().stream().map(c -> c.contacts().size()).toList());
    }

    @Test
    @DisplayName("A chunk failing in a task does not stop the continuation chunks")
    void addUsersToContactsAsync_failedChunkDoesNotStopContinuations() {
      when(messageDispatcherClient.executeMutation(any()))
          .thenThrow(new RuntimeException("boom"))
          .thenReturn(null);
      Deque<Runnable> queue = new ArrayDeque<>();
      queuedImpl(queue).addUsersToContactsAsync("room-1", List.of("n"), ids("e", 45));

      while (!queue.isEmpty()) {
        assertDoesNotThrow(() -> queue.pollFirst().run());
      }

      assertEquals(3, executedCalls().size());
    }

    @Test
    @DisplayName("A rejected continuation is logged and drops only that event's remaining work")
    void addUsersToContactsAsync_rejectedContinuation() {
      Deque<Runnable> queue = new ArrayDeque<>();
      boolean[] full = {false};
      MessageDispatcherMongooseImpl queued =
          new MessageDispatcherMongooseImpl(
              messageDispatcherClient,
              task -> {
                if (full[0]) {
                  throw new RejectedExecutionException("full");
                }
                queue.addLast(task);
              });
      queued.addUsersToContactsAsync("room-A", List.of("a"), ids("ea", 60));
      full[0] = true;
      queue.pollFirst().run();
      assertTrue(queue.isEmpty());
      assertEquals(1, executedCalls().size());

      full[0] = false;
      queued.addUsersToContactsAsync("room-B", List.of("b"), ids("eb", 25));
      while (!queue.isEmpty()) {
        queue.pollFirst().run();
      }

      assertEquals(List.of("a", "b", "b"), executedCalls().stream().map(Call::user).toList());
    }

    @Test
    @DisplayName("Interleaved execution covers every pair exactly once, without self pairs")
    void addUsersToContactsAsync_interleavedPairCoverage() {
      Deque<Runnable> queue = new ArrayDeque<>();
      MessageDispatcherMongooseImpl queued = queuedImpl(queue);
      queued.addUsersToContactsAsync("room-A", ids("a", 30), ids("x", 25));
      queued.addUsersToContactsAsync("room-B", ids("b", 3), List.of());
      while (!queue.isEmpty()) {
        queue.pollFirst().run();
      }

      Set<Set<String>> pairs = new HashSet<>();
      for (Call call : executedCalls()) {
        for (String contact : call.contacts()) {
          assertNotEquals(call.user(), contact);
          assertTrue(pairs.add(Set.of(call.user(), contact)));
        }
      }
      assertEquals(30 * 25 + 30 * 29 / 2 + 3, pairs.size());
    }
  }

  @Nested
  @DisplayName("sendAttachment tests")
  class SendAttachmentTests {

    @Test
    @DisplayName("Returns the message id and stanza_id assigned by MongooseIM on success")
    void sendAttachment_returnsStanzaResponse() throws Exception {
      String messageId = UUID.randomUUID().toString();
      String stanzaId = UUID.randomUUID().toString();
      when(messageDispatcherClient.executeMutation(any()))
          .thenReturn(
              graphQlResponse(
                  String.format(
                      "{\"data\":{\"stanza\":{\"sendStanza\":{\"id\":\"%s\",\"stanza_id\":\"%s\"}}}}",
                      messageId, stanzaId)));

      StanzaResponse result =
          messageDispatcherMongooseImpl.sendAttachment(
              "room-1",
              "user-1",
              "file-1",
              "test.pdf",
              "application/pdf",
              1024L,
              "description",
              null,
              null,
              null);

      assertAll(
          () -> assertEquals(messageId, result.id()),
          () -> assertEquals(stanzaId, result.stanzaId()));
    }

    @Test
    @DisplayName("Returns null fields when MongooseIM response omits id and stanza_id")
    void sendAttachment_returnsNullFieldsWhenMissing() throws Exception {
      when(messageDispatcherClient.executeMutation(any()))
          .thenReturn(graphQlResponse("{\"data\":{\"stanza\":{\"sendStanza\":{}}}}"));

      StanzaResponse result =
          messageDispatcherMongooseImpl.sendAttachment(
              "room-1",
              "user-1",
              "file-1",
              "test.pdf",
              "application/pdf",
              1024L,
              "description",
              null,
              null,
              null);

      assertAll(() -> assertNull(result.id()), () -> assertNull(result.stanzaId()));
    }

    @Test
    @DisplayName("Throws MessageDispatcherException when MongooseIM returns errors")
    void sendAttachment_throwsOnErrors() {
      when(messageDispatcherClient.executeMutation(any()))
          .thenThrow(new MessageDispatcherException("stanza error"));

      assertThrows(
          MessageDispatcherException.class,
          () ->
              messageDispatcherMongooseImpl.sendAttachment(
                  "room-1",
                  "user-1",
                  "file-1",
                  "test.pdf",
                  "application/pdf",
                  1024L,
                  "description",
                  null,
                  null,
                  null));
    }

    @Test
    @DisplayName("Throws MessageDispatcherException when the client throws")
    void sendAttachment_throwsOnClientException() {
      when(messageDispatcherClient.executeMutation(any()))
          .thenThrow(new MessageDispatcherException("HTTP error"));

      assertThrows(
          MessageDispatcherException.class,
          () ->
              messageDispatcherMongooseImpl.sendAttachment(
                  "room-1",
                  "user-1",
                  "file-1",
                  "test.pdf",
                  "application/pdf",
                  1024L,
                  "description",
                  null,
                  null,
                  null));
    }

    @Test
    @DisplayName("Stanza includes attachment metadata (fileId, fileName, mimeType, size)")
    void sendAttachment_stanzaContainsAttachmentMetadata() throws Exception {
      when(messageDispatcherClient.executeMutation(any())).thenReturn(successResponse());

      messageDispatcherMongooseImpl.sendAttachment(
          "room-1",
          "user-1",
          "file-42",
          "report.pdf",
          "application/pdf",
          2048L,
          "my description",
          null,
          null,
          null);

      ArgumentCaptor<GraphQlBody> captor = ArgumentCaptor.forClass(GraphQlBody.class);
      verify(messageDispatcherClient).executeMutation(captor.capture());
      String query = captor.getValue().getQuery();
      assertAll(
          () -> assertTrue(query.contains("file-42"), "stanza must carry attachment id"),
          () -> assertTrue(query.contains("report.pdf"), "stanza must carry filename"),
          () -> assertTrue(query.contains("application/pdf"), "stanza must carry mime-type"),
          () -> assertTrue(query.contains("2048"), "stanza must carry size"));
    }

    @Test
    @DisplayName("Stanza carries messageId as message id attribute when provided")
    void sendAttachment_stanzaContainsMessageId() throws Exception {
      when(messageDispatcherClient.executeMutation(any())).thenReturn(successResponse());

      messageDispatcherMongooseImpl.sendAttachment(
          "room-1",
          "user-1",
          "file-1",
          "test.pdf",
          "application/pdf",
          1024L,
          "desc",
          "msg-id-abc",
          null,
          null);

      ArgumentCaptor<GraphQlBody> captor = ArgumentCaptor.forClass(GraphQlBody.class);
      verify(messageDispatcherClient).executeMutation(captor.capture());
      assertTrue(captor.getValue().getQuery().contains("msg-id-abc"));
    }

    @Test
    @DisplayName("Stanza carries replyId when provided")
    void sendAttachment_stanzaContainsReplyId() throws Exception {
      when(messageDispatcherClient.executeMutation(any())).thenReturn(successResponse());

      messageDispatcherMongooseImpl.sendAttachment(
          "room-1",
          "user-1",
          "file-1",
          "test.pdf",
          "application/pdf",
          1024L,
          "desc",
          null,
          "reply-id-xyz",
          null);

      ArgumentCaptor<GraphQlBody> captor = ArgumentCaptor.forClass(GraphQlBody.class);
      verify(messageDispatcherClient).executeMutation(captor.capture());
      assertTrue(captor.getValue().getQuery().contains("reply-id-xyz"));
    }

    @Test
    @DisplayName("Stanza carries area config when provided")
    void sendAttachment_stanzaContainsArea() throws Exception {
      when(messageDispatcherClient.executeMutation(any())).thenReturn(successResponse());

      messageDispatcherMongooseImpl.sendAttachment(
          "room-1",
          "user-1",
          "file-1",
          "test.pdf",
          "application/pdf",
          1024L,
          "desc",
          null,
          null,
          "image-area-value");

      ArgumentCaptor<GraphQlBody> captor = ArgumentCaptor.forClass(GraphQlBody.class);
      verify(messageDispatcherClient).executeMutation(captor.capture());
      assertTrue(captor.getValue().getQuery().contains("image-area-value"));
    }
  }

  @Nested
  @DisplayName("forwardMessage tests")
  class ForwardMessageTests {

    private static final String ORIGINAL_MESSAGE =
        "<message xmlns=\"jabber:client\" from=\"user-1@carbonio\""
            + " to=\"room-1@muclight.carbonio\" type=\"groupchat\">"
            + "<body>hello</body></message>";

    private ForwardMessageDto buildDto() {
      return ForwardMessageDto.create()
          .originalMessage(ORIGINAL_MESSAGE)
          .originalMessageSentAt(OffsetDateTime.parse("2023-01-01T00:00:00Z"))
          .description("forwarded");
    }

    @Test
    @DisplayName("Forwards a plain text message without throwing")
    void forwardMessage_textMessage() throws Exception {
      when(messageDispatcherClient.executeMutation(any())).thenReturn(successResponse());

      assertDoesNotThrow(
          () -> messageDispatcherMongooseImpl.forwardMessage("room-1", "user-1", buildDto(), null));
    }

    @Test
    @DisplayName("Forwards an attachment message including messageId and stanzaId in the stanza")
    void forwardMessage_attachmentMessage_includesMessageIdAndStanzaId() throws Exception {
      when(messageDispatcherClient.executeMutation(any())).thenReturn(successResponse());

      FileMetadata metadata =
          FileMetadata.create()
              .id(UUID.randomUUID().toString())
              .name("image.jpg")
              .mimeType("image/jpg")
              .originalSize(1024L)
              .messageId("msg-id-xyz")
              .stanzaId("stanza-id-xyz");

      messageDispatcherMongooseImpl.forwardMessage("room-1", "user-1", buildDto(), metadata);

      ArgumentCaptor<GraphQlBody> captor = ArgumentCaptor.forClass(GraphQlBody.class);
      verify(messageDispatcherClient).executeMutation(captor.capture());
      String query = captor.getValue().getQuery();
      assertAll(
          () -> assertTrue(query.contains("msg-id-xyz"), "stanza must carry messageId"),
          () -> assertTrue(query.contains("stanza-id-xyz"), "stanza must carry stanzaId"));
    }

    @Test
    @DisplayName("Throws MessageDispatcherException when MongooseIM returns errors on forward")
    void forwardMessage_throwsOnErrors() {
      when(messageDispatcherClient.executeMutation(any()))
          .thenThrow(new MessageDispatcherException("fail"));

      assertThrows(
          MessageDispatcherException.class,
          () -> messageDispatcherMongooseImpl.forwardMessage("room-1", "user-1", buildDto(), null));
    }
  }

  @Nested
  @DisplayName("sendMeetingDeclined tests")
  class SendMeetingDeclinedTests {

    @Test
    @DisplayName("Sends stanza containing meetingDeclined operation without throwing on success")
    void sendMeetingDeclined_sendsCorrectStanza() throws Exception {
      when(messageDispatcherClient.executeMutation(any())).thenReturn(successResponse());

      assertDoesNotThrow(
          () -> messageDispatcherMongooseImpl.sendMeetingDeclined("room-1", "user-1"));

      ArgumentCaptor<GraphQlBody> captor = ArgumentCaptor.forClass(GraphQlBody.class);
      verify(messageDispatcherClient).executeMutation(captor.capture());
      assertTrue(captor.getValue().getQuery().contains("meetingDeclined"));
    }

    @Test
    @DisplayName("Throws MessageDispatcherException when MongooseIM returns errors")
    void sendMeetingDeclined_throwsOnErrors() {
      when(messageDispatcherClient.executeMutation(any()))
          .thenThrow(new MessageDispatcherException("fail"));

      assertThrows(
          MessageDispatcherException.class,
          () -> messageDispatcherMongooseImpl.sendMeetingDeclined("room-1", "user-1"));
    }
  }

  @Nested
  @DisplayName("sendMeetingStarted tests")
  class SendMeetingStartedTests {

    @Test
    @DisplayName("Sends stanza containing meetingStarted operation without throwing on success")
    void sendMeetingStarted_sendsCorrectStanza() throws Exception {
      when(messageDispatcherClient.executeMutation(any())).thenReturn(successResponse());

      assertDoesNotThrow(
          () -> messageDispatcherMongooseImpl.sendMeetingStarted("room-1", "user-1"));

      ArgumentCaptor<GraphQlBody> captor = ArgumentCaptor.forClass(GraphQlBody.class);
      verify(messageDispatcherClient).executeMutation(captor.capture());
      assertTrue(captor.getValue().getQuery().contains("meetingStarted"));
    }

    @Test
    @DisplayName("Throws MessageDispatcherException when MongooseIM returns errors")
    void sendMeetingStarted_throwsOnErrors() {
      when(messageDispatcherClient.executeMutation(any()))
          .thenThrow(new MessageDispatcherException("fail"));

      assertThrows(
          MessageDispatcherException.class,
          () -> messageDispatcherMongooseImpl.sendMeetingStarted("room-1", "user-1"));
    }
  }

  @Nested
  @DisplayName("sendMeetingEnded tests")
  class SendMeetingEndedTests {

    @Test
    @DisplayName("Sends stanza containing meetingEnded operation with duration and startedAt")
    void sendMeetingEnded_sendsCorrectStanza() throws Exception {
      when(messageDispatcherClient.executeMutation(any())).thenReturn(successResponse());
      OffsetDateTime startedAt = OffsetDateTime.parse("2024-01-01T10:00:00Z");

      assertDoesNotThrow(
          () ->
              messageDispatcherMongooseImpl.sendMeetingEnded("room-1", "user-1", startedAt, 300L));

      ArgumentCaptor<GraphQlBody> captor = ArgumentCaptor.forClass(GraphQlBody.class);
      verify(messageDispatcherClient).executeMutation(captor.capture());
      String query = captor.getValue().getQuery();
      assertAll(
          () ->
              assertTrue(
                  query.contains("meetingEnded"), "stanza must carry meetingEnded operation"),
          () -> assertTrue(query.contains("300"), "stanza must carry duration"),
          () ->
              assertTrue(
                  query.contains(String.valueOf(startedAt.toInstant().toEpochMilli())),
                  "stanza must carry startedAt epoch millis"));
    }

    @Test
    @DisplayName("Throws MessageDispatcherException when MongooseIM returns errors")
    void sendMeetingEnded_throwsOnErrors() {
      when(messageDispatcherClient.executeMutation(any()))
          .thenThrow(new MessageDispatcherException("fail"));

      assertThrows(
          MessageDispatcherException.class,
          () ->
              messageDispatcherMongooseImpl.sendMeetingEnded(
                  "room-1", "user-1", OffsetDateTime.parse("2024-01-01T10:00:00Z"), 300L));
    }
  }
}
