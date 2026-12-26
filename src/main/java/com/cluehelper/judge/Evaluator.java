package com.cluehelper.judge;

import com.cluehelper.model.Condition;
import com.cluehelper.player.*;
import java.util.*;
import java.util.stream.*;
import javax.inject.Singleton;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.VarbitID;

/** The one place that says whether a condition holds for a player, and what is missing when it does not. */
@Singleton
public class Evaluator
{
	private static final int WILDERNESS_WEST = 2944;
	private static final int WILDERNESS_EAST = 3391;
	// Its dungeons reach further east than its surface: the Wilderness Slayer Cave lies there.
	private static final int WILDERNESS_EAST_UNDERGROUND = 3461;
	// The levels are counted from here; the Wilderness itself begins a few tiles north, past the ditch.
	private static final int WILDERNESS_SOUTH = 3520;
	private static final int WILDERNESS_FIRST_Y = 3525;
	private static final int WILDERNESS_FIRST_Y_UNDERGROUND = 3518;
	private static final int WILDERNESS_NORTH = 3967;
	private static final int TILES_PER_WILDERNESS_LEVEL = 8;
	// The Wilderness's dungeons lie this far north of the surface above them.
	private static final int UNDERGROUND_OFFSET = 6400;
	/** What lies between those bounds and is no Wilderness, on every plane: west, south, east and north of each. */
	private static final int[][] NOT_WILDERNESS = {
		// The Ferox Enclave.
		{3123, 3622, 3124, 3631}, {3125, 3617, 3140, 3639}, {3138, 3636, 3155, 3645}, {3141, 3625, 3154, 3635}, {3141, 3619, 3147, 3624},
		// North of the Black Knights' Fortress, inside the ditch.
		{2997, 3525, 3030, 3533}, {3005, 3534, 3025, 3543}, {3000, 3534, 3004, 3538}, {3031, 3525, 3032, 3526},
		// Under Falador, and from under the Enclave to the Slayer Tower's basement: so far south only Edgeville's dungeon is.
		{2944, 9918, 3071, 9983}, {3136, 9918, 3461, 10047}};
	// The kinds of account in varbit IRONMAN, as RuneLite's AccountType orders them.
	private static final int ULTIMATE_IRONMAN = 2;
	private static final Set<Integer> GROUP_IRONMAN_KINDS = Set.of(4, 5, 6);

	public boolean holds(Condition condition, PlayerState player)
	{
		return missing(condition, player).isEmpty();
	}

	/**
	 * What is left of a condition when everything that holds is taken out: the missing parts of an "all", every
	 * way of an "any" none of whose ways holds, a "none" or a leaf as it is. Empty when the condition holds.
	 */
	public Optional<Condition> missing(Condition condition, PlayerState player)
	{
		if (condition.getAll() != null)
		{
			List<Condition> missing = missingOf(condition.getAll(), player);
			return oneOrJoined(missing, Condition.builder().all(missing));
		}
		if (condition.getAny() != null)
		{
			List<Condition> missing = missingOf(condition.getAny(), player);
			boolean aWayHolds = missing.size() < condition.getAny().size();
			return aWayHolds ? Optional.empty() : oneOrJoined(missing, Condition.builder().any(missing));
		}
		boolean holds = condition.getNone() != null
			? condition.getNone().stream().noneMatch(part -> holds(part, player))
			: leafHolds(condition, player);
		return holds ? Optional.empty() : Optional.of(condition);
	}

	private List<Condition> missingOf(List<Condition> parts, PlayerState player)
	{
		return parts.stream().flatMap(part -> missing(part, player).stream()).collect(Collectors.toList());
	}

	private Optional<Condition> oneOrJoined(List<Condition> missing, Condition.ConditionBuilder joined)
	{
		return missing.size() > 1 ? Optional.of(joined.build()) : missing.stream().findFirst();
	}

	private boolean leafHolds(Condition leaf, PlayerState player)
	{
		if (leaf.getLevel() != null)
		{
			Condition.Level level = leaf.getLevel();
			int has = level.isBoosted() ? player.boostedLevel(level.getSkill()) : player.level(level.getSkill());
			return has >= level.getAtLeast();
		}
		if (leaf.getQuest() != null)
		{
			int quest = leaf.getQuest().getQuest();
			return player.getFinishedQuests().contains(quest)
				|| leaf.getQuest().isStarted() && player.getStartedQuests().contains(quest);
		}
		if (leaf.getVar() != null)
		{
			return varHolds(leaf.getVar(), player);
		}
		if (leaf.getHas() != null)
		{
			return hasHolds(leaf.getHas(), player);
		}
		if (leaf.getWears() != null)
		{
			Condition.Wears wears = leaf.getWears();
			return wears.getItems().stream().filter(player.getWorn()::containsKey).count() >= wears.getCount();
		}
		if (leaf.getEmpty() != null)
		{
			Condition.Empty empty = leaf.getEmpty();
			return empty.getSlot() != null
				? !player.getWornBySlot().containsKey(empty.getSlot())
				: player.getFreeInventorySlots() >= empty.getInventorySlots();
		}
		if (leaf.getPlace() != null)
		{
			return placeHolds(leaf.getPlace(), player);
		}
		if (leaf.getTotal() != null)
		{
			Condition.Total total = leaf.getTotal();
			int has = total.getSkills().isEmpty() ? player.getTotalLevel()
				: total.getSkills().stream().mapToInt(player::level).sum();
			return has >= total.getAtLeast();
		}
		if (leaf.getCooldown() != null)
		{
			Condition.Cooldown cooldown = leaf.getCooldown();
			int minuteLastUsed = valueOf(cooldown.isVarp(), cooldown.getId(), player);
			return player.getMinuteNow() - minuteLastUsed >= cooldown.getMinutes();
		}
		if (leaf.getCombatLevel() != null)
		{
			return player.getCombatLevel() >= leaf.getCombatLevel();
		}
		if (leaf.getFact() != null)
		{
			Remembered.Value remembered = player.getRemembered().get(leaf.getFact());
			return player.getSeenNow().contains(leaf.getFact()) || remembered != null && remembered.getValue() > 0;
		}
		if (leaf.getCharged() != null)
		{
			Remembered.Value count = player.getRemembered().get(leaf.getCharged());
			return count == null || count.getValue() > 0;
		}
		throw new IllegalArgumentException("A condition with nothing set cannot be judged");
	}

	private boolean varHolds(Condition.Var var, PlayerState player)
	{
		int value = valueOf(var.isVarp(), var.getId(), player);
		switch (var.getTest())
		{
			case IS:
				return value == var.getValue();
			case ABOVE:
				return value > var.getValue();
			case BELOW:
				return value < var.getValue();
			case HAS_BIT:
				return (value >> var.getValue() & 1) == 1;
		}
		throw new IllegalArgumentException("No rule for the test " + var.getTest());
	}

	private int valueOf(boolean varp, int id, PlayerState player)
	{
		return varp ? player.varp(id) : player.varbit(id);
	}

	private boolean hasHolds(Condition.Has has, PlayerState player)
	{
		int amount = amountIn(player.getCarried(), has.getItems());
		if (has.isWorn())
		{
			amount += amountIn(player.getWorn(), has.getItems());
		}
		if (has.isBanked())
		{
			amount += storagesToTakeFrom(player).values().stream().mapToInt(storage -> amountIn(storage.getItems(), has.getItems())).sum();
		}
		return amount >= has.getCount();
	}

	/** The bank and the group storage as last seen, in that order, each where the player's kind of account has one and it was seen. */
	public Map<Remembered.Storage, Remembered.Seen> storagesToTakeFrom(PlayerState player)
	{
		Map<Remembered.Storage, Remembered.Seen> storages = new EnumMap<>(Remembered.Storage.class);
		Stream.of(Remembered.Storage.BANK, Remembered.Storage.GROUP_STORAGE)
			.filter(storage -> hasStorage(player, storage) && player.getStored().containsKey(storage))
			.forEach(storage -> storages.put(storage, player.getStored().get(storage)));
		return storages;
	}

	/**
	 * What to take out of storages for a condition that fails for the player and holds once everything is taken out:
	 * each item with the need it is taken for. Of a need's items the one carried goes first, then the first there is
	 * more of afterwards, taken as the rune pouch or the huntsman's kit where it lies only in one; a worn need of
	 * several items takes as many as it lacks. Of an "any", the way that holds afterwards and takes fewest. Nothing
	 * for what holds already, and for what no item mends. Each part is judged once.
	 */
	public Map<Integer, Condition.Has> toTake(Condition needs, PlayerState player, PlayerState afterTakingAll, Collection<Remembered.Seen> storages)
	{
		if (needs.getAll() != null)
		{
			Map<Integer, Condition.Has> toTake = new LinkedHashMap<>();
			needs.getAll().forEach(part -> toTake(part, player, afterTakingAll, storages).forEach(toTake::putIfAbsent));
			return toTake;
		}
		if (needs.getAny() != null)
		{
			return needs.getAny().stream().anyMatch(way -> holds(way, player)) ? Map.of() : needs.getAny().stream()
				.filter(way -> holds(way, afterTakingAll))
				.map(way -> toTake(way, player, afterTakingAll, storages))
				.min(Comparator.comparingInt(Map::size))
				.orElse(Map.of());
		}
		boolean isAnItemNeed = needs.getHas() != null || needs.getWears() != null;
		return !isAnItemNeed || leafHolds(needs, player) ? Map.of() : itemsToTake(needs, player, afterTakingAll, storages);
	}

	private Map<Integer, Condition.Has> itemsToTake(Condition itemNeed, PlayerState player, PlayerState afterTakingAll, Collection<Remembered.Seen> storages)
	{
		Condition.Wears wears = itemNeed.getWears();
		List<Integer> items = wears == null ? itemNeed.getHas().getItems() : wears.getItems();
		long kindsLacking = wears == null ? 1 : wears.getCount() - items.stream().filter(player.getWorn()::containsKey).count();
		int count = wears == null ? itemNeed.getHas().getCount() : wears.getCount();
		// A need of one that fails has none of its items carried: only a need of several can have one carried to go first.
		Stream<Integer> carriedFirst = count == 1 ? items.stream()
			: Stream.concat(items.stream().filter(player.getCarried()::containsKey), items.stream().filter(item -> !player.getCarried().containsKey(item)));
		Map<Integer, Condition.Has> toTake = new LinkedHashMap<>();
		carriedFirst
			.filter(item -> afterTakingAll.getCarried().getOrDefault(item, 0) > player.getCarried().getOrDefault(item, 0))
			.flatMap(item -> player.takenOutAs(item, storages).map(kind -> Map.entry(kind, item)).stream())
			.limit(kindsLacking)
			.forEach(kindForItem -> toTake.put(kindForItem.getKey(),
				wears == null ? itemNeed.getHas() : new Condition.Has(List.of(kindForItem.getValue()), null, 1, true, false)));
		return toTake;
	}

	/** Whether what a condition asks of items holds once everything is taken out: what is missing then asks for no item. */
	public boolean ownsEveryItem(Condition needs, PlayerState afterTakingAll)
	{
		return missing(needs, afterTakingAll).filter(Evaluator::asksAnItem).isEmpty();
	}

	private static boolean asksAnItem(Condition condition)
	{
		return condition.getHas() != null || condition.getWears() != null || Stream.of(condition.getAll(), condition.getAny())
			.filter(Objects::nonNull)
			.flatMap(List::stream)
			.anyMatch(Evaluator::asksAnItem);
	}

	/** Whether the player's kind of account has a storage: an ultimate ironman has no bank, only a group ironman a group storage. */
	public boolean hasStorage(PlayerState player, Remembered.Storage storage)
	{
		int kind = player.varbit(VarbitID.IRONMAN);
		switch (storage)
		{
			case BANK:
				return kind != ULTIMATE_IRONMAN;
			case GROUP_STORAGE:
				return GROUP_IRONMAN_KINDS.contains(kind);
			case HUNTSMANS_KIT:
				return true;
		}
		throw new IllegalArgumentException("No rule for the storage " + storage);
	}

	/**
	 * The leaves of some conditions that read a level, a varp or a varbit, each once. Whether each holds is all a
	 * judging of those conditions asks of the levels and the vars, which the player's equality leaves out.
	 */
	public List<Condition> leavesReadingANumber(Stream<Condition> conditions)
	{
		return conditions.flatMap(Evaluator::leavesOf)
			.filter(leaf -> leaf.getLevel() != null || leaf.getTotal() != null || leaf.getVar() != null || leaf.getCooldown() != null)
			.distinct()
			.collect(Collectors.toList());
	}

	/** Whether each leaf holds, and which storages the account has, which hasStorage reads of the kind of account. */
	public List<Boolean> verdicts(List<Condition> leaves, PlayerState player)
	{
		return Stream.concat(leaves.stream().map(leaf -> leafHolds(leaf, player)),
				Arrays.stream(Remembered.Storage.values()).map(storage -> hasStorage(player, storage)))
			.collect(Collectors.toList());
	}

	private static Stream<Condition> leavesOf(Condition condition)
	{
		Optional<List<Condition>> parts = Stream.of(condition.getAll(), condition.getAny(), condition.getNone()).filter(Objects::nonNull).findFirst();
		return parts.map(joined -> joined.stream().flatMap(Evaluator::leavesOf)).orElse(Stream.of(condition));
	}

	private int amountIn(Map<Integer, Integer> amounts, List<Integer> items)
	{
		return items.stream().mapToInt(item -> amounts.getOrDefault(item, 0)).sum();
	}

	private boolean placeHolds(Condition.Place place, PlayerState player)
	{
		if (place.getArea() != null)
		{
			return place.getArea().contains(player.getTile());
		}
		if (place.getWildernessAtMost() != null)
		{
			return wildernessLevelOf(player.getTile()) <= place.getWildernessAtMost();
		}
		return player.isMembersWorld();
	}

	/** The player as they would be judged standing outside the Wilderness. */
	public PlayerState outsideTheWilderness(PlayerState player)
	{
		return player.toBuilder().tile(new WorldPoint(WILDERNESS_WEST, WILDERNESS_SOUTH, 0)).build();
	}

	/** 0 outside the Wilderness. Reads the tile alone, so it can be asked on any thread. */
	public int wildernessLevelOf(WorldPoint tile)
	{
		boolean underground = tile.getY() > UNDERGROUND_OFFSET;
		int y = underground ? tile.getY() - UNDERGROUND_OFFSET : tile.getY();
		boolean inside = WILDERNESS_WEST <= tile.getX() && tile.getX() <= (underground ? WILDERNESS_EAST_UNDERGROUND : WILDERNESS_EAST)
			&& (underground ? WILDERNESS_FIRST_Y_UNDERGROUND : WILDERNESS_FIRST_Y) <= y && y <= WILDERNESS_NORTH
			&& Arrays.stream(NOT_WILDERNESS).noneMatch(left ->
				left[0] <= tile.getX() && left[1] <= tile.getY() && tile.getX() <= left[2] && tile.getY() <= left[3]);
		return inside ? (y - WILDERNESS_SOUTH) / TILES_PER_WILDERNESS_LEVEL + 1 : 0;
	}
}
