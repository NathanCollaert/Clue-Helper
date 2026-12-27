package com.cluehelper.campaign;

import com.google.gson.JsonObject;
import java.util.*;
import java.util.stream.*;
import lombok.*;
import net.runelite.http.api.RuneLiteAPI;

/** How long one piece of a played route took, beside what the route counted for it. A line of the file beside the step's recording. */
@Value
@Builder(toBuilder = true)
class Measured
{
	private static final int HALF_TICKS_A_TICK = 2;
	private static final Set<Kind> HOLDS_THE_PLAYER = EnumSet.of(Kind.MOVE, Kind.WHOLE_MOVE, Kind.CROSSING);
	private static final Set<Stall> SAYS_NOTHING_OF_A_PRICE = EnumSet.of(Stall.FAILED_TRY, Stall.NOT_RUNNING);

	enum Kind
	{
		/** From the first click on a move's thing to its last. */
		OPENING,
		/** From a move's last click until the player is free. */
		MOVE,
		/** Both of these, where the last click was not seen: a pick by its key posts none. */
		WHOLE_MOVE,
		/** One act of a move that has several. Only the move as a whole has a price. */
		ACT_OF_A_MOVE,
		CROSSING, DOORWAY, WALK, BANK_STOP, PUT_ON, WHOLE_ROUTE
	}

	/** What a tick was spent on besides the piece itself. */
	enum Stall
	{
		ANIMATION, LOADING, DIALOGUE, BANK_PIN, FAILED_TRY, NOT_RUNNING, STANDING_STILL
	}

	Kind kind;
	/** As the data has it: "Fairy ring: Mudskipper Point". Null for a walk, a doorway, a bank stop and the whole route. */
	String what;
	/** The tiles it is taken at and lands on, "3213 3424 0". */
	String from;
	String to;
	/** The line of the recording at which it begins. */
	int line;
	int halfTicks;
	/** Null for what has no price. */
	Integer pricedAt;
	/** Until the landing alone. Null for what does not land. */
	Integer ticksToTheLanding;
	/** Whether the player clicked on in every tick the piece held them, so that the first tick they were free is known. */
	boolean clickedThrough;
	/** The ticks spent on each, counted from 1 at the piece's begin: those of a failed try lie before it. */
	@Builder.Default
	Map<Stall, List<Integer>> stalls = Map.of();
	/** For a bank stop: the tick at which each item the route asked was taken out or put in. */
	@Builder.Default
	Map<Integer, Integer> tickByItem = Map.of();
	/** Why there is no measure. Null where there is one. */
	String notMeasured;

	/** A line of the file beside a recording, which leaves out what says nothing. */
	static Measured read(String line)
	{
		JsonObject written = RuneLiteAPI.GSON.fromJson(line, JsonObject.class);
		Stream.of("stalls", "tickByItem").filter(field -> !written.has(field)).forEach(field -> written.add(field, new JsonObject()));
		return RuneLiteAPI.GSON.fromJson(written, Measured.class);
	}

	/** Whether it says something of its price: what holds the player only where they clicked on, and nothing that was tried again. */
	boolean correctsAPrice()
	{
		boolean isKnownWhenFree = clickedThrough || !isAboutBeingFree();
		return notMeasured == null && pricedAt != null && isKnownWhenFree && Collections.disjoint(stalls.keySet(), SAYS_NOTHING_OF_A_PRICE);
	}

	/** Whether it lasts until the player can walk on, which only their clicks can show. */
	boolean isAboutBeingFree()
	{
		return HOLDS_THE_PLAYER.contains(kind);
	}

	boolean differsFromItsPrice()
	{
		return notMeasured == null && pricedAt != null && Math.abs(halfTicks - pricedAt) >= HALF_TICKS_A_TICK;
	}

	int ticksOf(Stall stall)
	{
		return stalls.getOrDefault(stall, List.of()).size();
	}

	/** "8.5" for 17. */
	static String inTicks(int halfTicks)
	{
		return halfTicks / HALF_TICKS_A_TICK + (halfTicks % HALF_TICKS_A_TICK == 0 ? "" : ".5");
	}
}
