package com.cluehelper.route;

import com.cluehelper.ClueHelperConfig.SaveConsumables;
import com.cluehelper.model.*;
import com.cluehelper.player.*;
import java.util.*;
import java.util.function.Predicate;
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

	/** The player with everything owned carried. Null where the bank is not used. */
	PlayerState afterTheBank;

	/** What can be taken out at a bank, the bank first. Empty where the bank is not used. */
	Map<Remembered.Storage, Remembered.Seen> storages;

	/** The value of each var that counts a charge's uses taken. Read on the client thread: a search may not read a varbit. */
	Map<Condition.Var, Integer> usesTakenByVar;

	/** The first row of a route, in the order taken, that what is left by then cannot pay. Empty where every row is paid. */
	public Optional<Unpaid> firstUnpaid(Route route)
	{
		return firstUnpaid(route, new HashMap<>());
	}

	/**
	 * The items a route spends more of than the player owns, each with all the route spends of it. Null where there is
	 * none, as where a charge that no item holds runs out.
	 */
	Condition lackedFor(Route route)
	{
		PlayerState owningAll = afterTheBank == null ? player : afterTheBank;
		Map<Map<?, Integer>, Integer> spentBySource = new LinkedHashMap<>();
		route.rows().stream().flatMap(Supplies::spentBy)
			.filter(spent -> !isMetAnotherWay(spent, owningAll))
			.forEach(spent -> spentBySource.merge(spent.getUsesBySource(), spent.getUses(), Integer::sum));
		List<Condition> lacked = new ArrayList<>();
		spentBySource.forEach((usesBySource, uses) ->
		{
			List<Integer> items = usesBySource.keySet().stream().filter(Integer.class::isInstance).map(Integer.class::cast).collect(Collectors.toList());
			if (!items.isEmpty() && usesAtTheStart(new Spent(usesBySource, uses), owningAll) < uses)
			{
				boolean isOneUseEach = usesBySource.values().stream().allMatch(usesOfOne -> usesOfOne == 1);
				lacked.add(Condition.builder().has(new Condition.Has(items, null, isOneUseEach ? uses : 1, true, true)).build());
			}
		});
		return lacked.isEmpty() ? null : Condition.builder().all(lacked).build();
	}

	/**
	 * Which rows can still be taken where a route ends: not one that spends what the route leaves none of, nor one with
	 * a cooldown the route started. Each alone: two of them may ask the same.
	 */
	Predicate<Transport> stillToTakeAfter(Route route)
	{
		Map<Object, Integer> usesTaken = new HashMap<>();
		firstUnpaid(route, usesTaken);
		Set<Condition.Cooldown> started = route.rows().stream().flatMap(row -> cooldownsOf(row.getNeeds())).collect(Collectors.toSet());
		PlayerState payer = route.getStop() == null ? player : afterTheBank;
		return row -> pays(row, payer, new HashMap<>(usesTaken)) && cooldownsOf(row.getNeeds()).noneMatch(started::contains);
	}

	/**
	 * A cooldown the route starts before its stop and waits for after it, so that no player can follow it. On one side
	 * of the stop no route does: of two teleports in a row the first can be taken deeper in the Wilderness than the second,
	 * and those of one cooldown can all be taken equally deep.
	 */
	static Optional<Condition.Cooldown> startedTwice(Route route)
	{
		List<Transport> rows = route.rows();
		List<Transport> afterTheStop = route.rowsAfterTheStop();
		return rows.subList(0, rows.size() - afterTheStop.size()).stream()
			.flatMap(row -> cooldownsOf(row.getNeeds()))
			.filter(started -> afterTheStop.stream().anyMatch(row -> waitsFor(row, started)))
			.findFirst();
	}

	static boolean waitsFor(Transport row, Condition.Cooldown cooldown)
	{
		return cooldownsOf(row.getNeeds()).anyMatch(cooldown::equals);
	}

	private static Stream<Condition.Cooldown> cooldownsOf(Condition needs)
	{
		return needs == null ? Stream.empty() : needs.getAll() == null ? Stream.ofNullable(needs.getCooldown())
			: needs.getAll().stream().flatMap(Supplies::cooldownsOf);
	}

	private Optional<Unpaid> firstUnpaid(Route route, Map<Object, Integer> usesTaken)
	{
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

	/** For a row, each item it spends that the storages hold, taken out as what holds it, with what it spends of it. */
	Map<Integer, Condition.Has> toTakeFor(Transport row)
	{
		Map<Integer, Condition.Has> toTake = new LinkedHashMap<>();
		spentBy(row).forEach(spent -> takenOutAs(spent).ifPresent(kind -> toTake.put(kind, new Condition.Has(
			spent.getUsesBySource().keySet().stream().filter(Integer.class::isInstance).map(Integer.class::cast).collect(Collectors.toList()),
			null, spent.getUses(), true, false))));
		return toTake;
	}

	/** What to take out for something a row spends: the first of its items the storages hold, or the pouch or kit holding it. */
	private Optional<Integer> takenOutAs(Spent spent)
	{
		return spent.getUsesBySource().keySet().stream()
			.filter(Integer.class::isInstance)
			.flatMap(item -> player.takenOutAs((Integer) item, storages.values()).stream())
			.findFirst();
	}

	/**
	 * What to take out at the stop of a route that holds one. The rows before it are paid by what is carried and worn.
	 * For each row after it, in order: what its needs lack, then what it spends beyond what is left by then, each thing
	 * paid before the next is weighed, so two that are the same rune take the sum. Then the step's own items. Each
	 * amount is taken from the bank as far as it holds it, and the rest from the group storage.
	 */
	public List<Route.Withdrawal> toWithdraw(Route route, Routes.AfterTheBank whatTheBankGives)
	{
		List<Transport> rows = route.rows();
		List<Transport> rowsAfterTheStop = route.rowsAfterTheStop();
		Map<Integer, Integer> taken = new LinkedHashMap<>();
		Map<Object, Integer> usesTaken = new HashMap<>();
		rows.subList(0, rows.size() - rowsAfterTheStop.size()).forEach(row -> pays(row, player, usesTaken));
		for (Transport row : rowsAfterTheStop)
		{
			whatTheBankGives.getToTake().getOrDefault(row, Map.of()).forEach((kind, need) -> takeWhatIsLacking(kind, need, taken, usesTaken));
			spentBy(row).forEach(spent ->
			{
				takeWhatIsShort(spent, taken, usesTaken);
				pays(spent, carrying(taken), usesTaken);
			});
		}
		whatTheBankGives.getForTheStep().forEach((kind, need) -> takeWhatIsLacking(kind, need, taken, usesTaken));
		return withdrawalsOf(taken);
	}

	/** Takes out what a need lacks of what is left: as many of the item, or the pouch or kit that holds it. */
	private void takeWhatIsLacking(int kind, Condition.Has need, Map<Integer, Integer> taken, Map<Object, Integer> usesTaken)
	{
		PlayerState withIt = carrying(taken);
		int lacking = need.getCount() - left(spentOf(need), need.isWorn() ? withIt : withIt.toBuilder().worn(Map.of()).build(), usesTaken);
		if (lacking > 0)
		{
			taken.merge(kind, need.getItems().contains(kind) ? lacking : 1, Integer::sum);
		}
	}

	/** Takes out what a row spends beyond what is left, unless what the player has met its needs another way. */
	private void takeWhatIsShort(Spent spent, Map<Integer, Integer> taken, Map<Object, Integer> usesTaken)
	{
		PlayerState payer = carrying(taken);
		int usesShort = spent.getUses() - left(spent, payer, usesTaken);
		if (isMetAnotherWay(spent, payer) || usesShort <= 0)
		{
			return;
		}
		takenOutAs(spent).ifPresent(kind ->
		{
			Integer usesOfOne = spent.getUsesBySource().get(kind);
			taken.merge(kind, usesOfOne == null ? 1 : (usesShort + usesOfOne - 1) / usesOfOne, Integer::sum);
		});
	}

	/** What a payer has left of something spent, after what the rows before took. */
	private int left(Spent spent, PlayerState payer, Map<Object, Integer> usesTaken)
	{
		return spent.getUsesBySource().entrySet().stream()
			.mapToInt(source -> usesAtTheStart(source, payer) - usesTaken.getOrDefault(source.getKey(), 0))
			.sum();
	}

	/** The player as they stand, carrying what was taken out too: a pouch or a kit with what it holds. */
	private PlayerState carrying(Map<Integer, Integer> taken)
	{
		return player.carryingAll(List.of(new Remembered.Seen(taken, 0)));
	}

	/** Each amount from the bank as far as it holds it, and the rest from the group storage. */
	List<Route.Withdrawal> withdrawalsOf(Map<Integer, Integer> taken)
	{
		List<Route.Withdrawal> withdrawals = new ArrayList<>();
		taken.forEach((item, amount) ->
		{
			int stillToTake = amount;
			for (Map.Entry<Remembered.Storage, Remembered.Seen> storage : storages.entrySet())
			{
				int fromHere = Math.min(stillToTake, storage.getValue().getItems().getOrDefault(item, 0));
				if (fromHere > 0)
				{
					withdrawals.add(new Route.Withdrawal(item, fromHere, storage.getKey()));
					stillToTake -= fromHere;
				}
			}
		});
		return withdrawals;
	}

	/** These supplies for the rows after a bank stop: what a row costs there goes by what the bank holds too. */
	public Supplies afterTheStop()
	{
		return new Supplies(afterTheBank, afterTheBank, storages, usesTakenByVar);
	}

	/** How often the player can still use a row, by the scarcest thing it spends. */
	public int usesLeft(Transport row)
	{
		return spentBy(row).mapToInt(this::usesLeft).min().orElse(PLENTY);
	}

	/**
	 * What a row adds to the rank of a route that takes it: on every setting the price of its charge, over the uses left
	 * of that charge; and its fee where consumables are saved. A row with no fee of its own, such as a fare, has none.
	 */
	public int feeOf(Transport row, SaveConsumables saving)
	{
		int forTheCharge = ofTheCharge(row)
			.map(use -> Objects.requireNonNullElse(row.getCharge().getHalfTicksForTheLast(), 0) / usesLeft(use))
			.orElse(0);
		if (saving == SaveConsumables.OFF || row.getFee() == 0)
		{
			return forTheCharge;
		}
		int forScarcity = saving == SaveConsumables.FLAT_FEE ? 0
			: spentBy(row).mapToInt(spent -> HALF_TICKS_FOR_THE_LAST_USE / usesLeft(spent)).sum();
		return forTheCharge + row.getFee() + forScarcity;
	}

	/** Takes what a row spends from what its payer has left after what the rows before it took, as far as it can be paid. */
	private boolean pays(Transport row, PlayerState payer, Map<Object, Integer> usesTaken)
	{
		boolean paid = true;
		for (Spent spent : spentBy(row).collect(Collectors.toList()))
		{
			paid &= pays(spent, payer, usesTaken);
		}
		return paid;
	}

	private boolean pays(Spent spent, PlayerState payer, Map<Object, Integer> usesTaken)
	{
		int stillToTake = isMetAnotherWay(spent, payer) ? 0 : spent.getUses();
		for (Map.Entry<?, Integer> source : spent.getUsesBySource().entrySet())
		{
			int left = usesAtTheStart(source, payer) - usesTaken.getOrDefault(source.getKey(), 0);
			int taken = Math.min(left, stillToTake);
			usesTaken.merge(source.getKey(), taken, Integer::sum);
			stillToTake -= taken;
		}
		return stillToTake == 0;
	}

	/** What the bank holds counts too; what the player has now says whether the row's needs held another way. */
	private int usesLeft(Spent spent)
	{
		return isMetAnotherWay(spent, player) ? PLENTY : usesAtTheStart(spent, afterTheBank == null ? player : afterTheBank) / spent.getUses();
	}

	/**
	 * A row was judged open by itself. Where its payer has too little of something it spends, its needs held another
	 * way, such as a worn staff for a spell's runes, and nothing is taken.
	 */
	private boolean isMetAnotherWay(Spent spent, PlayerState payer)
	{
		return usesAtTheStart(spent, payer) < spent.getUses();
	}

	private int usesAtTheStart(Spent spent, PlayerState payer)
	{
		return spent.getUsesBySource().entrySet().stream().mapToInt(source -> usesAtTheStart(source, payer)).sum();
	}

	private int usesAtTheStart(Map.Entry<?, Integer> source, PlayerState payer)
	{
		if (source.getKey() instanceof String)
		{
			Remembered.Value counted = payer.getRemembered().get(source.getKey());
			return counted == null ? PLENTY : counted.getValue();
		}
		if (source.getKey() instanceof Condition.Var)
		{
			return ((Condition.Var) source.getKey()).getValue() - usesTakenByVar.get(source.getKey());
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
		Stream<Spent> items = row.getUsesUp() == null ? Stream.empty() : row.getUsesUp().stream().map(Supplies::spentOf);
		return Stream.concat(items, ofTheCharge(row).stream());
	}

	/** The one use a row takes of what counts its charge. Empty for a row with no charge, or one nothing counts. */
	private static Optional<Spent> ofTheCharge(Transport row)
	{
		Transport.Charge charge = row.getCharge();
		Map<?, Integer> usesOfTheCharge = charge == null ? null
			: charge.getUsesByItem() != null ? charge.getUsesByItem()
			: charge.getCountedAs() != null ? Map.of(charge.getCountedAs(), 1)
			: charge.getCountedBy() != null ? Map.of(charge.getCountedBy(), 1) : null;
		return Optional.ofNullable(usesOfTheCharge).map(uses -> new Spent(uses, 1));
	}

	private static Spent spentOf(Condition.Has has)
	{
		return new Spent(has.getItems().stream().collect(Collectors.toMap(item -> item, item -> 1, (one, same) -> one, LinkedHashMap::new)), has.getCount());
	}

	/** One thing a row spends: an amount of items, or a use of a charge. */
	@Value
	private static class Spent
	{
		/** An item, the name a charge's count is remembered by, or the var that counts a charge's uses taken, with the uses one of it holds. */
		Map<?, Integer> usesBySource;
		int uses;
	}
}
