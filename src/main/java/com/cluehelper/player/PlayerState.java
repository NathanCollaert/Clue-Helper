package com.cluehelper.player;

import java.util.*;
import java.util.function.IntUnaryOperator;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;

/**
 * Everything a condition can ask about the player, as it was at one tick's read. It never changes. Two states are equal
 * when every field a condition can ask is: the varbits are left out, as they are worked out from the varps, and so are
 * the game's clocks among the varps.
 */
@Value
@Builder(toBuilder = true)
public class PlayerState
{
	static final Set<Integer> RUNE_POUCHES = Set.of(ItemID.BH_RUNE_POUCH, ItemID.BH_RUNE_POUCH_TROUVER,
		ItemID.DIVINE_RUNE_POUCH, ItemID.DIVINE_RUNE_POUCH_TROUVER);

	/** In an instance the tile the instance was copied from; aboard a boat the player's place on the main map. */
	WorldPoint tile;
	boolean inInstance;
	boolean aboardBoat;
	/** What is in the inventory, and the runes in a rune pouch that is in the inventory. */
	Map<Integer, Integer> carried;
	Map<Integer, Integer> worn;
	Set<EquipmentInventorySlot> filledSlots;
	int freeInventorySlots;
	@Getter(AccessLevel.NONE)
	int[] realLevels;
	@Getter(AccessLevel.NONE)
	int[] boostedLevels;
	int totalLevel;
	int combatLevel;
	@Getter(AccessLevel.NONE)
	@EqualsAndHashCode.Exclude
	int[] varps;
	/** Works a varbit out from this state's own varps. It asks the client for the varbit's place in them, so it is for the client thread. */
	@Getter(AccessLevel.NONE)
	@EqualsAndHashCode.Exclude
	IntUnaryOperator varbits;
	Set<Integer> startedQuests;
	Set<Integer> finishedQuests;
	boolean membersWorld;
	long minuteNow;
	/** Names a fact leaf can ask for that hold at this tick only, such as the bank being open. */
	Set<String> seenNow;
	Map<String, Remembered.Value> remembered;
	/** What each storage held when the game last sent it. A storage never opened on this account is absent. */
	Map<Remembered.Storage, Remembered.Seen> stored;
	/** The runes in the rune pouch wherever the pouch is, banked too. */
	Map<Integer, Integer> pouchRunes;
	/** 1 at the first tick after a login or a hop. Some vars are not sent yet in the first ticks. No condition asks it. */
	@EqualsAndHashCode.Exclude
	int ticksSinceLogin;

	/** This player with everything carried taken as worn too: what holds once the player puts on what a need asks worn. */
	public PlayerState withCarriedWorn()
	{
		Map<Integer, Integer> wornOrCarried = new HashMap<>(worn);
		carried.forEach((item, amount) -> wornOrCarried.merge(item, amount, Integer::sum));
		return toBuilder().worn(wornOrCarried).build();
	}

	/**
	 * This player with what storages hold carried too, and the runes of a rune pouch that is in one of them: what
	 * holds once the player has taken it all out. The free inventory slots stay as they are.
	 */
	public PlayerState carryingAll(Collection<Remembered.Seen> storages)
	{
		Map<Integer, Integer> all = new HashMap<>(carried);
		boolean pouchIsStored = storages.stream().anyMatch(storage -> !Collections.disjoint(storage.getItems().keySet(), RUNE_POUCHES));
		storages.forEach(storage -> storage.getItems().forEach((item, amount) -> all.merge(item, amount, Integer::sum)));
		if (pouchIsStored && Collections.disjoint(carried.keySet(), RUNE_POUCHES))
		{
			pouchRunes.forEach((rune, amount) -> all.merge(rune, amount, Integer::sum));
		}
		return toBuilder().carried(all).build();
	}

	public int level(Skill skill)
	{
		return realLevels[skill.ordinal()];
	}

	public int boostedLevel(Skill skill)
	{
		return boostedLevels[skill.ordinal()];
	}

	public int varp(int id)
	{
		return varps[id];
	}

	public int varbit(int id)
	{
		return varbits.applyAsInt(id);
	}

	/** What equality compares of the varps: the game's clocks change every tick, and the bake refuses a row that reads one. */
	@EqualsAndHashCode.Include
	private int[] varpsButTheClocks()
	{
		int[] withoutClocks = varps.clone();
		withoutClocks[VarPlayerID.DATE_VARS] = 0;
		withoutClocks[VarPlayerID.MAP_CLOCK] = 0;
		return withoutClocks;
	}
}
