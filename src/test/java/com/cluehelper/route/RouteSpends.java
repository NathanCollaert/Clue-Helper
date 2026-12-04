package com.cluehelper.route;

import com.cluehelper.player.Book;
import com.cluehelper.player.Container;
import com.cluehelper.player.ItemUse;
import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.transport.CatalogRow;
import com.cluehelper.transport.RowAvailability;
import com.cluehelper.transport.Spend;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What a route spends and the book it ends on, read from its legs as the planner counts them. */
public final class RouteSpends
{
	private RouteSpends()
	{
	}

	/** Keyed like {@code item:1712}, {@code charge:1706}, {@code cooldown:892} or {@code cape}, in the order the legs spend them. */
	public static Map<String, Integer> spent(PlanInput input, Route route)
	{
		Map<String, Integer> spent = new LinkedHashMap<>();
		PlayerSnapshot at = route.isOpenBankStart() ? input.getBanked() : input.getPlayer();
		for (Leg leg : route.getLegs())
		{
			if (leg.getKind() == Leg.Kind.BANK)
			{
				at = input.getBanked();
			}
			if (leg.getRow() != null)
			{
				tally(input, leg.getRow(), leg.getRow().getSpends(), at, spent);
			}
			if (leg.getChange() != null)
			{
				CatalogRow asRow = CatalogRow.builder().name(leg.getChange().getName()).requirements(leg.getChange().getRequirements()).build();
				tally(input, asRow, leg.getChange().getSpends(), at, spent);
			}
			if (leg.getLanding() != null)
			{
				tally(input, leg.getLanding(), leg.getLanding().getSpends(), at, spent);
			}
		}
		return spent;
	}

	/** Lunar while a Spellbook Swap is still pending at the end, as the swap reverts to it. */
	public static Book endBook(PlanInput input, Route route)
	{
		List<Leg> legs = route.getLegs();
		if (legs.isEmpty())
		{
			return route.getStartBook();
		}
		boolean pending = input.getPlayer().getSpellbook() != null && input.getPlayer().getSpellbook().isPendingRevert();
		for (Leg leg : legs)
		{
			pending = leg.getKind() == Leg.Kind.SWAP_TELEPORT || pending && leg.getKind() != Leg.Kind.SPELLBOOK_CHANGE;
		}
		return pending ? Book.LUNAR : legs.get(legs.size() - 1).getBookAfter();
	}

	private static void tally(PlanInput input, CatalogRow row, List<Spend> spends, PlayerSnapshot player, Map<String, Integer> spent)
	{
		RowAvailability judged = input.getEngine().judge(row, player.toBuilder().wildernessLevel(0).build(), input.getNowMinutes());
		for (Spend spend : spends)
		{
			switch (spend.getKind())
			{
				case RUNES:
				case ITEM:
					for (ItemUse use : judged.getWitness())
					{
						if (use.getContainer() != Container.WORN)
						{
							spent.merge("item:" + use.getItemId(), use.getQuantity(), Integer::sum);
						}
					}
					break;
				case CHARGE:
					judged.getWitness().forEach(use -> spent.merge("charge:" + use.getItemId(), 1, Integer::sum));
					break;
				case COOLDOWN:
					spent.merge("cooldown:" + spend.getVar(), 1, Integer::sum);
					break;
				case DAILY:
					spent.merge("daily:" + spend.getVar(), 1, Integer::sum);
					break;
				default:
					spent.merge("cape", 1, Integer::sum);
			}
		}
	}
}
