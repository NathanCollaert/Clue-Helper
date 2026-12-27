package com.cluehelper.show;

import com.cluehelper.guide.Guide;
import com.cluehelper.model.Target;
import com.cluehelper.step.SceneFinder;
import java.util.*;
import java.util.stream.Stream;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.gameval.InventoryID;

/** What the box and the marks lack at this tick, as far as code can tell. It has to come from the plugin's own injector. */
@Singleton
public class BoxFaults
{
	private static final int IN_VIEW = 10;

	@Inject
	private Client client;

	@Inject
	private Guide guide;

	@Inject
	private SceneFinder sceneFinder;

	@Inject
	private TargetFinder targetFinder;

	public boolean saysSomethingHasNoName()
	{
		if (guide.getShown() == null || guide.getShown().getMissing() == null)
		{
			return false;
		}
		String standIn = guide.lineOf(Guide.Line.NOT_NAMED);
		Missing missing = new Missing(guide.getNeedsInWords(), standIn);
		missing.add(guide.getShown().getMissing());
		return missing.getOthers().contains(standIn);
	}

	/** Looks for what is asked by its id alone, where the marks also ask its tile and what it offers now. */
	public boolean isInViewAndNotMarked()
	{
		Guide.Entry now = guide.getShown() == null ? null : guide.getShown().getNow();
		boolean isAnythingMarked = !targetFinder.getFound().isEmpty() || !targetFinder.getParts().isEmpty();
		if (now == null || now.getSubStep().getTarget() == null || isAnythingMarked)
		{
			return false;
		}
		Target target = now.getSubStep().getTarget();
		boolean isInATab = Stream.of(target.getSpell(), target.getPrayer(), target.getTrack(), target.getEmote()).anyMatch(Objects::nonNull);
		return isInATab || isCarried(target) || isAnNpcThere(target) || isAnObjectNear(target);
	}

	private boolean isCarried(Target target)
	{
		ItemContainer inventory = client.getItemContainer(InventoryID.INV);
		return inventory != null && Stream.ofNullable(target.getItems()).flatMap(List::stream).anyMatch(inventory::contains);
	}

	private boolean isAnNpcThere(Target target)
	{
		return target.getNpcs() != null && client.getTopLevelWorldView().npcs().stream().anyMatch(npc -> target.getNpcs().contains(npc.getId()));
	}

	private boolean isAnObjectNear(Target target)
	{
		return sceneFinder.objectOf(target.toBuilder().at(null).build())
			.filter(object -> object.getWorldLocation().distanceTo(client.getLocalPlayer().getWorldLocation()) <= IN_VIEW)
			.isPresent();
	}
}
