package com.cluehelper;

import com.cluehelper.player.ClueKeys;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.events.GameTick;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.cluescrolls.ClueScrollPlugin;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import net.runelite.client.plugins.cluescrolls.clues.HotColdClue;

/**
 * Makes a clue the player does not own the clue in hand, by setting it inside the Clue Scroll plugin. The plugin
 * under test then finds it as it finds a clue that was read.
 */
@Singleton
public class MockClue
{
	private static final String CLUE_PACKAGE = "net.runelite.client.plugins.cluescrolls.clues.";
	private static final String[] CLASSES_WITH_A_LIST = {
		"CrypticClue", "AnagramClue", "CipherClue", "CoordinateClue", "EmoteClue", "MapClue", "BeginnerMapClue",
		"FairyRingClue", "MusicClue", "FaloTheBardClue", "SkillChallengeClue"
	};
	private static final String LIST = "CLUES";
	// After the Clue Scroll plugin's own tick, which drops a clue it does not see in the inventory, and before the
	// plugin under test asks for the clue.
	private static final float BETWEEN_THE_TWO_PLUGINS = -0.5f;

	@Inject
	private PluginManager pluginManager;

	private volatile ClueScroll mock;
	private volatile boolean takeAwayOnNextTick;

	/** Says whether the Clue Scroll plugin has an entry for the key. An empty key takes the mock away. */
	public boolean set(String key, Set<String> stepKeys)
	{
		Optional<ClueScroll> entry = everyEntry().stream()
			.filter(clue -> ClueKeys.keyOf(clue, stepKeys::contains).equals(Optional.of(key)))
			.findFirst();
		takeAwayOnNextTick = mock != null && entry.isEmpty();
		mock = entry.orElse(null);
		return entry.isPresent();
	}

	@Subscribe(priority = BETWEEN_THE_TWO_PLUGINS)
	public void onGameTick(GameTick event)
	{
		if (mock != null)
		{
			callOnClueScrollPlugin("updateClue", ClueScroll.class, mock);
		}
		else if (takeAwayOnNextTick)
		{
			takeAwayOnNextTick = false;
			callOnClueScrollPlugin("resetClue", boolean.class, true);
		}
	}

	private void callOnClueScrollPlugin(String method, Class<?> argumentType, Object argument)
	{
		try
		{
			Method hidden = ClueScrollPlugin.class.getDeclaredMethod(method, argumentType);
			hidden.setAccessible(true);
			hidden.invoke(clueScrollPlugin(), argument);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("The Clue Scroll plugin's " + method + " cannot be called", e);
		}
	}

	public ClueScrollPlugin clueScrollPlugin()
	{
		return pluginManager.getPlugins().stream()
			.filter(ClueScrollPlugin.class::isInstance)
			.map(ClueScrollPlugin.class::cast)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("The Clue Scroll plugin is not loaded"));
	}

	public static List<ClueScroll> everyEntry()
	{
		try
		{
			List<ClueScroll> entries = new ArrayList<>();
			for (String className : CLASSES_WITH_A_LIST)
			{
				Field list = Class.forName(CLUE_PACKAGE + className).getDeclaredField(LIST);
				list.setAccessible(true);
				Object listed = list.get(null);
				Collection<?> clues = listed instanceof Map ? ((Map<?, ?>) listed).values() : (Collection<?>) listed;
				clues.forEach(clue -> entries.add((ClueScroll) clue));
			}
			for (Field constant : HotColdClue.class.getDeclaredFields())
			{
				if (Modifier.isStatic(constant.getModifiers()) && constant.getType() == HotColdClue.class)
				{
					constant.setAccessible(true);
					entries.add((ClueScroll) constant.get(null));
				}
			}
			return entries;
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("The Clue Scroll plugin's lists cannot be read", e);
		}
	}
}
