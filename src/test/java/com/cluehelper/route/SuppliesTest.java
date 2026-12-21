package com.cluehelper.route;

import static org.junit.Assert.assertEquals;

import com.cluehelper.ClueHelperConfig.SaveConsumables;
import com.cluehelper.MadeUpAccount;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Transport;
import com.cluehelper.player.Remembered;
import com.cluehelper.travel.Course;
import com.cluehelper.travel.FloodWithRowsTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;

public class SuppliesTest
{
	private static final int FEE_OF_JEWELLERY = 3;
	private static final Transport.Charge OF_A_GLORY = new Transport.Charge(
		Map.of(ItemID.AMULET_OF_GLORY_1, 1, ItemID.AMULET_OF_GLORY_4, 4), null);
	private static final Transport GLORY_TO_EDGEVILLE = teleport("Amulet of glory: Edgeville", null, OF_A_GLORY);
	private static final Transport GLORY_TO_DRAYNOR = teleport("Amulet of glory: Draynor", null, OF_A_GLORY);
	private static final Transport CHRONICLE = teleport("Chronicle", null, new Transport.Charge(null, "chronicle charges"));
	private static final Transport A_SPELL = teleport("A spell", List.of(
		new Condition.Has(List.of(ItemID.LAWRUNE), null, 1, false, false),
		new Condition.Has(List.of(ItemID.AIRRUNE, ItemID.DUSTRUNE), "air rune", 3, false, false)), null);

	@Test
	public void aChargeInAnItemsNameIsCountedAlongTheRouteSoOneChargeIsNotSpentTwice()
	{
		Route twoGloryTeleports = routeOf(GLORY_TO_EDGEVILLE, GLORY_TO_DRAYNOR);

		assertEquals(Optional.of(new Supplies.Unpaid(GLORY_TO_DRAYNOR, false)), carrying(Map.of(ItemID.AMULET_OF_GLORY_1, 1)).firstUnpaid(twoGloryTeleports));
		assertEquals(Optional.empty(), carrying(Map.of(ItemID.AMULET_OF_GLORY_1, 2)).firstUnpaid(twoGloryTeleports));
		assertEquals(Optional.empty(), carrying(Map.of(ItemID.AMULET_OF_GLORY_4, 1)).firstUnpaid(twoGloryTeleports));
	}

	@Test
	public void runesAreCountedOverTheirGroupAndAreNotTakenWhereTheSpellWasOpenWithoutThem()
	{
		Route twoCasts = routeOf(A_SPELL, A_SPELL);

		assertEquals("three air and three dust are two casts", Optional.empty(),
			carrying(Map.of(ItemID.LAWRUNE, 2, ItemID.AIRRUNE, 3, ItemID.DUSTRUNE, 3)).firstUnpaid(twoCasts));
		assertEquals(Optional.of(new Supplies.Unpaid(A_SPELL, false)), carrying(Map.of(ItemID.LAWRUNE, 2, ItemID.AIRRUNE, 5)).firstUnpaid(twoCasts));
		assertEquals("with no air rune at all a worn staff gave the air", Optional.empty(),
			carrying(Map.of(ItemID.LAWRUNE, 2)).firstUnpaid(twoCasts));
	}

	@Test
	public void scarcityAddsMoreToTheFeeTheFewerUsesAreLeftAndNothingForACountNobodyKnows()
	{
		assertEquals(0, carrying(Map.of(ItemID.AMULET_OF_GLORY_1, 1)).feeOf(GLORY_TO_EDGEVILLE, SaveConsumables.OFF));
		assertEquals(FEE_OF_JEWELLERY, carrying(Map.of(ItemID.AMULET_OF_GLORY_1, 1)).feeOf(GLORY_TO_EDGEVILLE, SaveConsumables.FLAT_FEE));
		assertEquals("the last charge", FEE_OF_JEWELLERY + 60, carrying(Map.of(ItemID.AMULET_OF_GLORY_1, 1)).feeOf(GLORY_TO_EDGEVILLE, SaveConsumables.SCARCITY));
		assertEquals("eight charges in two amulets", FEE_OF_JEWELLERY + 7, carrying(Map.of(ItemID.AMULET_OF_GLORY_4, 2)).feeOf(GLORY_TO_EDGEVILLE, SaveConsumables.SCARCITY));
		assertEquals("no plugin counts the Chronicle for this player", FEE_OF_JEWELLERY, carrying(Map.of()).feeOf(CHRONICLE, SaveConsumables.SCARCITY));
		assertEquals(5, remembering("chronicle charges", 5).usesLeft(CHRONICLE));
	}

	private static Supplies carrying(Map<Integer, Integer> items)
	{
		return new Supplies(MadeUpAccount.all().get(0).playerState().toBuilder().carried(items).worn(Map.of()).build(), null);
	}

	private static Supplies remembering(String name, int count)
	{
		return new Supplies(MadeUpAccount.all().get(0).playerState().toBuilder()
			.remembered(Map.of(name, new Remembered.Value(count, Remembered.Life.UNTIL_NEXT_CHECKED, 0)))
			.build(), null);
	}

	private static Route routeOf(Transport... moves)
	{
		return new Route(List.of(moves).stream()
			.map(move -> new Course.Stretch(List.of(), 0, move, List.of()))
			.collect(Collectors.toList()), Map.of(), null);
	}

	private static Transport teleport(String name, List<Condition.Has> usesUp, Transport.Charge charge)
	{
		return new Transport(name, null, null, FloodWithRowsTest.tile(100), null, null, null, 0, 1, usesUp, charge, FEE_OF_JEWELLERY);
	}
}
