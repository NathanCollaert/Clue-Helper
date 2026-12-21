package com.cluehelper.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Fact;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.api.gameval.ObjectID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

public class FactWatcherTest
{
	private static final String GLORY = "house mounted glory";
	private static final String NEXUS = "house portal nexus";
	private static final String EXIT = "house exit portal";
	private static final long MINUTE = 29_455_123;

	@Test
	public void aHouseVisitSetsEveryPieceSeenOrNotAndAPieceGoneReadsFalseWhileOneNeverSeenStaysUnlearned()
	{
		List<Fact> facts = new BakedFile(RuneLiteAPI.GSON).load("facts", Fact.class);
		List<String> pieces = facts.stream()
			.filter(fact -> fact.getKind() == Fact.Kind.HOUSE_PIECE)
			.map(Fact::getName)
			.collect(Collectors.toList());
		Map<String, Remembered.Value> remembered = new HashMap<>();

		Map<String, Integer> firstVisit = byName(FactWatcher.whatTheHouseHas(facts,
			Set.of(ObjectID.POH_TROPHY_AMULETOFGLORY_4, ObjectID.POH_NEXUS_PORTAL_2, ObjectID.POH_EXIT_PORTAL)));
		assertEquals(Set.copyOf(pieces), firstVisit.keySet());
		firstVisit.forEach((piece, value) -> assertEquals(piece, piece.equals(GLORY) || piece.equals(NEXUS) || piece.equals(EXIT) ? 1 : 0, (int) value));
		firstVisit.forEach((piece, value) -> remembered.put(piece, new Remembered.Value(value, Remembered.Life.UNTIL_SEEN_AGAIN, MINUTE)));
		assertTrue(holds(GLORY, remembered));

		Map<String, Integer> secondVisit = byName(FactWatcher.whatTheHouseHas(facts,
			Set.of(ObjectID.POH_NEXUS_PORTAL_2, ObjectID.POH_EXIT_PORTAL)));
		secondVisit.forEach((piece, value) -> remembered.put(piece, new Remembered.Value(value, Remembered.Life.UNTIL_SEEN_AGAIN, MINUTE)));
		assertEquals(0, remembered.get(GLORY).getValue());
		assertFalse(holds(GLORY, remembered));
		assertTrue(holds(NEXUS, remembered));

		facts.stream()
			.filter(fact -> fact.getKind() != Fact.Kind.HOUSE_PIECE)
			.forEach(fact -> assertFalse("never seen: " + fact.getName(), remembered.containsKey(fact.getName())));
	}

	private static Map<String, Integer> byName(Map<Fact, Integer> values)
	{
		return values.entrySet().stream().collect(Collectors.toMap(entry -> entry.getKey().getName(), Map.Entry::getValue));
	}

	private static boolean holds(String fact, Map<String, Remembered.Value> remembered)
	{
		PlayerState player = PlayerState.builder().seenNow(Set.of()).remembered(Map.copyOf(remembered)).build();
		return new Evaluator().holds(Condition.builder().fact(fact).build(), player);
	}
}
