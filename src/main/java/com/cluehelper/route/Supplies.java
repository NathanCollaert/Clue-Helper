package com.cluehelper.route;

import com.cluehelper.ClueHelperConfig.SaveConsumables;
import com.cluehelper.model.Transport;
import com.cluehelper.player.*;
import java.util.*;
import java.util.stream.*;
import lombok.Value;

/** What the player has to spend, as it was at one tick's read, and what the rows of a route take from it. */
@Value
public class Supplies
{
	/** The uses of what nobody counts: more than any route takes. */
	public static final int PLENTY = 1_000_000;
	/** What the last use left adds to a row's fee, in half ticks; the more uses are left, the less by as much. */
	private static final int HALF_TICKS_FOR_THE_LAST_USE = 60;

	PlayerState player;

	/** The first row of a route, in the order taken, that what is left by then cannot pay. Empty where every row is paid. */
	public Optional<Transport> firstUnpaid(Route route)
	{
		Map<Object, Integer> usesLeft = new HashMap<>();
		return route.rows().stream().filter(row -> !pays(row, usesLeft)).findFirst();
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

	/** Takes what a row spends from what is left, as far as it can be paid. */
	private boolean pays(Transport row, Map<Object, Integer> usesLeft)
	{
		boolean paid = true;
		for (Spent spent : spentBy(row).collect(Collectors.toList()))
		{
			int stillToTake = isMetAnotherWay(spent) ? 0 : spent.getUses();
			for (Map.Entry<?, Integer> source : spent.getUsesBySource().entrySet())
			{
				int left = usesLeft.computeIfAbsent(source.getKey(), key -> usesAtTheStart(source));
				int taken = Math.min(left, stillToTake);
				usesLeft.put(source.getKey(), left - taken);
				stillToTake -= taken;
			}
			paid &= stillToTake == 0;
		}
		return paid;
	}

	private int usesLeft(Spent spent)
	{
		return isMetAnotherWay(spent) ? PLENTY : usesAtTheStart(spent) / spent.getUses();
	}

	/**
	 * A row was judged open by itself. Where the player has too little of something it spends, its needs held another
	 * way, such as a worn staff for a spell's runes, and nothing is taken.
	 */
	private boolean isMetAnotherWay(Spent spent)
	{
		return usesAtTheStart(spent) < spent.getUses();
	}

	private int usesAtTheStart(Spent spent)
	{
		return spent.getUsesBySource().entrySet().stream().mapToInt(this::usesAtTheStart).sum();
	}

	private int usesAtTheStart(Map.Entry<?, Integer> source)
	{
		if (source.getKey() instanceof String)
		{
			Remembered.Value counted = player.getRemembered().get(source.getKey());
			return counted == null ? PLENTY : counted.getValue();
		}
		int held = player.getCarried().getOrDefault(source.getKey(), 0) + player.getWorn().getOrDefault(source.getKey(), 0);
		return held * source.getValue();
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
