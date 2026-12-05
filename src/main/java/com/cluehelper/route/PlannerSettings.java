package com.cluehelper.route;

import com.cluehelper.*;
import lombok.*;

/** Copied on the client thread. */
@Value
@Builder(toBuilder = true)
public class PlannerSettings
{
	@Builder.Default
	SpellbookChanges spellbookChanges = SpellbookChanges.ALL;
	boolean avoidWilderness;
	/** Implies {@link #avoidWilderness}: a step that needs the Wilderness is stopped instead of routed into it. */
	boolean stopWildernessClues;
	@Builder.Default
	boolean bankEdge = true;
	/** Over the Wilderness risk limit: the bank comes before the Wilderness. */
	boolean bankBeforeWilderness;
	@Builder.Default
	SaveConsumables saveConsumables = SaveConsumables.FLAT_FEE;

	public static PlannerSettings from(ClueHelperConfig config)
	{
		return PlannerSettings.builder()
			.spellbookChanges(config.spellbookChanges())
			.avoidWilderness(config.avoidWilderness() != AvoidWilderness.NEVER)
			.stopWildernessClues(config.avoidWilderness() == AvoidWilderness.ALWAYS)
			.bankEdge(config.useBank())
			.saveConsumables(config.saveConsumables())
			.build();
	}
}
