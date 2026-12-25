package com.cluehelper;

import lombok.RequiredArgsConstructor;

/** The highlights that can be looked at in the game, one at a time, each drawn on whatever is near the player. */
@RequiredArgsConstructor
enum HighlightMockCase
{
	NOTHING("Nothing"),
	NPC_OUTLINE("NPC: outline alone"),
	NPC_FILL("NPC: outline and fill"),
	OBJECT_OUTLINE("Object: outline alone"),
	OBJECT_FILL("Object: outline and fill"),
	TILE_WITH_SPADE("Tile with the spade"),
	AREA("Dashed area"),
	GROUND_ITEM("Item on the ground"),
	PATH("Path: ground and minimap"),
	INVENTORY_ITEM("Inventory item"),
	SPELL("Spell"),
	TAB("Side-panel tab"),
	MENU_OPTION("Menu option");


	private final String nameOnPicker;

	/** The plugin draws one like it, so the two can be compared. */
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
