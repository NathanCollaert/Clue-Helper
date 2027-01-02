package com.cluehelper.model;

import static org.junit.Assert.assertEquals;

import java.util.List;
import org.junit.Test;

/** Each form a line takes: a name with the mark of another kind would only be noticed by its colour in the game. */
public class SubStepTest
{
	private static final List<Integer> ANY = List.of(1);
	private static final Target NPC = Target.builder().npcs(ANY).build();
	private static final Target ITEM = Target.builder().items(ANY).option("Break").build();
	private static final Target OBJECT = Target.builder().objects(ANY).build();

	@Test
	public void aNameHasTheMarkOfItsKind()
	{
		assertMarked("Kill [@Penda]", "Kill [Penda]", NPC);
		assertMarked("Take the [*Key]", "Take the [Key]", Target.builder().groundItems(ANY).build());
		assertMarked("Search the [Crate]", "Search the [Crate]", OBJECT);
		assertMarked("Walk to the dig spot", "Walk to the dig spot", null);
	}

	@Test
	public void twoNamesEachHaveTheirOwn()
	{
		assertMarked("Use the [*God book] on [@Falo the Bard]", "Use the [God book] on [Falo the Bard]", Target.builder().items(ANY).npcs(ANY).build());
		assertMarked("Use the [*Needle] on the [*Leather]", "Use the [Needle] on the [Leather]", ITEM);
		assertMarked("Use [*Key] on the [Door]", "Use [Key] on the [Door]", Target.builder().items(ANY).objects(ANY).build());
		assertMarked("Cast [Enchant] on the [*Ring]", "Cast [Enchant] on the [Ring]", Target.builder().items(ANY).spell("Enchant").build());
	}

	@Test
	public void aPlaceHasNone()
	{
		assertMarked("[*Max cape]: [Crafting Guild] - {3}", "Max cape: [Crafting Guild] - {3}", ITEM);
		assertMarked("[*Max cape]: Teleport to Boat: [Entrana]", "Max cape: Teleport to Boat: [Entrana]", ITEM);
		assertMarked("[@Tyss (Spellbook)]: [Arceuus spellbook]", "Tyss (Spellbook): [Arceuus spellbook]", NPC);
		assertMarked("Fairy ring: [Mudskipper Point] - {A I Q}", "Fairy ring: [Mudskipper Point] - {A I Q}", OBJECT);
	}

	@Test
	public void theWordForTheActIsNoName()
	{
		assertMarked("Break: [*Varrock tablet]", "Break: [Varrock tablet]", ITEM);
		assertMarked("Break: [*Varrock tablet]: [GE]", "Break: Varrock tablet: [GE]", ITEM);
		assertMarked("Cast: Varrock Teleport: [GE]", "Cast: Varrock Teleport: [GE]", Target.builder().spell("Varrock Teleport").build());
		assertMarked("Deposit:", "Deposit:", NPC);
		assertMarked("Dig on [Ahrim's mound]", "Dig on [Ahrim's mound]", Target.builder().items(ANY).option("Dig").build());
	}

	private static void assertMarked(String marked, String line, Target target)
	{
		assertEquals(marked, new SubStep(line, target, null, null).lineWithKinds());
	}
}
