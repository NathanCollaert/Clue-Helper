package com.cluehelper.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.MadeUpAccount;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Area;
import com.cluehelper.model.Bank;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Step;
import com.cluehelper.model.Transport;
import com.cluehelper.player.ClueInHand;
import com.cluehelper.player.PlayerReader;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.travel.Flood;
import com.cluehelper.travel.FloodWithRowsTest;
import com.cluehelper.travel.OpenRows;
import com.cluehelper.travel.Transports;
import com.cluehelper.travel.WalkCosts;
import com.cluehelper.travel.Walks;
import com.google.inject.Guice;
import com.google.inject.Injector;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

/** What the answer of a tick says, for a player in the first of the four rooms of the hand-drawn map. */
public class WhyNoRouteTest
{
	private static final Condition A_QUEST = Condition.builder().quest(new Condition.QuestAt(1, false)).build();
	private static final Condition ANOTHER_QUEST = Condition.builder().quest(new Condition.QuestAt(2, false)).build();
	private static final Condition A_HOUSE_PIECE = Condition.builder().fact("house fairy ring").build();
	private static final Condition A_SPADE = item(ItemID.SPADE);
	private static final Transport QUEST_DOOR = crossing("Quest door", 101, 102, 1, A_QUEST);
	private static final WorldPoint IN_THE_SECOND_ROOM = new WorldPoint(103, 100, 0);

	private PlayerState player = player(100);
	private Condition stepNeeds;
	private boolean holdsAClue = true;
	private boolean useTheBank;
	private List<Transport> teleports = List.of();
	private List<Bank> banks = List.of();
	private int floodsThatAreNotKept;
	private int tick;

	@Test
	public void theWayThatIsShutIsNamedWithWhatThePlayerLacksForItAndNotAQuickerRowThatShutsNothing()
	{
		Transport slowAndOpen = crossing("Slow and open", 102, 107, 50, null);
		Transport quickAndClosed = crossing("Quick and closed", 102, 107, 1, ANOTHER_QUEST);
		Routes routes = routesOver(List.of(QUEST_DOOR, slowAndOpen, quickAndClosed), new WorldPoint(108, 100, 0));

		Routes.Answer answer = answerAtATick(routes);

		assertEquals(Routes.NoRoute.NOTHING_REACHES, answer.getWhyNone());
		assertEquals(List.of(QUEST_DOOR), answer.getRows());
		assertEquals(A_QUEST, answer.getLackedByTheWay());
		assertEquals(1, floodsThatAreNotKept);

		player = player(101);
		assertEquals("a tile on", answer, answerAtATick(routes));
		assertEquals("a tile on nothing is flooded for it again", 1, floodsThatAreNotKept);
	}

	@Test
	public void aWayNoStepNeedsIsNeverNamedHoweverMuchQuickerItWouldBe()
	{
		Transport slowQuestDoor = crossing("Slow quest door", 101, 102, 50, A_QUEST);
		Transport fromTheHouse = crossing("From the house", 101, 103, 1, A_HOUSE_PIECE);

		assertEquals(A_QUEST, answerAtATick(routesOver(List.of(slowQuestDoor, fromTheHouse), IN_THE_SECOND_ROOM)).getLackedByTheWay());
	}

	@Test
	public void aWebIsShutForTheLackOfAnyBladeAndNotOfTheOneItsQuickestRowAsks()
	{
		Condition knife = item(ItemID.KNIFE);
		Condition sword = item(ItemID.BRONZE_SWORD);
		Routes routes = routesOver(List.of(crossing("Web", 101, 102, 1, knife), crossing("Web", 101, 102, 2, sword)), IN_THE_SECOND_ROOM);

		assertEquals(Condition.builder().any(List.of(knife, sword)).build(), answerAtATick(routes).getLackedByTheWay());
	}

	@Test
	public void aRefusedRowThatAsksNothingShutsTheWayWithNothingLacking()
	{
		Transport refused = crossing("Refused", 101, 102, 1, null);
		Routes routes = routesOver(List.of(refused), IN_THE_SECOND_ROOM);
		routes.refuse(refused);

		Routes.Answer answer = answerAtATick(routes);

		assertEquals(List.of(refused), answer.getRows());
		assertNull(answer.getLackedByTheWay());
	}

	@Test
	public void whereNoRowWouldOpenAWayTheGapIsThePluginsOwn()
	{
		assertEquals(Routes.NoRoute.NO_WAY_IN_THE_DATA, answerAtATick(routesOver(List.of(QUEST_DOOR), new WorldPoint(108, 100, 0))).getWhyNone());
	}

	@Test
	public void aStepThatLacksSomethingHasNoRouteUntilItIsPickedUp()
	{
		stepNeeds = A_SPADE;
		Routes routes = routesOver(List.of(), new WorldPoint(101, 100, 0));

		Routes.Answer answer = answerAtATick(routes);
		assertEquals(Routes.NoRoute.STEP_CANNOT_BE_DONE, answer.getWhyNone());
		assertEquals(A_SPADE, answer.getLackedByTheStep());

		player = player(100).toBuilder().carried(Map.of(ItemID.SPADE, 1)).build();
		assertNull(answerAtATick(routes).getLackedByTheStep());
		assertNotNull(routes.getAnswer().getRoute());
	}

	@Test
	public void aStepWhoseGearLiesInItsStashUnitHasARouteAndLacksNothing()
	{
		stepNeeds = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.filter(step -> step.getKey().equals(String.valueOf(ItemID.TRAIL_CLUE_MEDIUM_EMOTE001))).findFirst().orElseThrow().getNeeds();
		Routes routes = routesOver(List.of(), new WorldPoint(101, 100, 0));

		assertEquals("no unit built", Routes.NoRoute.STEP_CANNOT_BE_DONE, answerAtATick(routes).getWhyNone());

		player = player(100).toBuilder().varbits(varbit -> varbit == VarbitID.HH_CONSTRUCTED_MEDIUM001 ? 1 : 0).build();
		assertNull("a built unit never searched", answerAtATick(routes).getLackedByTheStep());
		assertNotNull(routes.getAnswer().getRoute());
	}

	@Test
	public void aHouseNeverSeenHoldsTheRouteBackOnlyForAnAccountKnownToHaveOne()
	{
		Routes routes = routesOver(List.of(), new WorldPoint(101, 100, 0));
		PlayerState withAHouse = MadeUpAccount.named("maxed, with a house").playerStateAt(new WorldPoint(100, 100, 0));

		player = withAHouse.toBuilder().remembered(Map.of()).build();
		assertEquals(Routes.NoRoute.HOUSE_NOT_SEEN, answerAtATick(routes).getWhyNone());
		player = withAHouse;
		assertNotNull(answerAtATick(routes).getRoute());
		player = MadeUpAccount.named("maxed").playerStateAt(new WorldPoint(100, 100, 0));
		assertNotNull(answerAtATick(routes).getRoute());
	}

	@Test
	public void aRouteIsHeldFromTheClickOfAMoveUntilItsTimeIsOverOrThePlayerLands()
	{
		Transport door = crossing("Door", 101, 102, 1, null);
		Routes routes = routesOver(List.of(door), IN_THE_SECOND_ROOM);
		Route held = answerAtATick(routes).getRoute();
		routes.hold(door, 5);

		player = player(101);
		tick = 4;
		assertSame("a tile on", held, answerAtATick(routes).getRoute());
		tick = 5;
		Route fromTheNextTile = answerAtATick(routes).getRoute();
		assertNotSame("its time is over", held, fromTheNextTile);

		routes.hold(door, 5);
		player = player(200);
		assertNotSame("the player landed", fromTheNextTile, answerAtATick(routes).getRoute());

		player = player(101);
		assertNotNull(answerAtATick(routes).getRoute());
		routes.hold(door, 5);
		routes.refuse(door);
		assertNull("a refused row ends the hold and is in no later question", answerAtATick(routes).getRoute());
	}

	@Test
	public void aTeleportIsDoneOnceItCarriedThePlayerOffHoweverFarFromItsRowsTileOrNearToWhereItWasClicked()
	{
		Transport teleport = new Transport("Teleport", null, null, null, FloodWithRowsTest.tile(100), null, null, null, 0, 0, 1, null, null, 0, null, null);
		teleports = List.of(teleport);
		Transport fromFarOff = crossing("Far off", 106, 100, 3, null);
		Transport fromNearby = crossing("Nearby", 103, 100, 3, null);
		Routes routes = routesOver(List.of(fromFarOff, fromNearby), new WorldPoint(100, 100, 0));

		player = player(200);
		assertEquals(List.of(teleport), answerAtATick(routes).getRoute().rows());
		routes.hold(teleport, 5);
		player = player(106);
		assertEquals(List.of(fromFarOff), answerAtATick(routes).getRoute().rows());

		player = player(108);
		assertEquals(List.of(teleport), answerAtATick(routes).getRoute().rows());
		routes.hold(teleport, 5);
		player = player(103);
		assertEquals(List.of(fromNearby), answerAtATick(routes).getRoute().rows());
	}

	@Test
	public void aRouteIsKeptInsideAShortcutWhereNobodyCanStand()
	{
		Routes routes = routesOver(List.of(crossing("Pipe", 101, 102, 1, null)), IN_THE_SECOND_ROOM);
		player = player(101);
		Route held = answerAtATick(routes).getRoute();

		player = player.toBuilder().tile(new WorldPoint(101, 103, 0)).build();
		assertSame(held, answerAtATick(routes).getRoute());

		player = player(102);
		Route behindIt = answerAtATick(routes).getRoute();
		assertNotNull(behindIt);
		assertNotSame(held, behindIt);
	}

	@Test
	public void aStepHeldAgainAfterABankWasLeftAtItKeepsItsStopOnTheWayToTheBank()
	{
		useTheBank = true;
		banks = List.of(new Bank("Bank", FloodWithRowsTest.tile(101), null, false, null));
		teleports = List.of(new Transport("Banked teleport", null, null, null, FloodWithRowsTest.tile(102), null, A_SPADE, null, 0, 0, 1, null, null, 0, null, null));
		Routes routes = routesOver(List.of(crossing("Long way", 100, 102, 5, null)), new WorldPoint(103, 100, 0));
		PlayerState withTheSpadeBanked = player(100).toBuilder()
			.stored(Map.of(Remembered.Storage.BANK, new Remembered.Seen(Map.of(ItemID.SPADE, 1), 0))).build();

		player = withTheSpadeBanked.toBuilder().seenNow(Set.of(PlayerReader.BANK_OPEN)).build();
		answerAtATick(routes);
		player = withTheSpadeBanked;
		answerAtATick(routes);
		holdsAClue = false;
		assertEquals(Routes.NoRoute.NO_CLUE, answerAtATick(routes).getWhyNone());

		holdsAClue = true;
		assertNotNull("the stop is three half ticks quicker than the long way", answerAtATick(routes).getRoute().getStop());
		player = withTheSpadeBanked.toBuilder().tile(new WorldPoint(101, 100, 0)).build();
		assertNotNull("a tile on it is followed, as the bank was left before the step was held again", answerAtATick(routes).getRoute().getStop());
	}

	private static Routes.Answer answerAtATick(Routes routes)
	{
		routes.onGameTick(new GameTick());
		return routes.getAnswer();
	}

	private static PlayerState player(int x)
	{
		return MadeUpAccount.named("new").playerStateAt(new WorldPoint(x, 100, 0)).toBuilder().carried(Map.of()).worn(Map.of()).finishedQuests(Set.of()).build();
	}

	private static Condition item(int item)
	{
		return Condition.builder().has(new Condition.Has(List.of(item), null, 1, false, false)).build();
	}

	private static Transport crossing(String name, int fromX, int toX, int ticks, Condition needs)
	{
		return new Transport(name, null, null, FloodWithRowsTest.tile(fromX), FloodWithRowsTest.tile(toX), null, needs, null, 0, 0, ticks, null, null, 0, null, null);
	}

	/** The plugin's own routes to one tile, wired as in the client, where a search runs at once and has only some crossings to follow. */
	private Routes routesOver(List<Transport> crossings, WorldPoint goal)
	{
		// Each comes from a provider: Guice would fill the injected fields of an instance, which here stand for the client's.
		Injector injector = Guice.createInjector(binder ->
		{
			binder.bind(Client.class).toProvider(() -> standingFor(Client.class, "getTickCount", asked -> tick));
			binder.bind(ScheduledExecutorService.class).toProvider(() -> standingFor(ScheduledExecutorService.class, "execute", WhyNoRouteTest::run));
			binder.bind(ClientThread.class).toProvider(RunAtOnce::new);
			binder.bind(ClueHelperConfig.class).toProvider(this::settings);
			binder.bind(DeathCosts.class).toProvider(RoutesTest::costingNothing);
			binder.bind(BakedFile.class).toProvider(() -> bakedWith(crossings));
			binder.bind(Walks.class).toProvider(this::overTheHandDrawnMap);
			binder.bind(PlayerReader.class).toProvider(this::readingThePlayer);
			binder.bind(ClueInHand.class).toProvider(() -> holdingAStepAt(goal));
		});
		injector.getInstance(Transports.class).load();
		return injector.getInstance(Routes.class);
	}

	/** Answers one method, and is asked no other. */
	private static <T> T standingFor(Class<T> type, String method, Function<Object[], Object> answer)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, asked, arguments) ->
		{
			if (!asked.getName().equals(method))
			{
				throw new UnsupportedOperationException(asked.toString());
			}
			return answer.apply(arguments);
		}));
	}

	private static Object run(Object[] task)
	{
		((Runnable) task[0]).run();
		return null;
	}

	private static class RunAtOnce extends ClientThread
	{
		@Override
		public void invokeLater(Runnable task)
		{
			task.run();
		}
	}

	private ClueHelperConfig settings()
	{
		return new ClueHelperConfig()
		{
			@Override
			public boolean useTheBank()
			{
				return useTheBank;
			}
		};
	}

	private BakedFile bakedWith(List<Transport> crossings)
	{
		return new BakedFile(RuneLiteAPI.GSON)
		{
			@Override
			public <T> List<T> load(String name, Class<T> rowType)
			{
				List<?> rows = name.equals("crossings") ? crossings : name.equals("transports") ? teleports : name.equals("banks") ? banks
					: name.equals("ways-in") ? crossings.stream().filter(row -> !A_HOUSE_PIECE.equals(row.getNeeds())).collect(Collectors.toList()) : List.of();
				return rows.stream().map(rowType::cast).collect(Collectors.toList());
			}
		};
	}

	private PlayerReader readingThePlayer()
	{
		return new PlayerReader()
		{
			@Override
			public Optional<PlayerState> state()
			{
				return Optional.of(player);
			}
		};
	}

	private ClueInHand holdingAStepAt(WorldPoint goal)
	{
		Step step = new Step("a step", null, Step.Kind.COORDINATE, goal, null, stepNeeds, null, null, null);
		return new ClueInHand()
		{
			@Override
			public List<Step> steps()
			{
				return holdsAClue ? List.of(step) : List.of();
			}
		};
	}

	private Walks overTheHandDrawnMap()
	{
		return new Walks()
		{
			@Override
			public Optional<WalkCosts> costsTo(Area area, OpenRows rows)
			{
				return Optional.of(new Flood(FloodWithRowsTest.MAP, rows).to(area));
			}

			@Override
			public Optional<WalkCosts> costsTo(Map<WorldPoint, Integer> costsToBeginAt, OpenRows rows)
			{
				return Optional.of(new Flood(FloodWithRowsTest.MAP, rows).to(costsToBeginAt));
			}

			@Override
			public WalkCosts costsOnceTo(Area area, OpenRows rows)
			{
				floodsThatAreNotKept++;
				return new Flood(FloodWithRowsTest.MAP, rows).to(area);
			}

			@Override
			public boolean canStandOn(WorldPoint tile)
			{
				return FloodWithRowsTest.MAP.canStandOn(tile.getX(), tile.getY(), tile.getPlane());
			}
		};
	}
}
