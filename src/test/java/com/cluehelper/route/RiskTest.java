package com.cluehelper.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.TheJudge;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;

/** What a death to another player costs and what is banked against it, on made-up prices, one rule a case. */
public class RiskTest
{
	private static final int WHIP = ItemID.ABYSSAL_WHIP;
	private static final int BOW = ItemID.TWISTED_BOW;
	private static final int BODY = ItemID.BANDOS_CHESTPLATE;
	private static final int BOOTS = ItemID.DRAGON_BOOTS;
	private static final int SCIMITAR = ItemID.DRAGON_SCIMITAR;
	private static final int FIRE_CAPE = ItemID.TZHAAR_CAPE_FIRE;
	private static final int LAW = ItemID.LAWRUNE;
	private static final int DEATH = ItemID.DEATHRUNE;
	private static final int POUCH = ItemID.BH_RUNE_POUCH;
	private static final Map<Integer, DeathCosts.Price> PRICES = Map.of(
		BOW, sold(3_000_000),
		BODY, sold(2_000_000),
		WHIP, sold(1_000_000),
		BOOTS, sold(300_000),
		SCIMITAR, sold(200_000),
		LAW, sold(100),
		DEATH, sold(200),
		// Kept for the little it alchs for, and dear to repair.
		FIRE_CAPE, new DeathCosts.Price(36_000, 150_000, false),
		POUCH, new DeathCosts.Price(1, 60_000, true));
	private static final Map<Integer, Integer> THREE_BEST = Map.of(BOW, 1, BODY, 1, WHIP, 1);
	private static final int NO_SKULL = 3;
	private static final int NO_SKULL_AND_PROTECT_ITEM = 4;
	private static final int SKULL = 0;
	private static final int SKULL_AND_PROTECT_ITEM = 1;
	private static final int MADE_UP_INVENTORIES = 62_133;

	@Test
	public void aDeathCostsWhatIsNotAmongTheMostValuablePiecesItLeaves()
	{
		Map<Integer, Integer> five = with(THREE_BEST, BOOTS, 1, SCIMITAR, 1);

		assertEquals(500_000, risk(five, NO_SKULL).cost());
		assertEquals("one piece more is left", 200_000, risk(five, NO_SKULL_AND_PROTECT_ITEM).cost());
		assertEquals(6_500_000, risk(five, SKULL).cost());
		assertEquals(3_500_000, risk(five, SKULL_AND_PROTECT_ITEM).cost());
		assertEquals("two pieces of a stack are left, the rest is lost", 98 * 200, risk(Map.of(BOW, 1, DEATH, 100), NO_SKULL).cost());
		assertEquals("what breaks costs its repair, and is left the player only for what it alchs for", 150_000,
			risk(with(THREE_BEST, FIRE_CAPE, 1), NO_SKULL).cost());
		assertEquals("a pouch is lost even where nothing else is held", 60_000, risk(Map.of(POUCH, 1), NO_SKULL).cost());
	}

	@Test
	public void whatBringsTheCostDownMostIsBankedFirstUntilTheRestIsUnderTheLimit()
	{
		Map<Integer, Integer> five = with(THREE_BEST, BOOTS, 1, SCIMITAR, 1);

		assertEquals("at the limit nothing is banked", Map.of(), banked(risk(five, NO_SKULL, 500_000)));
		assertEquals("the best three stay with the player", Map.of(BOOTS, 1), banked(risk(five, NO_SKULL, 499_999)));
		assertEquals(Map.of(BOOTS, 1, SCIMITAR, 1), banked(risk(five, NO_SKULL, 100_000)));
		assertEquals("with a skull the best is lost too", Map.of(BOW, 1, BODY, 1, WHIP, 1), banked(risk(five, SKULL, 500_000)));
		assertEquals("a whole stack that costs more than a dearer piece", Map.of(DEATH, 5_000),
			banked(risk(with(THREE_BEST, BOOTS, 1, DEATH, 5_000), NO_SKULL, 400_000)));
	}

	@Test
	public void whatTheStepOrTheRouteAsksIsNeverBankedHoweverMuchItCosts()
	{
		Condition theBoots = has(BOOTS, 1);
		Map<Integer, Integer> held = with(THREE_BEST, BOOTS, 1, SCIMITAR, 1, LAW, 50);
		Transport spell = asking(has(LAW, 2));

		assertEquals("a needed item that costs too much is left by a death once a piece that was left before it is banked", Map.of(WHIP, 1),
			banked(risk(held, NO_SKULL, 250_000, theBoots)));
		assertEquals("over the limit by itself, so all else that costs goes", Map.of(BOW, 1, BODY, 1, WHIP, 1, SCIMITAR, 1, LAW, 50),
			banked(risk(held, SKULL, 250_000, theBoots)));
		assertEquals("of a stack what the route asks stays", Map.of(BOOTS, 1, SCIMITAR, 1, LAW, 48),
			banked(risk(held, NO_SKULL, 200, null), List.of(spell)));
		assertEquals("an item to wear", Map.of(WHIP, 1),
			banked(risk(held, NO_SKULL, 250_000, Condition.builder().wears(new Condition.Wears(List.of(BOOTS), null, 1)).build())));
	}

	@Test
	public void whatIsWornGoesOnlyWhereNothingInTheInventoryHelps()
	{
		PlayerState player = MadeUpAccount.all().get(0).playerState().toBuilder()
			.carried(Map.of(BOW, 1, BODY, 1, BOOTS, 1)).worn(Map.of(WHIP, 1, SCIMITAR, 1)).pouchRunes(Map.of()).build();

		assertEquals("a carried piece goes, so that a death leaves the dearer worn one", Map.of(BODY, 1, BOOTS, 1),
			banked(Risk.of(player, PRICES, null, 2, 250_000)));
		assertEquals("then what is worn, and the scimitar stays", Map.of(BOW, 1, BODY, 1, BOOTS, 1, WHIP, 1), banked(Risk.of(player, PRICES, null, SKULL, 250_000)));
		assertEquals("the boots cost less than the limit once the whip is off", Map.of(BOW, 1, BODY, 1, WHIP, 1),
			banked(Risk.of(player, PRICES, null, SKULL, 550_000)));
	}

	@Test
	public void whatIsTakenOutAtTheStopIsCountedAndNotPutBack()
	{
		List<Route.Withdrawal> theBootsForIt = List.of(new Route.Withdrawal(BOOTS, 1, Remembered.Storage.BANK));
		Risk risk = risk(with(THREE_BEST, SCIMITAR, 1), NO_SKULL, 400_000);

		assertEquals(Map.of(), banked(risk));
		assertEquals("the boots bring the cost over the limit, and without the whip a death leaves them", Map.of(WHIP, 1), banked(risk, List.of(asking(has(BOOTS, 1))), theBootsForIt));
	}

	@Test
	public void aRunePouchGoesWithItsRunesUnlessTheRouteAsksOneOnlyThePouchHasEnoughOf()
	{
		PlayerState player = MadeUpAccount.all().get(0).playerState().toBuilder()
			.carried(with(THREE_BEST, POUCH, 1, LAW, 101)).worn(Map.of()).pouchRunes(Map.of(LAW, 100)).build();
		Risk risk = Risk.of(player, PRICES, null, NO_SKULL, 200);

		assertEquals("the pouch's own runes are in its price", 60_000 + 100, risk.cost());
		assertEquals("one law rune lies outside the pouch, and the spell asks two; the best three are not banked to save a rune", Map.of(),
			banked(risk, List.of(asking(has(LAW, 2)))));
		assertEquals(Map.of(POUCH, 1), banked(risk, List.of()));
	}

	@Test
	public void aWornBladeGoesWhereTheRouteAsksACarriedOne()
	{
		PlayerState player = MadeUpAccount.all().get(0).playerState().toBuilder()
			.carried(Map.of(BOW, 1, BODY, 1, BOOTS, 1)).worn(Map.of(WHIP, 1)).pouchRunes(Map.of()).build();
		Risk risk = Risk.of(player, PRICES, null, SKULL, 400_000);
		Transport web = asking(has(WHIP, 1));
		Transport bladeInHand = asking(Condition.builder().has(new Condition.Has(List.of(WHIP), null, 1, true, false)).build());

		assertEquals(Map.of(BOW, 1, BODY, 1, BOOTS, 1), banked(risk, List.of(bladeInHand)));
		assertEquals(Map.of(BOW, 1, BODY, 1, WHIP, 1), banked(risk, List.of(web)));
	}

	@Test
	public void ofTheItemsThatDoForANeedOnlyTheCheapestStaysAndIsTakenOutWhereTheBankHasIt()
	{
		Transport web = asking(Condition.builder().has(new Condition.Has(List.of(WHIP, SCIMITAR), "blade", 1, true, false)).build());
		Transport theBladeIsSpent = new Transport("a teleport", null, null, null, null, null, web.getNeeds(), null, 0, 0, 1, null,
			new Transport.Charge(Map.of(WHIP, 1), null, null, null), 0, null, null);
		Remembered.Seen aScimitarStored = new Remembered.Seen(Map.of(SCIMITAR, 1), 0);
		List<Route.Withdrawal> theWhipForIt = List.of(new Route.Withdrawal(WHIP, 1, Remembered.Storage.BANK));

		assertEquals("both carried", Map.of(WHIP, -1), risk(Map.of(WHIP, 1, SCIMITAR, 1), SKULL, 400_000).toMove(List.of(web), List.of(), List.of()));
		assertEquals("the cheaper in the bank", Map.of(WHIP, -1, SCIMITAR, 1),
			risk(Map.of(WHIP, 1), SKULL, 400_000).toMove(List.of(web), List.of(), List.of(aScimitarStored)));
		assertEquals("neither carried", Map.of(SCIMITAR, 1), risk(Map.of(), SKULL, 400_000).toMove(List.of(web), theWhipForIt, List.of(aScimitarStored)));
		assertEquals("no cheaper one anywhere", Map.of(), risk(Map.of(WHIP, 1), SKULL, 400_000).toMove(List.of(web), List.of(), List.of()));
		assertEquals("under the limit", Map.of(), risk(Map.of(WHIP, 1), SKULL, 1_000_000).toMove(List.of(web), List.of(), List.of(aScimitarStored)));
		assertEquals("what the row spends", Map.of(),
			risk(Map.of(WHIP, 1, SCIMITAR, 1), SKULL, 400_000).toMove(List.of(theBladeIsSpent), List.of(), List.of()));
	}

	/**
	 * Plain inventories only: with worn pieces or items the step asks, v2 picks others than the judge on purpose. Skipped
	 * on a PC without the judge.
	 */
	@Test
	public void banksWhatTheJudgeBanksOfMadeUpInventories()
	{
		Optional<TheJudge> judge = TheJudge.onThisPc();
		assumeTrue(judge.isPresent());
		PlayerState emptyHanded = MadeUpAccount.all().get(0).playerState().toBuilder().worn(Map.of()).pouchRunes(Map.of()).build();
		Random random = new Random(7);
		int inventoriesWithSomethingToBank = 0;

		for (int inventory = 0; inventory < MADE_UP_INVENTORIES; inventory++)
		{
			Map<Integer, Integer> held = new HashMap<>();
			Map<Integer, DeathCosts.Price> prices = new HashMap<>();
			int kinds = 1 + random.nextInt(12);
			for (int item = 1; item <= kinds; item++)
			{
				boolean isAStack = random.nextInt(4) == 0;
				// No two prices are the same: which of two equal ones goes first is not what is compared.
				long price = (long) Math.pow(10, 2 + random.nextDouble() * (isAStack ? 1 : 5)) * 20 + item;
				held.put(item, isAStack ? 2 + random.nextInt(3000) : 1);
				prices.put(item, new DeathCosts.Price(price, random.nextInt(5) == 0 ? price / 3 : price, random.nextInt(15) == 0));
			}
			int kept = random.nextInt(NO_SKULL_AND_PROTECT_ITEM + 1);
			long limit = List.of(50_000L, 400_000L, 2_000_000L).get(random.nextInt(3));

			Set<Integer> ofV2 = Risk.of(emptyHanded.toBuilder().carried(held).build(), prices, null, kept, limit).toMove(List.of(), List.of(), List.of()).keySet();

			Set<Integer> ofTheJudge = judge.get().banked(held, mapped(prices, DeathCosts.Price::getKeptBy), mapped(prices, DeathCosts.Price::getLost),
				prices.keySet().stream().filter(item -> prices.get(item).isTakesNoPlace()).collect(Collectors.toSet()), kept, limit);
			assertEquals("held " + held + ", " + prices + ", kept " + kept + ", limit " + limit, ofTheJudge, ofV2);
			inventoriesWithSomethingToBank += ofV2.isEmpty() ? 0 : 1;
		}
		assertTrue("most inventories have something to bank", inventoriesWithSomethingToBank > MADE_UP_INVENTORIES / 2);
	}

	private static Map<Integer, Long> mapped(Map<Integer, DeathCosts.Price> prices, Function<DeathCosts.Price, Long> what)
	{
		return prices.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, price -> what.apply(price.getValue())));
	}

	private static DeathCosts.Price sold(long price)
	{
		return new DeathCosts.Price(price, price, false);
	}

	private static Risk risk(Map<Integer, Integer> held, int kept)
	{
		return risk(held, kept, 0);
	}

	private static Risk risk(Map<Integer, Integer> held, int kept, long limit)
	{
		return risk(held, kept, limit, null);
	}

	private static Risk risk(Map<Integer, Integer> held, int kept, long limit, Condition stepNeeds)
	{
		PlayerState player = MadeUpAccount.all().get(0).playerState().toBuilder().carried(held).worn(Map.of()).pouchRunes(Map.of()).build();
		return Risk.of(player, PRICES, stepNeeds, kept, limit);
	}

	private static Map<Integer, Integer> banked(Risk risk)
	{
		return banked(risk, List.of());
	}

	private static Map<Integer, Integer> banked(Risk risk, List<Transport> rows)
	{
		return banked(risk, rows, List.of());
	}

	private static Map<Integer, Integer> banked(Risk risk, List<Transport> rows, List<Route.Withdrawal> withdrawals)
	{
		Map<Integer, Integer> banked = new HashMap<>();
		risk.toMove(rows, withdrawals, List.of()).forEach((item, amount) -> banked.put(item, -amount));
		banked.values().removeIf(amount -> amount < 0);
		return banked;
	}

	private static Condition has(int item, int count)
	{
		return Condition.builder().has(new Condition.Has(List.of(item), null, count, false, false)).build();
	}

	private static Transport asking(Condition needs)
	{
		return new Transport("a teleport", null, null, null, null, null, needs, null, 0, 0, 1, null, null, 0, null, null);
	}

	private static Map<Integer, Integer> with(Map<Integer, Integer> held, Integer... itemsAndAmounts)
	{
		Map<Integer, Integer> more = Stream.iterate(0, index -> index + 2).limit(itemsAndAmounts.length / 2)
			.collect(Collectors.toMap(index -> itemsAndAmounts[index], index -> itemsAndAmounts[index + 1]));
		more.putAll(held);
		return more;
	}
}
