package com.cluehelper.route;

import static org.junit.Assert.assertEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class WildernessRiskTest
{
	private static final int WHIP = 1;
	private static final int DAGGER = 2;
	private static final int BOOTS = 3;
	private static final int AMULET = 4;
	private static final int LOBSTER = 5;
	private static final int MAX_CAPE = 6;
	private static final int RUNE_POUCH = 7;
	private static final int FIRE_CAPE = 8;
	private static final int SCEPTRE = 9;
	private static final Map<Integer, Long> PRICES = Map.of(WHIP, 1_400_000L, DAGGER, 1_000_000L, BOOTS, 200_000L,
		AMULET, 80_000L, LOBSTER, 200L, RUNE_POUCH, 500_000L);
	private static final Map<Integer, Integer> CARRIED = Map.of(WHIP, 1, DAGGER, 1, BOOTS, 1, AMULET, 1, LOBSTER, 10);

	@Test
	public void banksTheMostCostlyLostStacksUntilUnderTheLimit()
	{
		assertEquals("3 kept: amulet and lobsters lost", List.of(), toBank(CARRIED, 3, 100_000, -1));
		assertEquals("3 kept, lower limit", List.of(AMULET), toBank(CARRIED, 3, 50_000, -1));
		assertEquals("Protect Item keeps the amulet too", List.of(), toBank(CARRIED, 4, 5_000, -1));
		assertEquals("skulled", List.of(WHIP, DAGGER, BOOTS), toBank(CARRIED, 0, 100_000, -1));
		assertEquals("skulled, the whip needed: it stays and doesn't count", List.of(DAGGER, BOOTS), toBank(CARRIED, 0, 100_000, WHIP));
		assertEquals("skulled, the whip worn: two inventory stacks are banked rather than the whip", List.of(DAGGER, BOOTS),
			toBank(CARRIED, Set.of(WHIP), 0, 1_500_000, -1));
		assertEquals("the amulet worn and lost: banking the cheapest kept stack frees its slot", List.of(BOOTS),
			toBank(CARRIED, Set.of(AMULET), 3, 10_000, -1));
	}

	@Test
	public void freeItemsStillTakeSlotsRepairsCostTheirFeeAndThePouchIsNeverKept()
	{
		Map<Integer, Integer> carried = Map.of(WHIP, 1, SCEPTRE, 1, MAX_CAPE, 1, AMULET, 1, RUNE_POUCH, 1, FIRE_CAPE, 1);
		Map<Integer, Long> ranks = new HashMap<>(PRICES);
		ranks.putAll(Map.of(SCEPTRE, 300_000L, MAX_CAPE, 90_000L, FIRE_CAPE, 39_000L));
		Map<Integer, Long> losses = new HashMap<>(PRICES);
		losses.putAll(Map.of(SCEPTRE, 0L, MAX_CAPE, 0L, FIRE_CAPE, 150_000L));
		WildernessRisk.AtRisk risk = new WildernessRisk.AtRisk(carried, ranks, losses, Set.of(RUNE_POUCH), Set.of(MAX_CAPE), Set.of(), 3, 1_000);
		assertEquals("the grave-bound sceptre and the max cape take slots and push the amulet out; the fire cape costs its repair",
			List.of(RUNE_POUCH, FIRE_CAPE, AMULET), risk.toBank(itemId -> false));
	}

	private static List<Integer> toBank(Map<Integer, Integer> carried, int kept, long limit, int needed)
	{
		return toBank(carried, Set.of(), kept, limit, needed);
	}

	private static List<Integer> toBank(Map<Integer, Integer> carried, Set<Integer> worn, int kept, long limit, int needed)
	{
		return new WildernessRisk.AtRisk(carried, PRICES, PRICES, Set.of(), Set.of(), worn, kept, limit).toBank(itemId -> itemId == needed);
	}
}
