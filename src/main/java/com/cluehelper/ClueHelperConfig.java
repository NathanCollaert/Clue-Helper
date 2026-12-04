package com.cluehelper;

import net.runelite.client.config.*;

@ConfigGroup(ClueHelperConfig.GROUP)
public interface ClueHelperConfig extends Config
{
	String GROUP = "cluehelper";

	@ConfigSection(
		name = "Routes",
		description = "How routes are ranked",
		position = 0
	)
	String routesSection = "routes";

	@ConfigSection(
		name = "Guidance",
		description = "What the plugin shows and draws for the current sub-step",
		position = 1
	)
	String guidanceSection = "guidance";

	@ConfigItem(
		keyName = "avoidWilderness",
		name = "Avoid Wilderness",
		description = "Avoid enters only for Wilderness clues; Always warns instead of guiding there",
		section = routesSection,
		position = 0
	)
	default AvoidWilderness avoidWilderness()
	{
		return AvoidWilderness.NEVER;
	}

	@ConfigItem(
		keyName = "scrollBookOutOfWilderness",
		name = "Bank the scroll book",
		description = "Bank the master scroll book before a teleport into the Wilderness",
		section = routesSection,
		position = 2
	)
	default boolean scrollBookOutOfWilderness()
	{
		return true;
	}

	@ConfigItem(
		keyName = "useBank",
		name = "Use the bank",
		description = "Count banked teleports and items, and GIM group storage",
		section = routesSection,
		position = 3
	)
	default boolean useBank()
	{
		return true;
	}

	@ConfigItem(
		keyName = "saveConsumables",
		name = "Save consumables",
		description = "Weigh what a teleport uses up against its speed",
		section = routesSection,
		position = 4
	)
	default SaveConsumables saveConsumables()
	{
		return SaveConsumables.FLAT_FEE;
	}

	@ConfigItem(
		keyName = "spellbookChanges",
		name = "Spellbook changes",
		description = "Which spellbook changes routes may use: none, Spellbook Swap only, or all",
		section = routesSection,
		position = 5
	)
	default SpellbookChanges spellbookChanges()
	{
		return SpellbookChanges.ALL;
	}

	@ConfigItem(
		keyName = "threeStepSwaps",
		name = "Three-step swaps",
		description = "Keep the quickest three-step and guide combining its pieces onto slower ones",
		section = routesSection,
		position = 6
	)
	default boolean threeStepSwaps()
	{
		return true;
	}

	@ConfigItem(
		keyName = "threeStepKeep",
		name = "Three-step to keep",
		description = "Score three-steps by your teleports now, or as a maxed account would",
		section = routesSection,
		position = 7
	)
	default ThreeStepKeep threeStepKeep()
	{
		return ThreeStepKeep.QUICKEST_NOW;
	}

	@ConfigItem(
		keyName = "highlightItems",
		name = "Highlight items",
		description = "Highlight the item the current sub-step uses",
		section = guidanceSection,
		position = 0
	)
	default boolean highlightItems()
	{
		return true;
	}

	@ConfigItem(
		keyName = "withdrawTab",
		name = "Withdraw tab",
		description = "Open a bank tab with only the items to withdraw (needs the Bank Tags plugin)",
		section = guidanceSection,
		position = 1
	)
	default boolean withdrawTab()
	{
		return true;
	}

	@ConfigItem(
		keyName = "highlightSpells",
		name = "Highlight spells",
		description = "Highlight the spell the current sub-step casts",
		section = guidanceSection,
		position = 2
	)
	default boolean highlightSpells()
	{
		return true;
	}

	@ConfigItem(
		keyName = "highlightMenus",
		name = "Highlight menu lines",
		description = "Highlight the destination in teleport menus such as the portal nexus and jewellery box",
		section = guidanceSection,
		position = 3
	)
	default boolean highlightMenus()
	{
		return true;
	}

	@ConfigItem(
		keyName = "pathLine",
		name = "Path",
		description = "Draw the path to where to go next",
		section = guidanceSection,
		position = 4
	)
	default boolean pathLine()
	{
		return true;
	}

	@ConfigItem(
		keyName = "guideBox",
		name = "Overlay",
		description = "Show no box, a separate box, one combined with Clue Scroll's, or only this one",
		section = guidanceSection,
		position = 5
	)
	default GuideBoxStyle guideBox()
	{
		return GuideBoxStyle.COMBINED;
	}

	@ConfigItem(
		keyName = "showNextStep",
		name = "Show the next step",
		description = "Show the step after the current one in the box",
		section = guidanceSection,
		position = 6
	)
	default boolean showNextStep()
	{
		return true;
	}
}
