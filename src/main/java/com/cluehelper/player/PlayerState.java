package com.cluehelper.player;

import java.util.*;
import java.util.function.IntUnaryOperator;
import java.util.stream.Stream;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;

/**
 * Everything a condition can ask about the player, as it was at one tick's read. It never changes. Two states are equal
 * when every field a condition can ask is, but the levels, the varps and the varbits: most of those no condition reads,
 * and some change on most ticks of a fight. Whoever compares two states compares the ones the conditions read too
 * (Evaluator.whatIsRead).
 */
@Value
@Builder(toBuilder = true)
public class PlayerState
{
	public static final Set<Integer> RUNE_POUCHES = Set.of(ItemID.BH_RUNE_POUCH, ItemID.BH_RUNE_POUCH_TROUVER,
		ItemID.DIVINE_RUNE_POUCH, ItemID.DIVINE_RUNE_POUCH_TROUVER);

	/**
	 * In an instance the tile the instance was copied from; aboard a boat the player's place on the main map; in the
	 * player's own house the one tile where its routes start; in another's house the tile outside its portal.
	 */
	WorldPoint tile;
	/** In an instance that is no house. */
	boolean inInstance;
	boolean aboardBoat;
	/** What is in the inventory, and the runes in a rune pouch that is in the inventory. */
	Map<Integer, Integer> carried;
	Map<Integer, Integer> worn;
	Map<EquipmentInventorySlot, Integer> wornBySlot;
	int freeInventorySlots;
	@Getter(AccessLevel.NONE)
	@EqualsAndHashCode.Exclude
	int[] realLevels;
	@Getter(AccessLevel.NONE)
	@EqualsAndHashCode.Exclude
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
	 * This player with what storages hold carried too, the runes of a rune pouch that is in one of them, and what a
	 * huntsman's kit holds where the kit is carried or in one of them: what holds once the player has taken it all out.
	 * The free inventory slots stay as they are.
	 */
	public PlayerState carryingAll(Collection<Remembered.Seen> storages)
	{
		Map<Integer, Integer> all = new HashMap<>(carried);
		storages.forEach(storage -> storage.getItems().forEach((item, amount) -> all.merge(item, amount, Integer::sum)));
		if (isIn(storages, RUNE_POUCHES) && Collections.disjoint(carried.keySet(), RUNE_POUCHES))
		{
			pouchRunes.forEach((rune, amount) -> all.merge(rune, amount, Integer::sum));
		}
		Remembered.Seen kit = stored.get(Remembered.Storage.HUNTSMANS_KIT);
		if (kit != null && (carried.containsKey(ItemID.HUNTSMANS_KIT) || isIn(storages, Set.of(ItemID.HUNTSMANS_KIT))))
		{
			kit.getItems().forEach((item, amount) -> all.merge(item, amount, Integer::sum));
		}
		return toBuilder().carried(all).build();
	}

	/**
	 * What to take out of storages for an item: the item where one of them holds it, else the rune pouch or the
	 * huntsman's kit that holds it and lies in one of them. Empty where none does.
	 */
	public Optional<Integer> takenOutAs(int item, Collection<Remembered.Seen> storages)
	{
		if (storages.stream().anyMatch(storage -> storage.getItems().containsKey(item)))
		{
			return Optional.of(item);
		}
		Remembered.Seen kit = stored.get(Remembered.Storage.HUNTSMANS_KIT);
		Stream<Integer> holdingIt = Stream.concat(pouchRunes.containsKey(item) ? RUNE_POUCHES.stream() : Stream.empty(),
			kit != null && kit.getItems().containsKey(item) ? Stream.of(ItemID.HUNTSMANS_KIT) : Stream.empty());
		return holdingIt.filter(container -> isIn(storages, Set.of(container))).findFirst();
	}

	private static boolean isIn(Collection<Remembered.Seen> storages, Set<Integer> anyOf)
	{
		return storages.stream().anyMatch(storage -> !Collections.disjoint(storage.getItems().keySet(), anyOf));
	}

	public boolean isBankOpen()
	{
		return seenNow.contains(PlayerReader.BANK_OPEN);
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
}
