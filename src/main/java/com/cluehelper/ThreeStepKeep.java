package com.cluehelper;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public enum ThreeStepKeep
{
	QUICKEST_NOW("Quickest now"),
	QUICKEST_MAXED("All teleports");

	final String label;

	@Override
	public String toString()
	{
		return label;
	}
}
