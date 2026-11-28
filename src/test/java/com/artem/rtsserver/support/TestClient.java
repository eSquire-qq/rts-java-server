package com.artem.rtsserver.support;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import com.artem.rtsserver.net.server.ClientConnection;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A client connection without a real socket: everything the server sends is written to an
 * in-memory buffer, so tests can read and parse the messages.
 */
public class TestClient extends ClientConnection {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final StringWriter buffer;

	private TestClient(int playerId, StringWriter buffer) {
		super(playerId, null, new PrintWriter(buffer, true));
		this.buffer = buffer;
	}

	public static TestClient withId(int playerId) {
		return new TestClient(playerId, new StringWriter());
	}

	/** All messages received so far, parsed as JSON. Fails the test if any line is not valid JSON. */
	public List<JsonNode> messages() {
		String all;
		synchronized (buffer) {
			all = buffer.toString();
		}
		List<JsonNode> result = new ArrayList<>();
		for (String line : all.split("\\R")) {
			if (line.isBlank())
				continue;
			try {
				result.add(MAPPER.readTree(line));
			} catch (Exception e) {
				throw new AssertionError("Server sent invalid JSON to player " + getPlayerId() + ": " + line, e);
			}
		}
		return result;
	}

	public List<JsonNode> messagesOfType(String type) {
		return messages().stream().filter(m -> type.equals(m.path("type").asText())).toList();
	}

	public JsonNode lastOfType(String type) {
		List<JsonNode> list = messagesOfType(type);
		return list.isEmpty() ? null : list.get(list.size() - 1);
	}

	/** Waits until a "state" message matching the condition arrives, or fails after the timeout. */
	public JsonNode awaitState(Predicate<JsonNode> condition, long timeoutMs) throws InterruptedException {
		long deadline = System.currentTimeMillis() + timeoutMs;
		while (System.currentTimeMillis() < deadline) {
			JsonNode state = lastOfType("state");
			if (state != null && condition.test(state))
				return state;
			Thread.sleep(20);
		}
		throw new AssertionError("No matching state within " + timeoutMs + " ms for player " + getPlayerId());
	}

	public void clear() {
		synchronized (buffer) {
			buffer.getBuffer().setLength(0);
		}
	}
}
