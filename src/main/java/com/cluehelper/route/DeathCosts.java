package com.cluehelper.route;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.data.BakedFile;
import com.cluehelper.player.PlayerState;
import java.util.*;
import java.util.stream.*;
import javax.inject.*;
import lombok.Value;
import net.runelite.api.*;
import net.runelite.client.game.ItemManager;

/** What losing an item to another player costs, and how many a death leaves. Every price is the client's, for the client thread. */
@Singleton
public class DeathCosts
{
	private static final String COSTS_FILE = "death-costs";
	private static final int KEPT_WITHOUT_A_SKULL = 3;
	/** Over the head of a player who loses no more for it: the Fight Pits' champion, and anyone on a high-risk world. */
	private static final Set<Integer> NOT_SKULLED = Set.of(SkullIcon.NONE, SkullIcon.SKULL_FIGHT_PIT, SkullIcon.SKULL_HIGH_RISK);

	@Inject
	Client client;

	@Inject
	ItemManager itemManager;

	@Inject
	ClueHelperConfig config;

	/** The items that cost something else than the client's price. */
	final Map<Integer, Row> rowByItem = new HashMap<>();

	@Inject
	void init(BakedFile bakedFile)
	{
		bakedFile.load(COSTS_FILE, Row.class).forEach(row -> row.items.forEach(item -> rowByItem.put(item, row)));
	}

	/** The most valuable of what is carried and worn that a death leaves the player, counted a piece at a time. */
	int kept()
	{
		boolean protects = config.protectItem() && !client.getWorldType().contains(WorldType.HIGH_RISK);
		return (NOT_SKULLED.contains(client.getLocalPlayer().getSkullIcon()) ? KEPT_WITHOUT_A_SKULL : 0) + (protects ? 1 : 0);
	}

	/** The price of each item, a rune pouch's, a scroll book's and a quiver's with all that is in it. */
	Map<Integer, Price> pricesOf(Stream<Integer> items, PlayerState player)
	{
		return items.distinct().collect(Collectors.toMap(item -> item, item -> priceOf(item, player)));
	}

	private Price priceOf(int item, PlayerState player)
	{
		Row row = rowByItem.get(item);
		long byAlchemy = alchemyValueOf(item);
		if (row == null)
		{
			long price = clientPriceOf(item);
			return new Price(price > 0 ? price : byAlchemy, price, false);
		}
		long runes = PlayerState.RUNE_POUCHES.contains(item)
			? player.getPouchRunes().entrySet().stream().mapToLong(rune -> clientPriceOf(rune.getKey()) * rune.getValue()).sum() : 0;
		long inside = row.inside.entrySet().stream().mapToLong(held -> clientPriceOf(held.getValue()) * player.varbit(held.getKey())).sum();
		return new Price(row.keptAs == null ? byAlchemy : priceOfAll(row.keptAs), row.coins + priceOfAll(row.drops) + runes + inside + ammunitionIn(row, player), row.takesNoPlace);
	}

	private long ammunitionIn(Row row, PlayerState player)
	{
		int amount = row.ammunition == null ? 0 : player.varp(row.ammunition.amountVarp);
		return amount == 0 ? 0 : clientPriceOf(player.varp(row.ammunition.itemVarp)) * amount;
	}

	/** Its high alchemy value where players can trade an item that the client has no price of. */
	long clientPriceOf(int item)
	{
		long price = itemManager.getItemPrice(item);
		return price > 0 || !itemManager.getItemComposition(item).isTradeable() ? price : alchemyValueOf(item);
	}

	long alchemyValueOf(int item)
	{
		return itemManager.getItemComposition(item).getHaPrice();
	}

	private long priceOfAll(List<Integer> items)
	{
		return items.stream().mapToLong(this::clientPriceOf).sum();
	}

	@Value
	static class Price
	{
		static final Price NONE = new Price(0, 0, false);

		/** What the items a death leaves are chosen by, the highest first. */
		long keptBy;
		/** What one costs once lost: its price, or the coins that make it whole. */
		long lost;
		/** Whether it is none of the pieces a death leaves for their value: it always goes, or always stays. */
		boolean takesNoPlace;
	}

	@Value
	public static class Row
	{
		List<Integer> items;
		int coins;
		/** What the killer gets of it, at its own price. */
		List<Integer> drops;
		boolean takesNoPlace;
		/** The items whose price it is kept by, none for what is kept last. Null for its own high alchemy value. */
		List<Integer> keptAs;
		/** What it holds and loses with it, by the varbit that counts it. */
		Map<Integer, Integer> inside;
		/** What a quiver holds and loses with it. Null for anything else. */
		Ammunition ammunition;
	}

	/** Ammunition of any kind, by the varps that hold which item it is and how many. */
	@Value
	public static class Ammunition
	{
		int itemVarp;
		int amountVarp;
	}
}
