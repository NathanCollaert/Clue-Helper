package com.cluehelper.campaign;

import com.cluehelper.guide.Guide;
import com.cluehelper.guide.Guide.*;
import com.cluehelper.model.*;
import com.cluehelper.player.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;
import lombok.*;
import net.runelite.api.ItemComposition;

/** What the player starts every step of a tier with, by item. */
@Value
class Kit
{
	Map<Integer, Integer> carried;
	Map<Integer, Integer> worn;
	Transport.Spellbook spellbook;

	/** What the player does first to have the kit, as the box says it at a bank. Empty once they have it. */
	Optional<Entry> firstChange(PlayerState player, Target bank, Guide guide, IntFunction<ItemComposition> itemOf)
	{
		Comparison now = new Comparison(player, itemOf);
		boolean isOpen = player.isBankOpen();
		Target toOpen = isOpen ? null : bank;
		Entry takeOff = entry(guide, Guide.Line.TAKE_OFF, null, Where.WORN, now.toTakeOff());
		Entry deposit = entry(guide, Guide.Line.DEPOSIT, toOpen, isOpen ? Where.INVENTORY : null, now.toDeposit());
		// While the bank is open a click in the inventory is marked as a deposit.
		Entry putOn = entry(guide, Guide.Line.PUT_ON, null, isOpen ? null : Where.INVENTORY, now.toPutOn());
		Entry withdraw = entry(guide, Guide.Line.WITHDRAW, toOpen, isOpen ? Where.BANK : null, now.toWithdraw());
		boolean isRoomNeededFirst = player.getFreeInventorySlots() == 0;
		return Stream.of(
				isRoomNeededFirst ? deposit : takeOff,
				isRoomNeededFirst ? takeOff : deposit,
				isRoomNeededFirst ? putOn : withdraw,
				isRoomNeededFirst ? withdraw : putOn)
			.filter(change -> !change.getPictures().isEmpty())
			.findFirst();
	}

	private static Entry entry(Guide guide, Guide.Line line, Target toOpen, Where where, List<Picture> pictures)
	{
		return new Entry(new SubStep(guide.lineOf(line), toOpen, null, null), pictures, where);
	}

	/** Compares by kind: a ring of dueling with fewer charges is still one, an amulet of glory without any is not. */
	@RequiredArgsConstructor
	private final class Comparison
	{
		private final PlayerState player;
		private final IntFunction<ItemComposition> itemOf;

		private List<Picture> toDeposit()
		{
			return pictures(player.getCarried(), item -> wantedInTheInventory(item) > 0 && isStackable(item) ? 0
				: Math.min(player.getCarried().get(item), count(player.getCarried(), item) - wantedInTheInventory(item)));
		}

		private List<Picture> toTakeOff()
		{
			return pictures(player.getWorn(), item -> count(worn, item) == 0 ? 1 : 0);
		}

		private List<Picture> toPutOn()
		{
			return pictures(player.getCarried(), item -> count(player.getWorn(), item) < count(worn, item)
				&& count(player.getCarried(), item) > count(carried, item) ? 1 : 0);
		}

		private List<Picture> toWithdraw()
		{
			Map<Integer, Integer> all = new LinkedHashMap<>(worn);
			carried.forEach((item, amount) -> all.merge(item, amount, Integer::sum));
			return pictures(all, item -> hasEnoughOfAStack(item, all) ? 0 : wantedInTheInventory(item) - count(player.getCarried(), item)).stream()
				.map(picture -> new Picture(asBanked(picture.getItem()), picture.getCount(), picture.getWanted(), picture.getLeft()))
				.collect(Collectors.toList());
		}

		/** A stack is filled up once half of it is gone, not for every rune cast. */
		private boolean hasEnoughOfAStack(int item, Map<Integer, Integer> all)
		{
			return isStackable(item) && 2 * (count(player.getCarried(), item) + count(player.getWorn(), item)) >= count(all, item);
		}

		/** What is to be worn is in the inventory first. */
		private int wantedInTheInventory(int item)
		{
			return count(carried, item) + Math.max(0, count(worn, item) - count(player.getWorn(), item));
		}

		private int asBanked(int item)
		{
			Remembered.Seen bank = player.getStored().get(Remembered.Storage.BANK);
			return bank == null || bank.getItems().containsKey(item) ? item
				: bank.getItems().keySet().stream().filter(banked -> kindOf(banked).equals(kindOf(item))).findFirst().orElse(item);
		}

		private List<Picture> pictures(Map<Integer, Integer> items, IntUnaryOperator left)
		{
			return items.keySet().stream()
				.filter(item -> left.applyAsInt(item) > 0)
				.map(item -> new Picture(item, left.applyAsInt(item) == 1 ? null : String.valueOf(left.applyAsInt(item)), left.applyAsInt(item), left.applyAsInt(item)))
				.collect(Collectors.toList());
		}

		private int count(Map<Integer, Integer> items, int ofTheKindOf)
		{
			String kind = kindOf(ofTheKindOf);
			return items.entrySet().stream().filter(item -> kindOf(item.getKey()).equals(kind)).mapToInt(Map.Entry::getValue).sum();
		}

		private boolean isStackable(int item)
		{
			return itemOf.apply(item).isStackable();
		}

		/** A noted item has the name of the item itself. */
		private String kindOf(int item)
		{
			return itemOf.apply(item).getName().replaceAll("\\(\\d+\\)$", "(#)") + itemOf.apply(item).getNote();
		}
	}
}
