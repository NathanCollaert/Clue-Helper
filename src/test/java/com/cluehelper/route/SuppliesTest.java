package com.cluehelper.route;

import static org.junit.Assert.assertEquals;

import com.cluehelper.ClueHelperConfig.SaveConsumables;
import com.cluehelper.MadeUpAccount;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Condition;
import com.cluehelper.model.SpellbookChange;
import com.cluehelper.model.SubStep;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.travel.Course;
import com.cluehelper.travel.FloodWithRowsTest;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import org.junit.Test;

public class SuppliesTest
{
	private static final int FEE_OF_JEWELLERY = 3;
	private static final int PRICE_OF_THE_LAST_CAPE_CHANGE = 250;
	private static final SubStep A_CHANGE = new SubStep("A change", null, null, null);
	private static final Transport.Charge OF_A_GLORY = new Transport.Charge(
		Map.of(ItemID.AMULET_OF_GLORY_1, 1, ItemID.AMULET_OF_GLORY_4, 4), null, null, null);
	private static final Transport GLORY_TO_EDGEVILLE = teleport("Amulet of glory: Edgeville", null, OF_A_GLORY);
	private static final Transport GLORY_TO_DRAYNOR = teleport("Amulet of glory: Draynor", null, OF_A_GLORY);
	private static final Transport CHRONICLE = teleport("Chronicle", null, new Transport.Charge(null, "chronicle charges", null, null));
	private static final Transport A_SPELL = teleport("A spell", List.of(
		new Condition.Has(List.of(ItemID.LAWRUNE), null, 1, false, false),
		new Condition.Has(List.of(ItemID.AIRRUNE, ItemID.DUSTRUNE), "air rune", 3, false, false)), null);

	@Test
	public void aChargeInAnItemsNameIsCountedAlongTheRouteSoOneChargeIsNotSpentTwice()
	{
		Route twoGloryTeleports = routeOf(GLORY_TO_EDGEVILLE, GLORY_TO_DRAYNOR);

		assertEquals(Optional.of(new Supplies.Unpaid(GLORY_TO_DRAYNOR, false)), carrying(Map.of(ItemID.AMULET_OF_GLORY_1, 1)).firstUnpaid(twoGloryTeleports));
		assertEquals(Optional.empty(), carrying(Map.of(ItemID.AMULET_OF_GLORY_1, 2)).firstUnpaid(twoGloryTeleports));
		assertEquals(Optional.empty(), carrying(Map.of(ItemID.AMULET_OF_GLORY_4, 1)).firstUnpaid(twoGloryTeleports));
	}

	@Test
	public void runesAreCountedOverTheirGroupAndAreNotTakenWhereTheSpellWasOpenWithoutThem()
	{
		Route twoCasts = routeOf(A_SPELL, A_SPELL);

		assertEquals("three air and three dust are two casts", Optional.empty(),
			carrying(Map.of(ItemID.LAWRUNE, 2, ItemID.AIRRUNE, 3, ItemID.DUSTRUNE, 3)).firstUnpaid(twoCasts));
		assertEquals(Optional.of(new Supplies.Unpaid(A_SPELL, false)), carrying(Map.of(ItemID.LAWRUNE, 2, ItemID.AIRRUNE, 5)).firstUnpaid(twoCasts));
		assertEquals("with no air rune at all a worn staff gave the air", Optional.empty(),
			carrying(Map.of(ItemID.LAWRUNE, 2)).firstUnpaid(twoCasts));
	}

	@Test
	public void scarcityAddsMoreToTheFeeTheFewerUsesAreLeftAndNothingForACountNobodyKnows()
	{
		assertEquals(0, carrying(Map.of(ItemID.AMULET_OF_GLORY_1, 1)).feeOf(GLORY_TO_EDGEVILLE, SaveConsumables.OFF));
		assertEquals(FEE_OF_JEWELLERY, carrying(Map.of(ItemID.AMULET_OF_GLORY_1, 1)).feeOf(GLORY_TO_EDGEVILLE, SaveConsumables.FLAT_FEE));
		assertEquals("the last charge", FEE_OF_JEWELLERY + 60, carrying(Map.of(ItemID.AMULET_OF_GLORY_1, 1)).feeOf(GLORY_TO_EDGEVILLE, SaveConsumables.SCARCITY));
		assertEquals("eight charges in two amulets", FEE_OF_JEWELLERY + 7, carrying(Map.of(ItemID.AMULET_OF_GLORY_4, 2)).feeOf(GLORY_TO_EDGEVILLE, SaveConsumables.SCARCITY));
		assertEquals("no plugin counts the Chronicle for this player", FEE_OF_JEWELLERY, carrying(Map.of()).feeOf(CHRONICLE, SaveConsumables.SCARCITY));
		assertEquals(5, remembering("chronicle charges", 5).usesLeft(CHRONICLE));
	}

	@Test
	public void theListTakesWhatEachRowAfterTheStopLacksAndThenWhatItSpendsBeyondWhatIsLeftTheBankFirst()
	{
		Supplies supplies = withStorages(Map.of(ItemID.LAWRUNE, 1, ItemID.AMULET_OF_GLORY_1, 1),
			Map.of(ItemID.LAWRUNE, 10, ItemID.AIRRUNE, 2, ItemID.AMULET_OF_GLORY_4, 1), Map.of(ItemID.AIRRUNE, 5));
		Routes.AfterTheBank theSpellOpensAfterIt = afterTheBank(Map.of(A_SPELL, Map.of(
			ItemID.LAWRUNE, A_SPELL.getUsesUp().get(0),
			ItemID.AIRRUNE, A_SPELL.getUsesUp().get(1))));

		assertEquals("the carried law rune pays the spell; the glory's one charge went before the stop, so a glory is taken for the second", List.of(
				new Route.Withdrawal(ItemID.AIRRUNE, 2, Remembered.Storage.BANK),
				new Route.Withdrawal(ItemID.AIRRUNE, 1, Remembered.Storage.GROUP_STORAGE),
				new Route.Withdrawal(ItemID.AMULET_OF_GLORY_4, 1, Remembered.Storage.BANK)),
			supplies.toWithdraw(stoppingAfter(1, GLORY_TO_EDGEVILLE, A_SPELL, GLORY_TO_DRAYNOR), theSpellOpensAfterIt));
	}

	@Test
	public void aWornItemIsNoneTheLessTakenOutForANeedThatCountsOnlyWhatIsCarried()
	{
		Map<Remembered.Storage, Remembered.Seen> storages = Map.of(Remembered.Storage.BANK, new Remembered.Seen(Map.of(ItemID.KNIFE, 1), 0));
		PlayerState wearingAWhip = MadeUpAccount.all().get(0).playerState().toBuilder().carried(Map.of()).worn(Map.of(ItemID.ABYSSAL_WHIP, 1)).build();
		Condition.Has aBlade = new Condition.Has(List.of(ItemID.ABYSSAL_WHIP, ItemID.KNIFE), "a blade", 1, false, false);

		assertEquals(List.of(new Route.Withdrawal(ItemID.KNIFE, 1, Remembered.Storage.BANK)),
			new Supplies(wearingAWhip, wearingAWhip.carryingAll(storages.values()), storages, Map.of())
				.toWithdraw(stoppingAfter(0, CHRONICLE), afterTheBank(Map.of(CHRONICLE, Map.of(ItemID.KNIFE, aBlade)))));
	}

	@Test
	public void aRuneThatIsOnlyInABankedPouchIsTakenOutAsThePouch()
	{
		PlayerState player = MadeUpAccount.all().get(0).playerState().toBuilder()
			.carried(Map.of()).worn(Map.of()).pouchRunes(Map.of(ItemID.LAWRUNE, 5, ItemID.AIRRUNE, 10))
			.build();
		Map<Remembered.Storage, Remembered.Seen> storages = Map.of(Remembered.Storage.BANK, new Remembered.Seen(Map.of(ItemID.BH_RUNE_POUCH, 1), 0));
		PlayerState afterTakingAll = player.carryingAll(storages.values());
		Condition theSpellsNeeds = Condition.builder().all(A_SPELL.getUsesUp().stream()
			.map(has -> Condition.builder().has(has).build())
			.collect(Collectors.toList())).build();

		Map<Integer, Condition.Has> toTake = new Evaluator().toTake(theSpellsNeeds, player, afterTakingAll, storages.values());

		assertEquals(Set.of(ItemID.BH_RUNE_POUCH), toTake.keySet());
		assertEquals(List.of(new Route.Withdrawal(ItemID.BH_RUNE_POUCH, 1, Remembered.Storage.BANK)),
			new Supplies(player, afterTakingAll, storages, Map.of()).toWithdraw(stoppingAfter(0, A_SPELL), afterTheBank(Map.of(A_SPELL, toTake))));
	}

	@Test
	public void aSpellAfterASpellbookChangePaysBothPartsSoTheListTakesTheSecondLawRuneAndACapesChangesAreCounted()
	{
		Condition.Has aLawRune = new Condition.Has(List.of(ItemID.LAWRUNE), null, 1, false, false);
		Condition aLawRuneCarried = Condition.builder().has(aLawRune).build();
		Transport spell = new Transport("Spell", null, null, null, FloodWithRowsTest.tile(100), null, aLawRuneCarried, Transport.Spellbook.STANDARD,
			0, 0, 1, List.of(aLawRune), null, FEE_OF_JEWELLERY, null, null);
		Transport swapThenSpell = new SpellbookChange("Swap", A_CHANGE, Transport.Spellbook.STANDARD, null, aLawRuneCarried, 0, 4, List.of(aLawRune), null, 0, true)
			.before(spell);
		Condition.Var fewerThanFiveChanges = new Condition.Var(false, VarbitID.SB_SWAP_CHECK, Condition.Var.Test.BELOW, 5);
		Transport capeThenSpell = new SpellbookChange("Cape", A_CHANGE, Transport.Spellbook.STANDARD, null, Condition.builder().var(fewerThanFiveChanges).build(),
			0, 3, null, new Transport.Charge(null, null, fewerThanFiveChanges, PRICE_OF_THE_LAST_CAPE_CHANGE), 0, false).before(spell);
		PlayerState offTheClientThread = MadeUpAccount.all().get(0).playerState().toBuilder()
			.carried(Map.of(ItemID.LAWRUNE, 2))
			.varbits(id ->
			{
				throw new AssertionError("a search pays off the client thread, where a varbit cannot be read");
			})
			.build();
		Supplies withFourChangesUsed = new Supplies(offTheClientThread, null, Map.of(), Map.of(fewerThanFiveChanges, 4));
		Supplies withNoChangeUsed = new Supplies(offTheClientThread, null, Map.of(), Map.of(fewerThanFiveChanges, 0));

		assertEquals("each part holds with one law rune, the two do not", Optional.of(new Supplies.Unpaid(swapThenSpell, false)),
			carrying(Map.of(ItemID.LAWRUNE, 1)).firstUnpaid(routeOf(swapThenSpell)));
		assertEquals(Optional.empty(), carrying(Map.of(ItemID.LAWRUNE, 2)).firstUnpaid(routeOf(swapThenSpell)));
		assertEquals(List.of(new Route.Withdrawal(ItemID.LAWRUNE, 1, Remembered.Storage.BANK)),
			withStorages(Map.of(ItemID.LAWRUNE, 1), Map.of(ItemID.LAWRUNE, 10), Map.of())
				.toWithdraw(stoppingAfter(0, swapThenSpell), afterTheBank(Map.of())));
		assertEquals("five changes a day less the four the varbit counts", 1, withFourChangesUsed.usesLeft(capeThenSpell));
		assertEquals(Optional.of(new Supplies.Unpaid(capeThenSpell, false)), withFourChangesUsed.firstUnpaid(routeOf(capeThenSpell, capeThenSpell)));
		assertEquals("a cape's change has its price with nothing saved", PRICE_OF_THE_LAST_CAPE_CHANGE / 5,
			withNoChangeUsed.feeOf(capeThenSpell, SaveConsumables.OFF));
		assertEquals("the last of the five costs the whole price", PRICE_OF_THE_LAST_CAPE_CHANGE,
			withFourChangesUsed.feeOf(capeThenSpell, SaveConsumables.OFF));
		assertEquals("the spell's fee comes on top", PRICE_OF_THE_LAST_CAPE_CHANGE / 5 + FEE_OF_JEWELLERY,
			withNoChangeUsed.feeOf(capeThenSpell, SaveConsumables.FLAT_FEE));
		assertEquals("the Swap has no price", 0, withNoChangeUsed.feeOf(swapThenSpell, SaveConsumables.OFF));
	}

	private static Supplies withStorages(Map<Integer, Integer> carried, Map<Integer, Integer> banked, Map<Integer, Integer> inTheGroupStorage)
	{
		PlayerState player = MadeUpAccount.all().get(0).playerState().toBuilder().carried(carried).worn(Map.of()).build();
		Map<Remembered.Storage, Remembered.Seen> storages = new EnumMap<>(Remembered.Storage.class);
		storages.put(Remembered.Storage.BANK, new Remembered.Seen(banked, 0));
		storages.put(Remembered.Storage.GROUP_STORAGE, new Remembered.Seen(inTheGroupStorage, 0));
		return new Supplies(player, player.carryingAll(storages.values()), storages, Map.of());
	}

	private static Routes.AfterTheBank afterTheBank(Map<Transport, Map<Integer, Condition.Has>> toTake)
	{
		return new Routes.AfterTheBank(null, List.of(), toTake, Map.of());
	}

	private static Supplies carrying(Map<Integer, Integer> items)
	{
		return new Supplies(MadeUpAccount.all().get(0).playerState().toBuilder().carried(items).worn(Map.of()).build(), null, Map.of(), Map.of());
	}

	private static Supplies remembering(String name, int count)
	{
		return new Supplies(MadeUpAccount.all().get(0).playerState().toBuilder()
			.remembered(Map.of(name, new Remembered.Value(count, Remembered.Life.UNTIL_NEXT_CHECKED, 0)))
			.build(), null, Map.of(), Map.of());
	}

	private static Route stoppingAfter(int movesBeforeTheStop, Transport... moves)
	{
		return routeOf(moves).withStop(new Route.BankStop(movesBeforeTheStop, null, null, List.of(), Map.of()));
	}

	private static Route routeOf(Transport... moves)
	{
		return new Route(List.of(moves).stream()
			.map(move -> new Course.Stretch(List.of(), 0, move, List.of()))
			.collect(Collectors.toList()), Map.of(), null, List.of());
	}

	private static Transport teleport(String name, List<Condition.Has> usesUp, Transport.Charge charge)
	{
		return new Transport(name, null, null, null, FloodWithRowsTest.tile(100), null, null, null, 0, 0, 1, usesUp, charge, FEE_OF_JEWELLERY, null, null);
	}
}
