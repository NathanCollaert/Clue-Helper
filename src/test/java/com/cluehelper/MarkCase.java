package com.cluehelper;

import lombok.RequiredArgsConstructor;

/** The marks that can be looked at in the game, one at a time, each drawn on whatever is near the player. */
@RequiredArgsConstructor
enum MarkCase
{
	NOTHING("Nothing"),
	NPC_OUTLINE("NPC: outline alone"),
	NPC_FILL("NPC: outline and fill"),
	OBJECT_OUTLINE("Object: outline alone"),
	OBJECT_FILL("Object: outline and fill"),
	GROUND_ITEM("Item on the ground, a mock"),
	INVENTORY_ITEM("Inventory item"),
	SPELL("Spell"),
	TAB("Side-panel tab"),
	MENU_OPTION("Menu option");

	private final String nameOnPicker;

	/** Whether the plugin draws it. */
	boolean isARealMark()
	{
		return isOfAnNpc() || this == OBJECT_OUTLINE || this == OBJECT_FILL || isInAnInterface();
	}

	boolean isInAnInterface()
	{
		return this == INVENTORY_ITEM || this == SPELL || this == TAB;
	}

	boolean isOfAnNpc()
	{
		return this == NPC_OUTLINE || this == NPC_FILL || this == MENU_OPTION;
	}

	boolean isFilled()
	{
		return this == NPC_FILL || this == OBJECT_FILL;
	}

	@Override
	public String toString()
	{
		return nameOnPicker;
	}
}
