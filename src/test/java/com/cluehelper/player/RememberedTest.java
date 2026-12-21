package com.cluehelper.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import java.util.Optional;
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
}
