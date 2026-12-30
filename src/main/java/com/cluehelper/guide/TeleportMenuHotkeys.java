package com.cluehelper.guide;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.*;
import com.google.common.base.CharMatcher;
import com.google.common.base.Strings;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.*;
import javax.inject.*;
import lombok.Value;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.Keybind;

/**
 * The key the Hub plugin Better Teleport Menu writes on a list's line in place of the game's. It saves a hotkey under
 * the list's title and the line's words, both in lower case with a "-" for a space.
 */
@Singleton
public class TeleportMenuHotkeys
{
	private static final String GROUP = "betterteleportmenu";
	private static final String KEYBIND = "keybind.";
	private static final String SAVED = GROUP + "." + KEYBIND;
	private static final Pattern NOT_IN_A_NAME = Pattern.compile("[^a-z0-9 -]");

	@Inject
	ConfigManager configManager;

	@Inject
	BakedFile bakedFile;

	@Inject
	ClueHelperConfig config;

	/** By the name of the move whose list has it. Empty until read. */
	volatile Map<String, String> titleByMove = Map.of();

	/** Reads a file: not for the client thread. */
	void load()
	{
		titleByMove = bakedFile.load("list-titles", ListTitle.class).stream()
			.collect(Collectors.toMap(ListTitle::getMove, ListTitle::getTitle));
	}

	/**
	 * The game's key where no hotkey is saved for the line. Null where one is and the list's title is not known, as it
	 * may be the hotkey of another list with a line of the same words.
	 */
	String keyOf(Transport move, String gameKey)
	{
		if (!config.hotkeys())
		{
			// A fairy ring's code is dialled, so it is no hotkey: every key of the game's own is one letter or digit.
			return gameKey != null && gameKey.length() > 1 ? gameKey : null;
		}
		Target target = move.getTarget();
		if (target == null || !Boolean.parseBoolean(configManager.getConfiguration("runelite", GROUP + "plugin")))
		{
			return gameKey;
		}
		String title = titleByMove.get(move.getName());
		List<String> lines = target.picks().map(TeleportMenuHotkeys::asSaved).collect(Collectors.toList());
		Optional<String> saved = configManager.getConfigurationKeys(SAVED).stream()
			.map(key -> key.substring(SAVED.length()))
			.filter(name -> lines.stream().anyMatch(line -> isOf(name, title, line)))
			.findFirst();
		if (saved.isEmpty())
		{
			return gameKey;
		}
		return title == null ? null : textOf(configManager.getConfiguration(GROUP, KEYBIND + saved.get()));
	}

	private boolean isOf(String saved, String title, String line)
	{
		// The other plugin ends the name of the own house's line in a "-".
		String name = CharMatcher.is('-').trimTrailingFrom(saved);
		return title != null ? name.equals(title + "-" + line)
			: name.endsWith("-" + line) && titleByMove.values().stream().noneMatch(known -> name.startsWith(known + "-"));
	}

	private static String asSaved(String words)
	{
		return NOT_IN_A_NAME.matcher(words.toLowerCase(Locale.ROOT)).replaceAll("").replace(' ', '-');
	}

	/** A hotkey is saved as a code and its modifiers for each key pressed one after another, and as "_" for none. */
	private static String textOf(String hotkey)
	{
		String[] numbers = hotkey.split(":");
		return Strings.emptyToNull(IntStream.range(0, numbers.length / 2)
			.mapToObj(press -> new Keybind(Integer.parseInt(numbers[2 * press]), Integer.parseInt(numbers[2 * press + 1])).toString())
			.collect(Collectors.joining(" ")));
	}

	@Value
	public static class ListTitle
	{
		String move;
		String title;
	}
}
