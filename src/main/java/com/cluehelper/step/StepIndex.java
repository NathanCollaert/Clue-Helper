package com.cluehelper.step;

import com.cluehelper.BundledData;
import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
import java.util.*;
import java.util.function.*;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import static java.util.stream.Collectors.*;

/**
 * Gson fills this from {@code steps.json}, baked by the test source set's {@code StepLoader} from the step files
 * Clue-Helper-Tools/tools/steps/generate.py writes: field names are its JSON keys. Keys iterate in sorted order, which
 * the golden routes' sample depends on.
 */
public final class StepIndex
{
	private static final String FILE = "steps.json";

	@Getter
	Map<String, Entry> steps = Map.of();
	/** Core's spots of both tiers, centred where the cache's rows put them. */
	@Getter
	List<Spot> hotColdSpots = List.of();

	public static StepIndex read(Gson gson)
	{
		return BundledData.read(gson, StepIndex.class, FILE);
	}

	public static StepIndex empty()
	{
		return new StepIndex();
	}

	public Entry entry(String key)
	{
		return steps.get(key);
	}

	@Getter
	public static final class Entry
	{
		/** A key the data lacks: every getter answers empty. */
		public static final Entry NONE = new Entry();

		String tier;
		/** Which quest places the step's NPC for each player (Viggora); null for an NPC always at its targets. */
		LearnPlace learnPlace;
		List<WorldPoint> tiles = List.of();
		List<Target> targets = List.of();
		Stash stash;
		/** Hand data: where a step with no tile (a kill task) is done. */
		Area area;
		/** Hand data: a walkable tile beside a blocked target tile; null when the target is walkable. */
		WorldPoint stand;
		List<Requires> requires = List.of();
		/** Hand data: worn gear the talk needs, picked from what the player owns. */
		List<Gear> gear = List.of();
		/** Hand data: where the step's NPC wanders far from core's tile (Wingstone across the desert); null for most. */
		Wander wander;
		WayIn entry;
		/** Hand data: how to get to a target no route reaches (a Sailing island); null for the rest. */
		String reach;
		List<Place> places;
		/** Core's items the task can do without (a rake for a weeded patch), by core's names for them. */
		List<String> optional = List.of();
		/** Core's items the task does without from these skill levels on (a harpoon, fishing barehanded), by core's names. */
		Map<String, List<Level>> optionalFrom = Map.of();
		/** Core's items the task does without once one of these varbits is set (a rake after buying auto-weed), by core's names. */
		Map<String, List<Integer>> optionalWith = Map.of();
		/** Once one of these is owned the task is done anywhere: a sacred eel needs only a knife, not Zul-Andra's spots. */
		List<Integer> anywhereWith = List.of();
		/** The task travels to one of the player's planted spirit trees: the route ends with the teleport to the first grown one. */
		boolean toPlantedTree;
		/** The task plants a seed in a farming patch, cleared first of weeds or a crop. */
		boolean plants;
		/** The step is in the dark, where core asks for no light source. */
		boolean light;
		/** Other items that do what one of core's items does (a vial of water and a cadantine for the unfinished potion). */
		List<Alternative> alternatives = List.of();
		/** How the task's item is made from what is carried, step by step (clean the herb, then make the potion). */
		List<Making> making = List.of();
		/** The spell the task casts (Lvl-5 Enchant), or null. */
		Cast cast;
		/** The spellbook the task is done on, or null for any. */
		String book;
		/** Quest steps: never guided. */
		boolean hidden;
		/** The skill levels the task itself needs; boosts count. */
		List<Level> levels = List.of();
		/** Hand data: what else the task needs, all of it: quests finished and varbits set (Jorral gives the device after Making History). */
		List<Need> needs = List.of();
		/** Hand data: the track a music clue plays; null for every other step. */
		Music music;
		/** Hand data: ids core accepts for the task's items that the game doesn't (an ornament whip for Sherlock's abyssal demons). */
		Set<Integer> rejects = Set.of();
		/** Baked: the places visited in turn, the last ({@link Stage.Kind#FINAL}) core's targets; empty for one place. */
		List<Stage> stages = List.of();
		/** Baked: what is done once at the step, {@link Step#NPC_NAME} for core's name of its NPC (see guide's Acts). */
		List<SubStep> acts = List.of();
		/** Baked: the step's one act, shown at a marker or once its stages are done. */
		SubStep mainAct;
		/** Baked: who a walk to an area step's targets ends on (the monsters killed there). */
		Set<Integer> arriveNpcs = Set.of();
		/** Baked: how many of an item core's requirements ask for, by item id, where it is more than one (3 mithril bars). */
		Map<Integer, Integer> amounts = Map.of();
		/** Baked: the step's NPC only drops the key for its object, so the step is done at the object. */
		boolean keyFromNpc;
		/** Baked: the prayer a Sherlock task turns on, or null. */
		Prayer prayer;
		/**
		 * Baked for a master cryptic: the stage it is as one part of a three-step. {@link Step#NPC_NAME} stands for an NPC
		 * whose name changes with a quest (the Warriors' Guild doorman).
		 */
		Stage part;
		/** Baked: what is done at the place before the task, in order (Alry's bird, then king worms for aerial fishing). */
		List<SubStep> beforeActs = List.of();
		/** Baked: the monsters that attack at the step (a double agent, a hot/cold spot's mage). */
		Set<Integer> enemies = Set.of();
		/** Baked: the seeds a planting task plants, outlined at the task. */
		List<Integer> plantItems = List.of();

		/** A step of the plugin's own, done by these acts alone (a master clue dropped where another is picked up). */
		public static Entry ofActs(List<SubStep> acts)
		{
			Entry entry = new Entry();
			entry.acts = List.copyOf(acts);
			return entry;
		}

		/** A three-step: what its unsolved parts need. */
		static Entry ofParts(String tier, List<Entry> unsolved)
		{
			Entry entry = new Entry();
			entry.tier = tier;
			entry.requires = unsolved.stream().flatMap(part -> part.getRequires().stream()).collect(toUnmodifiableList());
			entry.gear = unsolved.stream().flatMap(part -> part.getGear().stream()).collect(toUnmodifiableList());
			return entry;
		}

		/** The needs the act wants worn, by name; gear for a way in is put on before going in instead. */
		public List<String> getWornNeeds()
		{
			List<String> names = new ArrayList<>();
			getGear().forEach(item -> names.add(item.getName()));
			if (entry == null)
			{
				wornRequires().forEach(need -> names.add(need.getName()));
			}
			return List.copyOf(names);
		}

		/** The requirements that are gear to wear. */
		public List<Requires> wornRequires()
		{
			return getRequires().stream().filter(Requires::isWear).collect(toList());
		}

		/** The requirements the player still has to meet: none a finished quest waives. */
		public List<Requires> requiresFor(Predicate<Quest> finished)
		{
			return getRequires().stream().filter(need -> !need.isWaivedBy(finished)).collect(toList());
		}

		/** The requirements to wear going in, but those the player meets by what they carry (a talisman). */
		public List<Requires> wornRequiresFor(Predicate<Quest> finished, Set<Integer> carriedIds)
		{
			return requiresFor(finished).stream().filter(need -> need.isWear() && !need.isCarriedInstead(carriedIds))
				.collect(toList());
		}

		public List<Place> getPlaces()
		{
			return places == null ? List.of() : places;
		}
	}

	/** A cache target: a tile, an NPC, an object, an NPC killed for a key before a search, or a kill. */
	@Getter
	public static final class Target
	{
		public enum Kind
		{
			@SerializedName("coord")
			COORD,
			@SerializedName("npc")
			NPC,
			@SerializedName("loc")
			LOC,
			/** Kill an NPC for a key, then search. */
			@SerializedName("key")
			KEY,
			@SerializedName("kill")
			KILL
		}

		Kind kind;
		WorldPoint tile;
		List<Integer> npcs = List.of();
		/** The key's item id; -1 for a target with none. */
		int key = -1;
		/** Where the key's NPCs are killed. */
		WorldPoint keyTile;
		/** An object's name when talking is all it does (the spirit tree); null otherwise. */
		String talkTo;
		/** A loc target's object ids: its own and the cache's fallback form. */
		Set<Integer> locs = Set.of();
	}

	@Getter
	public static final class Stash
	{
		WorldPoint tile;
	}

	@Getter
	public static final class Area
	{
		/** The main spawn first, then the others the route may go to instead. */
		List<WorldPoint> tiles = List.of();
	}

	/**
	 * An NPC's wander range: the box it walks in, less a box inside it never enters,
	 * and tiles across it that routes may end on.
	 */
	@Getter
	public static final class Wander
	{
		Box area;
		/** The box it never enters; null when there is none. */
		Box exclude;
		List<WorldPoint> tiles = List.of();
		/** Where to look, shown under the walk. */
		String text;

		public boolean contains(WorldPoint at)
		{
			return Box.within(area, at) && !Box.within(exclude, at);
		}
	}

	/** West, south, east and north edges, inclusive, on one plane. */
	@Value
	public static class Box
	{
		int west;
		int south;
		int east;
		int north;
		int plane;

		static boolean within(Box box, WorldPoint at)
		{
			return box != null && at != null && at.getPlane() == box.plane && at.getX() >= box.west && at.getY() >= box.south
				&& at.getX() <= box.east && at.getY() <= box.north;
		}
	}

	/** The skills a way-in item's ids each need a level in, and that level by id (the logs of a pyre ship). */
	@Getter
	public static final class ItemLevels
	{
		List<Skill> skills = List.of();
		Map<Integer, Integer> byId = Map.of();

		public boolean isUsableAt(int id, ToIntFunction<Skill> level)
		{
			return skills.stream().allMatch(skill -> level.applyAsInt(skill) >= byId.getOrDefault(id, 0));
		}
	}

	/** A quest to finish or start, or a varbit or varp that must hold a value, before the task can be done. */
	@Getter
	public static final class Need
	{
		/** Null for a var need. */
		Quest quest;
		/** The quest only has to be started (Falo talks once The Fremennik Trials is under way). */
		boolean started;
		/** A quest's progress kept in a varp rather than a varbit (Priest in Peril's); zero for a varbit need. */
		int varp;
		Compare compare = Compare.EQUALS;
		/** For {@link Compare#NOT_BETWEEN}: the first value that meets the need again. */
		int until;

		public enum Compare
		{
			EQUALS,
			/** A quest at or past a stage. */
			AT_LEAST,
			/** Not in a stretch of a quest (Song of the Elves from its start until Seren is beaten). */
			NOT_BETWEEN
		}

		public boolean isMetBy(int current)
		{
			switch (compare)
			{
				case EQUALS:
					return current == value;
				case AT_LEAST:
					return current >= value;
				case NOT_BETWEEN:
					return current < value || current >= until;
			}
			throw new IllegalStateException("unknown comparison " + compare);
		}
		int varbit;
		int value;
		/** What a varbit need is, for the note ("Barbarian Training's Firemaking part"). */
		String text;
	}

	@Getter
	public static final class Music
	{
		String track;
	}

	@Getter
	public static final class Level
	{
		Skill skill;
		int level;
	}

	/** A spell cast on an item: its spellbook buttons in click order (a group, then the spell), and the items. */
	@Getter
	public static final class Cast
	{
		List<Integer> widgets = List.of();
		List<Integer> on = List.of();
	}

	/** One step of making: its text and the items used, each group any of its ids; the first group is what is worked on. */
	@Getter
	public static final class Making
	{
		/** Null when nothing is done before the product is picked (the tablet lectern). */
		String text;
		List<List<Integer>> items = List.of();
		/** The product to pick in the "How many do you wish to make?" box or a product screen; -1 when the step has none. */
		int make = -1;
		/** The button that confirms the product, outlined with it; -1 when picking it makes it. */
		int confirm = -1;
	}

	/** Core's item {@code instead}, or one of each group of {@code all}. */
	@Getter
	public static final class Alternative
	{
		int instead;
		/** What the replacement is called where it is listed as missing; null for an alternative to core's item. */
		String name;
		List<List<Integer>> all = List.of();
		/** Core's item can't be brought (Entrana turns away armour): only the parts are withdrawn, and it is made there. */
		boolean madeThere;
		/**
		 * How many of a part's item it takes, where more than one: the leather for this piece and the pieces made after it, so
		 * what is left still counts once a piece is made.
		 */
		Map<Integer, Integer> counts = Map.of();
	}

	/** Worn gear adding up to at least {@code atLeast} of its bonus (Ghommal's +100 melee strength). */
	@Getter
	public static final class Gear
	{
		String bonus;
		int atLeast;
		String name;

		public GearBonus getBonus()
		{
			return GearBonus.valueOf(bonus);
		}
	}

	/** The quest that places the step's NPC at one of its targets for each player. */
	@Getter
	public static final class LearnPlace
	{
		/** A {@link net.runelite.api.Quest} name. */
		String quest;
	}

	/** An NPC's option that puts a worn requirement on, where the item has no Wear of its own (Larry's Tuxedo-time). */
	@Getter
	public static final class PutOn
	{
		List<Integer> npcs = List.of();
		String option;
		String text;
		/** The slots the gear goes in, emptied before the NPC is asked (the suit's cape slot, and gloves). */
		List<EquipmentInventorySlot> free = List.of();
	}

	/** Items the way in needs; any one of {@link #getIds()} does. */
	@Getter
	public static final class Requires
	{
		/** Null when the item goes on by its own Wear. */
		PutOn putOn;
		List<Integer> ids = List.of();
		String name;
		/** Brought only by a player owning one of {@link #ids} (a nose peg); with {@link #firstPreferred}, the first owned. */
		boolean broughtIfOwned;
		/** Worn to go in (a diving helmet), not just carried (a spade). */
		boolean wear;
		/** Of a worn requirement, the items that do as well just carried (a talisman beside the tiara); empty for none. */
		@Getter(AccessLevel.NONE)
		List<Integer> carried = List.of();
		/** Who drops it for a player owning none (the Mercenary Captain's Metal key); null when it can't be got there. */
		From from;
		/** A quest whose finishing makes it unneeded (Monkey Madness II, for the Elder Guard's greegree); null for none. */
		@Getter(AccessLevel.NONE)
		String unlessQuest;
		/** Levels an id of the item needs, so a log is only asked for when the player can use it; null when no id needs one. */
		ItemLevels itemLevels;
		/** Of the ids the player owns more than one, the first listed is the one brought (a tinderbox over a bow). */
		boolean firstPreferred;
		/** {@code [varbit, value]} pairs that, all met, make it unneeded (God Wars' ropes, tied for good); empty for none. */
		@Getter(AccessLevel.NONE)
		List<int[]> unlessVarbits = List.of();

		public boolean isWaivedBy(Predicate<Quest> finished)
		{
			return unlessQuest != null && finished.test(Quest.valueOf(unlessQuest));
		}

		public boolean isWaivedByVarbits(IntUnaryOperator varbit)
		{
			return !unlessVarbits.isEmpty() && unlessVarbits.stream().allMatch(pair -> varbit.applyAsInt(pair[0]) == pair[1]);
		}

		public boolean isCarriedInstead(Set<Integer> carriedIds)
		{
			return carried.stream().anyMatch(carriedIds::contains);
		}
	}

	/**
	 * The way into a target's area: the object to use (-1 for none) and the box that counts as inside. The walk data
	 * holds it as a walk row (Clue-Helper-Tools/tools/walk), so routes already pass through it.
	 */
	@Getter
	public static final class WayIn
	{
		int object = -1;
		String option;
		/** The object's closed form, a separate object opened first (the werewolf trapdoor); -1 when none. */
		int closed = -1;
		/** Items used on the object to go in, each time (a rope on the Genie's crevice); empty when it is clicked. */
		List<Integer> use = List.of();
		WorldPoint tile;
		/** Where the way in lands. */
		WorldPoint to;
		@Getter(AccessLevel.NONE)
		Box inside;
		/** The way's own floors on the way in (the pyramid's lower levels). */
		@Getter(AccessLevel.NONE)
		List<Box> partWay = List.of();
		/** Part way in, no line: the way can't be drawn (Pyramid Plunder's doors open in no fixed order). */
		boolean noLine;
		/** The way by name, as a walk leads to it: "the Nature Altar's ruins". */
		String text;
		/** The guide's line that goes in: "Enter the Nature Altar's ruins". */
		String act;
		/** The line on the way's own floors, part way in; null to keep {@link #act}. */
		String partWayAct;
		/** The chat options to pick, in order, when the way in is a conversation (Shantay's arrest). */
		List<String> dialogue = List.of();
		/** Ground items to pick up part way in before going on (the Mogre Camp's rocks); null when none. */
		PickUp pickUp;
		/** Its gear goes on at the way in, not before the walk there (a sled is only ridden at the top). */
		boolean gearThere;
		/** Entered at one of several places, the one used last remembered (the Barrows crypt with the tunnel). */
		boolean remembered;
		/** For a remembered way not known yet: the objects, one of which leads in, tried with its option (the six sarcophagi). */
		List<Integer> tried = List.of();
		/** For a remembered way: the game line that forgets the place (the Barrows chest's count, once looted). */
		String forgetOn;
		/** For a remembered way: its line once the place is known. */
		String rememberedAct;
		/** For a remembered way: the line after trying a place that doesn't lead in, and the way back out of it; null for none. */
		WrongPlace wrongPlace;

		/** The line on the way's own floors. */
		public String getPartWayLine()
		{
			return partWayAct != null ? partWayAct : act;
		}

		public boolean isInside(WorldPoint at)
		{
			return Box.within(inside, at);
		}

		/** On the way in, not yet inside. */
		public boolean isPartWay(WorldPoint at)
		{
			return partWay.stream().anyMatch(box -> Box.within(box, at));
		}
	}

	/** The game's {@code line} on trying a wrong place (a crypt without the tunnel), then {@code option} on {@code objects} out. */
	@Getter
	public static final class WrongPlace
	{
		String line;
		List<Integer> objects = List.of();
		String option;
		String act;
	}

	/** {@code count} of ground item {@code id}, then {@code option} on one of {@code objects} to go on. */
	@Getter
	public static final class PickUp
	{
		int id;
		int count;
		String name;
		List<Integer> objects = List.of();
		String option;
		/** What to do once they are picked up: "enter the cavern". */
		String then;
		/** Where the game counts them when they don't go to the inventory (under water); -1 for none. */
		int varbit = -1;
		/** Where they lie, edged on the ground: the line leads into it, and each one in sight is outlined. */
		Box area;
	}

	@Getter
	public static final class Place
	{
		/** What the task is done on there (an anvil), outlined; empty for a place with nothing to click. */
		List<Integer> objects = List.of();
		/** The area the task works anywhere in (the Dark Altar's reanimation ground); null for a place that is a tile. */
		Box span;

		public boolean spans(WorldPoint at)
		{
			return Box.within(span, at);
		}
	}

	/** An NPC killed for a way in's item: the bake turns it into the step's kill stage. */
	public static final class From
	{
	}

}
