package com.cluehelper;

public enum AvoidWilderness
{
	NEVER("Never"),
	/** Wilderness routes only for a step whose targets are all in the Wilderness. */
	AVOID("Avoid"),
	/** A step that needs the Wilderness is stopped with a warning instead of routed. */
	ALWAYS("Always");

	final String label;

	AvoidWilderness(String label)
	{
		this.label = label;
	}

	@Override
	public String toString()
	{
		return label;
	}
}
