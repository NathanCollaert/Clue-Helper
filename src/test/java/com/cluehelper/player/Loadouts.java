package com.cluehelper.player;

import com.cluehelper.player.AccountType;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.Value;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;

/** A fixture names its items by family; each family maps to its fully charged id. */
public final class Loadouts
{
	private static final int HOME_TELEPORT_TIMER_VARP = 892;
	private static final int MINIGAME_TELEPORT_TIMER_VARP = 888;
	public static final List<String> NAMES = List.of("maxed-main", "mid-ironman", "hcim", "gim", "uim", "fresh", "f2p");
	/** The Construction level each clue tier's STASH units take to build. */
	private static final Map<String, Integer> STASH_CONSTRUCTION =
		Map.of("beginner", 12, "easy", 27, "medium", 42, "hard", 55, "elite", 77, "master", 88);

	private static final Map<String, Integer> ITEMS = Map.ofEntries(
		Map.entry("Amulet of glory", ItemID.AMULET_OF_GLORY_4),
		Map.entry("Ardougne cloak", ItemID.ARDY_CAPE_ELITE),
		Map.entry("Ardougne tablet", ItemID.POH_TABLET_ARDOUGNETELEPORT),
		Map.entry("Book of the dead", ItemID.BOOK_OF_THE_DEAD),
		Map.entry("Burning amulet", ItemID.BURNING_AMULET_5),
		Map.entry("Camelot tablet", ItemID.POH_TABLET_CAMELOTTELEPORT),
		Map.entry("Combat bracelet", ItemID.JEWL_BRACELET_OF_COMBAT_6),
		Map.entry("Construction cape", ItemID.SKILLCAPE_CONSTRUCTION),
		Map.entry("Crafting cape", ItemID.SKILLCAPE_CRAFTING),
		Map.entry("Desert amulet 4", ItemID.DESERT_AMULET_ELITE),
		Map.entry("Digsite pendant", ItemID.NECKLACE_OF_DIGSITE_5),
		Map.entry("Drakan's medallion", ItemID.DRAKANS_MEDALLION),
		Map.entry("Ectophial", ItemID.ECTOPHIAL),
		Map.entry("Eternal teleport crystal", ItemID.PRIF_TELEPORT_CRYSTAL),
		Map.entry("Falador tablet", ItemID.POH_TABLET_FALADORTELEPORT),
		Map.entry("Fishing cape", ItemID.SKILLCAPE_FISHING),
		Map.entry("Fremennik sea boots", ItemID.FREMENNIK_BOOTS_ELITE),
		Map.entry("Games necklace", ItemID.NECKLACE_OF_MINIGAMES_8),
		Map.entry("Kandarin headgear 4", ItemID.SEERS_HEADBAND_ELITE),
		Map.entry("Karamja gloves 4", ItemID.ATJUN_GLOVES_ELITE),
		Map.entry("Lumbridge tablet", ItemID.POH_TABLET_LUMBRIDGETELEPORT),
		Map.entry("Master scroll book", ItemID.BOOKOFSCROLLS_CHARGED),
		Map.entry("Max cape", ItemID.SKILLCAPE_MAX),
		Map.entry("Morytania legs", ItemID.MORYTANIA_LEGS_ELITE),
		Map.entry("Necklace of passage", ItemID.NECKLACE_OF_PASSAGE_5),
		Map.entry("Pendant of ates", ItemID.PENDANT_OF_ATES),
		Map.entry("Pharaoh's sceptre", ItemID.PHARAOHS_SCEPTRE),
		Map.entry("Quetzal whistle", ItemID.HG_QUETZALWHISTLE_PERFECTED),
		Map.entry("Ring of dueling", ItemID.RING_OF_DUELING_8),
		Map.entry("Ring of wealth", ItemID.RING_OF_WEALTH_5),
		Map.entry("Royal seed pod", ItemID.MM2_ROYAL_SEED_POD),
		Map.entry("Skills necklace", ItemID.JEWL_NECKLACE_OF_SKILLS_6),
		Map.entry("Slayer ring", ItemID.SLAYER_RING_8),
		Map.entry("Teleport to House tablet", ItemID.POH_TABLET_TELEPORTTOHOUSE),
		Map.entry("Varrock tablet", ItemID.POH_TABLET_VARROCKTELEPORT),
		Map.entry("Watchtower tablet", ItemID.POH_TABLET_WATCHTOWERTELEPORT),
		Map.entry("Wilderness sword 4", ItemID.WILDERNESS_SWORD_ELITE),
		Map.entry("Xeric's talisman", ItemID.XERIC_TALISMAN));
	/** Families whose item id encodes the charges; the rest stay unknown. */
	private static final Map<String, Integer> CHARGES = Map.of("Amulet of glory", 4, "Burning amulet", 5, "Combat bracelet", 6,
		"Digsite pendant", 5, "Games necklace", 8, "Necklace of passage", 5, "Ring of dueling", 8, "Ring of wealth", 5,
		"Skills necklace", 6, "Slayer ring", 8);
	private static final int RUNE_STACK = 1000;
	private static final List<Integer> RUNES = List.of(ItemID.AIRRUNE, ItemID.WATERRUNE, ItemID.EARTHRUNE, ItemID.FIRERUNE,
		ItemID.MINDRUNE, ItemID.BODYRUNE, ItemID.COSMICRUNE, ItemID.CHAOSRUNE, ItemID.NATURERUNE, ItemID.LAWRUNE,
		ItemID.DEATHRUNE, ItemID.ASTRALRUNE, ItemID.BLOODRUNE, ItemID.SOULRUNE, ItemID.WRATHRUNE);
	/** Runes are taken to sit in a rune pouch, so only the carried items fill slots. */
	private static final int INVENTORY_SLOTS = 28;
	private static final int BANKED_TABLETS = 5;
	private static final int NEXUS_SLOTS = 41;

	private Loadouts()
	{
	}

	@Value
	public static class Loadout
	{
		String name;
		PlayerSnapshot carried;
		List<Integer> banked;
		PlayerSnapshot bankedSnapshot;
		/** The clue tiers whose STASH units are built and filled. */
		Set<String> filledStashTiers;
		JsonObject fixture;
	}

	/** With the home and minigame teleport timers read as ready, which fixtures leave unread. */
	public static PlayerSnapshot ready(PlayerSnapshot player)
	{
		Map<Integer, Integer> varps = new HashMap<>(player.getVarps());
		varps.put(HOME_TELEPORT_TIMER_VARP, 0);
		varps.put(MINIGAME_TELEPORT_TIMER_VARP, 0);
		return player.toBuilder().varps(varps).build();
	}

	/** The player with a spade in the inventory, as anyone doing clues carries one: without it every dig step is blocked. */
	public static PlayerSnapshot withSpade(PlayerSnapshot player)
	{
		Map<Integer, Integer> inventory = new HashMap<>(player.getInventory());
		inventory.put(ItemID.SPADE, 1);
		return player.toBuilder().inventory(inventory).build();
	}

	public static Loadout load(String name)
	{
		JsonObject f = read(name);
		Map<Integer, Integer> inventory = new HashMap<>();
		Map<Integer, Charge> charges = new HashMap<>();
		for (JsonElement item : array(f, "carried"))
		{
			int id = itemId(item.getAsString());
			inventory.merge(id, 1, Integer::sum);
			Integer known = CHARGES.get(item.getAsString());
			if (known != null)
			{
				charges.put(id, new Charge(known));
			}
		}
		if (f.get("runes").getAsBoolean())
		{
			RUNES.forEach(rune -> inventory.put(rune, RUNE_STACK));
		}
		List<String> bankedFamilies = new ArrayList<>();
		array(f, "banked").forEach(item -> bankedFamilies.add(item.getAsString()));
		if (f.get("banked").isJsonPrimitive() && "*".equals(f.get("banked").getAsString()))
		{
			ITEMS.keySet().stream().filter(family -> !inventory.containsKey(ITEMS.get(family))).sorted().forEach(bankedFamilies::add);
		}
		List<Integer> banked = new ArrayList<>();
		bankedFamilies.forEach(family -> banked.add(itemId(family)));
		int carriedItems = f.getAsJsonArray("carried").size();

		Map<Skill, Integer> levels = levels(f.getAsJsonObject("skills"));
		Map<Quest, QuestState> quests = quests(f.get("quests"));
		JsonObject vars = f.getAsJsonObject("vars");
		Map<Integer, Integer> values = ids(vars.getAsJsonObject("varbits"));
		Map<Integer, Integer> varps = vars.has("varps") ? ids(vars.getAsJsonObject("varps")) : Map.of();
		boolean varsPass = vars.get("default").getAsString().equals("pass");
		PlayerSnapshot snapshot = PlayerSnapshot.builder()
			.version(1)
			.membersWorld(f.get("members").getAsBoolean())
			.accountType(AccountType.valueOf(f.get("accountType").getAsString()))
			.inventory(inventory)
			.freeInventorySlots(Math.max(0, INVENTORY_SLOTS - carriedItems))
			.boostedLevels(levels)
			.realLevels(levels)
			.totalLevel(f.get("maxTotal").getAsBoolean() ? 99 * Skill.values().length
				: levels.values().stream().mapToInt(Integer::intValue).sum())
			.combatLevel(combatLevel(levels))
			.questsRead(true)
			.quests(quests)
			.varbits(values)
			.varps(varps)
			.unknownVars(varsPass ? PlayerSnapshot.UnknownVars.PASS : PlayerSnapshot.UnknownVars.FAIL)
			.charges(charges)
			.house("full".equals(f.get("poh").getAsString()) ? fullyBuiltHouse() : HouseState.NONE)
			.plantedTrees(strings(f, "plantedTrees"))
			.spellbook(new SpellbookState(Book.valueOf(f.get("book").getAsString().toUpperCase()), false,
				SpellbookState.CAPE_CHANGES_PER_DAY, varsPass || values.getOrDefault(VarbitID.ARCEUUS_SPELLBOOK_UNLOCKED, 0) == 1,
				quests.get(Quest.DESERT_TREASURE_I) == QuestState.FINISHED, quests.get(Quest.LUNAR_DIPLOMACY) == QuestState.FINISHED))
			.build();
		return new Loadout(name, snapshot, List.copyOf(banked), bankedSnapshot(snapshot, bankedFamilies),
			filledStashTiers(f, levels.getOrDefault(Skill.CONSTRUCTION, 1)), f);
	}

	/** The fixture's STASH tiers ({@code "*"} for all) that its Construction level can build. */
	private static Set<String> filledStashTiers(JsonObject f, int construction)
	{
		Set<String> tiers = new HashSet<>();
		if (f.get("stash").isJsonPrimitive() && "*".equals(f.get("stash").getAsString()))
		{
			tiers.addAll(STASH_CONSTRUCTION.keySet());
		}
		array(f, "stash").forEach(tier -> tiers.add(tier.getAsString()));
		tiers.removeIf(tier -> STASH_CONSTRUCTION.get(tier) > construction);
		return Set.copyOf(tiers);
	}

	private static PlayerSnapshot bankedSnapshot(PlayerSnapshot carried, List<String> families)
	{
		if (families.isEmpty())
		{
			return null;
		}
		Map<Integer, Integer> stored = new HashMap<>();
		Map<Integer, Charge> charges = new HashMap<>(carried.getCharges());
		for (String family : families)
		{
			int id = itemId(family);
			stored.merge(id, family.endsWith("tablet") ? BANKED_TABLETS : 1, Integer::sum);
			Integer known = CHARGES.get(family);
			if (known != null)
			{
				charges.put(id, new Charge(known));
			}
		}
		boolean group = carried.getAccountType().isGroup();
		return carried.toBuilder().bank(group ? Map.of() : stored).groupStorage(group ? stored : Map.of()).charges(charges).build();
	}

	/** Walks stay at the unlearned 4 ticks. */
	public static HouseState fullyBuiltHouse()
	{
		Set<Integer> keys = new HashSet<>();
		for (int key = 1; key <= NEXUS_SLOTS; key++)
		{
			keys.add(key);
		}
		return HouseState.builder()
			.nexusKeys(keys)
			.furniture(Set.of(ObjectID.POH_NEXUS_PORTAL_3, ObjectID.POH_JEWELLERY_BOX_3, ObjectID.POH_TROPHY_AMULETOFGLORY_4,
				ObjectID.POH_AMULET_XERIC_INFERNO, ObjectID.POH_AMULET_DIG_FOSSIL, ObjectID.POH_ALTAR_OCCULT,
				ObjectID.POH_MOUNTED_MAX_CAPE, ObjectID.POH_WILDERNESS_OBELISK, ObjectID.POH_SPIRIT_RING))
			.source(HouseState.Source.SCAN)
			.build();
	}

	public static RuneModel runeModel()
	{
		return RuneLoader.load(new RuneModelTest.SliceCacheView("/runes/cache-runes.json"));
	}

	public static int itemId(String family)
	{
		Integer id = ITEMS.get(family);
		if (id == null)
		{
			throw new IllegalArgumentException("no item id for fixture item '" + family + "'");
		}
		return id;
	}

	private static Map<Skill, Integer> levels(JsonObject skills)
	{
		Map<Skill, Integer> levels = new EnumMap<>(Skill.class);
		for (Skill skill : Skill.values())
		{
			JsonElement own = skills.get(skill.getName());
			levels.put(skill, (own != null ? own : skills.get("default")).getAsInt());
		}
		return levels;
	}

	private static Map<Quest, QuestState> quests(JsonElement spec)
	{
		Map<Quest, QuestState> quests = new EnumMap<>(Quest.class);
		for (Quest quest : Quest.values())
		{
			quests.put(quest, spec.isJsonPrimitive() ? QuestState.FINISHED : QuestState.NOT_STARTED);
		}
		if (spec.isJsonArray())
		{
			Map<String, Quest> byName = new HashMap<>();
			for (Quest quest : Quest.values())
			{
				byName.put(quest.getName(), quest);
			}
			for (JsonElement name : spec.getAsJsonArray())
			{
				Quest quest = byName.get(name.getAsString());
				if (quest == null)
				{
					throw new IllegalArgumentException("no quest named '" + name.getAsString() + "'");
				}
				quests.put(quest, QuestState.FINISHED);
			}
		}
		return quests;
	}

	/** The game's formula. */
	private static int combatLevel(Map<Skill, Integer> l)
	{
		double base = 0.25 * (l.get(Skill.DEFENCE) + l.get(Skill.HITPOINTS) + Math.floor(l.get(Skill.PRAYER) / 2.0));
		double melee = 0.325 * (l.get(Skill.ATTACK) + l.get(Skill.STRENGTH));
		double range = 0.325 * Math.floor(3 * l.get(Skill.RANGED) / 2.0);
		double mage = 0.325 * Math.floor(3 * l.get(Skill.MAGIC) / 2.0);
		return (int) Math.floor(base + Math.max(melee, Math.max(range, mage)));
	}

	private static Map<Integer, Integer> ids(JsonObject values)
	{
		Map<Integer, Integer> byId = new HashMap<>();
		values.entrySet().forEach(e -> byId.put(Integer.parseInt(e.getKey()), e.getValue().getAsInt()));
		return byId;
	}

	private static Set<String> strings(JsonObject f, String key)
	{
		Set<String> out = new HashSet<>();
		array(f, key).forEach(value -> out.add(value.getAsString()));
		return out;
	}

	private static Iterable<JsonElement> array(JsonObject f, String key)
	{
		JsonElement value = f.get(key);
		return value != null && value.isJsonArray() ? value.getAsJsonArray() : List.of();
	}

	private static JsonObject read(String name)
	{
		try (Reader in = new InputStreamReader(Loadouts.class.getResourceAsStream("/loadouts/" + name + ".json"), StandardCharsets.UTF_8))
		{
			return new JsonParser().parse(in).getAsJsonObject();
		}
		catch (Exception e)
		{
			throw new IllegalStateException("fixture " + name, e);
		}
	}
}
