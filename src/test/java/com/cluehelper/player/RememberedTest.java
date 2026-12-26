package com.cluehelper.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.runelite.api.gameval.ItemID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

public class RememberedTest
{
	@Test
	public void aStorageSavedAndReadBackHoldsTheSameAmountsAndOneThatDoesNotReadWasNeverSeen()
	{
		Remembered.Seen bank = new Remembered.Seen(Map.of(ItemID.COINS, 2_147_000_000, ItemID.LAWRUNE, 1_200,
			ItemID.AMULET_OF_GLORY_4, 3), 29_455_123);

		Optional<Remembered.Seen> readBack = Remembered.seenFrom(RuneLiteAPI.GSON, RuneLiteAPI.GSON.toJson(bank));

		assertEquals(Optional.of(bank), readBack);
		for (String doesNotRead : new String[]{null, "", "not json", "[1, 2]", "{}", "{\"items\": \"many\"}"})
		{
			assertTrue("never seen: " + doesNotRead, Remembered.seenFrom(RuneLiteAPI.GSON, doesNotRead).isEmpty());
		}
	}

	@Test
	public void whatWasLearnedForAStepIsGoneAtTheNextOne()
	{
		Remembered remembered = new Remembered();
		remembered.learn("box solved", 1, Remembered.Life.FOR_A_STEP);
		assertEquals(Set.of("box solved"), remembered.values().keySet());

		remembered.forgetTheStep();

		assertEquals(Set.of(), remembered.values().keySet());
	}

	@Test
	public void whatWasRememberedReadsBackAndAValueThatDoesNotReadIsNothingRemembered()
	{
		Map<String, Remembered.Value> values = Map.of("Ring of dueling", new Remembered.Value(3, Remembered.Life.UNTIL_NEXT_CHECKED, 29_455_123));

		assertEquals(values, Remembered.valuesFrom(RuneLiteAPI.GSON, RuneLiteAPI.GSON.toJson(values)));
		for (String doesNotRead : new String[]{null, "", "not json", "[1, 2]", "7", "{\"Ring of dueling\": 3}"})
		{
			assertTrue("nothing remembered: " + doesNotRead, Remembered.valuesFrom(RuneLiteAPI.GSON, doesNotRead).isEmpty());
		}
	}
}
