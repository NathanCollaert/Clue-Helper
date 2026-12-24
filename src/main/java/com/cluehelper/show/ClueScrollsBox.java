package com.cluehelper.show;

import java.awt.Color;
import java.util.List;
import javax.inject.*;
import lombok.Getter;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.cluescrolls.*;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.components.*;

/** The box of RuneLite's Clue Scroll plugin, which the plugin may hide. For the client thread. */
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

	/** To call at every tick: Clue Scroll puts its box back each time it is turned on. */
	public void hide()
	{
		overlayManager.removeIf(overlay ->
		{
			boolean isClueScrolls = overlay instanceof ClueScrollOverlay;
			if (isClueScrolls)
			{
				hidden = (ClueScrollOverlay) overlay;
			}
			return isClueScrolls;
		});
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
