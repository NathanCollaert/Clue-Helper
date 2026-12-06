package com.cluehelper.route;

import com.cluehelper.*;
import com.cluehelper.player.PlayerSnapshot;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;
import javax.inject.*;
import lombok.Value;
import net.runelite.api.ItemComposition;
import net.runelite.client.game.*;

/**
 * What a death to another player in the Wilderness would cost. The most valuable items are kept, by Grand Exchange
 * price; an untradeable ranks as the tradeable it is made from (an uncharged variant, an eternal slayer ring's gem)
 * and costs it only when it has combat bonuses, going to the grave otherwise. One that breaks ranks by its
 * high-alchemy value and costs its repair at Perdu (500,000 when locked and above level 20); one the killer gets as
 * coins ranks last and costs its high-alchemy value. Max capes are kept whatever their rank, first among equals, and
 * any other untradeable goes to the grave; both still rank by their high-alchemy value and can take a kept slot. The
 * rune pouch is never kept unless locked, and loses its runes whenever it doesn't take a kept slot, locked or not; the
 * master scroll book ranks as itself and loses its scrolls, at their prices.
 */
@Singleton
public class WildernessRisk
{
	private static final String LOCKED = " (l)";
	private static final int MANGLED_ABOVE_LEVEL = 20;
	private static final long MANGLED_FIX = 500_000;
	private static final Set<Integer> RUNE_POUCHES = Tables.idSet("rune pouches");
	private static final Set<Integer> KEPT_IN_PVP = Tables.idSet("kept in pvp");
	private static final Set<Integer> TURN_TO_COINS = Tables.idSet("turn to coins in pvp");
	private static final Map<Integer, Integer> VALUED_AS = Tables.rows("valued as in pvp").stream()
		.collect(Collectors.toUnmodifiableMap(row -> row.id(0), row -> row.id(1)));
	private static final Map<Integer, Long> REPAIRS = repairs();

	@Inject
	ClueHelperConfig config;
	@Inject
	ItemManager itemManager;

	/** What a death in the Wilderness would lose, priced once, so a recording keeps the prices the player saw. */
	@Value
	public static class AtRisk
	{
		/** The stacks that rank for the kept slots. */
		Map<Integer, Integer> carried;
		/** What ranks one of an item for the kept slots. */
		Map<Integer, Long> rankValues;
		/** What one of an item costs when not kept. */
		Map<Integer, Long> lossValues;
		/** Lost whatever the rank. */
		Set<Integer> neverKept;
		/** Kept whatever the rank, and first among equal ranks for a kept slot. */
		Set<Integer> alwaysKept;
		/** Worn and not also in the inventory: banked only when no inventory stack lowers the loss. */
		Set<Integer> wornOnly;
		int kept;
		long limit;

		/**
		 * The carried stacks to bank, one at a time, each the one that lowers the loss most, until no more than the limit
		 * is lost; empty when already met. A kept stack counts too: banking it lets a lost one take its slot. Worn stacks
		 * are banked only when no inventory stack lowers the loss. {@code needed} items stay and their loss doesn't count.
		 */
		public List<Integer> toBank(IntPredicate needed)
		{
			Map<Integer, Integer> left = new HashMap<>(carried);
			List<Integer> banked = new ArrayList<>();
			while (lost(left, needed) > limit)
			{
				int next = bestToBank(left, needed, itemId -> !wornOnly.contains(itemId))
					.orElseGet(() -> bestToBank(left, needed, itemId -> true).orElseThrow());
				banked.add(next);
				left.remove(next);
			}
			return List.copyOf(banked);
		}

		/**
		 * Of the {@code allowed} stacks not needed, the one whose banking lowers the loss most; on a tie the one that would
		 * be lost, then the least valuable. Empty when none lowers it.
		 */
		private OptionalInt bestToBank(Map<Integer, Integer> left, IntPredicate needed, IntPredicate allowed)
		{
			long lostNow = lost(left, needed);
			Map<Integer, Long> lostByItem = lostValues(left);
			Map<Integer, Long> lostWithout = new HashMap<>();
			for (int itemId : left.keySet())
			{
				if (allowed.test(itemId) && !needed.test(itemId))
				{
					Map<Integer, Integer> without = new HashMap<>(left);
					without.remove(itemId);
					lostWithout.put(itemId, lost(without, needed));
				}
			}
			return lostWithout.keySet().stream()
				.filter(itemId -> lostWithout.get(itemId) < lostNow)
				.min(Comparator.<Integer, Long>comparing(lostWithout::get)
					.thenComparing(itemId -> -lostByItem.get(itemId))
					.thenComparing(rankValues::get))
				.map(OptionalInt::of)
				.orElse(OptionalInt.empty());
		}

		private long lost(Map<Integer, Integer> left, IntPredicate needed)
		{
			return lostValues(left).entrySet().stream().filter(item -> !needed.test(item.getKey()))
				.mapToLong(Map.Entry::getValue).sum();
		}

		/** By item, how many of its units are among the {@code kept} highest ranked of {@code left}. */
		public Map<Integer, Integer> keptUnits(Map<Integer, Integer> left)
		{
			List<Integer> byRank = new ArrayList<>(left.keySet());
			byRank.sort(Comparator.<Integer, Long>comparing(rankValues::get).reversed()
				.thenComparing(itemId -> !alwaysKept.contains(itemId)).thenComparing(itemId -> itemId));
			Map<Integer, Integer> keptUnits = new HashMap<>();
			int keptLeft = kept;
			for (int itemId : byRank)
			{
				int keptHere = neverKept.contains(itemId) ? 0 : Math.min(left.get(itemId), keptLeft);
				keptLeft -= keptHere;
				keptUnits.put(itemId, keptHere);
			}
			return keptUnits;
		}

		/** By item, the cost of its units not kept. */
		private Map<Integer, Long> lostValues(Map<Integer, Integer> left)
		{
			Map<Integer, Long> lost = new HashMap<>();
			keptUnits(left).forEach((itemId, keptHere) -> lost.put(itemId, (left.get(itemId) - keptHere) * lossValues.get(itemId)));
			return lost;
		}
	}

	/** Client thread. See {@link AtRisk#toBank}; empty when the limit is off. */
	public List<Integer> toBank(PlayerSnapshot player, int wildernessLevel, IntPredicate needed)
	{
		AtRisk atRisk = atRisk(player, wildernessLevel);
		return atRisk == null ? List.of() : atRisk.toBank(needed);
	}

	/**
	 * Client thread. What the player carries into the Wilderness, as deep as {@code wildernessLevel}, priced now; null
	 * when the limit is off.
	 */
	public AtRisk atRisk(PlayerSnapshot player, int wildernessLevel)
	{
		int limit = config.wildernessRiskLimit();
		if (limit <= 0)
		{
			return null;
		}
		Map<Integer, Integer> carried = new HashMap<>(player.carriedItems());
		Map<Integer, Long> rankValues = new HashMap<>();
		Map<Integer, Long> lossValues = new HashMap<>();
		Set<Integer> neverKept = new HashSet<>();
		Set<Integer> alwaysKept = new HashSet<>();
		for (int itemId : player.carriedIds())
		{
			ItemComposition item = itemManager.getItemComposition(itemId);
			boolean locked = item.getName().contains(LOCKED);
			long alch = item.getHaPrice();
			long madeFromValue = item.isTradeable() ? 0 : tradeableValue(itemId);
			long loss;
			if (itemId == BookScrolls.BOOK)
			{
				loss = scrollsInBookValue(player);
				rankValues.put(itemId, alch);
			}
			else if (RUNE_POUCHES.contains(itemId) && !locked)
			{
				neverKept.add(itemId);
				loss = runesInPouchValue(player);
				rankValues.put(itemId, loss);
			}
			else if (item.isTradeable())
			{
				loss = itemValue(itemId);
				rankValues.put(itemId, loss);
			}
			else if (REPAIRS.containsKey(itemId))
			{
				long repair = locked && wildernessLevel > MANGLED_ABOVE_LEVEL ? MANGLED_FIX : REPAIRS.get(itemId);
				loss = repair + (RUNE_POUCHES.contains(itemId) ? runesInPouchValue(player) : 0);
				rankValues.put(itemId, alch);
			}
			else if (madeFromValue > 0)
			{
				loss = hasCombatBonuses(itemId) ? madeFromValue : 0;
				rankValues.put(itemId, madeFromValue);
			}
			else if (TURN_TO_COINS.contains(itemId))
			{
				loss = alch;
				rankValues.put(itemId, 0L);
			}
			else
			{
				if (KEPT_IN_PVP.contains(itemId))
				{
					alwaysKept.add(itemId);
				}
				loss = 0;
				rankValues.put(itemId, alch);
			}
			lossValues.put(itemId, loss);
		}
		return new AtRisk(carried, rankValues, lossValues, neverKept, alwaysKept, wornOnly(player), player.getKeptOnDeath(), limit);
	}

	private static Set<Integer> wornOnly(PlayerSnapshot player)
	{
		Set<Integer> wornOnly = new HashSet<>(player.getWorn().keySet());
		wornOnly.removeAll(player.getInventory().keySet());
		return wornOnly;
	}

	private static Map<Integer, Long> repairs()
	{
		Map<Integer, Long> repairs = new HashMap<>();
		Tables.rows("pvp repair").forEach(row -> Arrays.stream(row.ids()).forEach(itemId -> repairs.put(itemId, Long.parseLong(row.getKey()))));
		return Map.copyOf(repairs);
	}

	/**
	 * The price of the tradeables it is made from, one of each, as RuneLite maps them; 0 when it is made from none, or
	 * from a stack such as Graceful's marks of grace.
	 */
	private long tradeableValue(int itemId)
	{
		if (VALUED_AS.containsKey(itemId))
		{
			return itemManager.getItemPrice(VALUED_AS.get(itemId));
		}
		Collection<ItemMapping> madeFrom = ItemMapping.map(itemId);
		if (madeFrom == null || madeFrom.stream().anyMatch(part -> part.getQuantity() != 1))
		{
			return 0;
		}
		return madeFrom.stream().mapToLong(part -> itemManager.getItemPrice(part.getTradeableItem())).sum();
	}

	private boolean hasCombatBonuses(int itemId)
	{
		ItemStats stats = itemManager.getItemStats(itemId);
		ItemEquipmentStats bonuses = stats == null ? null : stats.getEquipment();
		return bonuses != null && (bonuses.getMdmg() != 0 || IntStream.of(bonuses.getAstab(), bonuses.getAslash(),
			bonuses.getAcrush(), bonuses.getAmagic(), bonuses.getArange(), bonuses.getDstab(), bonuses.getDslash(),
			bonuses.getDcrush(), bonuses.getDmagic(), bonuses.getDrange(), bonuses.getStr(), bonuses.getRstr(),
			bonuses.getPrayer()).anyMatch(bonus -> bonus != 0));
	}

	/** A tradeable's Grand Exchange price, or its high-alchemy value when it has none. */
	private long itemValue(int itemId)
	{
		long price = itemManager.getItemPrice(itemId);
		return price > 0 ? price : itemManager.getItemComposition(itemId).getHaPrice();
	}

	private long runesInPouchValue(PlayerSnapshot player)
	{
		return player.getPouch().entrySet().stream().mapToLong(rune -> rune.getValue() * itemValue(rune.getKey())).sum();
	}

	/** Each scrolls row names the varbit counting that scroll in the book, then the scroll's item. */
	private long scrollsInBookValue(PlayerSnapshot player)
	{
		return Tables.rows("scrolls").stream()
			.mapToLong(row -> player.getVarbits().getOrDefault(row.id(4), 0) * itemValue(row.id(5))).sum();
	}
}
