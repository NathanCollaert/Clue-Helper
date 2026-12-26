package com.cluehelper.judge;

import com.cluehelper.model.Area;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Condition.Var.Test;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EvaluatorTest
{
	private static final int FINISHED_QUEST = 1;
	private static final int STARTED_QUEST = 2;
	private static final int UNTOUCHED_QUEST = 3;
	private static final int VARP_THAT_IS_SIX = 10;
	private static final int VARP_OF_A_CAST_TEN_MINUTES_AGO = 11;
	private static final int VARBIT_THAT_IS_TWO = 7;
	private static final int MINUTE_NOW = 1000;
	private static final int SKILLS = Skill.values().length;

	// Every level 50 and boosted to 55, standing on level 11 of the Wilderness with a spade and 500 coins, a
	// Dramen staff in hand, the bank open, and two things remembered: three charges, and a count that ran out.
	private static final PlayerState PLAYER = PlayerState.builder()
		.tile(new WorldPoint(3100, 3600, 0))
		.carried(Map.of(ItemID.SPADE, 1, ItemID.COINS, 500))
		.worn(Map.of(ItemID.DRAMEN_STAFF, 1))
		.wornBySlot(Map.of(EquipmentInventorySlot.WEAPON, ItemID.DRAMEN_STAFF))
		.freeInventorySlots(26)
		.realLevels(levelsOf(50))
		.boostedLevels(levelsOf(55))
		.totalLevel(50 * SKILLS)
		.varps(varps())
		.varbits(varbit -> varbit == VARBIT_THAT_IS_TWO ? 2 : 0)
		.startedQuests(Set.of(STARTED_QUEST))
		.finishedQuests(Set.of(FINISHED_QUEST))
		.membersWorld(true)
		.minuteNow(MINUTE_NOW)
		.seenNow(Set.of("bank open"))
		.remembered(Map.of(
			"charges", new Remembered.Value(3, Remembered.Life.FOR_GOOD, 0),
			"ran out", new Remembered.Value(0, Remembered.Life.FOR_GOOD, 0)))
		.build();

	private static final Condition HOLDS = level(Skill.AGILITY, 50, false);
	private static final Condition LEVEL_TOO_HIGH = level(Skill.AGILITY, 51, false);
	private static final Condition NO_KNIFE = has(List.of(ItemID.KNIFE), 1, false);

	private final Evaluator evaluator = new Evaluator();

	@org.junit.Test
	public void everyKindOfLeafHoldsWhenThePlayerHasIt()
	{
		List<Condition> holding = List.of(
			HOLDS,
			level(Skill.AGILITY, 55, true),
			quest(FINISHED_QUEST, false),
			quest(STARTED_QUEST, true),
			var(true, VARP_THAT_IS_SIX, Test.IS, 6),
			var(true, VARP_THAT_IS_SIX, Test.ABOVE, 5),
			var(true, VARP_THAT_IS_SIX, Test.BELOW, 7),
			var(true, VARP_THAT_IS_SIX, Test.HAS_BIT, 1),
			var(false, VARBIT_THAT_IS_TWO, Test.IS, 2),
			has(List.of(ItemID.SPADE), 1, false),
			has(List.of(ItemID.COINS), 500, false),
			has(List.of(ItemID.DRAMEN_STAFF), 1, true),
			wears(List.of(ItemID.DRAMEN_STAFF, ItemID.SPADE), 1),
			empty(EquipmentInventorySlot.HEAD, 0),
			empty(null, 26),
			place(areaAround(3100, 3600), null),
			place(null, 11),
			place(null, null),
			total(List.of(), 50 * SKILLS),
			total(List.of(Skill.ATTACK, Skill.STRENGTH), 100),
			cooldown(VARP_OF_A_CAST_TEN_MINUTES_AGO, 10),
			fact("bank open"),
			fact("charges"),
			charged("charges"),
			charged("never counted"));
		for (Condition condition : holding)
		{
			assertTrue(condition.toString(), evaluator.holds(condition, PLAYER));
		}
	}

	@org.junit.Test
	public void everyKindOfLeafIsMissingWhenThePlayerLacksIt()
	{
		List<Condition> notHolding = List.of(
			LEVEL_TOO_HIGH,
			level(Skill.AGILITY, 56, true),
			quest(STARTED_QUEST, false),
			quest(UNTOUCHED_QUEST, true),
			var(true, VARP_THAT_IS_SIX, Test.IS, 5),
			var(true, VARP_THAT_IS_SIX, Test.ABOVE, 6),
			var(true, VARP_THAT_IS_SIX, Test.BELOW, 6),
			var(true, VARP_THAT_IS_SIX, Test.HAS_BIT, 0),
			var(false, VARBIT_THAT_IS_TWO, Test.IS, 3),
			NO_KNIFE,
			has(List.of(ItemID.COINS), 501, false),
			has(List.of(ItemID.DRAMEN_STAFF), 1, false),
			wears(List.of(ItemID.SPADE), 1),
			wears(List.of(ItemID.DRAMEN_STAFF, ItemID.SPADE), 2),
			empty(EquipmentInventorySlot.WEAPON, 0),
			empty(null, 27),
			place(areaAround(3200, 3200), null),
			place(null, 10),
			total(List.of(), 50 * SKILLS + 1),
			total(List.of(Skill.ATTACK, Skill.STRENGTH), 101),
			cooldown(VARP_OF_A_CAST_TEN_MINUTES_AGO, 11),
			fact("ran out"),
			fact("never happened"),
			charged("ran out"));
		for (Condition condition : notHolding)
		{
			assertEquals(condition.toString(), Optional.of(condition), evaluator.missing(condition, PLAYER));
		}
	}

	@org.junit.Test
	public void aJoinNamesOnlyWhatIsMissing()
	{
		assertTrue(evaluator.holds(all(HOLDS, HOLDS), PLAYER));
		assertEquals(Optional.of(NO_KNIFE), evaluator.missing(all(HOLDS, NO_KNIFE), PLAYER));
		assertEquals(Optional.of(all(LEVEL_TOO_HIGH, NO_KNIFE)),
			evaluator.missing(all(LEVEL_TOO_HIGH, HOLDS, NO_KNIFE), PLAYER));

		assertTrue(evaluator.holds(any(NO_KNIFE, HOLDS), PLAYER));
		assertEquals(Optional.of(any(LEVEL_TOO_HIGH, NO_KNIFE)),
			evaluator.missing(any(LEVEL_TOO_HIGH, NO_KNIFE), PLAYER));
		assertEquals(Optional.of(any(LEVEL_TOO_HIGH, NO_KNIFE)),
			evaluator.missing(any(LEVEL_TOO_HIGH, all(HOLDS, NO_KNIFE)), PLAYER));

		assertTrue(evaluator.holds(none(NO_KNIFE, LEVEL_TOO_HIGH), PLAYER));
		assertFalse(evaluator.holds(none(NO_KNIFE, HOLDS), PLAYER));
		assertEquals(Optional.of(none(HOLDS)), evaluator.missing(none(HOLDS), PLAYER));
	}

	private static int[] levelsOf(int level)
	{
		int[] levels = new int[SKILLS];
		Arrays.fill(levels, level);
		return levels;
	}

	private static int[] varps()
	{
		int[] varps = new int[VARP_OF_A_CAST_TEN_MINUTES_AGO + 1];
		varps[VARP_THAT_IS_SIX] = 6;
		varps[VARP_OF_A_CAST_TEN_MINUTES_AGO] = MINUTE_NOW - 10;
		return varps;
	}

	private static Area areaAround(int x, int y)
	{
		return new Area(List.of(new Area.Rectangle(x - 1, y - 1, x + 1, y + 1, 0)));
	}

	@org.junit.Test
	public void aTileHasTheWildernessLevelTheGameCountsAndNoneInAPlaceLeftOut()
	{
		int[][] tilesWithTheirLevel = {
			// The ditch, the first levels, and the edges to the west, the east and the north.
			{3100, 3524, 0, 0}, {3100, 3525, 0, 1}, {3100, 3527, 0, 1}, {3100, 3528, 0, 2}, {2943, 3600, 0, 0}, {2944, 3600, 0, 11},
			{3391, 3600, 0, 11}, {3392, 3600, 0, 0}, {3100, 3967, 0, 56}, {3100, 3968, 0, 0},
			// The Ferox Enclave: the corners of its five rectangles, a floor up, and the tiles beside it.
			{3123, 3622, 0, 0}, {3124, 3631, 0, 0}, {3125, 3617, 0, 0}, {3140, 3639, 0, 0}, {3138, 3636, 0, 0}, {3155, 3645, 0, 0},
			{3141, 3625, 0, 0}, {3154, 3635, 0, 0}, {3141, 3619, 0, 0}, {3147, 3624, 0, 0}, {3135, 3629, 1, 0},
			{3122, 3625, 0, 14}, {3135, 3616, 0, 13}, {3135, 3640, 0, 16}, {3156, 3640, 0, 16},
			// North of the Black Knights' Fortress: the corners of its four, and the tiles beside them.
			{2997, 3525, 0, 0}, {3030, 3533, 0, 0}, {3005, 3534, 0, 0}, {3025, 3543, 0, 0}, {3000, 3534, 0, 0}, {3004, 3538, 0, 0},
			{3031, 3525, 0, 0}, {3032, 3526, 0, 0}, {2996, 3526, 0, 1}, {3033, 3526, 0, 1}, {3026, 3540, 0, 3}, {3010, 3544, 0, 4},
			// Underground: Edgeville's dungeon, the Revenant Caves, and the tiles beside the two rectangles left out.
			{3132, 9917, 0, 0}, {3132, 9918, 0, 1}, {3120, 9960, 0, 6}, {3200, 10060, 0, 18}, {3072, 9950, 0, 4}, {3135, 9950, 0, 4},
			{2944, 9984, 0, 9}, {3300, 10048, 0, 17},
			// Their corners, and in them the passageway under Falador, the Enclave's dungeon and the Slayer Tower's basement.
			{2944, 9918, 0, 0}, {3071, 9983, 0, 0}, {3136, 9918, 0, 0}, {3461, 10047, 0, 0},
			{3065, 9951, 0, 0}, {3158, 10027, 0, 0}, {3412, 9932, 3, 0}};

		for (int[] tile : tilesWithTheirLevel)
		{
			assertEquals("at " + tile[0] + " " + tile[1] + " " + tile[2], tile[3], evaluator.wildernessLevelOf(new WorldPoint(tile[0], tile[1], tile[2])));
		}
	}

	private static Condition level(Skill skill, int atLeast, boolean boosted)
	{
		return Condition.builder().level(new Condition.Level(skill, atLeast, boosted)).build();
	}

	private static Condition quest(int quest, boolean started)
	{
		return Condition.builder().quest(new Condition.QuestAt(quest, started)).build();
	}

	private static Condition var(boolean varp, int id, Test test, int value)
	{
		return Condition.builder().var(new Condition.Var(varp, id, test, value)).build();
	}

	private static Condition has(List<Integer> items, int count, boolean worn)
	{
		return Condition.builder().has(new Condition.Has(items, null, count, worn, false)).build();
	}

	private static Condition wears(List<Integer> items, int count)
	{
		return Condition.builder().wears(new Condition.Wears(items, null, count)).build();
	}

	private static Condition empty(EquipmentInventorySlot slot, int inventorySlots)
	{
		return Condition.builder().empty(new Condition.Empty(slot, inventorySlots)).build();
	}

	private static Condition place(Area area, Integer wildernessAtMost)
	{
		return Condition.builder().place(new Condition.Place(area, wildernessAtMost, area == null && wildernessAtMost == null)).build();
	}

	private static Condition total(List<Skill> skills, int atLeast)
	{
		return Condition.builder().total(new Condition.Total(skills, atLeast)).build();
	}

	private static Condition cooldown(int varp, int minutes)
	{
		return Condition.builder().cooldown(new Condition.Cooldown(true, varp, minutes)).build();
	}

	private static Condition charged(String name)
	{
		return Condition.builder().charged(name).build();
	}

	private static Condition fact(String name)
	{
		return Condition.builder().fact(name).build();
	}

	private static Condition all(Condition... parts)
	{
		return Condition.builder().all(List.of(parts)).build();
	}

	private static Condition any(Condition... parts)
	{
		return Condition.builder().any(List.of(parts)).build();
	}

	private static Condition none(Condition... parts)
	{
		return Condition.builder().none(List.of(parts)).build();
	}
}
