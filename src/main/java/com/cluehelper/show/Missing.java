package com.cluehelper.show;

import com.cluehelper.guide.Guide;
import com.cluehelper.model.Condition;
import java.math.RoundingMode;
import java.util.*;
import java.util.stream.*;
import lombok.*;
import net.runelite.api.Quest;

/** What the player lacks, sorted by how the box shows it. */
@Getter
@RequiredArgsConstructor
class Missing
{
	@Getter(AccessLevel.NONE)
	final Map<Condition, Guide.NeedInWords> needsInWords;
	@Getter(AccessLevel.NONE)
	final String notNamed;
	/** By need the ways to meet it, and by way the items it takes. */
	final Set<List<List<Guide.Picture>>> items = new LinkedHashSet<>();
	/** By what they are: the levels, the quests, the emotes and so on. */
	final SortedMap<String, Set<String>> lists = new TreeMap<>();
	/** What is in no list, a sentence each. */
	final Set<String> others = new LinkedHashSet<>();

	/** A need with words of its own shows by them. Of the ways to meet one those of nothing but items show, all of them. Where there is none, the first way does. */
	public void add(Condition need)
	{
		Guide.NeedInWords inWords = needsInWords.get(need);
		if (inWords != null)
		{
			(inWords.getList() == null ? others : listOf(inWords.getList())).add(inWords.getWords());
		}
		else if (need.getAll() != null)
		{
			need.getAll().forEach(this::add);
		}
		else if (need.getAny() != null)
		{
			List<Condition> ofItems = need.getAny().stream().filter(way -> partsOf(way).allMatch(part -> itemsAskedBy(part) != null)).collect(Collectors.toList());
			if (ofItems.isEmpty())
			{
				add(need.getAny().get(0));
			}
			else
			{
				addItems(ofItems);
			}
		}
		else if (itemsAskedBy(need) != null)
		{
			addItems(List.of(need));
		}
		else if (need.getLevel() != null)
		{
			listOf("Level").add(need.getLevel().getSkill().getName() + " <" + need.getLevel().getAtLeast() + ">");
		}
		else if (need.getQuest() != null)
		{
			Stream.of(Quest.values()).filter(quest -> quest.getId() == need.getQuest().getQuest()).map(Quest::getName).forEach(listOf("Quest")::add);
		}
		else
		{
			others.add(notNamed);
		}
	}

	private Set<String> listOf(String kind)
	{
		return lists.computeIfAbsent(kind, first -> new LinkedHashSet<>());
	}

	/** A group is one picture however many ways ask some of its items, as the webs that each blade cuts at its own pace. */
	private void addItems(List<Condition> ways)
	{
		Map<List<Object>, List<Guide.Picture>> picturesByWhatIsAsked = new LinkedHashMap<>();
		for (Condition way : ways)
		{
			List<Condition.Has> asked = partsOf(way).map(Missing::itemsAskedBy).collect(Collectors.toList());
			picturesByWhatIsAsked.putIfAbsent(
				asked.stream().map(has -> has.getGroup() == null ? has.getItems() : has.getGroup()).collect(Collectors.toList()),
				asked.stream().map(Missing::pictureOf).collect(Collectors.toList()));
		}
		items.add(List.copyOf(picturesByWhatIsAsked.values()));
	}

	private static Guide.Picture pictureOf(Condition.Has asked)
	{
		return new Guide.Picture(asked.getItems().get(0), asked.getCount() > 1 ? Guide.Picture.inShort(asked.getCount(), RoundingMode.UP) : null,
			asked.getCount(), asked.getCount());
	}

	private static Stream<Condition> partsOf(Condition way)
	{
		List<Condition> joined = way.getAll() != null ? way.getAll() : way.getAny();
		return joined == null ? Stream.of(way) : joined.stream().flatMap(Missing::partsOf);
	}

	/** Null where no item is asked. */
	private static Condition.Has itemsAskedBy(Condition part)
	{
		Condition.Wears wears = part.getWears();
		return wears == null ? part.getHas() : new Condition.Has(wears.getItems(), wears.getGroup(), wears.getCount(), true, false);
	}
}
