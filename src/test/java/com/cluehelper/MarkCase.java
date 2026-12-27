package com.cluehelper;

import lombok.RequiredArgsConstructor;

/** The marks that are timed and captured, each drawn on whatever is near the player. */
@RequiredArgsConstructor
enum MarkCase
{
	NPC_OUTLINE("NPC: outline alone"),
	NPC_FILL("NPC: outline and fill"),
	OBJECT_OUTLINE("Object: outline alone"),
	OBJECT_FILL("Object: outline and fill"),
	GROUND_ITEM("Item on the ground"),
	INVENTORY_ITEM("Inventory item"),
	SPELL("Spell"),
	TAB("Side-panel tab");

	private final String words;

	boolean isInAnInterface()
	{
		return this == INVENTORY_ITEM || this == SPELL || this == TAB;
	}

	boolean isOfAnObject()
	{
		return this == OBJECT_OUTLINE || this == OBJECT_FILL;
	}

	boolean isFilled()
	{
		return this == NPC_FILL || this == OBJECT_FILL;
	}

	@Override
	public String toString()
	{
		return words;
	}
}
