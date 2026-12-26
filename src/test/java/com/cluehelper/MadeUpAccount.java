package com.cluehelper;

import com.cluehelper.data.BakedFile;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.Getter;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.Experience;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.http.api.RuneLiteAPI;

/** A test player, as the bake wrote it from the hand-written table of accounts. */
@Getter
public class MadeUpAccount
{
	private static final int INVENTORY_SLOTS = 28;
	// Long enough after a login that every var has been sent.
	private static final int TICKS_SINCE_LOGIN = 100;
	// A varp the account's table does not name reads 0, as it does in the client.
	public static final int MORE_THAN_ANY_VARP = 10_000;
	// The table says which slots are filled, and not with what.
	private static final int SOME_ITEM = ItemID.BLANKOBJECT;
	private static final String QUEST_CAPE_EARNED = "quest cape earned";
	private static final String MUSIC_CAPE_EARNED = "music cape earned";

	private String name;
	private boolean membersWorld;
	private WorldPoint tile;
	private Map<Skill, Integer> levels;
	private Set<Integer> finishedQuests;
	private Set<Integer> startedQuests;
	private Map<Integer, Integer> carried;
	/** The runes in the rune pouch. An account that has any carries a pouch. */
	private Map<Integer, Integer> pouch;
	private Map<Integer, Integer> worn;
	private Set<EquipmentInventorySlot> filledSlots;
	private Map<Integer, Integer> banked;
	private Map<Integer, Integer> groupStorage;
	private Map<Integer, Integer> varbits;
	private Map<Integer, Integer> varps;
	/** What the plugin would have learned, by the fact's name. */
	private Map<String, Integer> facts;

	public static List<MadeUpAccount> all()
	{
		return new BakedFile(RuneLiteAPI.GSON).load("accounts", MadeUpAccount.class);
	}

	public static MadeUpAccount named(String name)
	{
		return all().stream().filter(account -> account.getName().equals(name)).findFirst().orElseThrow();
	}

	/** The account as v2 reads a player: standing on the main map, nothing boosted, its facts remembered, nothing seen now but the capes it has earned, its bank and group storage as if opened at minute 0. */
	public PlayerState playerState()
	{
		return playerStateAt(tile);
	}

	/** The account standing somewhere else than its table says. */
	public PlayerState playerStateAt(WorldPoint standingOn)
	{
		int[] levelBySkill = new int[Skill.values().length];
		levels.forEach((skill, level) -> levelBySkill[skill.ordinal()] = level);
		int[] varpById = new int[MORE_THAN_ANY_VARP];
		varps.forEach((id, value) -> varpById[id] = value);
		return PlayerState.builder()
			.tile(standingOn)
			.carried(carriedWithThePouchsRunes())
			.worn(worn)
			.wornBySlot(filledSlots.stream().collect(Collectors.toMap(slot -> slot, slot -> SOME_ITEM)))
			.freeInventorySlots(Math.max(0, INVENTORY_SLOTS - carried.size()))
			.realLevels(levelBySkill)
			.boostedLevels(levelBySkill)
			.totalLevel(totalLevel())
			.combatLevel(combatLevel())
			.varps(varpById)
			.varbits(id -> varbits.getOrDefault(id, 0))
			.startedQuests(startedQuests)
			.finishedQuests(finishedQuests)
			.membersWorld(membersWorld)
			.seenNow(seenNow())
			.remembered(rememberedFacts())
			.stored(stored())
			.pouchRunes(pouch)
			.ticksSinceLogin(TICKS_SINCE_LOGIN)
			.build();
	}

	/** The facts the plugin works out of the account's vars at every read, as it does in the game. */
	private Set<String> seenNow()
	{
		int questPointsThereAre = varbits.getOrDefault(VarbitID.QP_MAX, 0);
		boolean questCapeEarned = questPointsThereAre > 0 && varps.getOrDefault(VarPlayerID.QP, 0) == questPointsThereAre;
		boolean musicCapeEarned = varbits.getOrDefault(VarbitID.MUSIC_CAPE_STATUS, 0) > 0;
		return Stream.of(questCapeEarned ? QUEST_CAPE_EARNED : null, musicCapeEarned ? MUSIC_CAPE_EARNED : null)
			.filter(Objects::nonNull)
			.collect(Collectors.toSet());
	}

	private Map<String, Remembered.Value> rememberedFacts()
	{
		return facts.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
			fact -> new Remembered.Value(fact.getValue(), Remembered.Life.UNTIL_SEEN_AGAIN, 0)));
	}

	private Map<Remembered.Storage, Remembered.Seen> stored()
	{
		Map<Remembered.Storage, Remembered.Seen> stored = new EnumMap<>(Remembered.Storage.class);
		stored.put(Remembered.Storage.BANK, new Remembered.Seen(banked, 0));
		stored.put(Remembered.Storage.GROUP_STORAGE, new Remembered.Seen(groupStorage, 0));
		return stored;
	}

	private Map<Integer, Integer> carriedWithThePouchsRunes()
	{
		Map<Integer, Integer> withRunes = new HashMap<>(carried);
		pouch.forEach((rune, amount) -> withRunes.merge(rune, amount, Integer::sum));
		return withRunes;
	}

	public int combatLevel()
	{
		return Experience.getCombatLevel(levels.get(Skill.ATTACK), levels.get(Skill.STRENGTH), levels.get(Skill.DEFENCE),
			levels.get(Skill.HITPOINTS), levels.get(Skill.MAGIC), levels.get(Skill.RANGED), levels.get(Skill.PRAYER));
	}

	public int totalLevel()
	{
		return levels.values().stream().mapToInt(Integer::intValue).sum();
	}
}
