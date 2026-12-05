package com.cluehelper;

import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.route.WildernessRisk;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.Value;
import net.runelite.client.game.ItemManager;
import net.runelite.client.util.AsyncBufferedImage;

/**
 * What the plugin's own risk count makes of what the player carries, sorted the way the game's Items Kept on Death
 * interface sorts it, for the dev panel to show beside the game's.
 */
final class WildernessRiskCheck
{
	@Value
	static class Item
	{
		String name;
		int count;
		/** What ranks it for the kept slots. */
		long rank;
		/** What the plugin counts it as costing; 0 for one kept or not lost. */
		long cost;
		AsyncBufferedImage image;
	}

	@Value
	static class Result
	{
		int wildernessLevel;
		int keptSlots;
		List<Item> kept;
		List<Item> grave;
		List<Item> lost;
		long risk;
		List<String> wouldBank;
	}

	private final ItemManager items;
	private final WildernessRisk risk;
	private final Supplier<PlayerSnapshot> player;

	WildernessRiskCheck(ItemManager items, WildernessRisk risk, Supplier<PlayerSnapshot> player)
	{
		this.items = items;
		this.risk = risk;
		this.player = player;
	}

	/** Client thread. Null while the risk limit is 0, which turns the count off. */
	Result check(int wildernessLevel)
	{
		PlayerSnapshot snapshot = player.get();
		WildernessRisk.AtRisk atRisk = risk.atRisk(snapshot, wildernessLevel);
		if (atRisk == null)
		{
			return null;
		}
		Map<Integer, Integer> keptUnits = atRisk.keptUnits(atRisk.getCarried());
		List<Item> kept = new ArrayList<>();
		List<Item> grave = new ArrayList<>();
		List<Item> lost = new ArrayList<>();
		for (Map.Entry<Integer, Integer> carried : snapshot.carriedItems().entrySet())
		{
			int itemId = carried.getKey();
			int keptHere = keptUnits.get(itemId);
			int notKept = carried.getValue() - keptHere;
			long cost = notKept * atRisk.getLossValues().get(itemId);
			long rank = atRisk.getRankValues().get(itemId);
			if (keptHere > 0)
			{
				kept.add(item(itemId, keptHere, rank, 0));
			}
			if (notKept == 0)
			{
				continue;
			}
			if (cost > 0)
			{
				lost.add(item(itemId, notKept, rank, cost));
			}
			else
			{
				boolean staysWithPlayer = atRisk.getAlwaysKept().contains(itemId) || isLocked(itemId);
				(staysWithPlayer ? kept : grave).add(item(itemId, notKept, rank, 0));
			}
		}
		long total = lost.stream().mapToLong(Item::getCost).sum();
		List<String> wouldBank = atRisk.toBank(itemId -> false).stream().map(itemId -> items.getItemComposition(itemId).getName())
			.collect(Collectors.toList());
		return new Result(wildernessLevel, atRisk.getKept(), kept, grave, lost, total, wouldBank);
	}

	private boolean isLocked(int itemId)
	{
		return items.getItemComposition(itemId).getName().contains(" (l)");
	}

	private Item item(int itemId, int count, long rank, long cost)
	{
		boolean stackable = items.getItemComposition(itemId).isStackable();
		return new Item(items.getItemComposition(itemId).getName(), count, rank, cost, items.getImage(itemId, count, stackable || count > 1));
	}
}
