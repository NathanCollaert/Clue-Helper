package com.cluehelper;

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

	GuideBoxStyle(String label)
	{
		this.label = label;
	}

	@Override
	public String toString()
	{
		return label;
	}
}
