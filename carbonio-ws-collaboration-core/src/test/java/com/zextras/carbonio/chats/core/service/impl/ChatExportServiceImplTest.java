// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only
package com.zextras.carbonio.chats.core.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zextras.carbonio.chats.core.data.entity.FileMetadata;
import com.zextras.carbonio.chats.core.data.entity.Message;
import com.zextras.carbonio.chats.core.data.model.VisibilityFloor;
import com.zextras.carbonio.chats.core.infrastructure.profiling.ProfilingService;
import com.zextras.carbonio.chats.core.repository.FileMetadataRepository;
import com.zextras.carbonio.chats.core.repository.MessageRepository;
import com.zextras.carbonio.chats.core.service.ChatExportService;
import com.zextras.carbonio.chats.core.service.ChatMessageService;
import com.zextras.carbonio.chats.core.web.security.UserPrincipal;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ChatExportServiceImplTest {

  private final MessageRepository messageRepository = mock(MessageRepository.class);
  private final ChatMessageService chatMessageService = mock(ChatMessageService.class);
  private final FileMetadataRepository fileMetadataRepository = mock(FileMetadataRepository.class);
  private final ProfilingService profilingService = mock(ProfilingService.class);
  private final ChatExportService exportService =
      new ChatExportServiceImpl(
          messageRepository,
          chatMessageService,
          fileMetadataRepository,
          profilingService,
          new ChatExportFormatter());

  private static final String U1 = "00000000-0000-0000-0000-000000000001";
  private static final String U2 = "00000000-0000-0000-0000-000000000002";

  private final UUID roomId = UUID.randomUUID();
  private final UserPrincipal principal = UserPrincipal.create(UUID.randomUUID());
  private final OffsetDateTime base = OffsetDateTime.of(2026, 6, 15, 8, 30, 0, 0, ZoneOffset.UTC);

  @BeforeEach
  void setUp() {
    when(chatMessageService.getVisibilityFloor(anyString(), anyString()))
        .thenReturn(new VisibilityFloor(null));
    when(profilingService.getById(any(), any())).thenReturn(Optional.empty());
  }

  private Message message(int second, String senderId, String text, String attachmentId) {
    return Message.create()
        .id("m" + second)
        .senderId(senderId)
        .text(text)
        .attachmentId(attachmentId)
        .deleted(false)
        .createdAt(base.plusSeconds(second));
  }

  private String export(List<Message> batch) throws Exception {
    when(messageRepository.getByRoomIdAfterCursor(
            eq(roomId.toString()), any(), any(), any(), anyInt()))
        .thenReturn(batch);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    exportService.export(roomId, principal, ZoneOffset.UTC, "Deleted").write(out);
    return out.toString(StandardCharsets.UTF_8);
  }

  @Test
  void batchWithSeveralAttachmentsLoadsMetadataOnce() throws Exception {
    when(fileMetadataRepository.getByIds(any()))
        .thenReturn(
            List.of(
                FileMetadata.create().id("f1").name("one.jpg"),
                FileMetadata.create().id("f2").name("two.pdf")));

    String result =
        export(
            List.of(
                message(1, U1, "first", "f1"),
                message(2, U1, "plain", null),
                message(3, U2, "second", "f2"),
                message(4, U2, "again", "f1")));

    assertEquals(
        "[2026-06-15 08:30:01] "
            + U1
            + ": [one.jpg] first\n"
            + "[2026-06-15 08:30:02] "
            + U1
            + ": plain\n"
            + "[2026-06-15 08:30:03] "
            + U2
            + ": [two.pdf] second\n"
            + "[2026-06-15 08:30:04] "
            + U2
            + ": [one.jpg] again\n",
        result);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<String>> ids = ArgumentCaptor.forClass(List.class);
    verify(fileMetadataRepository, times(1)).getByIds(ids.capture());
    assertEquals(List.of("f1", "f2"), ids.getValue());
    verify(fileMetadataRepository, never()).getById(anyString());
  }

  @Test
  void attachmentWithoutMetadataPrintsEmptyName() throws Exception {
    when(fileMetadataRepository.getByIds(any()))
        .thenReturn(List.of(FileMetadata.create().id("f1").name("one.jpg")));

    String result =
        export(List.of(message(1, U1, "hello", "f1"), message(2, U1, "gone", "missing")));

    assertEquals(
        "[2026-06-15 08:30:01] "
            + U1
            + ": [one.jpg] hello\n[2026-06-15 08:30:02] "
            + U1
            + ": [] gone\n",
        result);
  }
}
