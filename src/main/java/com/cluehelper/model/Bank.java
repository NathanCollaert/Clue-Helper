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
}
