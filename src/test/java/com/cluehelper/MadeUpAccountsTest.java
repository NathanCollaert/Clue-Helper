package com.cluehelper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Condition;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.runelite.api.Quest;
import net.runelite.api.Skill;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;

public class MadeUpAccountsTest
{
	private static final int AGILITY_LEVEL = 70;
	private static final Condition AGILITY_70 = Condition.builder()
		.level(new Condition.Level(Skill.AGILITY, AGILITY_LEVEL, false))
		.build();
	private static final Condition LOST_CITY_FINISHED = Condition.builder()
		.quest(new Condition.QuestAt(Quest.LOST_CITY.getId(), false))
		.build();
	private static final Condition DRAMEN_STAFF_WITH_IT = Condition.builder()
		.has(new Condition.Has(List.of(ItemID.DRAMEN_STAFF), null, 1, true, false))
		.build();

	private static final List<String> FROM_MID_UP = List.of("mid", "maxed", "maxed, every teleport", "maxed, empty-handed",
		"ultimate ironman", "group ironman", "maxed, on the Ancient spellbook", "maxed, on the Lunar spellbook",
		"maxed, on the Arceuus spellbook", "maxed, with a house");

	private final Evaluator evaluator = new Evaluator();
	private final List<MadeUpAccount> accounts = MadeUpAccount.all();

	@Test
	public void anAccountMeansTheSameToV2AndToTheJudge()
	{
		Optional<TheJudge> onThisPc = TheJudge.onThisPc();
		assumeTrue("Skipped: the judge is not at " + TheJudge.JAR.toAbsolutePath(), onThisPc.isPresent());
		TheJudge judge = onThisPc.get();

		assertEquals(FROM_MID_UP,
			accountsThat(account -> judge.hasLevel(account, Skill.AGILITY, AGILITY_LEVEL)));
		assertEquals(accountsThat(account -> judge.hasLevel(account, Skill.AGILITY, AGILITY_LEVEL)),
			accountsThat(account -> evaluator.holds(AGILITY_70, account.playerState())));

		assertEquals(FROM_MID_UP,
			accountsThat(account -> judge.hasFinished(account, Quest.LOST_CITY)));
		assertEquals(accountsThat(account -> judge.hasFinished(account, Quest.LOST_CITY)),
			accountsThat(account -> evaluator.holds(LOST_CITY_FINISHED, account.playerState())));

		// The bank and the group storage reach the judge: there the maxed accounts and the group ironman have a staff.
		assertEquals(FROM_MID_UP,
			accountsThat(account -> judge.owns(account, ItemID.DRAMEN_STAFF)));
		assertEquals(List.of("mid", "ultimate ironman"),
			accountsThat(account -> judge.hasWithIt(account, ItemID.DRAMEN_STAFF)));
		assertEquals(accountsThat(account -> judge.hasWithIt(account, ItemID.DRAMEN_STAFF)),
			accountsThat(account -> evaluator.holds(DRAMEN_STAFF_WITH_IT, account.playerState())));
	}

	private List<String> accountsThat(Predicate<MadeUpAccount> holds)
	{
		return accounts.stream().filter(holds).map(MadeUpAccount::getName).collect(Collectors.toList());
	}
}
