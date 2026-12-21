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

	// Not "useBank": the plugin's first version kept its own setting under that key in this group.
	@ConfigItem(
		keyName = "useTheBank",
		name = "Use the bank",
		description = "On: what is banked counts, and on a group ironman the group storage, and a route may stop at a bank."
			+ " Off: only what is carried, worn or in the house counts."
	)
	default boolean useTheBank()
	{
		return true;
	}

	// Not "spellbookChanges": the plugin's first version kept its own setting under that key in this group.
	@ConfigItem(
		keyName = "allowedSpellbookChanges",
		name = "Spellbook changes",
		description = "All: a route may change spellbook on the way where that is quicker: at an altar,"
			+ " in the house, by a cape or by Spellbook Swap."
			+ " Spellbook Swap: only by the Swap, which gives the spellbook back after one cast. Off: never."
	)
	default SpellbookChanges allowedSpellbookChanges()
	{
		return SpellbookChanges.ALL;
	}

	enum SaveConsumables
	{
		OFF, FLAT_FEE, SCARCITY
	}

	enum SpellbookChanges
	{
		ALL, SPELLBOOK_SWAP, OFF
	}
}
