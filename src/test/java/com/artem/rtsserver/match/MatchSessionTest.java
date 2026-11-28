package com.artem.rtsserver.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.artem.rtsserver.lobby.LobbyPlayer;
import com.artem.rtsserver.support.TestClient;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Runs a real match (with its 20 ticks/s loop) for two test clients and checks the state they receive.
 * Initial setup from {@link MatchSession#start()}: player 1 owns swordsman #1 at (0,0), player 2 owns
 * archer #2 at (5,0), each player has 500 gold, 200 lumber and 10 max supply.
 */
class MatchSessionTest {

	private static final long TIMEOUT_MS = 3000;

	private MatchManager matchManager;
	private MatchSession session;
	private TestClient p1;
	private TestClient p2;

	@BeforeEach
	void startMatch() {
		matchManager = new MatchManager();
		p1 = TestClient.withId(1);
		p2 = TestClient.withId(2);
		String matchId = matchManager.createMatch(List.of(new LobbyPlayer(p1), new LobbyPlayer(p2)));
		session = matchManager.getMatchSession(matchId);
	}

	@AfterEach
	void endMatch() {
		matchManager.endMatchSession(session.getMatchId());
	}

	@Test
	void stateMessageIsValidJsonWithAllSections() throws Exception {
		JsonNode state = p1.awaitState(s -> s.path("tick").asInt() >= 3, TIMEOUT_MS);

		assertTrue(state.path("units").isArray());
		assertTrue(state.path("buildings").isArray());
		assertTrue(state.path("players").isArray());
		assertTrue(state.path("resources").isArray());
		assertEquals(2, state.path("buildings").size());
		assertEquals(2, state.path("players").size());
	}

	@Test
	void ownerCanMoveOwnUnit() throws Exception {
		session.enqueueCommand(1, "{\"type\":\"cmd_move\",\"unitId\":1,\"x\":3,\"y\":0}");

		JsonNode state = p1.awaitState(s -> unit(s, 1).path("x").asDouble() > 2.9, TIMEOUT_MS);

		assertEquals(0.0, unit(state, 1).path("y").asDouble(), 0.001);
	}

	@Test
	void playerCannotMoveOpponentsUnit() throws Exception {
		session.enqueueCommand(2, "{\"type\":\"cmd_move\",\"unitId\":1,\"x\":3,\"y\":0}");
		long tickAfterCommand = p1.awaitState(s -> true, TIMEOUT_MS).path("tick").asLong() + 10;

		JsonNode state = p1.awaitState(s -> s.path("tick").asLong() >= tickAfterCommand, TIMEOUT_MS);

		assertEquals(0.0, unit(state, 1).path("x").asDouble(), 0.001, "unit of player 1 must not move");
	}

	@Test
	void moveTargetIsClampedToWorldBounds() throws Exception {
		session.enqueueCommand(1, "{\"type\":\"cmd_move\",\"unitId\":1,\"x\":0,\"y\":-1000}");
		long tickAfterCommand = p1.awaitState(s -> true, TIMEOUT_MS).path("tick").asLong() + 5;

		JsonNode state = p1.awaitState(s -> s.path("tick").asLong() >= tickAfterCommand, TIMEOUT_MS);

		double y = unit(state, 1).path("y").asDouble();
		assertTrue(y < 0 && y >= -50, "unit should walk towards the world edge, not past it: y=" + y);
	}

	@Test
	void buildingHouseAddsBuildingAndSupply() throws Exception {
		session.enqueueCommand(1, "{\"type\":\"cmd_build\",\"buildingType\":\"house\",\"x\":2,\"y\":2}");

		JsonNode state = p1.awaitState(s -> s.path("buildings").size() == 3, TIMEOUT_MS);

		JsonNode house = building(state, "house");
		assertEquals(1, house.path("owner").asInt());
		assertEquals(15, player(state, 1).path("maxSupply").asInt());
	}

	@Test
	void unknownBuildingTypeIsIgnored() throws Exception {
		session.enqueueCommand(1, "{\"type\":\"cmd_build\",\"buildingType\":\"castle\",\"x\":2,\"y\":2}");
		long tickAfterCommand = p1.awaitState(s -> true, TIMEOUT_MS).path("tick").asLong() + 5;

		JsonNode state = p1.awaitState(s -> s.path("tick").asLong() >= tickAfterCommand, TIMEOUT_MS);

		assertEquals(2, state.path("buildings").size());
	}

	@Test
	void bothPlayersReceiveTheSameState() throws Exception {
		long tick = p1.awaitState(s -> s.path("tick").asInt() >= 5, TIMEOUT_MS).path("tick").asLong();

		JsonNode stateP2 = p2.awaitState(s -> s.path("tick").asLong() >= tick, TIMEOUT_MS);

		assertEquals(2, stateP2.path("units").size());
		assertEquals(2, stateP2.path("players").size());
	}

	private static JsonNode unit(JsonNode state, int id) {
		for (JsonNode u : state.path("units"))
			if (u.path("id").asInt() == id)
				return u;
		throw new AssertionError("unit " + id + " not in state");
	}

	private static JsonNode building(JsonNode state, String type) {
		for (JsonNode b : state.path("buildings"))
			if (type.equals(b.path("type").asText()))
				return b;
		throw new AssertionError("building " + type + " not in state");
	}

	private static JsonNode player(JsonNode state, int id) {
		for (JsonNode p : state.path("players"))
			if (p.path("playerId").asInt() == id)
				return p;
		throw new AssertionError("player " + id + " not in state");
	}
}
