package com.cluehelper.show;

import com.cluehelper.guide.Guide;
import java.lang.reflect.Field;
import net.runelite.api.events.GameTick;
import net.runelite.client.eventbus.Subscribe;

/** Has the plugin's own box show a case picked on the development panel in place of what the guide found at the tick. */
public class PickedBox
{
	// The guide has its answer by then, and the box has not read it yet.
	private static final float BETWEEN_THE_GUIDE_AND_THE_BOX = -4.5f;

	/** Null for what the guide holds. */
	private volatile BoxCase picked;
	private Guide guide;

	public void show(BoxCase picked, Guide guide)
	{
		this.guide = guide;
		this.picked = picked;
	}

	public boolean isACasePicked()
	{
		return picked != null;
	}

	@Subscribe(priority = BETWEEN_THE_GUIDE_AND_THE_BOX)
	public void onGameTick(GameTick tick) throws ReflectiveOperationException
	{
		if (picked != null)
		{
			Field shown = Guide.class.getDeclaredField("shown");
			shown.setAccessible(true);
			shown.set(guide, picked.getShown());
		}
	}
}
