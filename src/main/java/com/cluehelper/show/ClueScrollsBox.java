package com.cluehelper.show;

import java.awt.Color;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.inject.*;
import lombok.Getter;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.cluescrolls.*;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import net.runelite.client.ui.overlay.*;
import net.runelite.client.ui.overlay.components.*;

/** The box and the marks in the world of RuneLite's Clue Scroll plugin, which the plugin may hide. For the client thread. */
@Singleton
class ClueScrollsBox
{
	@Inject
	OverlayManager overlayManager;

	@Inject
	PluginManager pluginManager;

	/** Null while it stands where it belongs. */
	@Getter
	ClueScrollOverlay hidden;

	/** Null while they stand where they belong. */
	ClueScrollWorldOverlay hiddenMarks;

	/** To call at every tick: Clue Scroll puts its box back each time it is turned on. */
	public void hide()
	{
		hidden = takeOut(ClueScrollOverlay.class, hidden);
	}

	/** To call at every tick, as for the box. */
	public void hideMarks()
	{
		hiddenMarks = takeOut(ClueScrollWorldOverlay.class, hiddenMarks);
	}

	/** RuneLite adds no overlay twice, and those of a Clue Scroll that is off draw nothing. */
	public void putBackMarks()
	{
		if (hiddenMarks != null)
		{
			overlayManager.add(hiddenMarks);
		}
		hiddenMarks = null;
	}

	/** @param before what is given back where there is none to take out: it was taken out already */
	private <T extends Overlay> T takeOut(Class<T> type, T before)
	{
		AtomicReference<T> takenOut = new AtomicReference<>(before);
		overlayManager.removeIf(overlay ->
		{
			boolean isTheOne = type.isInstance(overlay);
			if (isTheOne)
			{
				takenOut.set(type.cast(overlay));
			}
			return isTheOne;
		});
		return takenOut.get();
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
