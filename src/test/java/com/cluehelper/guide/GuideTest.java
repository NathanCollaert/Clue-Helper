package com.cluehelper.guide;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Area;
import com.cluehelper.model.Bank;
import com.cluehelper.model.Condition;
import com.cluehelper.model.SpellbookChange;
import com.cluehelper.model.Step;
import com.cluehelper.model.SubStep;
import com.cluehelper.model.Target;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerReader;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.route.Route;
import com.cluehelper.route.Routes;
import com.cluehelper.travel.Course;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.IntStream;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.Quest;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

/** A dig with a bank on the way, a tick a line: what the box is to show for each player and answer. */
public class GuideTest
{
	private static final WorldPoint BY_THE_BANK = new WorldPoint(3200, 3200, 0);
	private static final WorldPoint LANDING = new WorldPoint(2900, 3500, 0);
	private static final WorldPoint LANDED = new WorldPoint(2903, 3498, 0);
	private static final WorldPoint DIG_SPOT = new WorldPoint(2950, 3500, 0);
	private static final int NECKLACE = ItemID.NECKLACE_OF_MINIGAMES_8;
	private static final int SPADE = ItemID.SPADE;
	private static final Map<Integer, Integer> NOTHING = Map.of();
	private static final Map<Integer, Integer> THE_NECKLACE = Map.of(NECKLACE, 1);
	private static final Map<Integer, Integer> BOTH = Map.of(NECKLACE, 1, SPADE, 1);

	private static final Course.Stretch WALK = new Course.Stretch(List.of(BY_THE_BANK), 1, null, List.of());
	private static final Course.Stretch TELEPORT = new Course.Stretch(List.of(BY_THE_BANK, LANDING), 1,
		new Transport("Games necklace", "Burthorpe", "1", null, Area.of(LANDING), null, null, null, 0, 0, 1, null, null, 0, null, null), List.of());
	private static final Target BOOTH = Target.builder().objects(List.of(1)).option("Bank").build();
	private static final Routes.Answer BY_THE_BANK_FOR_BOTH = route(new Route.BankStop(1, new Bank("A bank", null, null, false, BOOTH), BY_THE_BANK,
		List.of(withdrawal(NECKLACE), withdrawal(SPADE)), Map.of()), WALK, TELEPORT, WALK);
	private static final Routes.Answer NO_STOP_LEFT = route(null, TELEPORT, WALK);
	private static final Routes.Answer ONLY_THE_WALK = route(null, WALK);
	private static final Routes.Answer NO_CLUE = new Routes.Answer(null, Routes.NoRoute.NO_CLUE, List.of(), null, null);

	private static final Step DIG = new Step("a dig", null, Step.Kind.COORDINATE, DIG_SPOT, null, null, null, List.of(
		new SubStep("Walk to the dig spot", null, Condition.builder().place(new Condition.Place(Area.of(DIG_SPOT), null, false)).build(), null),
		new SubStep("Dig", null, null, null)), null);

	private final Guide guide = GuideOutsideTheGame.started();
	private final Evaluator evaluator = new Evaluator();

	@Test
	public void aCountWantedIsNeverShownAsLessThanItIsNorACountHadAsMore()
	{
		assertEquals("1.3K", Guide.Picture.inShort(1_250, RoundingMode.UP));
		assertEquals("1.2K", Guide.Picture.inShort(1_250, RoundingMode.DOWN));
		assertEquals("999", Guide.Picture.inShort(999, RoundingMode.UP));
		assertEquals("20K", Guide.Picture.inShort(20_000, RoundingMode.UP));
	}

	@Test
	public void theCursorFollowsThePlayerThroughADigAndBackWhenTheyWalkOff()
	{
		assertShown("the bank is ahead", "Withdraw: N 0/1, S 0/1 | then: Games necklace: [Burthorpe] - {1}", DIG, closed(BY_THE_BANK, NOTHING), BY_THE_BANK_FOR_BOTH);
		assertShown("the bank is open", "Withdraw: N 0/1, S 0/1 | then: Games necklace: [Burthorpe] - {1}", DIG, open(NOTHING), BY_THE_BANK_FOR_BOTH);
		assertShown("one is taken, the route lags", "Withdraw: N 1/1 taken, S 0/1 | then: Games necklace: [Burthorpe] - {1}", DIG, open(THE_NECKLACE), BY_THE_BANK_FOR_BOTH);
		assertShown("all is taken, the route has no stop", "Withdraw: N 1/1 taken, S 1/1 taken | then: Games necklace: [Burthorpe] - {1}", DIG, open(BOTH), NO_STOP_LEFT);
		assertShown("the spade is put back", "Withdraw: N 1/1 taken, S 0/1 | then: Games necklace: [Burthorpe] - {1}", DIG, open(THE_NECKLACE), BY_THE_BANK_FOR_BOTH);
		assertShown("closed before the spade came", "Withdraw: N 1/1 taken, S 0/1 | then: Games necklace: [Burthorpe] - {1}", DIG, closed(BY_THE_BANK, THE_NECKLACE), BY_THE_BANK_FOR_BOTH);
		assertShown("the spade came, the route lags", "Games necklace: [Burthorpe] - {1} | then: Walk to the dig spot", DIG, closed(BY_THE_BANK, BOTH), BY_THE_BANK_FOR_BOTH);
		assertShown("landed, the route lags", "Walk to the dig spot | then: Dig", DIG, closed(LANDED, BOTH), BY_THE_BANK_FOR_BOTH);
		assertShown("walking", "Walk to the dig spot | then: Dig", DIG, closed(LANDED, BOTH), ONLY_THE_WALK);
		assertShown("at the spot", "Dig", DIG, closed(DIG_SPOT, BOTH), ONLY_THE_WALK);
		assertShown("walked off", "Walk to the dig spot | then: Dig", DIG, closed(LANDED, BOTH), ONLY_THE_WALK);
		assertShown("the step is gone", "nothing", null, closed(DIG_SPOT, BOTH), NO_CLUE);
	}

	@Test
	public void theCursorFollowsAChallengeAndGoesBackToTheTalkWhenItsScrollIsDropped()
	{
		Step challenge = baked(ItemID.TRAIL_MEDIUM_ANAGRAM_EXP9);
		PlayerState without = closed(DIG_SPOT, NOTHING);
		PlayerState withTheScroll = closed(DIG_SPOT, Map.of(ItemID.TRAIL_MEDIUM_ANAGRAM_EXP9_CHALLENGE, 1));
		PlayerState asked = withTheScroll.toBuilder().seenNow(Set.of("answer asked")).build();

		assertShown("nothing said yet", "Talk to [Eohric]", challenge, without, route(null));
		assertShown("the scroll is given", "Talk to [Eohric] again | then: Type the answer: {36}", challenge, withTheScroll, route(null));
		assertShown("the answer is asked", "Type the answer: {36}", challenge, asked, route(null));
		assertShown("the question is closed", "Talk to [Eohric] again | then: Type the answer: {36}", challenge, withTheScroll, route(null));
		assertShown("the scroll is dropped", "Talk to [Eohric]", challenge, without, route(null));
	}

	@Test
	public void theEnemyADigBringsIsKilledBeforeTheWalkBackAndTheDigAgain()
	{
		Step dig = baked(ItemID.TRAIL_CLUE_HARD_SEXTANT001);
		PlayerState atTheSpot = closed(dig.getTile(), BOTH);
		PlayerState offTheSpot = closed(dig.getTile().dx(20), BOTH);
		Set<String> theEnemy = Set.of("zamorak wizard");

		assertShown("nobody came", "Dig", dig, atTheSpot, route(null));
		assertShown("the enemy came", "Kill the [Zamorak wizard] | then: Dig", dig, atTheSpot.toBuilder().seenNow(theEnemy).build(), route(null));
		assertShown("the fight goes off the spot", "Kill the [Zamorak wizard] | then: Walk to the dig spot", dig,
			offTheSpot.toBuilder().seenNow(theEnemy).build(), route(null));
		assertShown("it is dead", "Walk to the dig spot | then: Dig", dig, offTheSpot, route(null));
	}

	@Test
	public void aKeyIsKilledForAndTakenBeforeTheWayToWhatItOpensAndAnOpenThingAsksItNoMore()
	{
		Step locked = baked(ItemID.TRAIL_CLUE_MEDIUM_RIDDLE002);
		Map<Integer, Integer> theKey = Map.of(ItemID.TRAIL_CLUE_MEDIUM_RIDDLE002_KEY, 1, NECKLACE, 1);
		Routes.Answer overTheDogs = new Routes.Answer(new Route(List.of(WALK, TELEPORT, WALK), Map.of(), null, List.of(1)), null, List.of(), null, null);
		PlayerState atTheDogs = closed(BY_THE_BANK, THE_NECKLACE);

		assertShown("no key yet", "Kill a [Guard dog] | then: Take the [Key]", locked, atTheDogs, overTheDogs);
		assertShown("a key fell", "Take the [Key] | then: Games necklace: [Burthorpe] - {1}", locked,
			atTheDogs.toBuilder().seenNow(Set.of("item on the ground")).build(), overTheDogs);
		assertShown("it is gone from the ground", "Kill a [Guard dog] | then: Take the [Key]", locked, atTheDogs, overTheDogs);
		assertShown("the key is taken, the route lags", "Games necklace: [Burthorpe] - {1} | then: Open the [Drawers]", locked, closed(BY_THE_BANK, theKey), overTheDogs);
		assertShown("landed", "Open the [Drawers] | then: Search the [Drawers]", locked, closed(LANDED, theKey), ONLY_THE_WALK);
		assertShown("open, and the key is used up", "Search the [Drawers]", locked,
			closed(LANDED, NOTHING).toBuilder().seenNow(Set.of("last thing there")).build(), ONLY_THE_WALK);
		assertShown("the key is dropped on the way, the route lags", "Kill a [Guard dog] | then: Take the [Key]", locked, closed(LANDED, NOTHING), ONLY_THE_WALK);
	}

	@Test
	public void theGearOfAnEmoteIsPutOnAgainAfterTheFightAndTheEmoteDoneAgain()
	{
		int scarf = ItemID.TRAIL_SARADOMIN_SCARF;
		int shield = ItemID.RUNE_HERALDIC_KITESHIELD1;
		Step beckon = baked(ItemID.TRAIL_HARD_EMOTE_EXP2);
		PlayerState carried = started(beckon, Map.of(scarf, 1, shield, 1, ItemID.TRAIL_GUTHIX_SCARF, 1), NOTHING);
		PlayerState wornInPart = started(beckon, Map.of(shield, 1), Map.of(scarf, 1));
		PlayerState worn = started(beckon, NOTHING, Map.of(scarf, 1, shield, 1));
		Set<String> theAgent = Set.of("double agent");

		assertStep("carried", "Put on: " + scarf + ", " + shield + " | then: Perform [Beckon]", beckon, carried);
		assertEquals("its area is shown on the way", beckon.getArea(),
			guide.shownFor(beckon, carried, ONLY_THE_WALK).getNow().getSubStep().getTarget().getArea());
		assertStep("one is on", "Put on: " + shield + " | then: Perform [Beckon]", beckon, wornInPart);
		assertStep("all is on", "Perform [Beckon] | then: Talk to [Uri]", beckon, worn);
		assertStep("the agent comes", "Kill the [Double agent] | then: Perform [Beckon]", beckon, worn.toBuilder().seenNow(theAgent).build());
		assertStep("changed for the fight", "Kill the [Double agent] | then: Put on:", beckon, wornInPart.toBuilder().seenNow(theAgent).build());
		assertStep("he is dead", "Put on: " + shield + " | then: Perform [Beckon]", beckon, wornInPart);
		assertStep("on again", "Perform [Beckon] | then: Talk to [Uri]", beckon, worn);
		assertStep("Uri comes", "Talk to [Uri]", beckon, worn.toBuilder().seenNow(Set.of("uri")).build());
	}

	@Test
	public void theGearAndTheEmoteWaitUntilThePlayerIsInTheArea()
	{
		int scarf = ItemID.TRAIL_SARADOMIN_SCARF;
		int shield = ItemID.RUNE_HERALDIC_KITESHIELD1;
		Step beckon = baked(ItemID.TRAIL_HARD_EMOTE_EXP2);
		WorldPoint besideTheArea = new WorldPoint(beckon.getArea().getRectangles().get(0).getWest() - 1, beckon.getTile().getY(), 0);
		PlayerState outside = started(beckon, Map.of(scarf, 1, shield, 1), NOTHING).toBuilder().tile(besideTheArea).build();
		PlayerState wornOnTheWay = started(beckon, NOTHING, Map.of(scarf, 1, shield, 1)).toBuilder().tile(besideTheArea).build();

		assertStep("the gear is carried", "Walk to the emote spot | then: Put on:", beckon, outside);
		assertStep("it was put on early", "Walk to the emote spot | then: Perform [Beckon]", beckon, wornOnTheWay);
		assertStep("the fight went outside", "Kill the [Double agent] | then: Walk to the emote spot", beckon,
			outside.toBuilder().seenNow(Set.of("double agent")).build());
		Step spin = baked("Spin at Flynn's Mace Shop.");
		assertStep("no gear is asked", "Walk to the emote spot | then: Perform [Spin]", spin,
			started(spin, NOTHING, NOTHING).toBuilder().tile(new WorldPoint(2964, 3376, 0)).build());
		assertStep("Uri is there", "Talk to [Uri]", beckon, wornOnTheWay.toBuilder().seenNow(Set.of("uri")).build());
	}

	@Test
	public void theSecondOfTwoEmotesWaitsForUriAndHeForIt()
	{
		Step beckonAndClap = baked(ItemID.TRAIL_CLUE_MEDIUM_EMOTE004);
		PlayerState ready = started(beckonAndClap, NOTHING, Map.of(ItemID.MITHRIL_MED_HELM, 1, ItemID.DRAGONHIDE_CHAPS, 1, ItemID.RING_OF_DUELING_8, 1));
		PlayerState withUri = ready.toBuilder().seenNow(Set.of("uri")).build();
		PlayerState performed = withUri.toBuilder()
			.remembered(Map.of("second emote done", new Remembered.Value(1, Remembered.Life.FOR_A_STEP, 0))).build();

		assertStep("nobody is there", "Perform [Beckon] | then: Perform [Clap]", beckonAndClap, ready);
		assertStep("Uri comes at the first", "Perform [Clap] | then: Talk to [Uri]", beckonAndClap, withUri);
		assertStep("the second is performed", "Talk to [Uri]", beckonAndClap, performed);
	}

	@Test
	public void gearIsPutOnBeforeTheTalkToOneWhoStandsByAState()
	{
		int ring = ItemID.FD_RING_VISIBILITY;
		int amulet = ItemID.AMULET_OF_GHOSTSPEAK;
		Step viggora = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.filter(step -> step.getKey().startsWith("Come brave adventurer, your sense is on fire.")).findFirst().orElseThrow();
		PlayerState carried = started(viggora, Map.of(ring, 1, amulet, 1), NOTHING).toBuilder().tile(DIG_SPOT).varbits(varbit -> 1).build();

		assertStep("both are carried", "Put on: " + ring + ", " + amulet + " | then: Talk to [Viggora]", viggora, carried);
	}

	@Test
	public void aTaskIsDoneInItsGearAndOnlyTheTalkIsLeftOnceTheGameSaysItIsCompleted()
	{
		Step mining = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.filter(step -> step.getKey().equals("Mine a piece of Runite ore")).findFirst().orElseThrow();
		int helmet = ItemID.MOTHERLODE_REWARD_HAT;
		int top = ItemID.MOTHERLODE_REWARD_TOP;
		int legs = ItemID.MOTHERLODE_REWARD_LEGS;
		int boots = ItemID.MOTHERLODE_REWARD_BOOTS;
		int[] everyLevel = IntStream.generate(() -> 99).limit(Skill.values().length).toArray();
		PlayerState inPart = started(mining, Map.of(ItemID.RUNE_PICKAXE, 1, helmet, 1), Map.of(top, 1, legs, 1, boots, 1)).toBuilder().boostedLevels(everyLevel).build();
		PlayerState dressed = inPart.toBuilder().carried(Map.of(ItemID.RUNE_PICKAXE, 1)).worn(Map.of(helmet, 1, top, 1, legs, 1, boots, 1)).build();
		PlayerState done = dressed.toBuilder()
			.remembered(Map.of("skill challenge completed", new Remembered.Value(1, Remembered.Life.FOR_A_STEP, 0))).build();

		assertStep("the helmet is carried", "Put on: " + helmet + " | then: Mine the [Runite rocks]", mining, inPart);
		assertStep("all is on", "Mine the [Runite rocks] | then: Talk to [Sherlock]", mining, dressed);
		assertStep("the game says it is completed", "Talk to [Sherlock]", mining, done);
	}

	@Test
	public void whatIsInASlotToEmptyIsTakenOffBeforeTheRestIsPutOn()
	{
		int whip = ItemID.ABYSSAL_WHIP;
		int trousers = ItemID.TRAIL_FLARED_PANTS;
		Step onlyTrousers = new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.filter(step -> step.getKey().endsWith("Equip only some flared trousers.")).findFirst().orElseThrow();
		PlayerState dressed = started(onlyTrousers, Map.of(trousers, 1), Map.of(whip, 1)).toBuilder()
			.wornBySlot(Map.of(EquipmentInventorySlot.WEAPON, whip)).build();
		PlayerState bare = started(onlyTrousers, Map.of(trousers, 1, whip, 1), NOTHING);

		assertStep("a weapon in hand", "Take off: " + whip + " | then: Put on:", onlyTrousers, dressed);
		assertStep("it is off", "Put on: " + trousers + " | then: Perform [Clap]", onlyTrousers, bare);
	}

	@Test
	public void gearInAFilledStashUnitIsTakenThereAndNotAtABankAndPutBackAfterTheClue()
	{
		String unit = "stash unit 28987";
		Step dance = baked(ItemID.TRAIL_CLUE_MEDIUM_EMOTE001);
		Step.Part atTheUnit = dance.getParts().get(0);
		Step putBack = dance.getAfterwards();
		Map<Integer, Integer> gear = Map.of(ItemID.IRON_2H_SWORD, 1, ItemID.GNOME_ROBETOP_GREEN, 1, ItemID.MITHRIL_PLATELEGS, 1);
		PlayerState notCarried = started(dance, NOTHING, NOTHING);
		PlayerState built = withTheUnitBuilt(notCarried);
		PlayerState inTheUnit = built.toBuilder().remembered(remembering(unit, 1)).build();
		PlayerState takenOut = withTheUnitBuilt(started(dance, gear, NOTHING)).toBuilder().remembered(remembering(unit, 0)).build();
		PlayerState worn = withTheUnitBuilt(started(dance, NOTHING, gear)).toBuilder().remembered(remembering(unit, 0)).build();
		PlayerState emptyAndTheGearElsewhere = built.toBuilder().remembered(remembering(unit, 0)).build();
		PlayerState putIn = inTheUnit;

		assertEquals("no unit built: the gear comes from the bank", gear.keySet(), takenAtABank(dance, notCarried, gear));
		assertFalse(evaluator.holds(atTheUnit.getOnlyWhen(), notCarried));
		assertStep("a built unit never searched counts as filled", "Search the [STASH unit] | then: Perform [Dance]", dance, built);
		assertEquals("known to be empty: the gear comes from the bank", gear.keySet(), takenAtABank(dance, emptyAndTheGearElsewhere, gear));
		assertEquals("a filled unit: nothing comes from the bank", Set.of(), takenAtABank(dance, inTheUnit, gear));
		assertTrue(evaluator.holds(atTheUnit.getOnlyWhen(), inTheUnit));
		assertStep("a filled unit", "Search the [STASH unit] | then: Perform [Dance]", dance, inTheUnit);
		assertStep("the gear is out", "Put on: 1309, 638, 1071 | then: Perform [Dance]", dance, takenOut);

		assertTrue("the clue is done", evaluator.holds(putBack.getParts().get(0).getOnlyWhen(), worn));
		assertStep("the gear is still worn", "Take off: 1309, 638, 1071 | then: Put in the [STASH unit]:", putBack, worn);
		assertStep("the game takes worn gear too", "Put in the [STASH unit]: 1309, 638, 1071", putBack,
			worn.toBuilder().varbits(varbit -> varbit == VarbitID.OPTION_HIDEY_HOLES_EQUIPPED || varbit == VarbitID.HH_CONSTRUCTED_MEDIUM001 ? 1 : 0).build());
		assertStep("it is off", "Put in the [STASH unit]: 1309, 638, 1071", putBack, takenOut);
		assertFalse("it is in", evaluator.holds(putBack.getParts().get(0).getOnlyWhen(), putIn));
		assertFalse("the list of units has one that is not built as empty", evaluator.holds(putBack.getParts().get(0).getOnlyWhen(),
			started(dance, gear, NOTHING).toBuilder().remembered(remembering(unit, 0)).build()));
		assertFalse("walked off with it", evaluator.holds(putBack.getParts().get(0).getOnlyWhen(), takenOut.toBuilder().tile(BY_THE_BANK).build()));
	}

	private static PlayerState withTheUnitBuilt(PlayerState player)
	{
		return player.toBuilder().varbits(varbit -> varbit == VarbitID.HH_CONSTRUCTED_MEDIUM001 ? 1 : 0).build();
	}

	private Set<Integer> takenAtABank(Step step, PlayerState player, Map<Integer, Integer> banked)
	{
		PlayerState afterTakingAll = player.toBuilder().carried(banked).build().withCarriedWorn();
		return evaluator.toTake(step.getNeeds(), player, afterTakingAll, List.of(new Remembered.Seen(banked, 0))).keySet();
	}

	private static Map<String, Remembered.Value> remembering(String fact, int value)
	{
		return Map.of(fact, new Remembered.Value(value, Remembered.Life.UNTIL_SEEN_AGAIN, 0));
	}

	@Test
	public void theBankIsClickedUntilItIsOpenAndThenWhatIsStillToTake()
	{
		Guide.Entry onTheWay = guide.shownFor(DIG, closed(BY_THE_BANK, NOTHING), BY_THE_BANK_FOR_BOTH).getNow();
		assertEquals("the booth", BOOTH, onTheWay.getSubStep().getTarget());
		assertNull("no item yet", onTheWay.getWhere());
		Guide.Entry atTheBank = guide.shownFor(DIG, open(THE_NECKLACE), BY_THE_BANK_FOR_BOTH).getNow();
		assertNull("the booth is behind them", atTheBank.getSubStep().getTarget());
		assertEquals(Guide.Where.BANK, atTheBank.getWhere());
		assertEquals("the necklace is taken", List.of(SPADE), atTheBank.itemsToClick());
	}

	@Test
	public void theCrossingHeldIsTheFirstNotYetPassed()
	{
		WorldPoint outside = BY_THE_BANK;
		WorldPoint hall = outside.dx(1);
		WorldPoint room = outside.dx(2);
		Course.Stretch throughTwoDoors = new Course.Stretch(List.of(outside, hall, room), 4, null,
			List.of(new Course.Crossing(door("front door"), outside), new Course.Crossing(door("inner door"), hall)));
		Routes.Answer route = route(null, throughTwoDoors);

		assertEquals("front door", crossingShownAt(outside, route).getRow().getTarget().getOption());
		assertEquals("inner door", crossingShownAt(hall, route).getRow().getTarget().getOption());
		assertNull(crossingShownAt(room, route));
		assertEquals("on a walk with nothing for the box to say", "front door",
			guide.shownFor(null, closed(outside, BOTH), route).getCrossing().getRow().getTarget().getOption());
		assertEquals("a tile the route does not have", "front door", crossingShownAt(outside.dx(-1), route).getRow().getTarget().getOption());
	}

	@Test
	public void whoIsOnASteppingStoneHasTheWayToItAndItsMarkBehindThem()
	{
		WorldPoint north = new WorldPoint(3193, 3347, 0);
		WorldPoint northBank = north.dy(-1);
		WorldPoint southBank = new WorldPoint(3193, 3338, 0);
		WorldPoint south = southBank.dy(-1);
		Routes.Answer route = route(null, new Course.Stretch(List.of(north, northBank, southBank, south), 10, null,
			List.of(new Course.Crossing(door("Jump-to"), northBank))));

		assertEquals("Jump-to", crossingShownAt(northBank, route).getRow().getTarget().getOption());
		Guide.Shown onAStone = guide.shownFor(DIG, closed(new WorldPoint(3193, 3342, 0), BOTH), route);
		assertNull(onAStone.getCrossing());
		assertEquals("from its near end, so that the line begins where they land", List.of(northBank, southBank, south), onAStone.getWalk());
	}

	@Test
	public void theWalkHeldGoesFromThePlayerToTheNextMoveAndARideIsBehindThemOnceTheyLand()
	{
		WorldPoint start = BY_THE_BANK;
		WorldPoint ring = start.dx(2);
		WorldPoint otherRing = ring.dx(40);
		WorldPoint besideTheOtherRing = otherRing.dy(1);
		Course.Stretch toTheRing = walk(start, start.dx(1), ring);
		Course.Stretch ride = new Course.Stretch(List.of(ring, otherRing), 8,
			new Transport("Fairy ring", null, "1", Area.of(ring), Area.of(otherRing), null, null, null, 0, 0, 4, null, null, 0, null, null), List.of());
		Course.Stretch toTheTeleport = walk(besideTheOtherRing, besideTheOtherRing.dy(1));
		Course.Stretch toTheSpot = walk(LANDING, DIG_SPOT);
		Routes.Answer route = route(null, toTheRing, ride, toTheTeleport, TELEPORT, toTheSpot);

		assertWalkAndMove("at the start", toTheRing.getTiles(), ride, start, route);
		assertWalkAndMove("a tile on", List.of(start.dx(1), ring), ride, start.dx(1), route);
		assertWalkAndMove("a tile the route does not have", toTheRing.getTiles(), ride, start.dy(1), route);
		assertWalkAndMove("landed on the ring, the route lags", toTheTeleport.getTiles(), TELEPORT, otherRing, route);
		assertWalkAndMove("landed beside the ring", toTheTeleport.getTiles(), TELEPORT, besideTheOtherRing, route);
		assertWalkAndMove("landed by the teleport", toTheSpot.getTiles(), null, LANDING, route);
		assertWalkAndMove("a teleport comes first", List.of(), TELEPORT, start, route(null, TELEPORT, toTheSpot));
	}

	@Test
	public void theWalkHeldEndsAtTheBankAlsoWhereALaterTeleportLandsNearby()
	{
		WorldPoint bank = LANDING.dx(3);
		Course.Stretch toTheBank = walk(LANDED, bank);
		Routes.Answer route = route(new Route.BankStop(1, new Bank("A bank", null, null, false, BOOTH), bank, List.of(withdrawal(SPADE)), Map.of()),
			toTheBank, TELEPORT, walk(LANDING, DIG_SPOT));

		Guide.Shown shown = guide.shownFor(DIG, closed(LANDED, THE_NECKLACE), route);

		assertEquals(toTheBank.getTiles(), shown.getWalk());
		assertEquals(TELEPORT.getMove(), shown.getMove());
	}

	@Test
	public void aSpellbookChangeIsALineOfItsOwnBeforeItsSpellUntilThePlayerIsOnTheSpellbook()
	{
		PlayerState onStandard = closed(BY_THE_BANK, BOTH);
		PlayerState onAncient = onStandard.toBuilder().varbits(id -> id == VarbitID.SPELLBOOK ? Transport.Spellbook.ANCIENT.ordinal() : 0).build();
		PlayerState onLunar = onStandard.toBuilder().varbits(id -> id == VarbitID.SPELLBOOK ? Transport.Spellbook.LUNAR.ordinal() : 0).build();
		Routes.Answer toSenntisten = afterAChange("Max cape: Ancient spellbook", "Senntisten Teleport", null);
		Routes.Answer toEntrana = afterAChange("Tyss (Spellbook): Standard spellbook", "Teleport to Boat", "Entrana");

		assertShown("on another spellbook", "Max cape: [Ancient spellbook] | then: Cast: [Senntisten Teleport]", DIG, onStandard, toSenntisten);
		assertShown("changed, the route lags", "Cast: [Senntisten Teleport] | then: Walk to the dig spot", DIG, onAncient, toSenntisten);
		assertShown("before a spell with acts of its own", "Tyss (Spellbook): [Standard spellbook] | then: Cast: Teleport to Boat: [Entrana]", DIG, onLunar, toEntrana);
	}

	@Test
	public void aMoveFromAWornItemIsKeyedByTheListThatItOpens()
	{
		List<Transport> rows = new BakedFile(RuneLiteAPI.GSON).load("transports", Transport.class);
		Transport taverley = rows.stream().filter(row -> row.getName().equals("Max cape") && row.getDestination().equals("Taverley")).findFirst().orElseThrow();
		Transport glory = rows.stream().filter(row -> row.getName().equals("Amulet of glory")).findFirst().orElseThrow();
		PlayerState carried = closed(BY_THE_BANK, Map.of(ItemID.SKILLCAPE_MAX, 1));
		PlayerState worn = closed(BY_THE_BANK, NOTHING).toBuilder().worn(Map.of(ItemID.SKILLCAPE_MAX_WORN, 1, glory.getTarget().getItems().get(0), 1)).build();

		assertEquals("C", Guide.keyOf(taverley, carried));
		assertEquals("3", Guide.keyOf(taverley, worn));
		assertNull("a worn amulet teleports from its menu", Guide.keyOf(glory, worn));
	}

	/** @param destination null for a spell with one place */
	private static Routes.Answer afterAChange(String change, String spell, String destination)
	{
		BakedFile bakedFile = new BakedFile(RuneLiteAPI.GSON);
		Transport cast = bakedFile.load("transports", Transport.class).stream()
			.filter(row -> row.getName().equals(spell) && Objects.equals(row.getDestination(), destination)).findFirst().orElseThrow();
		Transport move = bakedFile.load("spellbook-changes", SpellbookChange.class).stream()
			.filter(row -> row.getName().equals(change)).findFirst().orElseThrow().before(cast);
		return route(null, new Course.Stretch(List.of(BY_THE_BANK, LANDING), 1, move, List.of()), WALK);
	}

	private void assertWalkAndMove(String tick, List<WorldPoint> walk, Course.Stretch move, WorldPoint tile, Routes.Answer answer)
	{
		Guide.Shown shown = guide.shownFor(DIG, closed(tile, BOTH), answer);
		assertEquals(tick, walk, shown.getWalk());
		assertEquals(tick, move == null ? null : move.getMove(), shown.getMove());
	}

	private static Course.Stretch walk(WorldPoint... tiles)
	{
		return new Course.Stretch(List.of(tiles), tiles.length, null, List.of());
	}

	private Course.Crossing crossingShownAt(WorldPoint tile, Routes.Answer answer)
	{
		return guide.shownFor(DIG, closed(tile, BOTH), answer).getCrossing();
	}

	private static Transport door(String option)
	{
		return new Transport(option, null, null, null, null, null, null, null, 0, 0, 1, null, null, 0, null,
			Target.builder().option(option).build());
	}

	private void assertShown(String tick, String expected, Step step, PlayerState player, Routes.Answer answer)
	{
		assertEquals(tick, expected, GuideInWords.of(guide.shownFor(step, player, answer), item -> item == SPADE ? "S" : "N", Condition::toString));
	}

	/** Of an emote, with each item by its number. */
	private void assertStep(String tick, String expected, Step step, PlayerState player)
	{
		assertEquals(tick, expected, GuideInWords.of(guide.shownFor(step, player, ONLY_THE_WALK), String::valueOf, Condition::toString));
	}

	private static Step baked(int clue)
	{
		return baked(String.valueOf(clue));
	}

	private static Step baked(String key)
	{
		return new BakedFile(RuneLiteAPI.GSON).load("steps", Step.class).stream()
			.filter(step -> step.getKey().equals(key)).findFirst().orElseThrow();
	}

	/** At the step's place, with its quest done and every slot empty but for what is worn. */
	private static PlayerState started(Step step, Map<Integer, Integer> carried, Map<Integer, Integer> worn)
	{
		return closed(step.getTile(), carried).toBuilder().worn(worn).wornBySlot(Map.of()).startedQuests(Set.of(Quest.LEGENDS_QUEST.getId())).build();
	}

	private static PlayerState closed(WorldPoint tile, Map<Integer, Integer> carried)
	{
		return MadeUpAccount.named("new").playerStateAt(tile).toBuilder().carried(carried).worn(Map.of()).seenNow(Set.of()).build();
	}

	private static PlayerState open(Map<Integer, Integer> carried)
	{
		return closed(BY_THE_BANK, carried).toBuilder().seenNow(Set.of(PlayerReader.BANK_OPEN)).build();
	}

	private static Route.Withdrawal withdrawal(int item)
	{
		return new Route.Withdrawal(item, 1, Remembered.Storage.BANK);
	}

	private static Routes.Answer route(Route.BankStop stop, Course.Stretch... stretches)
	{
		return new Routes.Answer(new Route(List.of(stretches), Map.of(), stop, List.of()), null, List.of(), null, null);
	}
}
