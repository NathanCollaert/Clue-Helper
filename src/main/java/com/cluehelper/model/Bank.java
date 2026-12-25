package com.cluehelper.model;

import lombok.Value;

@Value
public class Bank
{
	String name;
	/** Each a tile to stand on while the bank is open. */
	Area tiles;
	/** Null where the bank asks nothing. */
	Condition needs;
	/** The bank the player has open: its opening is behind them. Never so in the baked file. */
	boolean open;
	/** The booth, chest or banker to click. Null for the open bank. */
	Target target;
}
