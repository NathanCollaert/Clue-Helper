package com.cluehelper;

public enum SpellbookChanges
{
	OFF("Off"),
	SWAP_ONLY("Spellbook Swap"),
	ALL("All");

	final String label;

	SpellbookChanges(String label)
	{
		this.label = label;
	}

	@Override
	public String toString()
	{
		return label;
	}
}
