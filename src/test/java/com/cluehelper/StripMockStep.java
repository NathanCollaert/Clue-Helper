package com.cluehelper;

import static com.cluehelper.BoxMockCase.wanted;
import static com.cluehelper.HighlightMockCase.*;

import com.cluehelper.BoxMockCase.BoxMockCaseBuilder;
import com.cluehelper.BoxMockCase.Item;
import java.util.List;
import lombok.Value;
import net.runelite.api.gameval.ItemID;

/**
 * One moment of an example clue step: the box it shows and the one highlight of it that the highlight
 * mock can draw. The rows are those of the strips document, in its order, so six very different steps
 * can be stepped through in the game.
 */
@Value
class StripMockStep
{
	String name;
	HighlightMockCase highlight;
	BoxMockCase box;

	@Override
	public String toString()
	{
		return name;
	}

	private static final String NECKLACE = "Games necklace: [Burthorpe] - {1}";
	private static final String NECKLACE_AFTER = "Games necklace: Burthorpe - 1";
	private static final String LUMBRIDGE = "Lumbridge Teleport";
	private static final String WALK_TO_DIG = "Walk to the dig spot";
	private static final String DIG = "Dig";
	private static final String TALK_TO_HANS = "Talk to [Hans]";
	private static final String TALK_TO_HANS_AFTER = "Talk to Hans";
	private static final String WITHDRAW = "Withdraw:";
	private static final String PERFORM_CLAP = "Perform [Clap]";
	private static final String PERFORM_CLAP_AFTER = "Perform Clap";
	private static final String TALK_TO_URI_AFTER = "Talk to Uri";
	private static final String FEEL_DEVICE = "Feel the [Strange device]";
	private static final String SEARCH_CHEST = "Search the [Chest]";

	private static final List<Item> SPADE_AND_NECKLACE = List.of(
		wanted(ItemID.SPADE, "0/1"), wanted(ItemID.NECKLACE_OF_MINIGAMES_8, "0/1"));
	private static final List<Item> OUTFIT_TO_WITHDRAW = List.of(
		wanted(ItemID.RUNE_FULL_HELM, "0/1"),
		wanted(ItemID.BLUE_DRAGONHIDE_CHAPS, "0/1"),
		wanted(ItemID.FIRE_BATTLESTAFF, "0/1"));
	private static final List<Item> DEVICE_AND_SPADE = List.of(
		wanted(ItemID.BEGINNER_DEVICE, "0/1"), wanted(ItemID.SPADE, "0/1"));

	static final StripMockStep[] ALL = {
		step("1.1 Dig: withdraw", OBJECT_FILL, box().line(WITHDRAW).items(SPADE_AND_NECKLACE).after(NECKLACE_AFTER)),
		step("1.2 Dig: the move", INVENTORY_ITEM, box().line(NECKLACE).after(WALK_TO_DIG)),
		step("1.3 Dig: the walk", PATH, box().line(WALK_TO_DIG).after(DIG)),
		step("1.4 Dig: dig", TILE_WITH_SPADE, box().line(DIG)),
		new StripMockStep("1.5 Dig: the casket", NOTHING, BoxMockCase.NO_BOX),

		step("2.1 Talk: the move", SPELL, box().line(LUMBRIDGE).after(TALK_TO_HANS_AFTER)),
		step("2.2 Talk: talk", NPC_FILL, box().line(TALK_TO_HANS)),
		step("2.3 Talk: again", NPC_FILL, box().line(TALK_TO_HANS + " again").after("Type the answer")),
		step("2.4 Talk: the answer", NOTHING, box().line("Type the answer: {28}")),
		step("2.5 Talk: the next scroll", NOTHING, box().line("Loading...")),

		step("3.1 Emote: withdraw", OBJECT_FILL, box().line(WITHDRAW).items(OUTFIT_TO_WITHDRAW).after(NECKLACE_AFTER)),
		step("3.2 Emote: the move", INVENTORY_ITEM, box().line(NECKLACE).after("Put on:")),
		step("3.3 Emote: put on", AREA, box().line("Put on:").items(BoxMockCase.OUTFIT).after(PERFORM_CLAP_AFTER)),
		step("3.4 Emote: perform", TAB, box().line(PERFORM_CLAP).after(TALK_TO_URI_AFTER)),
		step("3.5 Emote: the double agent", NPC_FILL, box().line("Kill the [Double agent]").after(PERFORM_CLAP_AFTER)),
		step("3.6 Emote: perform again", TAB, box().line(PERFORM_CLAP).after(TALK_TO_URI_AFTER)),
		step("3.7 Emote: Uri", NPC_FILL, box().line("Talk to [Uri]")),
		step("3.8 Emote: put back", OBJECT_FILL, box().line("Put in the [STASH unit]:").items(BoxMockCase.OUTFIT)),

		step("4.1 Key: the move", SPELL, box().line("Ardougne Teleport").after("Kill a Guard dog")),
		step("4.2 Key: kill", NPC_FILL, box().line("Kill a [Guard dog]").after("Take the Key")),
		step("4.3 Key: take it", GROUND_ITEM, box().line("Take the [Key]").after("Open the Chest")),
		step("4.4 Key: open", OBJECT_FILL, box().line("Open the [Chest]").after("Search the Chest")),
		step("4.5 Key: search", OBJECT_FILL, box().line(SEARCH_CHEST)),

		step("5.1 Hot cold: withdraw", OBJECT_FILL, box().line(WITHDRAW).items(DEVICE_AND_SPADE).after(LUMBRIDGE)),
		step("5.2 Hot cold: the move", SPELL, box().line(LUMBRIDGE).after("Feel the Strange device")),
		step("5.3 Hot cold: feel", TILE_WITH_SPADE, box().line(FEEL_DEVICE)),
		step("5.4 Hot cold: feel again", PATH, box().line(FEEL_DEVICE)),
		step("5.5 Hot cold: dig", TILE_WITH_SPADE, box().line(DIG)),

		step("6.1 Three-step: part 1", NPC_FILL, box().line(TALK_TO_HANS).after("Fairy ring: A I Q")),
		step("6.2 Three-step: part 2", OBJECT_FILL,
			box().line("Fairy ring: [Mudskipper Point] - {A I Q}").after(WALK_TO_DIG)),
		step("6.3 Three-step: part 3", OBJECT_FILL, box().line("Search the [Crate]").after("Combine the torn pieces")),
		step("6.4 Three-step: combine", INVENTORY_ITEM, box().line("Combine the [Torn clue scroll] pieces")),
		step("6.5 Swap: keep this clue", NOTHING,
			box().headline("Keep this clue and its pieces").line("Loading...")),
		step("6.6 Swap: this one is quicker", NPC_FILL,
			box().headline("This clue is quicker than the kept one").line(TALK_TO_HANS)),
		step("6.7 Swap: drop the slower", INVENTORY_ITEM,
			box().line("Drop the [Clue scroll]").after("Take the kept Clue scroll")),
		step("6.8 Swap: take the kept", GROUND_ITEM, box().line("Take the [Clue scroll]").after(TALK_TO_HANS_AFTER)),
	};

	private static BoxMockCaseBuilder box()
	{
		return BoxMockCase.builder();
	}

	private static StripMockStep step(String name, HighlightMockCase highlight, BoxMockCaseBuilder box)
	{
		return new StripMockStep(name, highlight, box.build());
	}
}
