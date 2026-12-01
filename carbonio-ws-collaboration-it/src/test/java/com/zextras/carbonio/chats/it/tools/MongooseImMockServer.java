// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockserver.model.HttpRequest.request;
import static org.mockserver.model.HttpResponse.response;

import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.extension.ExtensionContext.Store.CloseableResource;
import org.mockserver.integration.ClientAndServer;
import org.mockserver.model.Header;
import org.mockserver.model.HttpRequest;
import org.mockserver.model.HttpResponse;
import org.mockserver.model.Parameter;
import org.mockserver.model.StringBody;
import org.mockserver.verify.VerificationTimes;

public class MongooseImMockServer extends ClientAndServer implements CloseableResource {

  public MongooseImMockServer(Integer... ports) {
    super(ports);
  }

  public MongooseImMockServer(String remoteHost, Integer remotePort, Integer... ports) {
    super(remoteHost, remotePort, ports);
  }

  private HttpRequest getRequest(String method, String body) {
    HttpRequest request =
        request()
            .withMethod(method)
            .withPath("/api/graphql")
            .withHeaders(Header.header("Authorization", "Basic dXNlcm5hbWU6cGFzc3dvcmQ="));
    if ("GET".equals(method)) {
      request.withQueryStringParameter(Parameter.param("query", body));
    }
    if ("POST".equals(method)) {
      request
          .withHeaders(
              Header.header("Content-Type", "application/json"),
              Header.header("Accept", "application/json"))
          .withBody(StringBody.exact(body));
    }
    return request;
  }

  private HttpResponse getResponse(boolean success) {
    return response()
        .withStatusCode(200)
        .withBody(
            success
                ? "{ \"data\": { \"mock\": \"success\" } }"
                : "{ \"errors\": [ { \"mock\": \"failure\" } ] }")
        .withHeaders(
            Header.header("Authorization", "Basic dXNlcm5hbWU6cGFzc3dvcmQ="),
            Header.header("Accept", "application/json"));
  }

  public HttpRequest getIsAliveRequest() {
    return getRequest("GET", "query checkAuth { checkAuth { authStatus } }");
  }

  public void setIsAliveResponse(boolean success) {
    HttpRequest request = getIsAliveRequest();
    clear(request);
    when(request).respond(getResponse(success));
  }

  public HttpRequest getCreateRoomRequest(String roomId, String senderId) {
    String body =
        "{\"query\":\"mutation muc_light { muc_light { createRoom (mucDomain:"
            + " \\\"muclight.carbonio\\\", "
            + String.format("id: \\\"%s\\\", ", roomId)
            + String.format("owner: \\\"%s@carbonio\\\"", senderId)
            + ") { jid } } }\",\"operationName\":\"muc_light\",\"variables\":{}}";

    return getRequest("POST", body);
  }

  public void mockCreateRoom(String roomId, String senderId, boolean success) {
    HttpRequest request = getCreateRoomRequest(roomId, senderId);
    clear(request);
    when(request).respond(getResponse(success));
  }

  public HttpRequest getAddRoomMemberRequest(String roomId, String senderId, String recipientId) {
    return getRequest(
        "POST",
        "{\"query\":\"mutation muc_light { muc_light { inviteUser ("
            + String.format("room: \\\"%s@muclight.carbonio\\\", ", roomId)
            + String.format("sender: \\\"%s@carbonio\\\", ", senderId)
            + String.format("recipient: \\\"%s@carbonio\\\") ", recipientId)
            + "} }\",\"operationName\":\"muc_light\",\"variables\":{}}");
  }

  public void mockAddRoomMember(
      String roomId, String senderId, String recipientId, boolean success) {
    HttpRequest request = getAddRoomMemberRequest(roomId, senderId, recipientId);
    clear(request);
    when(request).respond(getResponse(success));
  }

  public HttpRequest getRemoveRoomMemberRequest(String roomId, String idToRemove) {
    return getRequest(
        "POST",
        "{\"query\":\"mutation muc_light { muc_light { kickUser ("
            + String.format("room: \\\"%s@muclight.carbonio\\\", ", roomId)
            + String.format("user: \\\"%s@carbonio\\\") ", idToRemove)
            + "} }\",\"operationName\":\"muc_light\",\"variables\":{}}");
  }

  public void mockRemoveRoomMember(String roomId, String idToRemove, boolean success) {
    HttpRequest request = getRemoveRoomMemberRequest(roomId, idToRemove);
    clear(request);
    when(request).respond(getResponse(success));
  }

  public HttpRequest getAddUserToContactsRequest(String user1id, String user2id) {
    return getRequest(
        "POST",
        "{\"query\":\"mutation roster { roster { setMutualSubscription ("
            + String.format("userA: \\\"%s@carbonio\\\", ", user1id)
            + String.format("userB: \\\"%s@carbonio\\\", ", user2id)
            + "action: CONNECT) } }\",\"operationName\":\"roster\",\"variables\":{}}");
  }

  public void mockAddUserToContacts(String user1id, String user2id, boolean success) {
    HttpRequest request = getAddUserToContactsRequest(user1id, user2id);
    clear(request);
    when(request).respond(getResponse(success));
  }

  public HttpRequest getSubscribeToAllRequest(String userId, List<String> contactIds) {
    String contacts =
        contactIds.stream()
            .map(id -> String.format("{jid: \\\"%s@carbonio\\\", name: \\\"\\\", groups: []}", id))
            .collect(Collectors.joining(", "));
    return getRequest(
        "POST",
        "{\"query\":\"mutation roster { roster { subscribeToAll ("
            + String.format(
                "user: {jid: \\\"%s@carbonio\\\", name: \\\"\\\", groups: []}, ", userId)
            + "contacts: ["
            + contacts
            + "]) } }\",\"operationName\":\"roster\",\"variables\":{}}");
  }

  public void mockSubscribeToAll(String userId, List<String> contactIds, boolean success) {
    HttpRequest request = getSubscribeToAllRequest(userId, contactIds);
    clear(request);
    when(request).respond(getResponse(success));
  }

  public void verifySubscribeToAll(String userId, List<String> contactIds) {
    String userPart = String.format("user: {jid: \\\"%s@carbonio\\\"", userId);
    List<HttpRequest> matching =
        Arrays.stream(
                retrieveRecordedRequests(
                    request().withMethod("POST").withBody(StringBody.subString("subscribeToAll"))))
            .filter(recorded -> recorded.getBodyAsString().contains(userPart))
            .toList();
    assertEquals(1, matching.size(), "subscribeToAll calls for user " + userId);
    String body = matching.get(0).getBodyAsString();
    contactIds.forEach(
        id -> assertTrue(body.contains(String.format("{jid: \\\"%s@carbonio\\\"", id)), id));
    assertEquals(contactIds.size() + 1, body.split("jid:", -1).length - 1);
  }

  public void verifyNoSubscribeToAll() {
    verify(
        request().withMethod("POST").withBody(StringBody.subString("subscribeToAll")),
        VerificationTimes.exactly(0));
  }

  public HttpRequest getSendStanzaRequest(String xmppMessage) {
    return getRequest(
        "POST",
        "{\"query\":\"mutation stanza { stanza { sendStanza (stanza: \\\"\\\"\\\""
            + xmppMessage
            + "\\\"\\\"\\\") { id stanza_id } }"
            + " }\",\"operationName\":\"stanza\",\"variables\":{}}");
  }

  public void mockSendStanza(String xmppMessage, boolean success) {
    HttpRequest request = getSendStanzaRequest(xmppMessage);
    clear(request);
    when(request).respond(getResponse(success));
  }

  public void mockSendStanzaContaining(String partialXmppMessage, boolean success) {
    HttpRequest request =
        request()
            .withMethod("POST")
            .withPath("/api/graphql")
            .withHeaders(
                Header.header("Authorization", "Basic dXNlcm5hbWU6cGFzc3dvcmQ="),
                Header.header("Content-Type", "application/json"),
                Header.header("Accept", "application/json"))
            .withBody(StringBody.subString(partialXmppMessage));
    clear(request);
    when(request).respond(getResponse(success));
  }

  @Override
  public void close() {
    ChatsLogger.debug("Stopping mongooseIM mock...");
    super.close();
  }
}
