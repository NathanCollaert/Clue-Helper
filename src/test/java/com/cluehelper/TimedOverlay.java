package com.cluehelper;

import java.awt.Dimension;
import java.awt.Graphics2D;
import lombok.*;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;

/** Stands in the overlay manager in the place of an overlay of the plugin, draws it and times each frame of it. */
@RequiredArgsConstructor
class TimedOverlay extends Overlay
{
	private final Overlay timed;
	@Getter
	private final Timings frames = new Timings();

	/** The plugin adds its overlay each time it starts, so this is asked for at every tick. */
	void takeItsPlaceIn(OverlayManager overlayManager)
	{
		if (overlayManager.removeIf(overlay -> overlay == timed))
		{
			setPosition(timed.getPosition());
			setLayer(timed.getLayer());
			setPriority(timed.getPriority());
			overlayManager.add(this);
		}
	}

	void giveItsPlaceBack(OverlayManager overlayManager)
	{
		if (overlayManager.removeIf(overlay -> overlay == this))
		{
			overlayManager.add(timed);
		}
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		Dimension[] drawn = new Dimension[1];
		frames.time(() -> drawn[0] = timed.render(graphics));
		return drawn[0];
	}
}
