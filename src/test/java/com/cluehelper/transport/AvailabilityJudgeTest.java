package com.cluehelper.transport;

import static org.junit.Assert.assertEquals;

import com.cluehelper.player.Charge;
import com.cluehelper.player.Loadouts;
import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.player.PlayerSnapshot.UnknownVars;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** The judge's quiet branches: a wrong verdict drops a teleport from every route, or offers one the player can't use. */
public class AvailabilityJudgeTest
{
	private static final long NOW = 1010;
	private static final int GLORY_4 = 1712;
	private static final int GLORY_1 = 1706;
	private static final int GLORY_2 = 1708;
	private static final int DRAMEN_STAFF = 772;
	private static final int DIARY_VARBIT = 4498;
	private static final PlayerSnapshot NOBODY = PlayerSnapshot.builder().build();

	private final RequirementParser parser = new RequirementParser();
	private final AvailabilityEngine engine = new AvailabilityEngine(Loadouts.runeModel(), id -> "item " + id);

	@Test
	public void judgesEachQuietBranch()
	{
		PlayerSnapshot gloryBoth = NOBODY.toBuilder().inventory(Map.of(GLORY_4, 1)).worn(Map.of(GLORY_4, 1)).build();
		PlayerSnapshot twoGlories = NOBODY.toBuilder().inventory(Map.of(GLORY_1, 1, GLORY_2, 1)).build();
		Object[][] cases = {
			{"unread var", cells("Varbits", "4480=1"), NOBODY, "no varbit 4480 = 1: not read"},
			{"unknown var fails", cells("Varbits", "4480=1"), NOBODY.toBuilder().unknownVars(UnknownVars.FAIL).build(), "no varbit 4480 = 1"},
			{"unknown var passes", cells("Varbits", "4480=1"), NOBODY.toBuilder().unknownVars(UnknownVars.PASS).build(), "yes []"},
			{"var read and wrong", cells("Varbits", "4480=1"), NOBODY.toBuilder().varbits(Map.of(4480, 0)).build(), "no varbit 4480 = 1 (is 0)"},
			{"cooldown running", cells("VarPlayers", "892@30"), NOBODY.toBuilder().varps(Map.of(892, 1000)).build(),
				"no on cooldown, 21 min left, from 1031"},
			{"cooldown over", cells("VarPlayers", "892@30"), NOBODY.toBuilder().varps(Map.of(892, 979)).build(), "yes []"},
			{"worn-only takes the worn one", items(item(GLORY_4), true, null), gloryBoth, "yes [1x1712@worn]"},
			{"carried takes the inventory's", items(item(GLORY_4), false, null), gloryBoth, "yes [1x1712@inventory]"},
			{"rune pouch", cells("Items", "LAW_RUNE=1"), NOBODY.toBuilder().pouch(Map.of(563, 5)).build(), "yes [1x563@rune_pouch]"},
			{"fewest charges first", cells("Items", "1706=1||1708=1", "Consumable", "T"),
				twoGlories.toBuilder().charges(Map.of(GLORY_1, new Charge(5), GLORY_2, new Charge(2))).build(), "yes [1x1708@inventory]"},
			{"an emptied item is passed over", cells("Items", "1706=1||1708=1", "Consumable", "T"),
				twoGlories.toBuilder().charges(Map.of(GLORY_1, new Charge(5), GLORY_2, new Charge(0))).build(), "yes [1x1706@inventory]"},
			{"carried before banked", cells("Items", "1706=1||1708=1"),
				NOBODY.toBuilder().bank(Map.of(GLORY_1, 1)).inventory(Map.of(GLORY_2, 1)).build(), "yes [1x1708@inventory]"},
			{"waived", items(item(DRAMEN_STAFF), false, diary()), NOBODY.toBuilder().varbits(Map.of(DIARY_VARBIT, 1)).build(), "yes []"},
			{"not waived", items(item(DRAMEN_STAFF), false, diary()), NOBODY.toBuilder().varbits(Map.of(DIARY_VARBIT, 0)).build(),
				"no needs item 772"},
		};
		List<String> failures = new ArrayList<>();
		for (Object[] c : cases)
		{
			CatalogRow row = CatalogRow.builder().name((String) c[0]).category(Category.ITEM).requirements((Requirements) c[1]).build();
			String actual = verdict(engine.judge(row, (PlayerSnapshot) c[2], NOW));
			if (!actual.equals(c[3]))
			{
				failures.add(c[0] + ": expected '" + c[3] + "', got '" + actual + "'");
			}
		}
		assertEquals("", String.join("\n", failures));
	}

	private Requirements cells(String... columnsAndCells)
	{
		Map<String, String> cells = new HashMap<>();
		for (int i = 0; i < columnsAndCells.length; i += 2)
		{
			cells.put(columnsAndCells[i], columnsAndCells[i + 1]);
		}
		return parser.parse(cells);
	}

	private static Requirements items(ItemClause.Branch branch, boolean mustBeWorn, VarCheck waivedBy)
	{
		return Requirements.builder().items(List.of(new ItemClause(List.of(branch), mustBeWorn, waivedBy))).build();
	}

	private static ItemClause.Branch item(int id)
	{
		return new ItemClause.Branch(List.of(id), 1, null, null, null);
	}

	private static VarCheck diary()
	{
		return new VarCheck(VarCheck.Kind.VARBIT, DIARY_VARBIT, VarCheck.Op.EQUAL, 1);
	}

	private static String verdict(RowAvailability judged)
	{
		String from = judged.getPassesFrom() == Long.MAX_VALUE ? "" : ", from " + judged.getPassesFrom();
		return (judged.isAvailable() ? "yes " + judged.getWitness() : "no " + String.join("; ", judged.getWhyNot())) + from;
	}
}
