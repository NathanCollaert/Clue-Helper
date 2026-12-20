package com.cluehelper.route;

import static org.junit.Assert.assertEquals;

import com.cluehelper.ClueHelperConfig.SaveConsumables;
import com.cluehelper.MadeUpAccount;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Area;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.cluehelper.travel.Flood;
import com.cluehelper.travel.FloodWithRowsTest;
import com.cluehelper.travel.OpenRows;
import com.cluehelper.travel.WalkCosts;
import com.cluehelper.travel.Walks;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;

/**
 * On the hand-drawn map of four rooms in a row with no way between them on foot. From the first room to the third
 * there are two gates, each with a toll of ten coins, and beside each gate a slow way round that is free.
 */
public class RoutesTest
{
	private static final WorldPoint IN_THE_FIRST_ROOM = new WorldPoint(100, 100, 0);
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
