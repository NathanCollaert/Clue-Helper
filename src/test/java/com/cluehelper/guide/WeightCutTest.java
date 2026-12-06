package com.cluehelper.guide;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.runelite.api.EquipmentInventorySlot;
import org.junit.Test;

public class WeightCutTest
{
	private static final int BODY = EquipmentInventorySlot.BODY.getSlotIdx();
	private static final int LEGS = EquipmentInventorySlot.LEGS.getSlotIdx();
	private static final int BOOTS = EquipmentInventorySlot.BOOTS.getSlotIdx();

	private static final WeightCut.Item RUNE_PLATEBODY = new WeightCut.Item(1, 9.07);
	private static final WeightCut.Item SPADE = new WeightCut.Item(2, 1.81);
	private static final WeightCut.Item ANCHOR = new WeightCut.Item(3, 10.0);
	private static final WeightCut.Item LOGS = new WeightCut.Item(4, 2.0);
	private static final WeightCut.Piece GRACEFUL_TOP = new WeightCut.Piece(11, 5.0);
	private static final WeightCut.Piece GRACEFUL_LEGS = new WeightCut.Piece(12, 6.0);
	private static final WeightCut.Piece GRACEFUL_BOOTS = new WeightCut.Piece(13, 4.0);

	@Test
	public void picksTheFewestChangesThenTheLargestSaving()
	{
		// One deposit of the anchor beats the two changes of swapping the platebody for a Graceful top
		assertCut(List.of(3), List.of(), WeightCut.pick(8, List.of(ANCHOR, SPADE), Map.of(BODY, RUNE_PLATEBODY), Map.of(BODY, GRACEFUL_TOP)));
		// Of two single changes, the one that saves the most
		assertCut(List.of(), List.of(12), WeightCut.pick(5.5, List.of(SPADE), Map.of(), Map.of(LEGS, GRACEFUL_LEGS, BOOTS, GRACEFUL_BOOTS)));
		// Two changes either way: the swap saves 14 kg, the platebody and the logs deposited only 11
		assertCut(List.of(1), List.of(11), WeightCut.pick(13, List.of(LOGS, SPADE), Map.of(BODY, RUNE_PLATEBODY), Map.of(BODY, GRACEFUL_TOP)));
	}

	@Test
	public void aCarriedPieceIsPutOnOrDepositedNotBoth()
	{
		WeightCut.Item carriedTop = new WeightCut.Item(GRACEFUL_TOP.getItemId(), 5.0);
		WeightCut.Piece carriedTopPutOn = new WeightCut.Piece(GRACEFUL_TOP.getItemId(), 10.0);
		assertCut(List.of(4, 2), List.of(11),
			WeightCut.pick(12, List.of(carriedTop, LOGS, SPADE), Map.of(), Map.of(BODY, carriedTopPutOn)));
	}

	@Test
	public void nothingWhenEverythingTogetherIsNotEnough()
	{
		assertFalse(WeightCut.pick(30, List.of(SPADE), Map.of(BODY, RUNE_PLATEBODY), Map.of(BODY, GRACEFUL_TOP)).isPresent());
	}

	private static void assertCut(List<Integer> deposit, List<Integer> equip, Optional<WeightCut.Cut> cut)
	{
		assertEquals(deposit, cut.orElseThrow().getDeposit());
		assertEquals(equip, cut.orElseThrow().getEquip());
	}
}
