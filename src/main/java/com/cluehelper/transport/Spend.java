package com.cluehelper.transport;

import lombok.Value;

@Value
public class Spend
{
	public enum Kind
	{
		RUNES, ITEM, CHARGE, COOLDOWN, DAILY, CAPE_USE
	}

	Kind kind;
	/** The cooldown varp or the daily counter varbit; -1 for the other kinds. */
	int var;
}
