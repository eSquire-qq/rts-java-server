package com.artem.rtsserver.match;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Component;

import com.artem.rtsserver.lobby.LobbyPlayer;
import com.artem.rtsserver.net.server.ClientConnection;


/**
 * Registry of running matches.
 * <p>
 * Called from client network threads (lobby start, disconnects) and from match tick threads
 * ({@code cmd_end_match}). Maps are concurrent for lock-free reads; creating and ending a match
 * are synchronized because each updates both maps and must be atomic.
 */
@Component
public class MatchManager {
	
	private final Map<String, MatchSession> matchesById = new ConcurrentHashMap<>();
	private final Map<Integer, String> matchIdByPlayerId = new ConcurrentHashMap<>();
	
	public synchronized String createMatch(List<LobbyPlayer> players) {
		
		ThreadLocalRandom randomNumber = ThreadLocalRandom.current();
		String matchId;
		
		do {
			int id = randomNumber.nextInt(900000) + 100000;
			matchId = String.valueOf(id);
		}while(matchesById.containsKey(matchId));
		
		MatchSession session = new MatchSession(matchId, players, this);
		matchesById.put(matchId, session);
		
		for(LobbyPlayer player : players) {
			matchIdByPlayerId.put(player.getPlayerId(), matchId);
		}
		
		session.start();
		
		return matchId;
	}
	
	public MatchSession getMatchSession(String matchId) {
		return matchesById.get(matchId);
	}
	
	public synchronized void endMatchSession(String matchId) {
		
		MatchSession session = matchesById.get(matchId);
		
		if(session == null) return;
			session.stop();
		
		
		for(LobbyPlayer player : session.getPlayers()){
			matchIdByPlayerId.remove(player.getPlayerId());
			player.getConn().clearMatchId();
		}
		matchesById.remove(matchId);
		
	}
	
	public MatchSession getMatchByPlayer(int playerId) {

	    String matchId = matchIdByPlayerId.get(playerId);

	    if (matchId == null) {
	        return null;
	    }

	    return matchesById.get(matchId);
	}
}
