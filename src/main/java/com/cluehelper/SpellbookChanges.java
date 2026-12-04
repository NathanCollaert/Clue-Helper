package com.cluehelper;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public enum SpellbookChanges
{
	OFF("Off"),
	SWAP_ONLY("Spellbook Swap"),
	ALL("All");

	final String label;

	@Override
	public String toString()
	{
		return label;
	}
}
