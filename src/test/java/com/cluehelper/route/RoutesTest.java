package com.cluehelper.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.ClueHelperConfig.AvoidWilderness;
import com.cluehelper.ClueHelperConfig.SaveConsumables;
import com.cluehelper.MadeUpAccount;
import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Area;
import com.cluehelper.model.Bank;
import com.cluehelper.model.Condition;
import com.cluehelper.model.SpellbookChange;
import com.cluehelper.model.Step;
import com.cluehelper.model.SubStep;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.travel.Course;
import com.cluehelper.travel.Flood;
import com.cluehelper.travel.FloodWithRowsTest;
import com.cluehelper.travel.OpenRows;
import com.cluehelper.travel.Transports;
import com.cluehelper.travel.UsableTransportsTest;
import com.cluehelper.travel.WalkCosts;
import com.cluehelper.travel.Walks;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

/**
 * On the hand-drawn map of four rooms in a row with no way between them on foot but the doorway inside the third.
 * For the tolls: from the first room to the third there are two gates, each with a toll of ten coins, and beside each
 * gate a slow way round that is free. For the bank stops each case has its own crossings, teleports and banks.
 */
public class RoutesTest
{
	private static final WorldPoint IN_THE_FIRST_ROOM = new WorldPoint(100, 100, 0);
	private static final Area AREA = FloodWithRowsTest.tile(104);
	private static final Condition.Has TEN_COINS = new Condition.Has(List.of(ItemID.COINS), null, 10, false, false);
	private static final int A_KEY = ItemID.TRAIL_CLUE_MEDIUM_RIDDLE011_KEY;
	private static final int A_BANKED_ITEM = ItemID.DRAMEN_STAFF;
	private static final Map<Integer, Condition.Has> A_BANKED_ITEM_FOR_IT = Map.of(A_BANKED_ITEM,
		new Condition.Has(List.of(A_BANKED_ITEM), null, 1, true, false));
	private static final Map<Integer, Integer> NOTHING = Map.of();
	private static final SubStep A_CHANGE = new SubStep("A change", null, null, null);
	private static final List<Transport> CROSSINGS = List.of(
		crossing("First toll gate", 101, 102, 1, TEN_COINS),
		crossing("Round the first gate", 101, 102, 20, null),
		crossing("Second toll gate", 103, 104, 1, TEN_COINS),
		crossing("Round the second gate", 103, 104, 20, null));

	private final Evaluator evaluator = new Evaluator();
	private final Routes routes = routesOverTheHandDrawnMap(evaluator);
	private final Routes routesWithAWildRoom = routesOverTheHandDrawnMap(new Evaluator()
	{
		@Override
		public int wildernessLevelOf(WorldPoint tile)
		{
			return tile.getX() == 102 || tile.getX() == 103 ? 14 : 0;
		}
	});
	private int floodsToAPlace;
	private int floodsToTheBanks;

	@Test
	public void aRouteTakesNoMoreTollGatesThanThePlayerHasCoinsFor()
	{
		assertEquals(List.of("Round the first gate", "Round the second gate"), rowsTakenWithCoins(0));
		assertEquals("each gate is open by itself; the second is closed once the first has taken the coins",
			List.of("First toll gate", "Round the second gate"), rowsTakenWithCoins(10));
		assertEquals(List.of("First toll gate", "Second toll gate"), rowsTakenWithCoins(20));
	}

	@Test
	public void whereNoRouteCanBePaidTheAnswerNamesAllTheBestOneSpends()
	{
		List<Transport> bothGates = List.of(CROSSINGS.get(0), CROSSINGS.get(2));
		Routes.Answer answer = routes.answerTo(questionOver(List.of(AREA), bothGates, List.of(), Map.of(ItemID.COINS, 10)), null);

		assertEquals(Routes.NoRoute.CANNOT_BE_PAID, answer.getWhyNone());
		assertEquals(20, answer.getLackedByTheWay().getAll().get(0).getHas().getCount());
	}

	@Test
	public void theRowsAndTeleportsAreJudgedAgainAfterEveryKindOfChangeARowReadsAndNotAfterAStepOrAHit() throws InterruptedException
	{
		Transports catalog = UsableTransportsTest.loadedTransports();
		PlayerState mid = MadeUpAccount.named("mid").playerState();
		Map<String, UnaryOperator<PlayerState>> changes = new LinkedHashMap<>();
		changes.put("an item", player -> player.toBuilder().carried(Map.of()).build());
		changes.put("a worn item", player -> player.toBuilder().worn(Map.of(ItemID.DRAMEN_STAFF, 1)).build());
		List<Condition> leavesReadingANumber = evaluator.leavesReadingANumber(catalog.conditions());
		Condition.Var aVarpARowReads = leavesReadingANumber.stream().map(Condition::getVar)
			.filter(var -> var != null && var.isVarp() && var.getTest() == Condition.Var.Test.IS).findFirst().orElseThrow();
		Condition.Level aLevelARowReads = leavesReadingANumber.stream().map(Condition::getLevel).filter(Objects::nonNull).findFirst().orElseThrow();
		int varpRead = aVarpARowReads.getId();
		int varpOtherwise = mid.varp(varpRead) == aVarpARowReads.getValue() ? aVarpARowReads.getValue() + 1 : aVarpARowReads.getValue();
		changes.put("a varp a row reads, so that the row's need turns", player -> player.toBuilder()
			.varps(withOneAt(MadeUpAccount.MORE_THAN_ANY_VARP, varpRead, varpOtherwise, player::varp)).build());
		int skillRead = aLevelARowReads.getSkill().ordinal();
		int levelOtherwise = mid.level(aLevelARowReads.getSkill()) >= aLevelARowReads.getAtLeast() ? aLevelARowReads.getAtLeast() - 1 : aLevelARowReads.getAtLeast();
		changes.put("a level a row reads, so that the row's need turns", player -> player.toBuilder()
			.realLevels(withOneAt(Skill.values().length, skillRead, levelOtherwise, other -> player.level(Skill.values()[other])))
			.boostedLevels(withOneAt(Skill.values().length, skillRead, levelOtherwise, other -> player.boostedLevel(Skill.values()[other])))
			.build());
		changes.put("a remembered count", player -> player.toBuilder()
			.remembered(Map.of("Ring of dueling", new Remembered.Value(3, Remembered.Life.UNTIL_NEXT_CHECKED, 0))).build());
		changes.put("the minute", player -> player.toBuilder().minuteNow(player.getMinuteNow() + 1).build());
		Routes routes = judgingRoutes(catalog);

		for (Map.Entry<String, UnaryOperator<PlayerState>> change : changes.entrySet())
		{
			Routes.Question before = routes.questionOf(List.of(AREA), null, mid);
			PlayerState changed = change.getValue().apply(mid);
			Routes.Question after = routes.questionOf(List.of(AREA), null, changed);
			assertNotSame("judged again after " + change.getKey(), before.getNow().getTeleports(), after.getNow().getTeleports());
			assertEquals("after " + change.getKey(), judgingRoutes(catalog).questionOf(List.of(AREA), null, changed), after);
		}

		Routes.Question before = routes.questionOf(List.of(AREA), null, mid);
		Set<Integer> varpsRead = leavesReadingANumber.stream().map(Condition::getVar).filter(var -> var != null && var.isVarp())
			.map(Condition.Var::getId).collect(Collectors.toSet());
		int aVarpNothingReads = IntStream.range(0, MadeUpAccount.MORE_THAN_ANY_VARP).filter(varp -> !varpsRead.contains(varp)).findFirst().orElseThrow();
		int[] withTheDateOn = withOneMore(MadeUpAccount.MORE_THAN_ANY_VARP, VarPlayerID.DATE_VARS, mid::varp);
		int[] withTheClockOn = withOneMore(MadeUpAccount.MORE_THAN_ANY_VARP, VarPlayerID.MAP_CLOCK, varp -> withTheDateOn[varp]);
		PlayerState aStepOnInAFight = mid.toBuilder()
			.tile(new WorldPoint(3100, 3720, 0))
			.ticksSinceLogin(mid.getTicksSinceLogin() + 1)
			.varps(withOneMore(MadeUpAccount.MORE_THAN_ANY_VARP, aVarpNothingReads, varp -> withTheClockOn[varp]))
			.boostedLevels(withOneAt(Skill.values().length, Skill.HITPOINTS.ordinal(), mid.boostedLevel(Skill.HITPOINTS) - 2, skill -> mid.boostedLevel(Skill.values()[skill])))
			.varbits(mid::varbit)
			.remembered(new HashMap<>(mid.getRemembered()))
			.build();
		Routes.Question after = routes.questionOf(List.of(AREA), null, aStepOnInAFight);
		assertSame("nothing judged after a step into the Wilderness, a hit and a varp no row reads", before.getNow().getTeleports(), after.getNow().getTeleports());
		assertEquals(judgingRoutes(catalog).questionOf(List.of(AREA), null, aStepOnInAFight), after);
	}

	/** A routes that judges for itself, on the baked catalog. */
	private Routes judgingRoutes(Transports catalog)
	{
		Routes judging = new Routes();
		judging.evaluator = evaluator;
		judging.transports = catalog;
		judging.deathCosts = costingNothing();
		judging.config = new ClueHelperConfig()
		{
		};
		return judging;
	}

	/** For a test with no game running: no item has a price, and there is no player to look at for a skull. */
	static DeathCosts costingNothing()
	{
		return new DeathCosts()
		{
			@Override
			int kept()
			{
				return 0;
			}

			@Override
			Map<Integer, Price> pricesOf(Stream<Integer> items, PlayerState player)
			{
				return Map.of();
			}
		};
	}

	/** The values the state reads, one of them set to a value. */
	private static int[] withOneAt(int size, int index, int value, IntUnaryOperator valueOf)
	{
		int[] values = IntStream.range(0, size).map(valueOf).toArray();
		values[index] = value;
		return values;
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
			row -> row.getNeeds() == null || evaluator.holds(row.getNeeds(), player), row -> row.getWalkInsideTheHouse());
		Routes.Question asked = new Routes.Question(List.of(AREA), IN_THE_FIRST_ROOM, new Routes.CanUse(List.of(), Map.of(), rows, null),
			null, new Supplies(player, null, Map.of(), Map.of()), Risk.NONE, SaveConsumables.OFF, AvoidWilderness.NEVER);
		return namesOf(routes.answerTo(asked, null).getRoute());
	}

	@Test
	public void aTollPaidBeforeTheStopIsPaidAgainAfterItWithCoinsTakenOut()
	{
		Route route = tollRouteWithABankInTheSecondRoom(10, Map.of());

		assertEquals(List.of("First toll gate", "Second toll gate"), namesOf(route));
		assertEquals(List.of(new Route.Withdrawal(ItemID.COINS, 10, Remembered.Storage.BANK)), route.getStop().getWithdrawals());
	}

	@Test
	public void theStepsOwnItemsForceAStopThatRanksWorseAndNothingElseDoes()
	{
		Map<Integer, Condition.Has> aSpade = Map.of(ItemID.SPADE, new Condition.Has(List.of(ItemID.SPADE), null, 1, false, false));

		assertEquals(null, tollRouteWithABankInTheSecondRoom(20, Map.of()).getStop());
		assertEquals(List.of(new Route.Withdrawal(ItemID.SPADE, 1, Remembered.Storage.BANK)),
			tollRouteWithABankInTheSecondRoom(20, aSpade).getStop().getWithdrawals());
	}

	/** Through both gates, for a player with some coins and a bank in the second room that holds coins and a spade. */
	private Route tollRouteWithABankInTheSecondRoom(int coins, Map<Integer, Condition.Has> forTheStep)
	{
		PlayerState player = MadeUpAccount.all().get(0).playerStateAt(IN_THE_FIRST_ROOM).toBuilder()
			.carried(Map.of(ItemID.COINS, coins))
			.build();
		Map<Remembered.Storage, Remembered.Seen> storages = Map.of(Remembered.Storage.BANK, new Remembered.Seen(Map.of(ItemID.COINS, 100, ItemID.SPADE, 1), 0));
		PlayerState afterTheBank = player.carryingAll(storages.values());
		Routes.CanUse now = new Routes.CanUse(List.of(), Map.of(), OpenRows.of(List.of(), CROSSINGS,
			row -> row.getNeeds() == null || evaluator.holds(row.getNeeds(), player), row -> row.getWalkInsideTheHouse()), null);
		Routes.CanUse then = new Routes.CanUse(List.of(), Map.of(), OpenRows.of(List.of(), CROSSINGS, row -> true, row -> row.getWalkInsideTheHouse()), null);
		Routes.Question asked = new Routes.Question(List.of(AREA), IN_THE_FIRST_ROOM, now,
			new Routes.AfterTheBank(then, List.of(bankAt("Bank", 102)), Map.of(), forTheStep), new Supplies(player, afterTheBank, storages, Map.of()), Risk.NONE, SaveConsumables.OFF, AvoidWilderness.NEVER);
		return routes.answerTo(asked, null).getRoute();
	}

	@Test
	public void atTheOpenBankTheStopCostsNeitherAWalkNorTheOpeningAndAsksForNoFloodToTheBanks()
	{
		Transport bankedTeleport = teleport("Banked teleport", 107, null);
		List<Transport> longWay = List.of(crossing("Long way", 101, 107, 4, null));
		Bank theOpenBank = new Bank("the open bank", Area.of(new WorldPoint(100, 100, 0)), null, true, null);

		Route withAStop = routeFrom(100, longWay, List.of(), List.of(), List.of(bankedTeleport), List.of(theOpenBank),
			Map.of(bankedTeleport, A_BANKED_ITEM_FOR_IT), NOTHING, NOTHING);
		Route needingNothingBanked = routeFrom(100, longWay, List.of(), List.of(), List.of(), List.of(theOpenBank), Map.of(), NOTHING, NOTHING);

		assertEquals(new Route.BankStop(0, theOpenBank, new WorldPoint(100, 100, 0), List.of(new Route.Withdrawal(A_BANKED_ITEM, 1, Remembered.Storage.BANK)), Map.of()),
			withAStop.getStop());
		assertEquals("a tick for the item, the teleport's tick and a step", 2 + 2 + 1, withAStop.halfTicks());
		assertEquals(List.of("Long way"), namesOf(needingNothingBanked));
		assertEquals(null, needingNothingBanked.getStop());
		assertEquals(0, floodsToTheBanks);
	}

	@Test
	public void aStopAtABankIsMadeWhenTheRouteIsQuickerByMoreThanTheStopCostsAndNotWhenItIsNoQuicker()
	{
		Transport bankedTeleport = teleport("Banked teleport", 107, null);
		Bank bank = bankAt("Bank", 101);
		Map<Transport, Map<Integer, Condition.Has>> toTake = Map.of(bankedTeleport, A_BANKED_ITEM_FOR_IT);

		Route withAStop = routeFrom(100, List.of(crossing("Long way", 101, 107, 4, null)), List.of(), List.of(), List.of(bankedTeleport), List.of(bank), toTake, NOTHING, NOTHING);
		Route without = routeFrom(100, List.of(crossing("Long way", 101, 107, 3, null)), List.of(), List.of(), List.of(bankedTeleport), List.of(bank), toTake, NOTHING, NOTHING);

		assertEquals(List.of("Banked teleport"), namesOf(withAStop));
		assertEquals(new Route.BankStop(1, bank, new WorldPoint(101, 100, 0), List.of(new Route.Withdrawal(A_BANKED_ITEM, 1, Remembered.Storage.BANK)), Map.of()),
			withAStop.getStop());
		assertEquals("a step to the bank, a tick to open it and one for the item, the teleport's tick and a step: a tick less than the long way",
			1 + 2 + 2 + 2 + 1, withAStop.halfTicks());
		assertEquals("as quick with the stop as without", List.of("Long way"), namesOf(without));
		assertEquals(null, without.getStop());
		assertEquals(8, without.halfTicks());
	}

	@Test
	public void aFollowedStopIsKeptByTheMarginUntilABankWasOpenedAndLeftAtTheStep()
	{
		Transport bankedTeleport = teleport("Banked teleport", 108, null);
		List<Bank> banks = List.of(bankAt("Bank", 101));
		Map<Transport, Map<Integer, Condition.Has>> toTake = Map.of(bankedTeleport, A_BANKED_ITEM_FOR_IT);
		Route held = routeFrom(100, List.of(crossing("Long way", 101, 107, 4, null)), List.of(), List.of(), List.of(bankedTeleport), banks, toTake,
			NOTHING, NOTHING);
		Routes.Question withAShortcut = questionFrom(100, List.of(crossing("Shortcut", 100, 107, 2, null)), List.of(), List.of(),
			List.of(bankedTeleport), banks, toTake, NOTHING, NOTHING);

		assertEquals(List.of("Banked teleport"), namesOf(held));
		assertEquals("the stop, a tick slower than the shortcut, is kept by the margin", List.of("Banked teleport"),
			namesOfTheRouteFollowing(held, withAShortcut, null));
		assertEquals("a bank left at another step changes nothing", List.of("Banked teleport"),
			namesOfTheRouteFollowing(held, withAShortcut, List.of(AREA)));
		assertEquals("a bank opened and left at this step: the stop counts as made", List.of("Shortcut"),
			namesOfTheRouteFollowing(held, withAShortcut, withAShortcut.getPlaces()));
	}

	private List<String> namesOfTheRouteFollowing(Route held, Routes.Question asked, List<Area> placesWhenABankWasLeft)
	{
		return namesOf(routes.answerTo(asked, routes.followed(held, asked, placesWhenABankWasLeft)).getRoute());
	}

	@Test
	public void ofTwoBanksTheOneThatMakesTheWholeRouteQuickestIsStoppedAtAndNotTheNearest()
	{
		Transport bridge = crossing("Bridge", 106, 107, 1, null);
		List<Transport> open = List.of(crossing("Drop", 102, 104, 2, null), crossing("Long way round", 102, 108, 10, null));
		Bank far = bankAt("Far bank, on the way", 105);

		Route route = routeFrom(102, open, List.of(bridge), List.of(), List.of(), List.of(bankAt("Near bank, a step back", 103), far),
			Map.of(bridge, A_BANKED_ITEM_FOR_IT), NOTHING, NOTHING);

		assertEquals(List.of("Drop", "Bridge"), namesOf(route));
		assertEquals(far, route.getStop().getBank());
		assertEquals("the drop, the doorway, the stop with its one item, a step, the bridge and a step", 4 + 3 + 4 + 1 + 2 + 1, route.halfTicks());
	}

	@Test
	public void aChargeCarriedPaysBeforeTheStopAndABankedOneAfterItSoAGloryIsUsedTwice()
	{
		Transport.Charge ofAGlory = new Transport.Charge(Map.of(ItemID.AMULET_OF_GLORY_1, 1), null, null, null);
		Transport toTheBanksRoom = teleport("Glory to the bank's room", 104, ofAGlory);
		Transport toTheGatesRoom = teleport("Glory to the gate's room", 103, ofAGlory);
		Transport gate = crossing("Gate", 102, 108, 1, null);
		List<Transport> open = List.of(crossing("Long way", 101, 108, 20, null));
		List<Transport> glories = List.of(toTheBanksRoom, toTheGatesRoom);
		Map<Integer, Integer> oneCharge = Map.of(ItemID.AMULET_OF_GLORY_1, 1);
		Map<Transport, Map<Integer, Condition.Has>> toTake = Map.of(gate, A_BANKED_ITEM_FOR_IT);

		Route withABankedCharge = routeFrom(100, open, List.of(gate), glories, glories, List.of(bankAt("Bank", 105)), toTake, oneCharge, oneCharge);
		Route withTheOneChargeOnly = routeFrom(100, open, List.of(gate), glories, glories, List.of(bankAt("Bank", 105)), toTake, oneCharge, NOTHING);

		assertEquals(List.of("Glory to the bank's room", "Glory to the gate's room", "Gate"), namesOf(withABankedCharge));
		assertEquals("the stop is after the teleport and the walk through the doorway", 2, withABankedCharge.getStop().getAfterStretches());
		assertEquals("the second teleport cannot be paid after the stop either", List.of("Long way"), namesOf(withTheOneChargeOnly));
	}

	@Test
	public void aCooldownIsStartedOnTheSideOfTheStopWhereItSavesTheMost()
	{
		assertEquals(List.of("Way to the bank", "Minigame at the gate", "Gate"), namesOf(routeWithACooldownOnBothSidesOfTheStop(10, 30)));
		assertEquals(List.of("Minigame at the bank", "Way to the gate", "Gate"), namesOf(routeWithACooldownOnBothSidesOfTheStop(30, 10)));
	}

	private Route routeWithACooldownOnBothSidesOfTheStop(int ticksToTheBank, int ticksToTheGate)
	{
		Transport gate = crossing("Gate", 102, 108, 1, null);
		List<Transport> ways = List.of(crossing("Way to the bank", 101, 104, ticksToTheBank, null),
			crossing("Way to the gate", 104, 102, ticksToTheGate, null), crossing("Way round", 101, 108, 90, null));
		List<Transport> ofOneCooldown = List.of(withACooldown(teleport("Minigame at the bank", 104, null)),
			withACooldown(teleport("Minigame at the gate", 103, null)));
		return routeFrom(100, ways, List.of(gate), ofOneCooldown, ofOneCooldown, List.of(bankAt("Bank", 105)),
			Map.of(gate, A_BANKED_ITEM_FOR_IT), NOTHING, NOTHING);
	}

	@Test
	public void aSpellAfterASpellbookChangeIsTakenWhereItIsQuickerWithTheChangesTimeAndTheStopTakesOutWhatBothAsk()
	{
		Condition.Has aCape = new Condition.Has(List.of(ItemID.SKILLCAPE_MAGIC), null, 1, true, false);
		Condition.Has aLawRune = new Condition.Has(List.of(ItemID.LAWRUNE), null, 1, false, false);
		Transport spell = new Transport("Spell", null, null, null, FloodWithRowsTest.tile(107), null, Condition.builder().has(aLawRune).build(),
			Transport.Spellbook.ANCIENT, 0, 0, 1, List.of(aLawRune), null, 0, null, null);
		Transport capeThenSpell = new SpellbookChange("Cape", A_CHANGE, Transport.Spellbook.ANCIENT, null, Condition.builder().has(aCape).build(), 0, 3, null, null, 0, false)
			.before(spell);
		Map<Integer, Integer> capeAndRune = Map.of(ItemID.SKILLCAPE_MAGIC, 1, ItemID.LAWRUNE, 1);
		Bank bank = bankAt("Bank", 101);
		PlayerState withNothing = playerCarrying(NOTHING);
		Map<Integer, Condition.Has> toTakeForIt = evaluator.toTake(capeThenSpell.getNeeds(), withNothing,
			playerCarrying(capeAndRune), List.of(new Remembered.Seen(capeAndRune, 0)));

		Route quicker = routeFrom(100, List.of(crossing("Long way", 101, 107, 4, null)), List.of(), List.of(capeThenSpell), List.of(capeThenSpell),
			List.of(), Map.of(), capeAndRune, NOTHING);
		Route slower = routeFrom(100, List.of(crossing("Long way", 101, 107, 3, null)), List.of(), List.of(capeThenSpell), List.of(capeThenSpell),
			List.of(), Map.of(), capeAndRune, NOTHING);
		Route afterAStop = routeFrom(100, List.of(crossing("Long way", 101, 107, 20, null)), List.of(), List.of(), List.of(capeThenSpell),
			List.of(bank), Map.of(capeThenSpell, toTakeForIt), NOTHING, capeAndRune);

		assertEquals(List.of("Cape, then Spell"), namesOf(quicker));
		assertEquals("three ticks for the change, one for the spell and a step", 6 + 2 + 1, quicker.halfTicks());
		assertEquals("the spell alone would be quicker than the long way, the change before it makes it slower", List.of("Long way"), namesOf(slower));
		assertEquals(List.of("Cape, then Spell"), namesOf(afterAStop));
		assertEquals(Set.of(new Route.Withdrawal(ItemID.SKILLCAPE_MAGIC, 1, Remembered.Storage.BANK),
				new Route.Withdrawal(ItemID.LAWRUNE, 1, Remembered.Storage.BANK)),
			Set.copyOf(afterAStop.getStop().getWithdrawals()));
	}

	@Test
	public void aSpellAfterAChangeAtAPlaceIsARideTakenAfterAWalkWhereItIsQuickerAndAfterAStopWhereTheBankOpensIt()
	{
		Condition.Has aLawRune = new Condition.Has(List.of(ItemID.LAWRUNE), null, 1, false, false);
		Transport spell = new Transport("Spell", null, null, null, FloodWithRowsTest.tile(108), null, Condition.builder().has(aLawRune).build(),
			Transport.Spellbook.ANCIENT, 0, 0, 1, List.of(aLawRune), null, 0, null, null);
		Transport altarThenSpell = new SpellbookChange("Altar", A_CHANGE, Transport.Spellbook.ANCIENT, FloodWithRowsTest.tile(101),
			Condition.builder().level(new Condition.Level(Skill.MAGIC, 1, false)).build(), 0, 3, null, null, 0, false)
			.before(spell);
		Map<Integer, Integer> aRune = Map.of(ItemID.LAWRUNE, 1);
		Map<Integer, Condition.Has> toTakeForIt = evaluator.toTake(altarThenSpell.getNeeds(), playerCarrying(NOTHING), playerCarrying(aRune),
			List.of(new Remembered.Seen(aRune, 0)));

		Route quicker = routeWithARide(crossing("Long way", 100, 108, 20, null), altarThenSpell, true, List.of(), Map.of(), aRune, NOTHING);
		Route slower = routeWithARide(crossing("Long way", 100, 108, 3, null), altarThenSpell, true, List.of(), Map.of(), aRune, NOTHING);
		Route afterAStop = routeWithARide(crossing("Long way", 100, 108, 20, null), altarThenSpell, false, List.of(bankAt("Bank", 100)),
			Map.of(altarThenSpell, toTakeForIt), NOTHING, aRune);

		assertEquals(List.of("Altar, then Spell"), namesOf(quicker));
		assertEquals("a step to the altar, three ticks for the change, one for the spell", 1 + 6 + 2, quicker.halfTicks());
		assertEquals("the walk to the altar and the change make it slower than the long way", List.of("Long way"), namesOf(slower));
		assertEquals(List.of("Altar, then Spell"), namesOf(afterAStop));
		assertEquals(List.of(new Route.Withdrawal(ItemID.LAWRUNE, 1, Remembered.Storage.BANK)), afterAStop.getStop().getWithdrawals());
	}

	@Test
	public void aStepInPartsGetsOneRouteOverItsPlacesAndAPartDoneIsLeftOut()
	{
		Area whereTheKeyIs = FloodWithRowsTest.tile(102);
		Condition theKeyCarried = Condition.builder().has(new Condition.Has(List.of(A_KEY), null, 1, false, false)).build();
		Step step = new Step("a locked chest", null, Step.Kind.CRYPTIC, null, FloodWithRowsTest.tile(108), null,
			List.of(new Step.Part(whereTheKeyIs, theKeyCarried, null, null)), null, null);
		List<Transport> ways = List.of(crossing("To the key", 101, 102, 3, null), crossing("On to the chest", 102, 108, 4, null),
			crossing("Straight to the chest", 101, 108, 1, null));

		List<Area> both = routes.placesStillToDo(step, playerCarrying(NOTHING));
		List<Area> theChest = routes.placesStillToDo(step, playerCarrying(Map.of(A_KEY, 1)));
		Route overBoth = routes.answerTo(questionOver(both, ways, List.of(), NOTHING), null).getRoute();
		Route withTheKey = routes.answerTo(questionOver(theChest, ways, List.of(), Map.of(A_KEY, 1)), null).getRoute();

		assertEquals(List.of("To the key", "On to the chest"), namesOf(overBoth));
		assertEquals("the second part begins where the first way ends", List.of("On to the chest"),
			namesOf(overBoth.getStretches().subList(overBoth.getPartsAfterStretches().get(0), overBoth.getStretches().size())));
		assertEquals("a step to the crossing, its three ticks, and the four of the next", 1 + 6 + 8, overBoth.halfTicks());
		assertEquals(List.of("Straight to the chest"), namesOf(withTheKey));
		assertEquals(List.of(), withTheKey.getPartsAfterStretches());
	}

	@Test
	public void aPlaceOfAStateIsAPlaceOfTheRouteOnlyWhileItsStateHolds()
	{
		Condition theKeyCarried = Condition.builder().has(new Condition.Has(List.of(A_KEY), null, 1, false, false)).build();
		Condition noKeyCarried = Condition.builder().none(List.of(theKeyCarried)).build();
		Area whereTheyStandWithTheKey = FloodWithRowsTest.tile(102);
		Area whereTheyStandWithout = FloodWithRowsTest.tile(108);
		Step step = new Step("a person who stands by a state", null, Step.Kind.CRYPTIC, null, null, null, List.of(
			new Step.Part(whereTheyStandWithTheKey, null, theKeyCarried, null), new Step.Part(whereTheyStandWithout, null, noKeyCarried, null)), null, null);

		assertEquals(List.of(whereTheyStandWithout), routes.placesStillToDo(step, playerCarrying(NOTHING)));
		assertEquals(List.of(whereTheyStandWithTheKey), routes.placesStillToDo(step, playerCarrying(Map.of(A_KEY, 1))));
	}

	@Test
	public void whatOnePartTakesTheNextDoesNotTakeAgain()
	{
		Area firstPlace = FloodWithRowsTest.tile(104);
		List<Transport> longWays = List.of(crossing("Long way to the first place", 101, 104, 50, null), crossing("Long way on", 104, 108, 50, null));
		Transport.Charge ofAGlory = new Transport.Charge(Map.of(ItemID.AMULET_OF_GLORY_1, 1), null, null, null);
		List<Transport> glories = List.of(teleport("Glory to the first place", 104, ofAGlory), teleport("Glory to the last", 108, ofAGlory));
		List<Transport> withACooldown = List.of(withACooldown(teleport("Minigame at the first place", 104, null)),
			withACooldown(teleport("Minigame at the last", 108, null)));
		List<Area> places = List.of(firstPlace, FloodWithRowsTest.tile(108));

		assertEquals(List.of("Glory to the first place", "Long way on"),
			namesOf(routes.answerTo(questionOver(places, longWays, glories, Map.of(ItemID.AMULET_OF_GLORY_1, 1)), null).getRoute()));
		assertEquals(List.of("Glory to the first place", "Glory to the last"),
			namesOf(routes.answerTo(questionOver(places, longWays, glories, Map.of(ItemID.AMULET_OF_GLORY_1, 2)), null).getRoute()));
		assertEquals("the first teleport starts the cooldown both wait for", List.of("Minigame at the first place", "Long way on"),
			namesOf(routes.answerTo(questionOver(places, longWays, withACooldown, NOTHING), null).getRoute()));
	}

	@Test
	public void theOneStopOfAStepInPartsTakesOutWhatThePartAfterTheFirstAsks()
	{
		Area firstPlace = FloodWithRowsTest.tile(101);
		Transport bankedTeleport = teleport("Banked teleport", 108, null);
		List<Transport> longWay = List.of(crossing("Long way on", 101, 108, 50, null));
		Routes.Question atTheStart = questionFrom(100, longWay, List.of(), List.of(), List.of(bankedTeleport), List.of(bankAt("Bank", 100)),
			Map.of(bankedTeleport, A_BANKED_ITEM_FOR_IT), NOTHING, NOTHING);

		Routes.AfterTheBank then = atTheStart.getAfterTheBank();
		Route route = routes.answerTo(new Routes.Question(List.of(firstPlace, FloodWithRowsTest.tile(108)), atTheStart.getTile(),
			alsoToAPart(atTheStart.getNow()), new Routes.AfterTheBank(alsoToAPart(then.getCanUse()), then.getBanks(), then.getToTake(), Map.of()),
			atTheStart.getSupplies(), Risk.NONE, SaveConsumables.OFF, AvoidWilderness.NEVER), null).getRoute();

		assertEquals(List.of("Banked teleport"), namesOf(route));
		assertEquals("the stop comes before the first place", 0, route.getStop().getAfterStretches());
		assertEquals(List.of(new Route.Withdrawal(A_BANKED_ITEM, 1, Remembered.Storage.BANK)), route.getStop().getWithdrawals());
	}

	@Test
	public void aStepWithSeveralPlacesGoesToTheOneThatIsQuickestFromWhereThePlayerStands()
	{
		Area inTheFirstRoomAndTheLast = new Area(Stream.of(FloodWithRowsTest.tile(100), FloodWithRowsTest.tile(108))
			.flatMap(area -> area.getRectangles().stream())
			.collect(Collectors.toList()));
		List<Transport> between = List.of(crossing("To the last room", 101, 107, 9, null), crossing("To the first room", 107, 101, 9, null));

		assertEquals(new WorldPoint(100, 100, 0), endOfTheRouteFrom(101, inTheFirstRoomAndTheLast, between));
		assertEquals(new WorldPoint(108, 100, 0), endOfTheRouteFrom(107, inTheFirstRoomAndTheLast, between));
	}

	@Test
	public void aPartGoesToThePlaceTheWholeRouteIsQuickestOverNotToTheNearest()
	{
		Area nearOrOnTheWay = new Area(Stream.of(FloodWithRowsTest.tile(102), FloodWithRowsTest.tile(104))
			.flatMap(area -> area.getRectangles().stream())
			.collect(Collectors.toList()));
		List<Transport> ways = List.of(crossing("To the near place", 101, 102, 1, null), crossing("Far on from it", 102, 108, 50, null),
			crossing("To the place on the way", 101, 104, 10, null), crossing("On from it", 104, 108, 1, null));

		assertEquals(List.of("To the place on the way", "On from it"),
			namesOf(routes.answerTo(questionOver(List.of(nearOrOnTheWay, FloodWithRowsTest.tile(108)), ways, List.of(), NOTHING), null).getRoute()));
	}

	@Test
	public void aRouteGoesRoundTheWildernessWhereAWayRoundExistsAndElseThroughItOrGivesTheReason()
	{
		List<Transport> through = List.of(crossing("Into the wild room", 101, 102, 1, null), crossing("Out of it", 103, 107, 1, null));
		List<Transport> throughAndRound = List.of(through.get(0), through.get(1), crossing("Round it", 101, 107, 9, null));
		Area pastTheWildRoom = FloodWithRowsTest.tile(108);
		Area inTheWildRoom = FloodWithRowsTest.tile(103);

		assertEquals("Into the wild room, Out of it, level 14", answerFrom(100, AvoidWilderness.NEVER, pastTheWildRoom, throughAndRound, List.of()));
		assertEquals("Round it, level 0", answerFrom(100, AvoidWilderness.AVOID, pastTheWildRoom, throughAndRound, List.of()));
		assertEquals("Round it, level 0", answerFrom(100, AvoidWilderness.ALWAYS, pastTheWildRoom, throughAndRound, List.of()));
		assertEquals("Into the wild room, Out of it, level 14", answerFrom(100, AvoidWilderness.AVOID, pastTheWildRoom, through, List.of()));
		assertEquals("ONLY_THROUGH_THE_WILDERNESS", answerFrom(100, AvoidWilderness.ALWAYS, pastTheWildRoom, through, List.of()));
		assertEquals("Into the wild room, level 14", answerFrom(100, AvoidWilderness.AVOID, inTheWildRoom, through, List.of()));
		assertEquals("IN_THE_WILDERNESS", answerFrom(100, AvoidWilderness.ALWAYS, inTheWildRoom, through, List.of()));
		assertEquals("NO_WAY_IN_THE_DATA", answerFrom(100, AvoidWilderness.ALWAYS, pastTheWildRoom, List.of(), List.of()));
	}

	@Test
	public void aPlayerInTheWildernessIsLedOutAndATeleportThatLandsThereIsNotTakenToGoRound()
	{
		List<Transport> outAndRound = List.of(crossing("Out of the wild room", 103, 107, 1, null), crossing("Round it", 101, 107, 9, null));
		List<Transport> intoTheWildRoom = List.of(teleport("Teleport into it", 103, null));
		Area pastTheWildRoom = FloodWithRowsTest.tile(108);

		assertEquals("Out of the wild room, level 14", answerFrom(102, AvoidWilderness.ALWAYS, pastTheWildRoom, outAndRound, List.of()));
		assertEquals("Teleport into it, Out of the wild room, level 14",
			answerFrom(100, AvoidWilderness.NEVER, pastTheWildRoom, outAndRound, intoTheWildRoom));
		assertEquals("Round it, level 0", answerFrom(100, AvoidWilderness.AVOID, pastTheWildRoom, outAndRound, intoTheWildRoom));
	}

	@Test
	public void aStepWithAPlaceOutsideTheWildernessGoesThereWhereItIsToBeAvoided()
	{
		Area nearInTheWildRoomOrFar = new Area(Stream.of(FloodWithRowsTest.tile(102), FloodWithRowsTest.tile(108))
			.flatMap(area -> area.getRectangles().stream())
			.collect(Collectors.toList()));
		List<Transport> ways = List.of(crossing("Into the wild room", 101, 102, 1, null), crossing("Round it", 101, 107, 9, null));

		assertEquals("Into the wild room, level 14", answerFrom(100, AvoidWilderness.NEVER, nearInTheWildRoomOrFar, ways, List.of()));
		assertEquals("Round it, level 0", answerFrom(100, AvoidWilderness.AVOID, nearInTheWildRoomOrFar, ways, List.of()));
		assertEquals("Round it, level 0", answerFrom(100, AvoidWilderness.ALWAYS, nearInTheWildRoomOrFar, ways, List.of()));
	}

	@Test
	public void aWayRoundThatWasNotFoundIsLookedForAgainOnlyOnceMoreCanBeUsed()
	{
		List<Transport> through = List.of(crossing("Into the wild room", 101, 102, 1, null), crossing("Out of it", 103, 107, 1, null));
		Area pastTheWildRoom = FloodWithRowsTest.tile(108);

		answerFrom(100, AvoidWilderness.AVOID, pastTheWildRoom, through, List.of());
		assertEquals("one with the Wilderness closed, one with it open", 2, floodsToAPlace);
		answerFrom(101, AvoidWilderness.AVOID, pastTheWildRoom, through, List.of());
		assertEquals("a tile on, only the one with it open", 3, floodsToAPlace);
		assertEquals("Teleport past it, level 0",
			answerFrom(101, AvoidWilderness.AVOID, pastTheWildRoom, through, List.of(teleport("Teleport past it", 108, null))));
	}

	@Test
	public void withTooMuchAtRiskAStepInTheWildernessIsReachedThroughABankAndTheWayToItStaysOutside()
	{
		List<Transport> ways = List.of(crossing("Into the wild room", 101, 102, 1, null), crossing("Out of it", 103, 107, 1, null),
			crossing("Round it", 101, 107, 9, null), crossing("Back into it", 107, 103, 1, null));
		Area inTheWildRoom = FloodWithRowsTest.tile(103);
		Area thereOrOutOfReach = new Area(Stream.of(inTheWildRoom, FloodWithRowsTest.tile(105))
			.flatMap(area -> area.getRectangles().stream())
			.collect(Collectors.toList()));
		Risk aWhipTooMuch = new Risk(Map.of(ItemID.ABYSSAL_WHIP, 1), Set.of(), Map.of(), Map.of(ItemID.ABYSSAL_WHIP, new DeathCosts.Price(1000, 1000, false)), null, 0, 999);
		String throughTheBank = "Round it, a stop to deposit {" + ItemID.ABYSSAL_WHIP + "=1}, Back into it";

		assertEquals("Into the wild room", stopFrom(inTheWildRoom, ways, Risk.NONE, AvoidWilderness.NEVER));
		assertEquals(throughTheBank, stopFrom(inTheWildRoom, ways, aWhipTooMuch, AvoidWilderness.NEVER));
		assertEquals("no place outside is reached", throughTheBank, stopFrom(thereOrOutOfReach, ways, aWhipTooMuch, AvoidWilderness.AVOID));
		assertEquals("nor when asked again", throughTheBank, stopFrom(thereOrOutOfReach, ways, aWhipTooMuch, AvoidWilderness.AVOID));
		assertEquals("no bank is reached from outside", "Into the wild room", stopFrom(inTheWildRoom, ways.subList(0, 2), aWhipTooMuch, AvoidWilderness.NEVER));
	}

	/** The rows of the route from the first room, with what its stop banks, where the only bank is in the last room and the second is Wilderness. */
	private String stopFrom(Area place, List<Transport> ways, Risk risk, AvoidWilderness avoiding)
	{
		Routes.Question asked = questionFrom(100, ways, List.of(), List.of(), List.of(), List.of(bankAt("Bank", 107)), Map.of(), NOTHING, NOTHING);
		Route route = routesWithAWildRoom.answerTo(new Routes.Question(List.of(place), asked.getTile(), asked.getNow(), asked.getAfterTheBank(),
			asked.getSupplies(), risk, SaveConsumables.OFF, avoiding), null).getRoute();
		List<String> rows = new ArrayList<>(namesOf(route));
		if (route.getStop() != null)
		{
			rows.add(namesOf(route.getStretches().subList(0, route.getStop().getAfterStretches())).size(), "a stop to deposit " + route.getStop().getDeposits());
		}
		return String.join(", ", rows);
	}

	@Test
	public void oneStopHoldsWhatToTakeOutAndWhatToDepositAndItsTimeCountsBoth()
	{
		Transport intoTheWildRoom = teleport("Banked teleport into the wild room", 103, null);
		Bank bank = bankAt("Bank", 100);
		Routes.Question asked = questionFrom(100, List.of(), List.of(), List.of(), List.of(intoTheWildRoom), List.of(bank),
			Map.of(intoTheWildRoom, A_BANKED_ITEM_FOR_IT), NOTHING, NOTHING);
		Risk aWhipTooMuch = new Risk(Map.of(ItemID.ABYSSAL_WHIP, 1), Set.of(), Map.of(), Map.of(ItemID.ABYSSAL_WHIP, new DeathCosts.Price(1000, 1000, false)), null, 0, 999);

		Route.BankStop stop = routesWithAWildRoom.answerTo(new Routes.Question(List.of(FloodWithRowsTest.tile(103)), asked.getTile(), asked.getNow(),
			asked.getAfterTheBank(), asked.getSupplies(), aWhipTooMuch, SaveConsumables.OFF, AvoidWilderness.NEVER), null).getRoute().getStop();

		assertEquals(new Route.BankStop(0, bank, new WorldPoint(100, 100, 0), List.of(new Route.Withdrawal(A_BANKED_ITEM, 1, Remembered.Storage.BANK)),
			Map.of(ItemID.ABYSSAL_WHIP, 1)), stop);
		assertEquals("a tick to open the bank and one for each item", 2 + 2 + 2, stop.halfTicks());
	}

	@Test
	public void whatAPlaceLetsNobodyBringIsLeftAtTheBankBeforeTheMoveThere() throws InterruptedException
	{
		Transport balloon = new BakedFile(RuneLiteAPI.GSON).load("transports", Transport.class).stream()
			.filter(ride -> ride.getName().equals("Hot air balloon") && "Entrana".equals(ride.getDestination()))
			.findFirst()
			.orElseThrow();
		PlayerState withAScimitar = MadeUpAccount.named("maxed").playerState().toBuilder().carried(Map.of(ItemID.DRAGON_SCIMITAR, 1, ItemID.LOGS, 1)).worn(NOTHING).build();

		Routes.Question asked = judgingRoutes(UsableTransportsTest.loadedTransports()).questionOf(List.of(balloon.getLanding()), null, withAScimitar);
		Transport fromTheFirstRoom = new Transport(balloon.getName(), null, null, null, FloodWithRowsTest.tile(108), null, null, null, 0, 0, 1, null, null, 0, balloon.getProgram(), null);
		Route route = routeFrom(100, List.of(), List.of(), List.of(), List.of(fromTheFirstRoom), List.of(bankAt("Bank", 100)), Map.of(fromTheFirstRoom, Map.of()), withAScimitar.getCarried(), NOTHING);

		assertTrue(asked.getAfterTheBank().getToTake().containsKey(balloon));
		assertEquals(Map.of(ItemID.DRAGON_SCIMITAR, 1), route.getStop().getDeposits());
	}

	@Test
	public void nothingIsAtRiskFromInsideTheWildernessNorWithTheLimitAtNoughtWithoutABankOrForAPlaceOutside() throws InterruptedException
	{
		WorldPoint outside = new WorldPoint(3222, 3218, 0);
		WorldPoint inside = new WorldPoint(3100, 3720, 0);
		Transports catalog = UsableTransportsTest.loadedTransports();

		assertNotEquals(Risk.NONE, riskOf(catalog, outside, inside, 400_000, true));
		assertEquals(Risk.NONE, riskOf(catalog, inside, inside, 400_000, true));
		assertEquals(Risk.NONE, riskOf(catalog, outside, inside, 0, true));
		assertEquals(Risk.NONE, riskOf(catalog, outside, inside, 400_000, false));
		assertEquals(Risk.NONE, riskOf(catalog, outside, outside, 400_000, true));
	}

	private Risk riskOf(Transports catalog, WorldPoint standingOn, WorldPoint place, int limit, boolean bankUsed)
	{
		Routes asking = judgingRoutes(catalog);
		asking.config = new ClueHelperConfig()
		{
			@Override
			public int wildernessRisk()
			{
				return limit;
			}

			@Override
			public boolean useTheBank()
			{
				return bankUsed;
			}
		};
		return asking.questionOf(List.of(Area.of(place)), null, MadeUpAccount.named("mid").playerStateAt(standingOn)).getRisk();
	}

	/** The rows of the route with its deepest Wilderness level, or why there is none, where the second room is Wilderness. */
	private String answerFrom(int x, AvoidWilderness avoiding, Area place, List<Transport> ways, List<Transport> teleports)
	{
		Routes.Question asked = questionFrom(x, ways, List.of(), teleports, List.of(), List.of(), Map.of(), NOTHING, NOTHING);
		Routes.Answer answer = routesWithAWildRoom.answerTo(new Routes.Question(List.of(place), asked.getTile(), asked.getNow(), null,
			asked.getSupplies(), Risk.NONE, SaveConsumables.OFF, avoiding), null);
		return answer.getRoute() == null ? answer.getWhyNone().name()
			: String.join(", ", namesOf(answer.getRoute())) + ", level " + routesWithAWildRoom.wildernessLevelOf(answer.getRoute());
	}

	@Test
	public void ofTwoWaysAsQuickTheOneThatUsesUpLessIsTakenThenTheFirstByName()
	{
		Transport ship = crossingThatUsesUp("Ship to the far room", 0, null);
		List<Transport> dearFirst = List.of(crossingThatUsesUp("A balloon", 3, null), crossingThatUsesUp("A charter", 0, List.of(TEN_COINS)), ship);

		assertEquals("no fee, and no fare", List.of("Ship to the far room"),
			namesOf(routeFrom(100, dearFirst, List.of(), List.of(), List.of(), List.of(), Map.of(), NOTHING, NOTHING)));
		assertEquals("then by name", List.of("Boat to the far room"), namesOf(routeFrom(100,
			List.of(ship, crossingThatUsesUp("Boat to the far room", 0, null)), List.of(), List.of(), List.of(), List.of(), Map.of(), NOTHING, NOTHING)));
	}

	private static Transport crossingThatUsesUp(String name, int fee, List<Condition.Has> items)
	{
		return new Transport(name, null, null, FloodWithRowsTest.tile(101), FloodWithRowsTest.tile(107), null, null, null, 0, 0, 5, items, null, fee, null, null);
	}

	private WorldPoint endOfTheRouteFrom(int x, Area area, List<Transport> ways)
	{
		Routes.Question asked = questionFrom(x, ways, List.of(), List.of(), List.of(), List.of(), Map.of(), NOTHING, NOTHING);
		return RouteSearch.lastTileOf(routes.answerTo(new Routes.Question(List.of(area), asked.getTile(), asked.getNow(), null, asked.getSupplies(),
			Risk.NONE, SaveConsumables.OFF, AvoidWilderness.NEVER), null).getRoute().getStretches());
	}

	/** From the first tile over some places in order, with no bank. */
	private static Routes.Question questionOver(List<Area> places, List<Transport> ways, List<Transport> teleports, Map<Integer, Integer> carried)
	{
		Routes.Question asked = questionFrom(100, ways, List.of(), teleports, List.of(), List.of(), Map.of(), carried, NOTHING);
		return new Routes.Question(places, asked.getTile(), alsoToAPart(asked.getNow()), null, asked.getSupplies(), Risk.NONE, SaveConsumables.OFF, AvoidWilderness.NEVER);
	}

	/** Nothing here changes the spellbook, so what can be used on the way to a part is the same. */
	private static Routes.CanUse alsoToAPart(Routes.CanUse canUse)
	{
		return new Routes.CanUse(canUse.getTeleports(), canUse.getToPutOn(), canUse.getRows(), canUse);
	}

	private static Transport withACooldown(Transport teleport)
	{
		Condition cooldown = Condition.builder().cooldown(new Condition.Cooldown(true, VarPlayerID.AIDE_TELE_TIMER, 20)).build();
		return new Transport(teleport.getName(), null, null, null, teleport.getLanding(), null, Condition.builder().all(List.of(cooldown)).build(), null, 0, 0, 1,
			null, null, 0, null, null);
	}

	/** The route from the first tile where the only other way than the ride is one crossing, open now and after a stop. */
	private Route routeWithARide(Transport otherWay, Transport ride, boolean rideOpenNow, List<Bank> banks,
		Map<Transport, Map<Integer, Condition.Has>> toTake, Map<Integer, Integer> carried, Map<Integer, Integer> banked)
	{
		OpenRows now = OpenRows.of(List.of(ride), List.of(otherWay), row -> row == otherWay || rideOpenNow, row -> row.getWalkInsideTheHouse());
		OpenRows then = OpenRows.of(List.of(ride), List.of(otherWay), row -> true, row -> row.getWalkInsideTheHouse());
		return routeFrom(100, now, then, List.of(), List.of(), banks, toTake, carried, banked);
	}

	private static PlayerState playerCarrying(Map<Integer, Integer> carried)
	{
		return MadeUpAccount.all().get(0).playerState().toBuilder().carried(carried).worn(Map.of()).build();
	}

	/**
	 * The route to the last room for a player who can use some crossings and teleports now and more after a stop at
	 * a bank, as a judging would have found. The bank holds what is banked and the item the rows it opens ask.
	 */
	private Route routeFrom(int x, List<Transport> crossingsOpenNow, List<Transport> crossingsTheBankOpens, List<Transport> teleportsNow,
		List<Transport> teleportsAfterTheBank, List<Bank> banks, Map<Transport, Map<Integer, Condition.Has>> toTake, Map<Integer, Integer> carried,
		Map<Integer, Integer> banked)
	{
		return routes.answerTo(questionFrom(x, crossingsOpenNow, crossingsTheBankOpens, teleportsNow, teleportsAfterTheBank, banks, toTake, carried, banked),
			null).getRoute();
	}

	private Route routeFrom(int x, OpenRows rowsNow, OpenRows rowsAfterTheBank, List<Transport> teleportsNow, List<Transport> teleportsAfterTheBank,
		List<Bank> banks, Map<Transport, Map<Integer, Condition.Has>> toTake, Map<Integer, Integer> carried, Map<Integer, Integer> banked)
	{
		return routes.answerTo(questionFrom(x, rowsNow, rowsAfterTheBank, teleportsNow, teleportsAfterTheBank, banks, toTake, carried, banked), null)
			.getRoute();
	}

	private static Routes.Question questionFrom(int x, List<Transport> crossingsOpenNow, List<Transport> crossingsTheBankOpens,
		List<Transport> teleportsNow, List<Transport> teleportsAfterTheBank, List<Bank> banks, Map<Transport, Map<Integer, Condition.Has>> toTake,
		Map<Integer, Integer> carried, Map<Integer, Integer> banked)
	{
		List<Transport> crossings = Stream.concat(crossingsOpenNow.stream(), crossingsTheBankOpens.stream()).collect(Collectors.toList());
		return questionFrom(x, OpenRows.of(List.of(), crossings, crossingsOpenNow::contains, row -> row.getWalkInsideTheHouse()), OpenRows.of(List.of(), crossings, row -> true, row -> row.getWalkInsideTheHouse()),
			teleportsNow, teleportsAfterTheBank, banks, toTake, carried, banked);
	}

	private static Routes.Question questionFrom(int x, OpenRows rowsNow, OpenRows rowsAfterTheBank, List<Transport> teleportsNow,
		List<Transport> teleportsAfterTheBank, List<Bank> banks, Map<Transport, Map<Integer, Condition.Has>> toTake, Map<Integer, Integer> carried,
		Map<Integer, Integer> banked)
	{
		PlayerState player = playerCarrying(carried);
		Map<Integer, Integer> inTheBank = new HashMap<>(banked);
		inTheBank.put(A_BANKED_ITEM, 1);
		Map<Remembered.Storage, Remembered.Seen> storages = Map.of(Remembered.Storage.BANK, new Remembered.Seen(inTheBank, 0));
		PlayerState afterTheBank = player.carryingAll(storages.values());
		Routes.CanUse now = new Routes.CanUse(usable(teleportsNow), Map.of(), rowsNow, null);
		Routes.CanUse then = new Routes.CanUse(usable(teleportsAfterTheBank), Map.of(), rowsAfterTheBank, null);
		return new Routes.Question(List.of(FloodWithRowsTest.tile(108)), new WorldPoint(x, 100, 0), now,
			new Routes.AfterTheBank(then, banks, toTake, Map.of()), new Supplies(player, afterTheBank, storages, Map.of()), Risk.NONE, SaveConsumables.OFF, AvoidWilderness.NEVER);
	}

	private static List<Transports.Usable> usable(List<Transport> teleports)
	{
		return teleports.stream().map(teleport -> new Transports.Usable(teleport, true, 0, 0, false)).collect(Collectors.toList());
	}

	private static Bank bankAt(String name, int x)
	{
		return new Bank(name, FloodWithRowsTest.tile(x), null, false, null);
	}

	private static Transport teleport(String name, int landsOnX, Transport.Charge charge)
	{
		return new Transport(name, null, null, null, FloodWithRowsTest.tile(landsOnX), null, null, null, 0, 0, 1, null, charge, 0, null, null);
	}

	private static List<String> namesOf(Route route)
	{
		return route.rows().stream().map(Transport::getName).collect(Collectors.toList());
	}

	private static List<String> namesOf(List<Course.Stretch> stretches)
	{
		return namesOf(new Route(stretches, Map.of(), null, List.of()));
	}

	private Routes routesOverTheHandDrawnMap(Evaluator evaluator)
	{
		Routes over = new Routes();
		over.evaluator = evaluator;
		over.transports = new Transports();
		over.walks = new Walks()
		{
			@Override
			public Optional<WalkCosts> costsTo(Area area, OpenRows rows)
			{
				floodsToAPlace++;
				return Optional.of(new Flood(FloodWithRowsTest.MAP, rows).to(area));
			}

			@Override
			public WalkCosts costsOnceTo(Area area, OpenRows rows)
			{
				return new Flood(FloodWithRowsTest.MAP, rows).to(area);
			}

			@Override
			public Optional<WalkCosts> costsTo(Map<WorldPoint, Integer> costsToBeginAt, OpenRows rows)
			{
				floodsToTheBanks++;
				return Optional.of(new Flood(FloodWithRowsTest.MAP, rows).to(costsToBeginAt));
			}
		};
		return over;
	}

	private static Transport crossing(String name, int fromX, int toX, int ticks, Condition.Has toll)
	{
		return new Transport(name, null, null, FloodWithRowsTest.tile(fromX), FloodWithRowsTest.tile(toX), null,
			toll == null ? null : Condition.builder().has(toll).build(), null, 0, 0, ticks, toll == null ? null : List.of(toll), null, 0, null, null);
	}
}
