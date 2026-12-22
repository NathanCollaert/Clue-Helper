package com.cluehelper.route;

import com.cluehelper.player.PlayerState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import lombok.Value;

/** What the plugin reckons becomes of each item the player has when another player kills them, for the development panel. */
@Value
public final class ReckonedDeath
{
	private final List<Item> items;
	private final int kept;
	private final long cost;

	/**
	 * On the client thread: the prices are the client's.
	 *
	 * @param keptByTheGame how many pieces the game's own screen leaves, where it is open: it may show another prayer or
	 *                      skull than the player's settings
	 */
	public static ReckonedDeath of(Routes routes, PlayerState player, OptionalInt keptByTheGame)
	{
		int kept = keptByTheGame.orElseGet(routes.deathCosts::kept);
		Map<Integer, Integer> held = Risk.of(player, Map.of(), null, kept, 0).getHeld();
		Map<Integer, DeathCosts.Price> prices = routes.deathCosts.pricesOf(held.keySet().stream(), player);
		Risk risk = Risk.of(player, prices, null, kept, 0);
		Map<Integer, Integer> lost = risk.lostOf(held);
		List<Item> items = new ArrayList<>();
		held.forEach((item, amount) -> items.add(new Item(item, amount - lost.get(item), lost.get(item), prices.get(item).getLost(),
			prices.get(item).getKeptBy())));
		items.sort(Comparator.comparingLong((Item item) -> -item.getCostOfOne() * item.getLost()).thenComparingLong(item -> -item.getKeptBy()));
		return new ReckonedDeath(items, kept, risk.cost());
	}

	/** How many pieces a death leaves by the player's own skull and settings. */
	public static int keptBySettings(Routes routes)
	{
		return routes.deathCosts.kept();
	}

	@Value
	public static class Item
	{
		private final int id;
		private final int kept;
		private final int lost;
		private final long costOfOne;
		/** What the pieces that stay are chosen by. */
		private final long keptBy;
	}
}
