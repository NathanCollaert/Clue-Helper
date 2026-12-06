package com.cluehelper.guide;

import java.util.*;
import java.util.stream.*;
import lombok.Value;
import static java.util.stream.Collectors.*;

/**
 * The fewest changes at the bank that bring the player under a way in's weight limit, and of those the one that saves
 * the most. A carried or worn item deposited is one change, a weight-reducing piece put on in an empty slot is one, and
 * one put on over a worn item is two, as that item is deposited first.
 */
final class WeightCut
{
	private static final Cut NONE = new Cut(List.of(), List.of(), 0);

	@Value
	static class Item
	{
		int itemId;
		double weight;
	}

	/** A weight-reducing piece, and the kg putting it on takes off: its worn weight, and its carried one if carried. */
	@Value
	static class Piece
	{
		int itemId;
		double saving;
	}

	@Value
	static class Cut
	{
		List<Integer> deposit;
		/** The pieces to put on, withdrawn first unless carried. */
		List<Integer> equip;
		double saving;
	}

	@Value
	private static class Option
	{
		int changes;
		Cut cut;
	}

	private WeightCut()
	{
	}

	/**
	 * Empty when nothing saves more than {@code over} kg. {@code worn} holds, by slot, the worn items that may be
	 * deposited; {@code pieces}, by slot, the best owned piece for each slot the step leaves free and empty or held by
	 * one of those.
	 */
	static Optional<Cut> pick(double over, List<Item> carried, Map<Integer, Item> worn, Map<Integer, Piece> pieces)
	{
		Set<Integer> pieceIds = pieces.values().stream().map(Piece::getItemId).collect(toSet());
		Map<Integer, Item> carriedById = carried.stream().collect(toMap(Item::getItemId, item -> item));
		List<List<Option>> choices = carried.stream().filter(item -> !pieceIds.contains(item.itemId))
			.map(item -> List.of(deposit(item))).collect(toList());
		Stream.concat(worn.keySet().stream(), pieces.keySet().stream()).distinct().sorted().forEach(slot -> choices.add(
			slotOptions(worn.get(slot), pieces.get(slot), pieces.containsKey(slot) ? carriedById.get(pieces.get(slot).itemId) : null)));
		Map<Integer, Cut> bestByChanges = new TreeMap<>(Map.of(0, NONE));
		for (List<Option> options : choices)
		{
			Map<Integer, Cut> next = new TreeMap<>(bestByChanges);
			bestByChanges.forEach((changes, cut) -> options.forEach(option ->
				next.merge(changes + option.changes, plus(cut, option.cut), WeightCut::larger)));
			bestByChanges = next;
		}
		return bestByChanges.values().stream().filter(cut -> cut.saving > over).findFirst();
	}

	/**
	 * A slot's worn item deposited, or a piece put on there, over the worn item if there is one. A carried piece is a
	 * choice of the slot too, so it is either put on or deposited, never counted for both.
	 */
	private static List<Option> slotOptions(Item worn, Piece piece, Item carriedPiece)
	{
		List<Option> options = new ArrayList<>();
		if (worn != null)
		{
			options.add(deposit(worn));
		}
		if (piece != null)
		{
			options.add(worn == null ? new Option(1, new Cut(List.of(), List.of(piece.itemId), piece.saving))
				: new Option(2, new Cut(List.of(worn.itemId), List.of(piece.itemId), worn.weight + piece.saving)));
		}
		if (carriedPiece != null)
		{
			options.add(deposit(carriedPiece));
			if (worn != null)
			{
				options.add(new Option(2, plus(deposit(worn).cut, deposit(carriedPiece).cut)));
			}
		}
		return options;
	}

	private static Option deposit(Item item)
	{
		return new Option(1, new Cut(List.of(item.itemId), List.of(), item.weight));
	}

	private static Cut plus(Cut a, Cut b)
	{
		return new Cut(concat(a.deposit, b.deposit), concat(a.equip, b.equip), a.saving + b.saving);
	}

	/** Of equal savings the one kept first: the options come in a fixed order, so each plan picks the same cut. */
	private static Cut larger(Cut kept, Cut found)
	{
		return found.saving > kept.saving ? found : kept;
	}

	private static List<Integer> concat(List<Integer> a, List<Integer> b)
	{
		return Stream.concat(a.stream(), b.stream()).collect(toUnmodifiableList());
	}
}
