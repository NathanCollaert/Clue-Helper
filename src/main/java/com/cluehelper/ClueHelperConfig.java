package com.cluehelper;

import net.runelite.client.config.*;

// The group is never renamed: a rename loses every player's settings.
@ConfigGroup("cluehelper")
public interface ClueHelperConfig extends Config
{
	@ConfigItem(
		keyName = "saveConsumables",
		name = "Save consumables",
		description = "Rank a route that uses up an item or a charge behind one that does not."
			+ " Scarcity ranks it further behind the fewer uses are left. The time shown stays the route's own."
	)
	default SaveConsumables saveConsumables()
	{
		return SaveConsumables.OFF;
	}

	enum SaveConsumables
	{
		OFF, FLAT_FEE, SCARCITY
	}
}
