package com.cluehelper.route;

import com.cluehelper.player.*;
import com.cluehelper.transport.CatalogRow;
import net.runelite.api.gameval.ItemID;

/**
 * Over the Wilderness risk limit, items are banked before going in: a scroll for a Wilderness landing is taken out of
 * the master scroll book first, and any teleport into the Wilderness waits for the bank stop. In the bank interface a
 * click on an inventory item deposits it, so the scroll comes out with the bank closed.
 */
public final class BookScrolls
{
	public static final int BOOK = ItemID.BOOKOFSCROLLS_CHARGED;
	/** Close the bank, open the book, take the scroll out, open the bank again, deposit the book. */
	static final int TAKE_OUT_TICKS = 6;
	static final int DEPOSIT_TICKS = 1;

	private BookScrolls()
	{
	}

	/** Only a route that can stop at the bank banks first: one where the bank counts, seen and in use. */
	public static boolean banksFirst(PlannerSettings settings, PlayerSnapshot banked)
	{
		return settings.isBankBeforeWilderness() && settings.isBankEdge() && banked != null;
	}

	public static boolean isTakenOutAtBank(CatalogRow row, boolean banksFirst)
	{
		return banksFirst && row.getScroll() != null && intoWilderness(row);
	}

	public static boolean intoWilderness(CatalogRow row)
	{
		return PositionRules.wildernessLevel(row.getDestination()) > 0;
	}
}
