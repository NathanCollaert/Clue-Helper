package com.cluehelper.route;

import com.cluehelper.model.Area;
import com.cluehelper.model.Step;
import com.cluehelper.player.PlayerState;
import java.util.List;
import java.util.Optional;

/** What the plugin reckons a death in the Wilderness costs, for the development panel. */
public final class RiskInWords
{
	private RiskInWords()
	{
	}

	/** Asks the plugin's own question once more, so on the client thread. */
	public static String of(Routes routes, Step step, PlayerState player)
	{
		List<Area> places = routes.placesStillToDo(step, player);
		if (routes.whyNothingCanBeAsked(places, Optional.of(player)) != null)
		{
			return "no route is asked for";
		}
		Risk risk = routes.questionOf(places, step.getNeeds(), player).getRisk();
		return risk.equals(Risk.NONE) ? "nothing is banked for this step from here"
			: String.format("a death would cost %,d, the limit is %,d; it leaves %d", risk.cost(), risk.getLimit(), risk.getKept());
	}
}
