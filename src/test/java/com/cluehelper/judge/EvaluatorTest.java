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
		.filledSlots(Set.of(EquipmentInventorySlot.WEAPON))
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
