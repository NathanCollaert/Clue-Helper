package com.cluehelper;

import com.cluehelper.data.BakedFile;
import com.cluehelper.player.PlayerState;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.Getter;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.http.api.RuneLiteAPI;

/** A test player, as the bake wrote it from the hand-written table of accounts. */
@Getter
public class MadeUpAccount
{
	private static final int INVENTORY_SLOTS = 28;
	// Long enough after a login that every var has been sent.
	private static final int TICKS_SINCE_LOGIN = 100;

	private String name;
	private boolean membersWorld;
	private WorldPoint tile;
	private Map<Skill, Integer> levels;
	private Set<Integer> finishedQuests;
	private Set<Integer> startedQuests;
	private Map<Integer, Integer> carried;
	private Map<Integer, Integer> worn;
	private Set<EquipmentInventorySlot> filledSlots;
	/** For the judge only, until v2 reads the bank. */
	private Map<Integer, Integer> banked;
	/** For the judge only, until v2 reads the group storage. */
	private Map<Integer, Integer> groupStorage;
	private Map<Integer, Integer> varbits;
	private Map<Integer, Integer> varps;

	public static List<MadeUpAccount> all()
	{
		return new BakedFile(RuneLiteAPI.GSON).load("accounts", MadeUpAccount.class);
	}

	/** The account as v2 reads a player: standing on the main map, nothing boosted, nothing remembered or seen. */
	public PlayerState playerState()
	{
		int[] levelBySkill = new int[Skill.values().length];
		levels.forEach((skill, level) -> levelBySkill[skill.ordinal()] = level);
		int[] varpById = new int[varps.isEmpty() ? 0 : Collections.max(varps.keySet()) + 1];
		varps.forEach((id, value) -> varpById[id] = value);
		return PlayerState.builder()
			.tile(tile)
			.carried(carried)
			.worn(worn)
			.filledSlots(filledSlots)
			.freeInventorySlots(INVENTORY_SLOTS - carried.size())
			.realLevels(levelBySkill)
			.boostedLevels(levelBySkill)
			.totalLevel(totalLevel())
			.varps(varpById)
			.varbits(id -> varbits.getOrDefault(id, 0))
			.startedQuests(startedQuests)
			.finishedQuests(finishedQuests)
			.membersWorld(membersWorld)
			.seenNow(Set.of())
			.remembered(Map.of())
			.ticksSinceLogin(TICKS_SINCE_LOGIN)
			.build();
	}

	public int totalLevel()
	{
		return levels.values().stream().mapToInt(Integer::intValue).sum();
	}
}
