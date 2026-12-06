package com.cluehelper.guide;

import java.util.*;
import java.util.regex.Pattern;
import javax.inject.*;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;
import static com.cluehelper.player.FairyCode.*;

@Singleton
class FairyDials
{
	private static final int LOG_COMPONENTS_PER_CODE = 2;
	private static final Pattern NOT_A_LETTER = Pattern.compile("[^A-Za-z]");
	private static final int[] VARBITS = {VarbitID.FAIRYRING_1, VarbitID.FAIRYRING_2, VarbitID.FAIRYRING_3};

	@Inject
	Client client;

	/** {@code letters} as {@link #letters} gives them. */
	boolean isDialled(String letters)
	{
		for (int dial = 0; dial < COUNT; dial++)
		{
			if (turnsToFront(dial, letters.charAt(dial)) != 0)
			{
				return false;
			}
		}
		return true;
	}

	static String letters(String code)
	{
		String letters = code == null ? "" : NOT_A_LETTER.matcher(code).replaceAll("").toUpperCase(Locale.ROOT);
		if (letters.length() != COUNT)
		{
			return null;
		}
		for (int dial = 0; dial < COUNT; dial++)
		{
			if (varbitWithLetterAtFront(dial, letters.charAt(dial)) < 0)
			{
				return null;
			}
		}
		return letters;
	}

	/**
	 * The travel log row a fairy code target is dialled from: a chain's codes from the Fairy Queen's hideout row, which
	 * turns the dials to the chain's next code (most of them have no row of their own), else the code's own row.
	 */
	static int logRow(MenuTarget target, String letters)
	{
		return target.getLineName() != null ? InterfaceID.FairyringsLog.HIDEOUT : logRow(letters);
	}

	/**
	 * The row the travel log shows for a fairy code target. A favourite code's own row is hidden: the favourites at the
	 * top of the list show it, named by its code. Null while the log is closed.
	 */
	Widget shownLogRow(MenuTarget target, String letters)
	{
		Widget row = client.getWidget(logRow(target, letters));
		Widget favourites = client.getWidget(InterfaceID.FairyringsLog.FAVES);
		Widget[] shown = favourites == null ? null : favourites.getStaticChildren();
		if (row == null || !row.isSelfHidden() || shown == null)
		{
			return row;
		}
		return Arrays.stream(shown).filter(favourite -> letters.equals(letters(Text.removeTags(favourite.getName())))).findFirst()
			.orElse(row);
	}

	/**
	 * The game draws a row's code at the row's height: in the list as its dynamic children, among the favourites as a
	 * text beside the row.
	 */
	static List<Widget> codeBeside(Widget row)
	{
		Widget parent = row.getParent();
		if (parent == null)
		{
			return List.of();
		}
		List<Widget> beside = new ArrayList<>();
		for (Widget drawn : Widgets.orNone(parent.getDynamicChildren()))
		{
			if (drawn.getOriginalY() == row.getOriginalY())
			{
				beside.add(drawn);
			}
		}
		for (Widget laidOut : Widgets.orNone(parent.getStaticChildren()))
		{
			if (laidOut != row && laidOut.getOriginalY() == row.getOriginalY() && Widgets.hasText(laidOut))
			{
				beside.add(laidOut);
			}
		}
		return beside;
	}

	/** The travel log row of a code: every code in alphabetical order from AIP, each followed by its favourite star. */
	static int logRow(String letters)
	{
		int index = 0;
		for (int dial = 0; dial < COUNT; dial++)
		{
			index = index * LETTERS_PER_DIAL + LETTERS.indexOf(letters.charAt(dial)) - dial * LETTERS_PER_DIAL;
		}
		return InterfaceID.FairyringsLog.AIP + LOG_COMPONENTS_PER_CODE * index;
	}

	/**
	 * Each dial's varbit counts its letters in the order they reach the front turning clockwise: A, D, C, B (I, L, K, J;
	 * P, S, R, Q). -1 when the letter isn't on that dial.
	 */
	private static int varbitWithLetterAtFront(int dial, char letter)
	{
		int onDial = LETTERS.indexOf(letter) - dial * LETTERS_PER_DIAL;
		return onDial < 0 || onDial >= LETTERS_PER_DIAL ? -1 : (LETTERS_PER_DIAL - onDial) % LETTERS_PER_DIAL;
	}

	private int turnsToFront(int dial, char letter)
	{
		return Math.floorMod(varbitWithLetterAtFront(dial, letter) - client.getVarbitValue(VARBITS[dial]), LETTERS_PER_DIAL);
	}
}
