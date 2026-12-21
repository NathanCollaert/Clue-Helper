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
	private static final int WILDERNESS_NORTH = 3967;
	private static final int TILES_PER_WILDERNESS_LEVEL = 8;
	// The Wilderness's dungeons lie this far north of the surface above them.
	private static final int UNDERGROUND_OFFSET = 6400;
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
				? !player.getFilledSlots().contains(empty.getSlot())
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
			amount += storagesToTakeFrom(player).stream().mapToInt(storage -> amountIn(storage.getItems(), has.getItems())).sum();
		}
		return amount >= has.getCount();
	}

	/** The bank and the group storage as last seen, each where the player's kind of account has one and it was seen. */
	public List<Remembered.Seen> storagesToTakeFrom(PlayerState player)
	{
		return Stream.of(Remembered.Storage.BANK, Remembered.Storage.GROUP_STORAGE)
			.filter(storage -> hasStorage(player, storage) && player.getStored().containsKey(storage))
			.map(player.getStored()::get)
			.collect(Collectors.toList());
	}

	/**
	 * What to take out for a condition that fails for the player and holds for the player who took everything out:
	 * for each item it lacks the first kind there is more of afterwards, and of an "any" the way that takes fewest.
	 * Nothing for what holds already, and for what no item mends.
	 */
	public List<Integer> toTake(Condition needs, PlayerState player, PlayerState afterTakingAll)
	{
		if (holds(needs, player))
		{
			return List.of();
		}
		if (needs.getAll() != null)
		{
			return needs.getAll().stream()
				.flatMap(part -> toTake(part, player, afterTakingAll).stream())
				.distinct()
				.collect(Collectors.toList());
		}
		if (needs.getAny() != null)
		{
			return needs.getAny().stream()
				.filter(way -> holds(way, afterTakingAll))
				.map(way -> toTake(way, player, afterTakingAll))
				.min(Comparator.comparingInt(List::size))
				.orElse(List.of());
		}
		List<Integer> items = needs.getHas() != null ? needs.getHas().getItems()
			: needs.getWears() != null ? needs.getWears().getItems() : List.of();
		return items.stream()
			.filter(item -> afterTakingAll.getCarried().getOrDefault(item, 0) > player.getCarried().getOrDefault(item, 0))
			.limit(1)
			.collect(Collectors.toList());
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

	/** The player as they would be judged standing at a Wilderness level: 0 for outside it. */
	public PlayerState atWildernessLevel(PlayerState player, int level)
	{
		int y = level == 0 ? WILDERNESS_SOUTH : WILDERNESS_SOUTH + (level - 1) * TILES_PER_WILDERNESS_LEVEL;
		return player.toBuilder().tile(new WorldPoint(WILDERNESS_WEST, y, 0)).build();
	}

	/** 0 outside the Wilderness. Reads the tile alone, so it can be asked on any thread. */
	public int wildernessLevelOf(WorldPoint tile)
	{
		boolean underground = tile.getY() > UNDERGROUND_OFFSET;
		int y = underground ? tile.getY() - UNDERGROUND_OFFSET : tile.getY();
		boolean inside = WILDERNESS_WEST <= tile.getX() && tile.getX() <= (underground ? WILDERNESS_EAST_UNDERGROUND : WILDERNESS_EAST)
			&& WILDERNESS_FIRST_Y <= y && y <= WILDERNESS_NORTH;
		return inside ? (y - WILDERNESS_SOUTH) / TILES_PER_WILDERNESS_LEVEL + 1 : 0;
	}
}
