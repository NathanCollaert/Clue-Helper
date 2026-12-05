package com.cluehelper.guide;

import com.cluehelper.Tables;
import com.cluehelper.route.BookScrolls;
import com.cluehelper.step.SubStep;
import com.cluehelper.transport.CatalogRow;
import java.util.*;
import java.util.stream.IntStream;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;
import com.cluehelper.step.SubStep.Kind;

/** The master scroll book's interface widget per scroll, and the bank stop before the Wilderness over the risk limit. */
public final class ScrollBook
{
	static final String BOOK_NAME = "master scroll book";
	static final String REMOVE_OPTION = "Remove";
	private static final String OPEN_OPTION = "Open";
	private static final String READ_OPTION = "Read";

	/** The book's widgets per scroll: later scrolls don't sit in entry, picture, charges, name order. */
	@Value
	public static class Scroll
	{
		String name;
		int entry;
		int picture;
		int charges;
		int title;

		/** The entry, picture, charges and name, whose menus all offer the scroll's options. */
		Set<Integer> widgets()
		{
			return Set.of(entry, picture, charges, title);
		}
	}

	private static final Map<String, Scroll> BY_NAME = Tables.byKey("scrolls",
		row -> new Scroll(row.getKey(), row.id(0), row.id(1), row.id(2), row.id(3)));

	private ScrollBook()
	{
	}

	/** The book's scroll a row teleports with, or null when the row is not a book teleport. */
	static Scroll scroll(CatalogRow row)
	{
		return row.getScroll() == null ? null : BY_NAME.get(row.getScroll());
	}

	private static boolean teleportsIntoWilderness(SubStep step)
	{
		return step.getKind() == Kind.TELEPORT && step.getRow() != null && BookScrolls.intoWilderness(step.getRow());
	}

	static boolean readsBookIntoWilderness(SubStep step)
	{
		return step.getKind() == Kind.TELEPORT && step.getRow() != null && BookScrolls.isTakenOutAtBank(step.getRow(), true);
	}

	/**
	 * The {@code deposit} made before the first teleport into the Wilderness, or walking in at the route's own bank stop;
	 * a route with none (one that starts in the Wilderness) keeps everything. With the book banked, its own teleport there
	 * reads the loose scroll, taken out with the bank closed (a click in the bank interface deposits). {@code takeOff},
	 * when not null, comes before the bank opens. Each sub-step is done by what is carried and whether the bank is open,
	 * so a new plan picks up where the player is.
	 */
	static List<SubStep> withBanked(List<SubStep> steps, SubStep deposit, SubStep takeOff, boolean bookBanked)
	{
		int teleportAt = IntStream.range(0, steps.size()).filter(i -> teleportsIntoWilderness(steps.get(i))).findFirst().orElse(steps.size());
		boolean walksIn = teleportAt == steps.size();
		if (walksIn && steps.stream().noneMatch(step -> step.getKind() == Kind.BANK))
		{
			return steps;
		}
		boolean bookRow = bookBanked && !walksIn && readsBookIntoWilderness(steps.get(teleportAt));
		List<SubStep> out = banked(steps, teleportAt, bookRow, deposit);
		if (takeOff != null)
		{
			out.add(Math.max(0, lastBefore(out, out.indexOf(deposit), Kind.BANK)), takeOff);
		}
		return List.copyOf(out);
	}

	/**
	 * The deposit before the teleport at {@code teleportAt}. Walking into the Wilderness, {@code teleportAt} is the route's
	 * end and its bank stop takes the deposit. At an open bank the route starts with its withdraw, which is then the stop:
	 * the deposit goes in before it, with no closing in between.
	 */
	private static List<SubStep> banked(List<SubStep> steps, int teleportAt, boolean bookRow, SubStep deposit)
	{
		List<SubStep> out = new ArrayList<>(steps);
		CatalogRow row = bookRow ? out.get(teleportAt).getRow() : null;
		if (bookRow)
		{
			String scroll = row.getScroll();
			out.set(teleportAt, out.get(teleportAt).toBuilder().text("Use: " + MenuLines.pickColoured(scroll + " scroll")).actItemNamed(scroll.toLowerCase(Locale.ROOT))
				.actOption(READ_OPTION).build());
		}
		int bank = lastBefore(out, teleportAt, Kind.BANK);
		int withdraw = lastBefore(out, teleportAt, Kind.WITHDRAW);
		boolean bookFromBank = withdraw >= 0 && out.get(withdraw).getBankItems().contains(BookScrolls.BOOK);
		WorldPoint bankTile = bank >= 0 ? out.get(bank).getWaypoint() : null;
		if (bookRow && (bookFromBank || bank < 0))
		{
			out.addAll(withdraw >= 0 ? withdraw + 1 : 0, List.of(takeOutAtOpenBank(row), bankAgain(bankTile), deposit, LegSteps.closeBank()));
			return out;
		}
		if (bank < 0 && withdraw >= 0)
		{
			out.addAll(withdraw, List.of(bankAgain(null), deposit));
			return out;
		}
		if (bank < 0)
		{
			out.addAll(0, List.of(bankAgain(null), deposit, LegSteps.closeBank()));
			return out;
		}
		out.add(bank + 1, deposit);
		if (bookRow)
		{
			out.add(bank, takeOut(row));
		}
		return out;
	}

	private static int lastBefore(List<SubStep> steps, int before, Kind kind)
	{
		for (int i = before - 1; i >= 0; i--)
		{
			if (steps.get(i).getKind() == kind)
			{
				return i;
			}
		}
		return -1;
	}

	/** Opens the book, then Remove on the scroll's entry; {@code row} is the book's teleport. */
	private static SubStep takeOut(CatalogRow row)
	{
		String scroll = row.getScroll();
		return SubStep.of(Kind.ACT, "Take out of the master scroll book:").items(List.of(scroll))
			.row(row).actItemNamed(BOOK_NAME).actOption(OPEN_OPTION)
			.carriedWhenDone(scroll.toLowerCase(Locale.ROOT)).done(SubStep.Done.ITEM_CARRIED).build();
	}

	/** A book just withdrawn is opened beside the open bank, where a click on an inventory item deposits it. */
	private static SubStep takeOutAtOpenBank(CatalogRow row)
	{
		return takeOut(row).toBuilder().detail("With the bank closed").build();
	}

	private static SubStep bankAgain(WorldPoint bank)
	{
		return LegSteps.openBank(bank).toBuilder().detail("Before the Wilderness").build();
	}
}
