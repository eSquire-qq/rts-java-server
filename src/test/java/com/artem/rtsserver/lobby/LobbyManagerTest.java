package com.artem.rtsserver.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.artem.rtsserver.match.MatchManager;
import com.artem.rtsserver.match.MatchSession;
import com.artem.rtsserver.support.TestClient;
import com.fasterxml.jackson.databind.JsonNode;

class LobbyManagerTest {

	private MatchManager matchManager;
	private LobbyManager lobbyManager;
	private final List<TestClient> clients = new ArrayList<>();

	@BeforeEach
	void setUp() {
		matchManager = new MatchManager();
		lobbyManager = new LobbyManager(matchManager);
	}

	@AfterEach
	void stopMatches() {
		for (TestClient c : clients) {
			if (c.getMatchId() != null)
				matchManager.endMatchSession(c.getMatchId());
		}
	}

	private TestClient client(int id) {
		TestClient c = TestClient.withId(id);
		clients.add(c);
		return c;
	}

	@Test
	void createLobbyReturnsSixDigitIdAndSendsLobbyState() {
		TestClient host = client(1);

		String lobbyId = lobbyManager.createLobby(host);

		assertNotNull(lobbyId);
		assertTrue(lobbyId.matches("\\d{6}"), "lobby id should be 6 digits: " + lobbyId);
		JsonNode state = host.lastOfType("lobby_state");
		assertEquals(lobbyId, state.path("lobbyId").asText());
		assertEquals(1, state.path("players").size());
	}

	@Test
	void playerCannotCreateSecondLobby() {
		TestClient host = client(1);
		assertNotNull(lobbyManager.createLobby(host));

		assertNull(lobbyManager.createLobby(host));
	}

	@Test
	void joinAddsPlayerAndBroadcastsToEveryone() {
		TestClient host = client(1);
		TestClient guest = client(2);
		String lobbyId = lobbyManager.createLobby(host);

		assertTrue(lobbyManager.joinLobby(lobbyId, guest));

		assertEquals(2, host.lastOfType("lobby_state").path("players").size());
		assertEquals(2, guest.lastOfType("lobby_state").path("players").size());
	}

	@Test
	void joinFailsForUnknownOrFullLobby() {
		String lobbyId = lobbyManager.createLobby(client(1));
		assertTrue(lobbyManager.joinLobby(lobbyId, client(2)));

		assertFalse(lobbyManager.joinLobby(lobbyId, client(3)), "lobby is full (max 2 players)");
		assertFalse(lobbyManager.joinLobby("000000", client(4)), "lobby does not exist");
	}

	@Test
	void matchStartsWhenAllPlayersAreReady() {
		TestClient host = client(1);
		TestClient guest = client(2);
		String lobbyId = lobbyManager.createLobby(host);
		lobbyManager.joinLobby(lobbyId, guest);

		lobbyManager.setReady(1, true);
		assertTrue(host.messagesOfType("match_start").isEmpty(), "must wait for the second player");

		lobbyManager.setReady(2, true);

		String matchId = host.lastOfType("match_start").path("matchId").asText();
		assertEquals(matchId, guest.lastOfType("match_start").path("matchId").asText());
		assertTrue(host.isInMatch());
		assertTrue(guest.isInMatch());
		MatchSession session = matchManager.getMatchByPlayer(1);
		assertNotNull(session);
		assertEquals(matchId, session.getMatchId());
		assertFalse(lobbyManager.joinLobby(lobbyId, client(3)), "lobby is removed after the match starts");
	}

	@Test
	void disconnectInLobbyRemovesPlayerAndEmptyLobby() {
		TestClient host = client(1);
		TestClient guest = client(2);
		String lobbyId = lobbyManager.createLobby(host);
		lobbyManager.joinLobby(lobbyId, guest);

		lobbyManager.onDisconnection(2);
		assertEquals(1, host.lastOfType("lobby_state").path("players").size());

		lobbyManager.onDisconnection(1);
		assertFalse(lobbyManager.joinLobby(lobbyId, client(3)), "empty lobby should be deleted");
	}

	@Test
	void disconnectDuringMatchEndsMatchForEveryone() {
		TestClient host = client(1);
		TestClient guest = client(2);
		String lobbyId = lobbyManager.createLobby(host);
		lobbyManager.joinLobby(lobbyId, guest);
		lobbyManager.setReady(1, true);
		lobbyManager.setReady(2, true);

		lobbyManager.onDisconnection(2);

		assertNull(matchManager.getMatchByPlayer(1));
		assertFalse(host.isInMatch());
		assertFalse(guest.isInMatch());
	}

	@Test
	void concurrentLobbyCreationGivesEveryPlayerAUniqueLobby() throws Exception {
		int players = 500;
		ExecutorService pool = Executors.newFixedThreadPool(32);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<String>> results = new ArrayList<>();

		for (int i = 1; i <= players; i++) {
			TestClient c = client(i);
			results.add(pool.submit(() -> {
				start.await();
				return lobbyManager.createLobby(c);
			}));
		}
		start.countDown();

		Set<String> ids = new HashSet<>();
		for (Future<String> f : results) {
			String id = f.get(5, TimeUnit.SECONDS);
			assertNotNull(id);
			ids.add(id);
		}
		pool.shutdown();
		assertEquals(players, ids.size(), "every lobby id must be unique");
	}

	@Test
	void concurrentJoinsNeverOverfillLobby() throws Exception {
		for (int round = 0; round < 50; round++) {
			setUp();
			String lobbyId = lobbyManager.createLobby(client(1000 + round * 100));

			int joiners = 20;
			ExecutorService pool = Executors.newFixedThreadPool(joiners);
			CountDownLatch start = new CountDownLatch(1);
			List<Future<Boolean>> results = new ArrayList<>();
			for (int i = 1; i <= joiners; i++) {
				TestClient c = client(1000 + round * 100 + i);
				results.add(pool.submit(() -> {
					start.await();
					return lobbyManager.joinLobby(lobbyId, c);
				}));
			}
			start.countDown();

			int joined = 0;
			for (Future<Boolean> f : results) {
				if (f.get(5, TimeUnit.SECONDS))
					joined++;
			}
			pool.shutdown();
			assertEquals(1, joined, "exactly one player may join a 2-player lobby (round " + round + ")");
		}
	}
}
