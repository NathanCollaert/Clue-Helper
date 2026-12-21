package com.cluehelper.route;

import com.cluehelper.ClueHelperConfig.SaveConsumables;
import com.cluehelper.model.Transport;
import com.cluehelper.player.*;
import java.util.*;
import java.util.stream.*;
import lombok.Value;

/**
 * What the player has to spend, as it was at one tick's read, and what the rows of a route take from it. Before a bank
 * stop the player pays as they stand; after it what is left of that and what the bank holds pays.
 */
@Value
public class Supplies
{
	/** The uses of what nobody counts: more than any route takes. */
	public static final int PLENTY = 1_000_000;
	/** What the last use left adds to a row's fee, in half ticks; the more uses are left, the less by as much. */
	private static final int HALF_TICKS_FOR_THE_LAST_USE = 60;

	PlayerState player;

	/** The player with everything owned carried. Null for an account with no bank. */
	PlayerState afterTheBank;

	/** The first row of a route, in the order taken, that what is left by then cannot pay. Empty where every row is paid. */
	public Optional<Unpaid> firstUnpaid(Route route)
	{
		Map<Object, Integer> usesTaken = new HashMap<>();
		List<Transport> rows = route.rows();
		int rowsBeforeTheStop = rows.size() - route.rowsAfterTheStop().size();
		for (int place = 0; place < rows.size(); place++)
		{
			boolean afterTheStop = place >= rowsBeforeTheStop;
			if (!pays(rows.get(place), afterTheStop ? afterTheBank : player, usesTaken))
			{
				return Optional.of(new Unpaid(rows.get(place), afterTheStop));
			}
		}
		return Optional.empty();
	}

	/** These supplies for the rows after a bank stop: what a row costs there goes by what the bank holds too. */
	public Supplies afterTheStop()
	{
		return new Supplies(afterTheBank, afterTheBank);
	}

	/** How often the player can still use a row, by the scarcest thing it spends. */
	public int usesLeft(Transport row)
	{
		return spentBy(row).mapToInt(this::usesLeft).min().orElse(PLENTY);
	}

	/** What a row adds to the rank of a route that takes it. A row with no fee of its own, such as a fare, adds nothing. */
	public int feeOf(Transport row, SaveConsumables saving)
	{
		if (saving == SaveConsumables.OFF || row.getFee() == 0)
		{
			return 0;
		}
		int forScarcity = saving == SaveConsumables.FLAT_FEE ? 0
			: spentBy(row).mapToInt(spent -> HALF_TICKS_FOR_THE_LAST_USE / usesLeft(spent)).sum();
		return row.getFee() + forScarcity;
	}

	/** Takes what a row spends from what its payer has left after what the rows before it took, as far as it can be paid. */
	private static boolean pays(Transport row, PlayerState payer, Map<Object, Integer> usesTaken)
	{
		boolean paid = true;
		for (Spent spent : spentBy(row).collect(Collectors.toList()))
		{
			int stillToTake = isMetAnotherWay(spent, payer) ? 0 : spent.getUses();
			for (Map.Entry<?, Integer> source : spent.getUsesBySource().entrySet())
			{
				int left = usesAtTheStart(source, payer) - usesTaken.getOrDefault(source.getKey(), 0);
				int taken = Math.min(left, stillToTake);
				usesTaken.merge(source.getKey(), taken, Integer::sum);
				stillToTake -= taken;
			}
			paid &= stillToTake == 0;
		}
		return paid;
	}

	private int usesLeft(Spent spent)
	{
		return isMetAnotherWay(spent, player) ? PLENTY : usesAtTheStart(spent, player) / spent.getUses();
	}

	/**
	 * A row was judged open by itself. Where its payer has too little of something it spends, its needs held another
	 * way, such as a worn staff for a spell's runes, and nothing is taken.
	 */
	private static boolean isMetAnotherWay(Spent spent, PlayerState payer)
	{
		return usesAtTheStart(spent, payer) < spent.getUses();
	}

	private static int usesAtTheStart(Spent spent, PlayerState payer)
	{
		return spent.getUsesBySource().entrySet().stream().mapToInt(source -> usesAtTheStart(source, payer)).sum();
	}

	private static int usesAtTheStart(Map.Entry<?, Integer> source, PlayerState payer)
	{
		if (source.getKey() instanceof String)
		{
			Remembered.Value counted = payer.getRemembered().get(source.getKey());
			return counted == null ? PLENTY : counted.getValue();
		}
		int held = payer.getCarried().getOrDefault(source.getKey(), 0) + payer.getWorn().getOrDefault(source.getKey(), 0);
		return held * source.getValue();
	}

	/** A row of a route that cannot be paid, and which of the two payers could not. */
	@Value
	public static class Unpaid
	{
		Transport row;
		boolean afterTheStop;
	}

	private static Stream<Spent> spentBy(Transport row)
	{
		Stream<Spent> items = row.getUsesUp() == null ? Stream.empty() : row.getUsesUp().stream()
			.map(has -> new Spent(has.getItems().stream().collect(Collectors.toMap(item -> item, item -> 1, (one, same) -> one, LinkedHashMap::new)), has.getCount()));
		Transport.Charge charge = row.getCharge();
		Map<?, Integer> usesOfTheCharge = charge == null ? null
			: charge.getUsesByItem() != null ? charge.getUsesByItem()
			: charge.getCountedAs() != null ? Map.of(charge.getCountedAs(), 1) : null;
		return usesOfTheCharge == null ? items : Stream.concat(items, Stream.of(new Spent(usesOfTheCharge, 1)));
	}

	/** One thing a row spends: an amount of items, or a use of a charge. */
	@Value
	private static class Spent
	{
		/** An item, or the name a charge's count is remembered by, with the uses one of it holds. */
		Map<?, Integer> usesBySource;
		int uses;
	}
}
