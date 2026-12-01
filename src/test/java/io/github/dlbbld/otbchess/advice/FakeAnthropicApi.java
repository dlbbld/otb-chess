// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;

/**
 * A stand-in for the Anthropic API on this machine: it takes the requests the SDK really sends and answers in the
 * API's own format, so that the connection to Claude is tested without a key and without a cost.
 */
public final class FakeAnthropicApi implements AutoCloseable {

  /** A request as it arrived. */
  public record Call(String path, String apiKey, JsonObject body) {
  }

  /** What to answer: an HTTP status and a body. */
  public record Response(int status, String body) {
  }

  private final HttpServer server;
  private final List<Call> calls = new CopyOnWriteArrayList<>();
  private volatile Function<Call, Response> responder = call -> message("NONE", "ANSWERED", "An answer.");

  public FakeAnthropicApi() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> {
      final String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      // The SDK sends the key as a bearer token.
      final String authorization = exchange.getRequestHeaders().getFirst("Authorization");
      final Call call = new Call(exchange.getRequestURI().getPath(),
          authorization == null ? exchange.getRequestHeaders().getFirst("x-api-key")
              : authorization.replaceFirst("^Bearer ", ""),
          body.isBlank() ? new JsonObject() : JsonParser.parseString(body).getAsJsonObject());
      calls.add(call);
      final Response response = responder.apply(call);
      final byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(response.status(), bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
  }

  public String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  public List<Call> calls() {
    return calls;
  }

  public void respond(Function<Call, Response> responder) {
    this.responder = responder;
  }

  /** A complete reply of the model: the judgement as the JSON text the API returns. */
  public static Response message(String conduct, String scope, String answer) {
    final JsonObject judgement = new JsonObject();
    judgement.addProperty("conduct", conduct);
    judgement.addProperty("scope", scope);
    judgement.addProperty("text", answer);
    return reply("end_turn", judgement.toString(), 1200, 0, 0, 80);
  }

  public static Response reply(String stopReason, String text, long input, long cacheWrite, long cacheRead,
      long output) {
    final JsonObject message = new JsonObject();
    message.addProperty("id", "msg_test");
    message.addProperty("type", "message");
    message.addProperty("role", "assistant");
    message.addProperty("model", "claude-opus-5-5");
    final JsonArray content = new JsonArray();
    if (text != null) {
      final JsonObject block = new JsonObject();
      block.addProperty("type", "text");
      block.addProperty("text", text);
      content.add(block);
    }
    message.add("content", content);
    message.addProperty("stop_reason", stopReason);
    message.add("stop_sequence", null);
    final JsonObject usage = new JsonObject();
    usage.addProperty("input_tokens", input);
    usage.addProperty("cache_creation_input_tokens", cacheWrite);
    usage.addProperty("cache_read_input_tokens", cacheRead);
    usage.addProperty("output_tokens", output);
    message.add("usage", usage);
    return new Response(200, message.toString());
  }

  public static Response error(int status, String type) {
    return new Response(status,
        "{\"type\":\"error\",\"error\":{\"type\":\"" + type + "\",\"message\":\"test\"}}");
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
