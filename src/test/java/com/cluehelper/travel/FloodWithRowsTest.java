package com.cluehelper.travel;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Area;
import com.cluehelper.model.Area.Rectangle;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Transport;
import java.util.List;
import net.runelite.api.Skill;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class FloodWithRowsTest
{
	// Four rooms in a row with no way between them on foot: tiles 100 and 101, 102 and 103, 104 to 106 with a door
	// between 104 and 105, and 107 and 108. A tile with no open edge cannot be stood on, so no room is one tile.
	public static final CollisionMap MAP = HandDrawnMap.at(100, 100, 0,
		"+-+-+-+-+-+-+-+-+-+",
		"|. .|. .|.D. .|. .|",
		"+-+-+-+-+-+-+-+-+-+");
	private static final Condition AGILITY_50 = Condition.builder().level(new Condition.Level(Skill.AGILITY, 50, false)).build();
	private static final int DOOR = 2;
	private static final int DROP = 2 * 2;
	private static final int RING = 2 * (1 + 2);
	private static final int DOORWAY = 1 + 2;
	private static final List<Transport> CROSSINGS = List.of(
		crossing("Open Guild door", 101, 102, AGILITY_50, 1),
		crossing("Open Guild door", 102, 101, AGILITY_50, 1),
		crossing("Jump-down Ledge", 103, 104, null, 2));
	private static final List<Transport> RINGS = List.of(ring(100, null), ring(106, AGILITY_50), ring(107, null));

	private final OpenRows forTheMaxed = rowsOpenTo("maxed");
	private final OpenRows forTheNew = rowsOpenTo("new");

	@Test
	public void aPlayerWhoMeetsEveryNeedGoesByDoorDropAndRing()
	{
		WalkCosts costs = new Flood(MAP, forTheMaxed).to(tile(107));

		assertEquals("a ring away", RING, costs.from(100, 100, 0));
		assertEquals("a ring away", RING, costs.from(106, 100, 0));
		assertEquals(RING + 1, costs.from(105, 100, 0));
		assertEquals("through the doorway to the ring", RING + 1 + DOORWAY, costs.from(104, 100, 0));
		assertEquals("through the guild door to the west ring, not down the drop", RING + 1 + DOOR, costs.from(102, 100, 0));
		assertEquals(RING + 1 + DOOR + 1, costs.from(103, 100, 0));
	}

	@Test
	public void aPlayerWhoLacksTheLevelPassesNoDoorAndBoardsNoRingThatAsksIt()
	{
		WalkCosts costs = new Flood(MAP, forTheNew).to(tile(107));

		assertEquals("the west ring asks nothing", RING, costs.from(100, 100, 0));
		assertEquals("behind the guild door", WalkCosts.NOT_REACHED, costs.from(102, 100, 0));
		assertEquals("the east ring is closed to board", WalkCosts.NOT_REACHED, costs.from(106, 100, 0));
		assertEquals("and to land on", WalkCosts.NOT_REACHED, new Flood(MAP, forTheNew).to(tile(106)).from(100, 100, 0));
	}

	@Test
	public void aDropIsFollowedDownAndNeverUp()
	{
		assertEquals(DROP, new Flood(MAP, forTheNew).to(tile(104)).from(103, 100, 0));
		assertEquals(WalkCosts.NOT_REACHED, new Flood(MAP, forTheNew).to(tile(103)).from(104, 100, 0));
	}

	@Test
	public void twoSetsOfRowsAreEqualWhenEveryAnswerIs()
	{
		assertEquals(forTheNew, rowsOpenTo("new"));
		assertEquals(false, forTheNew.equals(forTheMaxed));
	}

	public static OpenRows rowsOpenTo(String account)
	{
		MadeUpAccount player = MadeUpAccount.all().stream()
			.filter(madeUp -> madeUp.getName().equals(account))
			.findFirst()
			.orElseThrow();
		Evaluator evaluator = new Evaluator();
		return OpenRows.of(RINGS, CROSSINGS, row -> row.getNeeds() == null || evaluator.holds(row.getNeeds(), player.playerState()), row -> row.getWalkInsideTheHouse());
	}

	private static Transport crossing(String name, int fromX, int toX, Condition needs, int ticks)
	{
		return new Transport(name, null, tile(fromX), tile(toX), null, needs, null, 0, 0, ticks, null, null, 0);
	}

	private static Transport ring(int x, Condition needs)
	{
		return new Transport("Fairy ring", null, tile(x), tile(x), "fairy rings", needs, null, 0, 1, 2, null, null, 0);
	}

	public static Area tile(int x)
	{
		return new Area(List.of(new Rectangle(x, 100, x, 100, 0)));
	}
}
