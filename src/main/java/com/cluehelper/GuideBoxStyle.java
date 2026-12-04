package com.cluehelper;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public enum GuideBoxStyle
{
	NONE("None"),
	SEPARATE("Separate"),
	COMBINED("Combined"),
	HELPER_ONLY("Helper only");

	/** Whether the Clue Scroll plugin's own box is hidden: every style but Separate shows at most one box. */
	public boolean hidesCoreBox()
	{
		return this != SEPARATE;
	}

	final String label;

	@Override
	public String toString()
	{
		return label;
	}
}
