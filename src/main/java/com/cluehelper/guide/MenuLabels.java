package com.cluehelper.guide;

import com.cluehelper.Tables;
import java.util.*;
import java.util.regex.*;

/**
 * Text matching is only for lines no script argument identifies: the nexus and the jewellery box are matched by struct
 * id and index instead, because better-teleport-menu rewrites their text.
 */
final class MenuLabels
{
	private static final Set<String> TELEPORT_LIST_OPENERS = Set.copyOf(Tables.keys("teleport list openers"));
	/** Options of teleport items that don't teleport. */
	private static final Set<String> NOT_TELEPORTS = Set.copyOf(Tables.keys("not teleports"));
	/** Catalog (Shortest Path) labels that the worn Max cape's options name differently. */
	private static final Map<String, String> GAME_NAMES = Tables.byKey("max cape game names", Tables.Row::text);
	private static final Pattern APOSTROPHE = Pattern.compile("['’]");
	private static final Pattern TAGS = Pattern.compile("<[^>]*>");
	private static final Pattern KEY_BRACKET = Pattern.compile("^\\[[^]]*]\\s*");
	private static final Pattern KEY_PREFIX = Pattern.compile("^([0-9A-Z])\\s*[.:]\\s+");
	private static final Pattern ALIAS = Pattern.compile("\\s*\\([^)]*\\)\\s*$");
	private static final Pattern NOT_WORD = Pattern.compile("[^a-z0-9]+");
	private static final int SHORTEST_PARTIAL = 4;
	private static final String TELEPORT_SUFFIX = " teleport";
	private static final String RING_PREFIX = "ring ";
	private static final String RENAMED_RING_PREFIX = "RING-";

	private MenuLabels()
	{
	}

	/**
	 * An item with one destination names no option in its row (it may be "Invoke" or "Teleport"), so any option that is
	 * an action of its own is its teleport: with one destination there is no list to open.
	 */
	static boolean isOwnTeleport(String option)
	{
		return option != null && !NOT_TELEPORTS.contains(normalise(option));
	}

	public static String normalise(String text)
	{
		if (text == null)
		{
			return "";
		}
		String plain = TAGS.matcher(text).replaceAll("").trim();
		plain = KEY_BRACKET.matcher(plain).replaceFirst("");
		plain = KEY_PREFIX.matcher(plain).replaceFirst("");
		plain = ALIAS.matcher(plain).replaceFirst("");
		plain = APOSTROPHE.matcher(plain).replaceAll("");
		return NOT_WORD.matcher(plain.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
	}

	public static boolean matches(String line, String label)
	{
		return same(line, label) || same(withoutRegionPrefix(line), label);
	}

	/** Diary Masters lines name the region first: the master is after the last colon. */
	private static String withoutRegionPrefix(String line)
	{
		int lastColon = line == null ? -1 : line.lastIndexOf(':');
		return lastColon > 0 ? line.substring(lastColon + 1) : null;
	}

	/** A prefix matches plurals ("Black chinchompas"), never a name inside another. */
	private static boolean same(String line, String label)
	{
		String shown = normalise(line);
		String wanted = normalise(label);
		if (shown.isEmpty() || wanted.isEmpty())
		{
			return false;
		}
		String gameName = GAME_NAMES.get(wanted);
		if (gameName != null && shown.equals(gameName))
		{
			return true;
		}
		if (shown.equals(wanted) || namesPlaceOf(shown, wanted))
		{
			return true;
		}
		return Math.min(shown.length(), wanted.length()) >= SHORTEST_PARTIAL
			&& (shown.startsWith(wanted) || wanted.startsWith(shown))
			|| startsWithWord(shown, wanted) || startsWithWord(wanted, shown);
	}

	/** A short name that is the label's first word. */
	private static boolean startsWithWord(String label, String word)
	{
		return label.startsWith(word + " ");
	}

	/** An item option of a place's words and then Teleport, for a catalog label that has all those words. */
	private static boolean namesPlaceOf(String option, String label)
	{
		if (!option.endsWith(TELEPORT_SUFFIX) || option.length() == TELEPORT_SUFFIX.length())
		{
			return false;
		}
		List<String> words = List.of(label.split(" "));
		return words.containsAll(List.of(option.substring(0, option.length() - TELEPORT_SUFFIX.length()).split(" ")));
	}

	/**
	 * The diary cape's sub-menu and list name a line differently but keep the hotkey order, so a
	 * label's hotkey gives its line, or -1.
	 */
	static int hotkeyIndex(String label)
	{
		Matcher key = label == null ? null : KEY_PREFIX.matcher(label.trim());
		return key != null && key.find() ? MenuLines.HOTKEYS.indexOf(key.group(1).charAt(0)) : -1;
	}

	static boolean isOpener(String option)
	{
		return TELEPORT_LIST_OPENERS.contains(normalise(option));
	}

	/**
	 * A left click does the option when it is that option, or names it (a teleport's destination). A list opener's click
	 * only opens the list, unless the option is that very click: then nothing follows it.
	 */
	static boolean picks(String leftClick, String option)
	{
		if (leftClick == null || option == null)
		{
			return false;
		}
		return normalise(leftClick).equals(normalise(option)) || !isOpener(leftClick) && matches(leftClick, option);
	}

	/**
	 * Rings also offer a place as an option of its own, prefixed Ring- on the house's spiritual fairy tree. Easy Teleports
	 * names the place and keeps the code after it: "Ring-Zanaris (BKS)".
	 */
	static boolean isRingDestination(String option, String code)
	{
		String plain = normalise(option);
		String place = code.toLowerCase(Locale.ROOT);
		return isLastDestination(option, code) || plain.equals(place) || plain.equals(RING_PREFIX + place)
			|| compact(option).startsWith(RENAMED_RING_PREFIX) && namesCode(option, code);
	}

	static boolean isLastDestination(String option, String code)
	{
		return compact(option).contains("LAST-DESTINATION") && namesCode(option, code);
	}

	private static boolean namesCode(String option, String code)
	{
		return compact(option).contains("(" + code.replace("-", "") + ")");
	}

	/** Upper case without tags or spaces. */
	private static String compact(String option)
	{
		return TAGS.matcher(option == null ? "" : option).replaceAll("").toUpperCase(Locale.ROOT).replace(" ", "");
	}
}
