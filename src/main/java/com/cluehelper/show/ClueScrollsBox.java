package com.cluehelper.show;

import java.awt.Color;
import java.util.*;
import java.util.function.*;
import javax.inject.*;
import lombok.Getter;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.cluescrolls.*;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import net.runelite.client.ui.overlay.*;
import net.runelite.client.ui.overlay.components.*;

/** The box and the marks of RuneLite's Clue Scroll plugin, which the plugin may hide. For the client thread. */
@Singleton
class ClueScrollsBox
{
	static final String IN_THE_WORLD = ClueScrollWorldOverlay.class.getSimpleName();
	/** RuneLite keeps the classes of these two to itself. */
	static final String IN_THE_MUSIC_TAB = "ClueScrollMusicOverlay";
	static final String IN_THE_EMOTES_TAB = "ClueScrollEmoteOverlay";

	@Inject
	OverlayManager overlayManager;

	@Inject
	PluginManager pluginManager;

	/** Null while it stands where it belongs. */
	@Getter
	ClueScrollOverlay hidden;

	/** By the name of its class. */
	Map<String, Overlay> hiddenMarks = new HashMap<>();

	/** To call at every tick: Clue Scroll puts its box back each time it is turned on. */
	public void hide()
	{
		takeOut(ClueScrollOverlay.class::isInstance, overlay -> hidden = (ClueScrollOverlay) overlay);
	}

	/**
	 * Hides these and puts back the others. To call at every tick, as for the box. RuneLite adds no overlay twice, and
	 * those of a Clue Scroll that is off draw nothing.
	 */
	public void hideMarks(Set<String> marks)
	{
		hiddenMarks.values().stream().filter(overlay -> !marks.contains(nameOf(overlay))).forEach(overlayManager::add);
		hiddenMarks.keySet().retainAll(marks);
		takeOut(overlay -> marks.contains(nameOf(overlay)), overlay -> hiddenMarks.put(nameOf(overlay), overlay));
	}

	private void takeOut(Predicate<Overlay> isOne, Consumer<Overlay> keep)
	{
		overlayManager.removeIf(overlay ->
		{
			boolean isTakenOut = isOne.test(overlay);
			if (isTakenOut)
			{
				keep.accept(overlay);
			}
			return isTakenOut;
		});
	}

	private static String nameOf(Overlay overlay)
	{
		return overlay.getClass().getSimpleName();
	}

	/** A Clue Scroll that is off puts its box back itself once it is turned on. */
	public void putBack()
	{
		if (hidden != null && pluginManager.isPluginActive(hidden.getPlugin()))
		{
			overlayManager.add(hidden);
		}
		hidden = null;
	}

	/** What the hidden box would say but for its warnings of a spade and a light, which the route brings. */
	public List<LayoutableRenderableEntity> lines()
	{
		// One kind of clue sets the width of the panel it is given.
		PanelComponent unseen = new PanelComponent();
		List<LayoutableRenderableEntity> lines = unseen.getChildren();
		ClueScrollPlugin plugin = hidden == null ? null : (ClueScrollPlugin) hidden.getPlugin();
		ClueScroll clue = plugin == null ? null : plugin.getClue();
		if (clue != null)
		{
			clue.makeOverlayHint(unseen, plugin);
			if (clue.getEnemy() != null)
			{
				lines.add(LineComponent.builder().build());
				lines.add(LineComponent.builder().left(clue.getEnemy().getText()).leftColor(Color.YELLOW).build());
			}
		}
		return lines;
	}
}
