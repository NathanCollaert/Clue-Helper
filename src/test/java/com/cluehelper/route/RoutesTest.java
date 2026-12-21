package com.cluehelper.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.ClueHelperConfig.SaveConsumables;
import com.cluehelper.MadeUpAccount;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Area;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.travel.Flood;
import com.cluehelper.travel.FloodWithRowsTest;
import com.cluehelper.travel.OpenRows;
import com.cluehelper.travel.Transports;
import com.cluehelper.travel.UsableTransportsTest;
import com.cluehelper.travel.WalkCosts;
import com.cluehelper.travel.Walks;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntUnaryOperator;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import org.junit.Test;

/**
 * On the hand-drawn map of four rooms in a row with no way between them on foot. From the first room to the third
 * there are two gates, each with a toll of ten coins, and beside each gate a slow way round that is free.
 */
public class RoutesTest
{
	private static final WorldPoint IN_THE_FIRST_ROOM = new WorldPoint(100, 100, 0);
	private static final Area AREA = FloodWithRowsTest.tile(104);
	private static final Condition.Has TEN_COINS = new Condition.Has(List.of(ItemID.COINS), null, 10, false, false);
	private static final List<Transport> CROSSINGS = List.of(
		crossing("First toll gate", 101, 102, 1, TEN_COINS),
		crossing("Round the first gate", 101, 102, 20, null),
		crossing("Second toll gate", 103, 104, 1, TEN_COINS),
		crossing("Round the second gate", 103, 104, 20, null));

	private final Evaluator evaluator = new Evaluator();
	private final Routes routes = routesOverTheHandDrawnMap();

	@Test
	public void aRouteTakesNoMoreTollGatesThanThePlayerHasCoinsFor()
	{
		assertEquals(List.of("Round the first gate", "Round the second gate"), rowsTakenWithCoins(0));
		assertEquals("each gate is open by itself; the second is closed once the first has taken the coins",
			List.of("First toll gate", "Round the second gate"), rowsTakenWithCoins(10));
		assertEquals(List.of("First toll gate", "Second toll gate"), rowsTakenWithCoins(20));
	}

	@Test
	public void theRowsAndTeleportsAreJudgedAgainAfterEveryKindOfChangeAndNotAfterAStepAtTheSameLevel() throws InterruptedException
	{
		Transports catalog = UsableTransportsTest.loadedTransports();
		PlayerState mid = MadeUpAccount.all().stream()
			.filter(account -> account.getName().equals("mid"))
			.findFirst().orElseThrow()
			.playerState();
		Map<String, UnaryOperator<PlayerState>> changes = new LinkedHashMap<>();
		changes.put("an item", player -> player.toBuilder().carried(Map.of()).build());
		changes.put("a worn item", player -> player.toBuilder().worn(Map.of(ItemID.DRAMEN_STAFF, 1)).build());
		changes.put("a var", player -> player.toBuilder()
			.varps(withOneMore(MadeUpAccount.MORE_THAN_ANY_VARP, VarPlayerID.QP, player::varp)).build());
		changes.put("a level", player -> player.toBuilder()
			.boostedLevels(withOneMore(Skill.values().length, Skill.AGILITY.ordinal(), skill -> player.boostedLevel(Skill.values()[skill])))
			.build());
		changes.put("a remembered count", player -> player.toBuilder()
			.remembered(Map.of("Ring of dueling", new Remembered.Value(3, Remembered.Life.UNTIL_NEXT_CHECKED, 0))).build());
		changes.put("the Wilderness level", player -> player.toBuilder().tile(new WorldPoint(3100, 3720, 0)).build());
		changes.put("the minute", player -> player.toBuilder().minuteNow(player.getMinuteNow() + 1).build());
		Routes routes = judgingRoutes(catalog);

		for (Map.Entry<String, UnaryOperator<PlayerState>> change : changes.entrySet())
		{
			Routes.Question before = routes.questionOf(AREA, mid);
			PlayerState changed = change.getValue().apply(mid);
			Routes.Question after = routes.questionOf(AREA, changed);
			assertNotSame("judged again after " + change.getKey(), before.getTeleports(), after.getTeleports());
			assertEquals("after " + change.getKey(), judgingRoutes(catalog).questionOf(AREA, changed), after);
		}

		Routes.Question before = routes.questionOf(AREA, mid);
		int[] withTheDateOn = withOneMore(MadeUpAccount.MORE_THAN_ANY_VARP, VarPlayerID.DATE_VARS, mid::varp);
		PlayerState aStepOn = mid.toBuilder()
			.tile(mid.getTile().dx(1))
			.ticksSinceLogin(mid.getTicksSinceLogin() + 1)
			.varps(withOneMore(MadeUpAccount.MORE_THAN_ANY_VARP, VarPlayerID.MAP_CLOCK, varp -> withTheDateOn[varp]))
			.varbits(mid::varbit)
			.remembered(new HashMap<>(mid.getRemembered()))
			.build();
		Routes.Question after = routes.questionOf(AREA, aStepOn);
		assertSame("nothing judged after a step", before.getTeleports(), after.getTeleports());
		assertEquals(judgingRoutes(catalog).questionOf(AREA, aStepOn), after);
	}

	/** A routes that judges for itself, on the baked catalog. */
	private Routes judgingRoutes(Transports catalog)
	{
		Routes judging = new Routes();
		judging.evaluator = evaluator;
		judging.transports = catalog;
		judging.config = new ClueHelperConfig()
		{
		};
		return judging;
	}

	/** The values the state reads, one of them higher by one. */
	private static int[] withOneMore(int size, int index, IntUnaryOperator valueOf)
	{
		int[] values = IntStream.range(0, size).map(valueOf).toArray();
		values[index]++;
		return values;
	}

	private List<String> rowsTakenWithCoins(int coins)
	{
		PlayerState player = MadeUpAccount.all().get(0).playerStateAt(IN_THE_FIRST_ROOM).toBuilder()
			.carried(Map.of(ItemID.COINS, coins))
			.build();
		OpenRows rows = OpenRows.of(List.of(), CROSSINGS,
			row -> row.getNeeds() == null || evaluator.holds(row.getNeeds(), player));
		Routes.Question asked = new Routes.Question(FloodWithRowsTest.tile(104), IN_THE_FIRST_ROOM, List.of(), Map.of(), rows,
			new Supplies(player), SaveConsumables.OFF);
		return routes.answerTo(asked, null).getRoute().rows().stream().map(Transport::getName).collect(Collectors.toList());
	}

	private Routes routesOverTheHandDrawnMap()
	{
		Routes over = new Routes();
		over.evaluator = evaluator;
		over.walks = new Walks()
		{
			@Override
			public Optional<WalkCosts> costsTo(Area area, OpenRows rows)
			{
				return Optional.of(new Flood(FloodWithRowsTest.MAP, rows).to(area));
			}
		};
		return over;
	}

	private static Transport crossing(String name, int fromX, int toX, int ticks, Condition.Has toll)
	{
		return new Transport(name, null, FloodWithRowsTest.tile(fromX), FloodWithRowsTest.tile(toX), null,
			toll == null ? null : Condition.builder().has(toll).build(), null, 0, ticks, toll == null ? null : List.of(toll), null, 0);
	}
}
