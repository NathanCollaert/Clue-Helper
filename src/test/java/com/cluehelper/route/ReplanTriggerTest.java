package com.cluehelper.route;

import static org.junit.Assert.assertEquals;

import com.cluehelper.memory.StashMemory;
import com.cluehelper.step.Stage;
import com.cluehelper.step.Step;
import com.cluehelper.step.StepIndex;
import com.cluehelper.step.StepRequirements;
import com.google.gson.Gson;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.plugins.cluescrolls.clues.item.ItemRequirement;
import net.runelite.client.plugins.cluescrolls.clues.item.ItemRequirements;
import org.junit.Test;

/** The route planner replans whenever a step's needs differ from the last tick's, so needs built twice must be equal. */
public class ReplanTriggerTest
{
	private static final StepRequirements CORE_ITEM = StepRequirements.none()
		.plus(ItemRequirements.any("Abyssal whip", ItemRequirements.item(ItemID.ABYSSAL_WHIP), ItemRequirements.item(ItemID.LEAGUE_3_WHIP)));

	@Test
	public void theSameStepGivesEqualNeeds() throws IOException
	{
		StepIndex index = StepIndex.read(new Gson());
		StepNeeds needs = new StepNeeds(client(), id -> StashMemory.State.NONE, (bonus, owned) -> Map.of(), Set::of,
			quest -> false, () -> null);
		List<String> unstable = new ArrayList<>();
		for (Step core : DriftSteps.read().values())
		{
			Step step = core.toBuilder().requirements(CORE_ITEM)
				.data(Objects.requireNonNullElse(index.entry(core.getKey()), StepIndex.Entry.NONE)).build();
			Step keyOwned = step.toBuilder().stages(step.getStages().stream()
				.filter(stage -> stage.getKind() != Stage.Kind.KEY).collect(Collectors.toList())).build();
			if (!needs.of(step).equals(needs.of(step)))
			{
				unstable.add(step.getKey());
			}
			if (!needs.of(keyOwned).equals(needs.of(keyOwned)))
			{
				unstable.add(step.getKey() + " with its key owned");
			}
		}
		assertEquals(unstable.size() + " unstable", List.of(), unstable);
	}

	private static Client client()
	{
		return (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class},
			(proxy, method, args) ->
			{
				switch (method.getName())
				{
					case "getVarbitValue":
					case "getRealSkillLevel":
					case "getBoostedSkillLevel":
						return 0;
					case "getItemDefinition":
						return itemNamed("item " + args[0]);
					default:
						return null;
				}
			});
	}

	private static ItemComposition itemNamed(String name)
	{
		return (ItemComposition) Proxy.newProxyInstance(ItemComposition.class.getClassLoader(), new Class<?>[]{ItemComposition.class},
			(proxy, method, args) -> method.getName().equals("getName") ? name : null);
	}
}
