package com.cluehelper.route;

import com.cluehelper.model.*;
import com.cluehelper.player.*;
import com.cluehelper.travel.Transports;
import com.google.common.collect.Lists;
import java.util.*;
import java.util.stream.*;
import lombok.Value;

/** What a player carries and wears, against what a death to another player may cost. */
@Value
public class Risk
{
	/** Where nothing is banked for the Wilderness, whatever is carried. */
	static final Risk NONE = new Risk(Map.of(), Set.of(), Map.of(), Map.of(), null, 0, 0);

	/** What is carried and worn, the runes in a carried pouch left out: they go where the pouch goes. */
	Map<Integer, Integer> held;
	Set<Integer> onlyWorn;
	/** The runes in the pouch the player carries. Empty where none is carried. */
	Map<Integer, Integer> pouchRunes;
	/** Those a death leaves first come first. */
	Map<Integer, DeathCosts.Price> prices;
	/** What the step asks. Null where it asks nothing. */
	Condition stepNeeds;
	int kept;
	long limit;

	static Risk of(PlayerState player, Map<Integer, DeathCosts.Price> prices, Condition stepNeeds, int kept, long limit)
	{
		boolean pouchCarried = !Collections.disjoint(player.getCarried().keySet(), PlayerState.RUNE_POUCHES);
		Map<Integer, Integer> pouchRunes = pouchCarried ? player.getPouchRunes() : Map.of();
		Map<Integer, Integer> held = new HashMap<>(player.getCarried());
		player.getWorn().forEach((item, amount) -> held.merge(item, amount, Integer::sum));
		pouchRunes.forEach((rune, amount) -> held.computeIfPresent(rune, (same, all) -> all > amount ? all - amount : null));
		Set<Integer> onlyWorn = new HashSet<>(player.getWorn().keySet());
		onlyWorn.removeAll(player.getCarried().keySet());
		Map<Integer, DeathCosts.Price> mostValuableFirst = new LinkedHashMap<>();
		prices.entrySet().stream()
			.sorted(Comparator.comparingLong(price -> -price.getValue().getKeptBy()))
			.forEach(price -> mostValuableFirst.put(price.getKey(), price.getValue()));
		return new Risk(held, onlyWorn, pouchRunes, mostValuableFirst, stepNeeds, kept, limit);
	}

	/** What a death would cost the player as they stand. */
	public long cost()
	{
		return costWith(held);
	}

	public boolean isOverTheLimit()
	{
		return cost() > limit;
	}

	/**
	 * What moves at a stop, by item: taken out above 0, put in the bank below it. What brings the cost of a death down most
	 * goes first, until the rest costs no more than the limit: out of the inventory, and only where nothing in it helps out
	 * of what is worn. That can be a piece a death would leave, as another is left in its place. What the step or a row
	 * after the stop asks stays, and of the items that do for the same need the cheapest, taken out where only the bank has
	 * it. The rest costs more than the limit where what stays does alone.
	 */
	Map<Integer, Integer> toMove(List<Transport> rowsAfterTheStop, List<Route.Withdrawal> withdrawals, Collection<Remembered.Seen> storages)
	{
		List<Need> needs = Stream.concat(
			rowsAfterTheStop.stream().flatMap(row -> needsOf(row.getNeeds(), row.getUsesUp() != null || row.getCharge() != null)),
			needsOf(stepNeeds, false)).collect(Collectors.toList());
		Map<Integer, Integer> moves = new LinkedHashMap<>();
		withdrawals.forEach(taken -> moves.merge(taken.getItem(), taken.getAmount(), Integer::sum));
		Map<Integer, Integer> left = new HashMap<>(held);
		moves.forEach((item, amount) -> left.merge(item, amount, Integer::sum));
		Map<Integer, Integer> asked = askedWhole(needs);
		moves.keySet().stream().filter(item -> needs.stream().noneMatch(need -> need.items.contains(item))).forEach(item -> asked.put(item, left.get(item)));
		List<Banking> banked = new ArrayList<>();
		for (long cost = costWith(left); cost > limit; cost = costWith(left))
		{
			long now = cost;
			Optional<Banking> best = left.keySet().stream()
				.map(item -> banking(item, needs, asked, left, storages))
				.filter(banking -> banking.cost < now)
				.min(Banking.BEST_FIRST);
			if (best.isEmpty())
			{
				break;
			}
			banked.add(best.get());
			best.get().changes.forEach((item, amount) -> left.merge(item, amount, Integer::sum));
		}
		leaveOutWhatDidNotHelp(banked, left);
		banked.forEach(banking -> banking.changes.forEach((item, amount) -> moves.merge(item, amount, Integer::sum)));
		moves.values().removeIf(amount -> amount == 0);
		return moves;
	}

	/**
	 * Takes back what the later ones made needless: the cost stays under the limit without it. Where the limit cannot be
	 * met, a piece that a death would leave anyway is not banked to save less than the limit.
	 */
	private void leaveOutWhatDidNotHelp(List<Banking> banked, Map<Integer, Integer> left)
	{
		long reached = costWith(left);
		for (Banking last : Lists.reverse(List.copyOf(banked)))
		{
			Map<Integer, Integer> without = new HashMap<>(left);
			last.changes.forEach((item, amount) -> without.merge(item, -amount, Integer::sum));
			boolean tookNothingInItsPlace = last.changes.size() == 1;
			if (tookNothingInItsPlace && costWith(without) <= (reached > limit && last.leftByADeath ? reached + limit : limit))
			{
				banked.remove(last);
				left.putAll(without);
			}
		}
	}

	/** Puts all of an item in the bank but what a need asks of it, with what then does for that need in its place. */
	private Banking banking(int item, List<Need> needs, Map<Integer, Integer> asked, Map<Integer, Integer> left, Collection<Remembered.Seen> storages)
	{
		List<Need> metByIt = needs.stream().filter(need -> need.isMetByOne(item)).collect(Collectors.toList());
		boolean oneStays = metByIt.stream().anyMatch(need -> insteadOf(item, need, left, storages).isEmpty());
		Map<Integer, Integer> changes = new HashMap<>();
		metByIt.stream().flatMap(need -> insteadOf(item, need, left, storages).stream())
			.filter(other -> left.getOrDefault(other, 0) == 0)
			.forEach(other -> changes.put(other, 1));
		changes.put(item, Math.min(0, Math.max(asked.getOrDefault(item, 0), oneStays ? 1 : 0) - left.get(item)));
		Map<Integer, Integer> then = new HashMap<>(left);
		changes.forEach((changed, amount) -> then.merge(changed, amount, Integer::sum));
		return new Banking(changes, costWith(then), onlyWorn.contains(item), lostOf(left).get(item) == 0, priceOf(item).getLost());
	}

	/** The item that does for a need in place of another and costs less: one the player has left, or else the cheapest stored. */
	private Optional<Integer> insteadOf(int item, Need need, Map<Integer, Integer> left, Collection<Remembered.Seen> storages)
	{
		return need.items.stream()
			.filter(other -> priceOf(other).getLost() < priceOf(item).getLost())
			.filter(other -> left.getOrDefault(other, 0) > 0 || storages.stream().anyMatch(storage -> storage.getItems().getOrDefault(other, 0) > 0))
			.min(Comparator.<Integer, Boolean>comparing(other -> left.getOrDefault(other, 0) == 0).thenComparingLong(other -> priceOf(other).getLost()));
	}

	/** How many stay of each item of a need that all its items stay for. A rune only the pouch has enough of asks the pouch. */
	private Map<Integer, Integer> askedWhole(List<Need> needs)
	{
		Map<Integer, Integer> asked = new HashMap<>();
		needs.stream().filter(need -> !need.oneDoes).forEach(need -> need.items.forEach(item -> asked.merge(item, need.count, Integer::sum)));
		if (pouchRunes.keySet().stream().anyMatch(rune -> asked.getOrDefault(rune, 0) > held.getOrDefault(rune, 0)))
		{
			PlayerState.RUNE_POUCHES.forEach(pouch -> asked.put(pouch, 1));
		}
		return asked;
	}

	/** @param areSpent whether taking the row uses up what it asks: then every item it names stays */
	private Stream<Need> needsOf(Condition needs, boolean areSpent)
	{
		return Stream.ofNullable(needs).flatMap(Transports::leavesOf).flatMap(leaf ->
		{
			Condition.Has has = leaf.getHas();
			Condition.Wears wears = leaf.getWears();
			return has != null ? Stream.of(new Need(has.isWorn() ? has.getItems() : notOnlyWorn(has.getItems()), has.getCount(), !areSpent && has.getCount() == 1))
				: wears != null ? Stream.of(new Need(wears.getItems(), 1, !areSpent && wears.getCount() == 1))
				: Stream.empty();
		});
	}

	/** What a need that counts only what is carried can be met by. */
	private List<Integer> notOnlyWorn(List<Integer> items)
	{
		return items.stream().filter(item -> !onlyWorn.contains(item)).collect(Collectors.toList());
	}

	/** What a death would take: all but the most valuable pieces it leaves. */
	Map<Integer, Integer> lostOf(Map<Integer, Integer> items)
	{
		Map<Integer, Integer> lost = new HashMap<>(items);
		int stillKept = kept;
		for (Map.Entry<Integer, DeathCosts.Price> price : prices.entrySet())
		{
			if (!price.getValue().isTakesNoPlace() && items.containsKey(price.getKey()))
			{
				int left = Math.min(stillKept, items.get(price.getKey()));
				lost.merge(price.getKey(), -left, Integer::sum);
				stillKept -= left;
			}
		}
		return lost;
	}

	private long costWith(Map<Integer, Integer> items)
	{
		return lostOf(items).entrySet().stream().mapToLong(lost -> priceOf(lost.getKey()).getLost() * lost.getValue()).sum();
	}

	private DeathCosts.Price priceOf(int item)
	{
		return prices.getOrDefault(item, DeathCosts.Price.NONE);
	}

	/** One item put in the bank, and what a death would cost then. */
	@Value
	private static class Banking
	{
		/** Of two that help as much, the one a death would take goes and else the cheaper. */
		private static final Comparator<Banking> BEST_FIRST = Comparator.comparing(Banking::isOnlyWorn).thenComparingLong(Banking::getCost)
			.thenComparing(Banking::isLeftByADeath).thenComparingLong(Banking::getPrice);

		Map<Integer, Integer> changes;
		long cost;
		boolean onlyWorn;
		boolean leftByADeath;
		long price;
	}

	/** What a row or the step asks of some items. */
	@Value
	private static class Need
	{
		List<Integer> items;
		int count;
		/** Whether any one of the items does, and is still there afterwards. */
		boolean oneDoes;

		private boolean isMetByOne(int item)
		{
			return oneDoes && items.contains(item);
		}
	}
}
