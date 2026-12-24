package com.cluehelper.guide;

import com.cluehelper.model.*;
import com.cluehelper.player.PlayerState;
import java.util.*;
import java.util.stream.*;
import net.runelite.api.gameval.VarbitID;

/** The menu of the portal nexus, whose lines follow the order the player put the places in. */
class PortalNexus
{
	static final String NAME = "Portal Nexus";
	private static final String KEYS = "123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
	/** The place whose second line, the last boat, needs nothing more than the first. */
	private static final int BOAT = 41;
	/** By the game's number of Varrock, Camelot and the Watchtower: the reward that puts a second line under the place. */
	private static final Map<Integer, Integer> REWARD_BY_PLACE = Map.of(1, VarbitID.VARROCK_MEDIUM_REWARD,
		4, VarbitID.KANDARIN_HARD_REWARD, 6, VarbitID.ARDOUGNE_HARD_REWARD);

	/** Null for a line past the last key. */
	static String keyOf(Transport move, PlayerState player)
	{
		int linesAbove = 0;
		for (Condition.Var slot : slotsAskedBy(move))
		{
			int place = player.varbit(slot.getId());
			if (place == slot.getValue())
			{
				int line = isTheSecondLine(move, place) ? linesAbove + 1 : linesAbove;
				return line < KEYS.length() ? KEYS.substring(line, line + 1) : null;
			}
			if (place != 0)
			{
				linesAbove += hasASecondLine(place, player) ? 2 : 1;
			}
		}
		return null;
	}

	/** In the nexus's own order. */
	private static List<Condition.Var> slotsAskedBy(Transport move)
	{
		return move.getNeeds().getAll().stream()
			.map(Condition::getAny)
			.filter(Objects::nonNull)
			.flatMap(List::stream)
			.map(Condition::getVar)
			.filter(Objects::nonNull)
			.collect(Collectors.toList());
	}

	private static boolean isTheSecondLine(Transport move, int place)
	{
		return move.getNeeds().getAll().stream()
			.map(Condition::getVar)
			.anyMatch(var -> var != null && Objects.equals(var.getId(), REWARD_BY_PLACE.get(place)));
	}

	private static boolean hasASecondLine(int place, PlayerState player)
	{
		return place == BOAT || REWARD_BY_PLACE.containsKey(place) && player.varbit(REWARD_BY_PLACE.get(place)) == 1;
	}
}
