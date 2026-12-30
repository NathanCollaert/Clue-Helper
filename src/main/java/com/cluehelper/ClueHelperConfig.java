package com.cluehelper;

import java.awt.event.KeyEvent;
import net.runelite.client.config.*;

// The group is never renamed: a rename loses every player's settings.
@ConfigGroup("cluehelper")
public interface ClueHelperConfig extends Config
{
	@ConfigSection(name = "Guidance", description = "How a step is shown", position = 1)
	String GUIDANCE = "guidance";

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

	// Not "avoidWilderness": the plugin's first version kept its own setting under that key in this group.
	@ConfigItem(
		keyName = "avoidTheWilderness",
		name = "Avoid Wilderness",
		description = "Never: a route goes through the Wilderness where that is quicker."
			+ " Avoid: only where the step is there or nothing else reaches it. Always: a step in the Wilderness,"
			+ " or one reached only through it, gets a warning in place of a route."
	)
	default AvoidWilderness avoidWilderness()
	{
		return AvoidWilderness.NEVER;
	}

	@ConfigItem(
		keyName = "wildernessRisk",
		name = "Wilderness risk",
		description = "The most coins a death to another player may cost before a step in the Wilderness."
			+ " Carrying more, a route passes a bank first and lists what to deposit. 0: never."
	)
	default int wildernessRisk()
	{
		return 400_000;
	}

	@ConfigItem(
		keyName = "protectItem",
		name = "Protect Item",
		description = "You use the prayer Protect Item in the Wilderness: Wilderness risk counts one item more as kept."
	)
	default boolean protectItem()
	{
		return false;
	}

	@ConfigItem(
		keyName = "overlayShown",
		name = "Overlay",
		description = "Combined: one box, with Clue Scroll's own lines above Clue Helper's. None: no box, Clue Scroll's neither."
			+ " Separate: a box under Clue Scroll's. Helper only: Clue Helper's box alone.",
		section = GUIDANCE
	)
	default OverlayShown overlayShown()
	{
		return OverlayShown.COMBINED;
	}

	@ConfigItem(
		keyName = "showTheNextStep",
		name = "Show the next step",
		description = "What comes after the line for now, small and dim.",
		section = GUIDANCE
	)
	default boolean showTheNextStep()
	{
		return true;
	}

	@ConfigItem(
		keyName = "highlightTheTarget",
		name = "Highlight",
		description = "Outlines what to click for the line for now: an object, an NPC or an item. A tab, a spell or a button gets a"
			+ " box, and a line in a list the same colour. Shut doors and the next stairs on the way are outlined too. A shape is filled where a left click does it.",
		section = GUIDANCE
	)
	default boolean highlight()
	{
		return true;
	}

	@ConfigItem(
		keyName = "showThePath",
		name = "Path",
		description = "Draws the way to walk as a line on the ground and on the minimap, and dashes round a wide area a person walks about in.",
		section = GUIDANCE
	)
	default boolean path()
	{
		return true;
	}

	@ConfigItem(
		keyName = "showTheWithdrawTab",
		name = "Withdraw tab",
		description = "At a bank stop, opens a bank tab with only the items to withdraw, and then the tag tab you had open."
			+ " Needs RuneLite's Bank Tags plugin turned on.",
		section = GUIDANCE
	)
	default boolean withdrawTab()
	{
		return true;
	}

	@ConfigItem(
		keyName = "useHotkeys",
		name = "Hotkeys",
		description = "Shows the key to press for a teleport's place and for an answer in the chat box, and lets the Number key work."
			+ " Off: none of them. A fairy ring's code still shows, and so does the number to enter.",
		section = GUIDANCE
	)
	default boolean hotkeys()
	{
		return true;
	}

	@ConfigItem(
		keyName = "numberKey",
		name = "Number key",
		description = "Fills in the number the game asks: a challenge's answer, or how many to withdraw. You send it with Enter."
			+ " Not set: only shows the number. Click the button to clear it.",
		section = GUIDANCE
	)
	default Keybind numberKey()
	{
		return new Keybind(KeyEvent.VK_E, 0);
	}

	enum OverlayShown
	{
		COMBINED, NONE, SEPARATE, HELPER_ONLY
	}

	enum SaveConsumables
	{
		OFF, FLAT_FEE, SCARCITY
	}

	enum AvoidWilderness
	{
		NEVER, AVOID, ALWAYS
	}

	enum SpellbookChanges
	{
		ALL, SPELLBOOK_SWAP, OFF
	}
}
