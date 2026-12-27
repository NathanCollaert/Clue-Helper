package com.cluehelper;

import com.cluehelper.model.Condition;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.inject.Inject;
import net.runelite.api.Quest;
import net.runelite.client.game.ItemManager;

/** A condition as the game log writes it. Reads item names, so on the client thread. */
public class ConditionInWords
{
	@Inject
	private ItemManager itemManager;

	public String of(Condition condition)
	{
		if (condition.getAll() != null)
		{
			return joined("all", condition.getAll());
		}
		if (condition.getAny() != null)
		{
			return joined("any", condition.getAny());
		}
		if (condition.getNone() != null)
		{
			return joined("none", condition.getNone());
		}
		if (condition.getQuest() != null)
		{
			return (condition.getQuest().isStarted() ? "started " : "finished ") + nameOfQuest(condition.getQuest().getQuest());
		}
		if (condition.getLevel() != null)
		{
			return condition.getLevel().getAtLeast() + " " + condition.getLevel().getSkill().getName();
		}
		if (condition.getHas() != null)
		{
			Condition.Has has = condition.getHas();
			return has.getCount() + " " + nameOf(has.getGroup(), has.getItems()) + (has.isWorn() ? ", worn" : "");
		}
		if (condition.getWears() != null)
		{
			return nameOf(condition.getWears().getGroup(), condition.getWears().getItems()) + ", worn";
		}
		return Stream.of(condition.getVar(), condition.getEmpty(), condition.getPlace(), condition.getTotal(), condition.getCooldown(),
				condition.getCombatLevel(), condition.getFact(), condition.getCharged())
			.filter(Objects::nonNull)
			.map(leaf -> leaf.toString().replace("Condition.", ""))
			.findFirst()
			.orElse("nothing");
	}

	private String joined(String join, List<Condition> parts)
	{
		return parts.stream().map(this::of).collect(Collectors.joining("; ", join + "(", ")"));
	}

	private String nameOf(String group, List<Integer> items)
	{
		return group != null ? group : itemManager.getItemComposition(items.get(0)).getName();
	}

	private static String nameOfQuest(int id)
	{
		return Stream.of(Quest.values()).filter(quest -> quest.getId() == id).map(Quest::getName).findFirst().orElse("quest " + id);
	}
}
