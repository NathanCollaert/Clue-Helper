package com.cluehelper.show;

import com.cluehelper.data.BakedFile;
import com.cluehelper.guide.Guide;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Step;
import com.cluehelper.model.SubStep;
import com.cluehelper.model.Target;
import com.cluehelper.model.Transport;
import com.cluehelper.route.Routes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.Value;
import net.runelite.api.Quest;
import net.runelite.api.Skill;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.http.api.RuneLiteAPI;

/** One kind of box, or one of its worst cases, as the guide would hold it: to look at in the game or outside it. */
@Value
public class BoxCase
{
	private static final BakedFile BAKED = new BakedFile(RuneLiteAPI.GSON);
	private static final String NECKLACE_TO_BURTHORPE = "Games necklace: [Burthorpe] - {1}";
	private static final String WALK_TO_DIG = "Walk to the dig spot";
	private static final String DIG = "Dig";
	private static final List<Integer> ANY = List.of(1);
	private static final Target ITEM = Target.builder().items(ANY).build();
	private static final Target NPC = Target.builder().npcs(ANY).build();
	private static final Target ITEM_ON_NPC = Target.builder().items(ANY).npcs(ANY).build();
	private static final Target SPELL_ON_ITEM = Target.builder().items(ANY).spell("Lvl-5 Enchant").build();

	String name;
	/** Null for no box. */
	Guide.Shown shown;

	@Override
	public String toString()
	{
		return name;
	}

	public static List<BoxCase> all()
	{
		List<BoxCase> cases = new ArrayList<>(approved());
		cases.addAll(sinceTheMockups());
		cases.addAll(worst());
		return cases;
	}

	/** Those approved as mockups. */
	static List<BoxCase> approved()
	{
		List<Guide.Picture> outfit = List.of(picture(ItemID.RUNE_FULL_HELM, null), picture(ItemID.BLUE_DRAGONHIDE_CHAPS, null),
			picture(ItemID.FIRE_BATTLESTAFF, null));
		List<Guide.Picture> deposits = List.of(picture(ItemID.DRAGON_SCIMITAR, null), picture(ItemID.DRAGON_PARRYINGDAGGER, null),
			picture(ItemID.FRIS_KINGLY_HELM, null), picture(ItemID.FIRE_BATTLESTAFF, null), picture(ItemID.TZHAAR_CAPE_FIRE, null),
			picture(ItemID.RUNE_PLATEBODY, null), picture(ItemID.RUNE_PLATELEGS, null), picture(ItemID.DRAGON_BOOTS, null),
			picture(ItemID.HUNDRED_GAUNTLETS_LEVEL_10, null), picture(ItemID.RING_OF_WEALTH, null),
			picture(ItemID.BOOKOFSCROLLS_CHARGED, null), picture(ItemID._4DOSEPRAYERRESTORE, "3"), picture(ItemID.SHARK, "8"),
			picture(ItemID.COINS, "250K"));
		return List.of(
			line("1 Go: a move", ITEM, NECKLACE_TO_BURTHORPE, WALK_TO_DIG),
			line("1 Go: the walk to a dig", WALK_TO_DIG, DIG),
			list("2 Bank: nothing taken", Guide.Line.WITHDRAW, NECKLACE_TO_BURTHORPE, picture(ItemID.SPADE, "0/1"),
				picture(ItemID.NECKLACE_OF_MINIGAMES_8, "0/1"), picture(ItemID.NATURERUNE, "0/3")),
			list("2 Bank: one taken", Guide.Line.WITHDRAW, NECKLACE_TO_BURTHORPE, new Guide.Picture(ItemID.SPADE, "1/1", 1, 0),
				picture(ItemID.NECKLACE_OF_MINIGAMES_8, "0/1"), picture(ItemID.NATURERUNE, "0/3")),
			list("3 Do: with a list", Guide.Line.PUT_ON, "Perform [Clap]", outfit.toArray(new Guide.Picture[0])),
			line("3 Do: no list", NPC, "Talk to [Hans]", null),
			line("4 Longest: a move", "Ornate jewellery box: [Fountain of Rune] - {J}", WALK_TO_DIG),
			line("4 Longest: an act", ITEM_ON_NPC, "Use [Greenman's ale(m)] on [Charlie the Tramp]", null),
			list("5 Most items", Guide.Line.DEPOSIT, NECKLACE_TO_BURTHORPE, deposits.toArray(new Guide.Picture[0])),
			line("6 Nothing: the last act", DIG, null),
			inWords("6 Nothing: loading", Routes.NoRoute.SEARCHING, null),
			new BoxCase("7 No route: the player", new Guide.Shown(null, null, wordsOf(Routes.NoRoute.NOTHING_REACHES).getNotes(), null, null, null, null, List.of())),
			inWords("7 No route: the plugin", Routes.NoRoute.NO_WAY_IN_THE_DATA, null),
			inWords("8 Something missing", Routes.NoRoute.STEP_CANNOT_BE_DONE, all(has(ItemID.SPADE),
				any(has(ItemID.ROPE), has(ItemID.XBOWS_GRAPPLE_TIP_BOLT_MITHRIL_ROPE)), level(Skill.AGILITY, 59), level(Skill.THIEVING, 50),
				quest(Quest.LOST_CITY))),
			new BoxCase("9 Warning: a risk", new Guide.Shown(entry(WALK_TO_DIG), lineOf(Guide.Line.WILDERNESS_LEVEL, 34), List.of(), null, subStep(DIG), null, null, List.of())),
			inWords("9 Bank not seen yet", Routes.NoRoute.BANK_NOT_SEEN, null),
			line("10 Combined", "Cast: [Lumbridge Teleport]", "Talk to [Hans]"));
	}

	private static List<BoxCase> sinceTheMockups()
	{
		Condition pastAQuest = Condition.builder().var(new Condition.Var(false, 1, Condition.Var.Test.IS, 1)).build();
		return List.of(
			line("11 An item with one place", ITEM, "Skull sceptre: [Barbarian Village]", WALK_TO_DIG),
			line("11 A spellbook change", ITEM, "Max cape: [Ancient spellbook]", "Cast: [Senntisten Teleport]"),
			line("11 The spell after it", "Cast: [Senntisten Teleport]", WALK_TO_DIG),
			line("11 A spell to a picked place", "Cast: Varrock Teleport: [Grand Exchange]", WALK_TO_DIG),
			line("11 A tablet", ITEM, "Break: [Varrock tablet]", WALK_TO_DIG),
			line("11 A scroll", ITEM, "Teleport: [Nardah teleport]", WALK_TO_DIG),
			line("11 A fairy ring", "Fairy ring: [Mudskipper Point] - {A I Q}", WALK_TO_DIG),
			line("11 A code with no name", "Fairy ring: {D J Q}", WALK_TO_DIG),
			list("11 Take off", Guide.Line.TAKE_OFF, "Deposit:", picture(ItemID.DRAGON_BOOTS, null), picture(ItemID.TZHAAR_CAPE_FIRE, null)),
			line("11 To where a teleport works", lineOf(Guide.Line.WALK_TO_WILDERNESS_LEVEL, 20), NECKLACE_TO_BURTHORPE),
			line("11 Out of the Wilderness", lineOf(Guide.Line.WALK_OUT_OF_THE_WILDERNESS), "Cast: [Lumbridge Teleport]"),
			new BoxCase("11 At the place, in danger", new Guide.Shown(null, lineOf(Guide.Line.WILDERNESS_LEVEL, 34), List.of(), null, null, null, null, List.of())),
			inWords("12 House not seen", Routes.NoRoute.HOUSE_NOT_SEEN, null),
			inWords("12 Off the map", Routes.NoRoute.OFF_THE_MAP, null),
			inWords("12 Nothing reaches", Routes.NoRoute.NOTHING_REACHES, all(has(ItemID.ROPE), quest(Quest.LOST_CITY))),
			inWords("12 In the Wilderness", Routes.NoRoute.IN_THE_WILDERNESS, null),
			inWords("12 Only through the Wilderness", Routes.NoRoute.ONLY_THROUGH_THE_WILDERNESS, null),
			inWords("12 Gear missing", Routes.NoRoute.STEP_CANNOT_BE_DONE, all(has(ItemID.IRON_2H_SWORD), has(ItemID.GNOME_ROBETOP_GREEN), has(ItemID.MITHRIL_PLATELEGS))),
			inWords("12 Cannot be paid", Routes.NoRoute.CANNOT_BE_PAID, all(hasOf(ItemID.COINS, 6400), hasOf(ItemID.AIRRUNE, 6))),
			inWords("12 Cannot be paid, no item", Routes.NoRoute.CANNOT_BE_PAID, null),
			inWords("12 Step not in the data", Routes.NoRoute.STEP_NOT_IN_THE_DATA, null),
			inWords("12 The search failed", Routes.NoRoute.SEARCH_FAILED, null),
			inWords("12 Data not loaded", Guide.Line.DATA_NOT_LOADED, null),
			inWords("12 Only a level and a quest", Routes.NoRoute.STEP_CANNOT_BE_DONE, all(level(Skill.AGILITY, 59), quest(Quest.LOST_CITY))),
			inWords("13 Lacking, with no name", Routes.NoRoute.NOTHING_REACHES, pastAQuest),
			inWords("13 Lacking, a tree not remembered", Routes.NoRoute.NOTHING_REACHES, fact("spirit tree grown at farming guild")),
			inWords("13 Lacking, part of a quest", Routes.NoRoute.NOTHING_REACHES, varbitAbove(VarbitID.MYREQUE_2_QUEST, 39)),
			inWords("13 Lacking, a miniquest", Routes.NoRoute.STEP_CANNOT_BE_DONE, varbitIsOne(VarbitID.BRUT_HERB_POTION)),
			inWords("13 Lacking, an emote", Routes.NoRoute.STEP_CANNOT_BE_DONE, varbitIsOne(VarbitID.EMOTE_CRAB)),
			inWords("13 Lacking, a music track", Routes.NoRoute.STEP_CANNOT_BE_DONE, needsOf("23155")),
			inWords("13 Lacking, one of each", Routes.NoRoute.NOTHING_REACHES, all(level(Skill.AGILITY, 59), quest(Quest.LOST_CITY),
				varbitAbove(VarbitID.MYREQUE_2_QUEST, 39), varbitIsOne(VarbitID.BRUT_HERB_POTION), varbitIsOne(VarbitID.EMOTE_CRAB))),
			inWords("13 Lacking, only a boat", Routes.NoRoute.NOTHING_REACHES, fact("sailed to the island")),
			inWords("13 Lacking, the spade is stored", Routes.NoRoute.STEP_CANNOT_BE_DONE, needsOf("2783")),
			new BoxCase("14 Nothing to show", null),
			line("15 A challenge: back to the person", NPC, "Talk to [Hans] again", "Type the answer: {28}"),
			line("15 A challenge: the answer", "Type the answer: {28}", null),
			line("15 An elite challenge: its scroll", ITEM, "Read the [scroll]", null),
			line("15 A puzzle box", ITEM, "Solve the [Puzzle box]", "Talk to [Hans] again"),
			line("15 A light box", ITEM, "Solve the [Light box]", "Talk to [Hans] again"),
			line("15 A track", "Play [Vision]", "Talk to [Cecilia]"),
			line("16 An enemy", NPC, "Kill the [Saradomin wizard]", DIG),
			line("16 Three enemies, off the spot", NPC, "Kill the [Ancient Wizards]", WALK_TO_DIG),
			line("17 A key: the kill", NPC, "Kill a [Guard dog]", "Take the [Key]"),
			line("17 A key: on the ground", ITEM, "Take the [Key]", "Open the [Drawers]"),
			line("17 What the key opens", "Open the [Drawers]", "Search the [Drawers]"),
			line("17 The pyre ship", "Build the [Pyre site]", "Kill the [Ferocious barbarian spirit]"),
			list("18 Slots to empty", Guide.Line.TAKE_OFF, "Put on:", picture(ItemID.RUNE_PLATEBODY, null), picture(ItemID.RUNE_PLATELEGS, null)),
			list("18 Every slot to empty", Guide.Line.TAKE_OFF, "Perform [Headbang]", picture(ItemID.RUNE_FULL_HELM, null),
				picture(ItemID.TZHAAR_CAPE_FIRE, null), picture(ItemID.AMULET_OF_POWER, null), picture(ItemID.ABYSSAL_WHIP, null),
				picture(ItemID.RUNE_PLATEBODY, null), picture(ItemID.RUNE_PLATELEGS, null), picture(ItemID.HUNDRED_GAUNTLETS_LEVEL_10, null),
				picture(ItemID.DRAGON_BOOTS, null), picture(ItemID.RING_OF_WEALTH, null)),
			line("18 The walk to an emote", "Walk to the emote spot", "Put on:"),
			line("18 The first of two emotes", "Perform [Jump for Joy]", "Perform [Blow Kiss]"),
			line("18 An emote: its last act", NPC, "Talk to [Uri]", null),
			line("18 The bullroarer", ITEM, "Swing the [Bullroarer]", "Talk to [Uri]"),
			line("19 A filled STASH unit", "Search the [STASH unit]", "Perform [Salute]"),
			list("19 STASH: worn gear to take off", Guide.Line.TAKE_OFF, "Put in the [STASH unit]:", picture(ItemID.AMULET_OF_POWER, null), picture(ItemID.DIAMOND_RING, null)),
			new BoxCase("19 STASH items to put back after the casket", new Guide.Shown(new Guide.Entry(subStep("Put in the [STASH unit]:"),
				List.of(picture(ItemID.AMULET_OF_POWER, null), picture(ItemID.DIAMOND_RING, null)), null),
				null, List.of(), null, null, null, null, List.of())),
			line("21 A way in: the weight", "Weigh less than 28 kg", "Murphy: [Diving]"),
			line("21 A way in: a door", "Tomb Door: [Pick-lock]", "Speartrap: [Pass]"),
			list("21 A way in: what is not let in", Guide.Line.DEPOSIT, "Ship: [Entrana]", picture(ItemID.DRAGON_SCIMITAR, null), picture(ItemID.RUNE_PLATEBODY, null), picture(ItemID.DRAGON_BOOTS, null)),
			inWords("21 Only by the player's own boat", Routes.NoRoute.STEP_CANNOT_BE_DONE, all(level(Skill.SAILING, 81), fact("sailed to the island"))),
			warned("23 A warning: the crypt", "Search the [Sarcophagus]", "Put on:", "BARROWS_BROTHER"),
			warned("23 A warning: the tunnels", "Use [Strange old lockpick] on the [Door]", "Perform [Jig]", "BARROWS_PRAYER"),
			line("24 A task: a spell on an item", SPELL_ON_ITEM, "Cast [Lvl-5 Enchant] on the [dragonstone jewellery]", "Talk to [Sherlock]"),
			warned("24 A task: no patch is free", "Rake the [Allotment]", "Talk to [Sherlock]", "ALLOTMENTS_IN_USE"),
			warned("24 A task: every rock mined out", "Mine the [Runite rocks]", "Talk to [Sherlock]", "RUNITE_MINED_OUT"),
			warned("24 A task: a prayer the filters hide", "Activate [Chivalry]", "Talk to [Sherlock]", "PRAYER_HIDDEN"));
	}

	private static List<BoxCase> worst()
	{
		int[] carriedAndWorn = IntStream.concat(IntStream.of(ItemID.DRAGON_BOOTS, ItemID.TZHAAR_CAPE_FIRE, ItemID.RUNE_PLATEBODY, ItemID.RUNE_PLATELEGS,
			ItemID.RING_OF_WEALTH, ItemID.FIRE_BATTLESTAFF, ItemID.DRAGON_SCIMITAR), IntStream.range(ItemID.SHARK, ItemID.SHARK + 32)).toArray();
		Guide.Picture[] everything = IntStream.of(carriedAndWorn).mapToObj(item -> picture(item, null)).toArray(Guide.Picture[]::new);
		everything[everything.length - 1] = picture(ItemID.COINS, "2.1B");
		return List.of(
			line("20 The longest line", ITEM, "Master scroll book: [Revenant cave teleport (level 40 entrance)]", WALK_TO_DIG),
			line("20 The longest with a key", "Fairy ring: [Myreque hideout under The Hollows] - {D L S}",
				"Master scroll book: [Revenant cave teleport (level 40 entrance)]"),
			line("20 The longest spellbook change", "Ancient Pyramid altar (Pray-at): [Standard spellbook]", "Cast: Teleport to Boat: [Void Knights' Outpost]"),
			line("20 The longest tablet", ITEM, "Break: Teleport to Boat tablet: [Void Knights' Outpost]", WALK_TO_DIG),
			line("20 The longest name and answer", NPC, "Talk to [Donovan the Family Handyman] again", "Type the answer: {13112221}"),
			list("21 Everything to deposit", Guide.Line.DEPOSIT, NECKLACE_TO_BURTHORPE, everything),
			list("21 Large counts", Guide.Line.WITHDRAW, NECKLACE_TO_BURTHORPE, picture(ItemID.COINS, "0/3.2K"), picture(ItemID.LAWRUNE, "125/1K"),
				new Guide.Picture(ItemID.COINS, "1.2M/3.2K", 3_200, 0)),
			inWords("22 A web, eighteen ways", Routes.NoRoute.NOTHING_REACHES, web()),
			inWords("22 The most needs", Routes.NoRoute.STEP_CANNOT_BE_DONE, needsOf("Enchant some Dragonstone Jewellery.")),
			inWords("22 Any whole set of six", Routes.NoRoute.STEP_CANNOT_BE_DONE, needsOf("Do a jig at the barrows chest.")),
			inWords("22 The longest quest", Routes.NoRoute.STEP_CANNOT_BE_DONE, all(quest(longestQuest()), level(Skill.RUNECRAFT, 99))));
	}

	private static Condition web()
	{
		List<Condition> ways = BAKED.load("crossings", Transport.class).stream()
			.filter(row -> row.getName().equals("Slash Web"))
			.collect(Collectors.groupingBy(Transport::getStart)).values().iterator().next().stream()
			.map(Transport::getNeeds)
			.collect(Collectors.toList());
		return Condition.builder().any(ways).build();
	}

	private static Condition needsOf(String startOfTheKey)
	{
		return BAKED.load("steps", Step.class).stream().filter(step -> step.getKey().startsWith(startOfTheKey)).findFirst().orElseThrow().getNeeds();
	}

	private static Quest longestQuest()
	{
		return Stream.of(Quest.values()).max(Comparator.comparingInt(quest -> quest.getName().length())).orElseThrow();
	}

	private static BoxCase line(String name, String line, String after)
	{
		return line(name, null, line, after);
	}

	/** With what is clicked, whose kind gives its name a colour. */
	private static BoxCase line(String name, Target clicked, String line, String after)
	{
		return new BoxCase(name, new Guide.Shown(new Guide.Entry(new SubStep(line, clicked, null, null), List.of(), null), null, List.of(), null, after == null ? null : subStep(after), null, null, List.of()));
	}

	/** With a warning at one step under the line, by the key of its words. */
	private static BoxCase warned(String name, String line, String after, String warning)
	{
		return new BoxCase(name, new Guide.Shown(entry(line), null, wordsOf(warning).getNotes(), null, subStep(after), null, null, List.of()));
	}

	private static BoxCase list(String name, Guide.Line line, String after, Guide.Picture... pictures)
	{
		return new BoxCase(name, new Guide.Shown(new Guide.Entry(subStep(lineOf(line)), List.of(pictures), null), null, List.of(), null, subStep(after), null, null, List.of()));
	}

	/** As the guide says it. */
	private static BoxCase inWords(String name, Enum<?> why, Condition missing)
	{
		Guide.Words words = wordsOf(why);
		return new BoxCase(name, new Guide.Shown(words.getLine() == null ? null : entry(words.getLine()), null,
			missing == null ? words.getNotes() : List.of(), missing, null, null, null, List.of()));
	}

	private static Guide.Words wordsOf(Enum<?> why)
	{
		return wordsOf(why.name());
	}

	private static Guide.Words wordsOf(String key)
	{
		return BAKED.load("box-words", Guide.Words.class).stream().filter(words -> words.getKey().equals(key)).findFirst().orElseThrow();
	}

	static String lineOf(Guide.Line line, Object... numbers)
	{
		return String.format(wordsOf(line).getLine(), numbers);
	}

	private static Guide.Entry entry(String line)
	{
		return new Guide.Entry(subStep(line), List.of(), null);
	}

	private static SubStep subStep(String line)
	{
		return new SubStep(line, null, null, null);
	}

	private static Guide.Picture picture(int item, String count)
	{
		return new Guide.Picture(item, count, 1, 1);
	}

	private static Condition all(Condition... parts)
	{
		return Condition.builder().all(List.of(parts)).build();
	}

	private static Condition any(Condition... ways)
	{
		return Condition.builder().any(List.of(ways)).build();
	}

	private static Condition has(int item)
	{
		return hasOf(item, 1);
	}

	private static Condition hasOf(int item, int count)
	{
		return Condition.builder().has(new Condition.Has(List.of(item), null, count, false, false)).build();
	}

	private static Condition level(Skill skill, int atLeast)
	{
		return Condition.builder().level(new Condition.Level(skill, atLeast, false)).build();
	}

	private static Condition quest(Quest quest)
	{
		return Condition.builder().quest(new Condition.QuestAt(quest.getId(), false)).build();
	}

	private static Condition varbitIsOne(int varbit)
	{
		return Condition.builder().var(new Condition.Var(false, varbit, Condition.Var.Test.IS, 1)).build();
	}

	private static Condition varbitAbove(int varbit, int value)
	{
		return Condition.builder().var(new Condition.Var(false, varbit, Condition.Var.Test.ABOVE, value)).build();
	}

	private static Condition fact(String name)
	{
		return Condition.builder().fact(name).build();
	}
}
