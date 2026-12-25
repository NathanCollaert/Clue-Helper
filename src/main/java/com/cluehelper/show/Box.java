package com.cluehelper.show;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.ClueHelperConfig.OverlayShown;
import com.cluehelper.guide.Guide;
import com.cluehelper.model.*;
import com.cluehelper.player.FactWatcher;
import com.cluehelper.route.Routes;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.stream.Collectors;
import javax.inject.*;
import net.runelite.api.events.GameTick;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.*;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.*;
import net.runelite.client.ui.overlay.components.*;

/**
 * What the guide holds, its parts in one order and one that has nothing left out. They are made once a tick, so an
 * item's picture that comes late is there a tick later.
 */
@Singleton
public class Box extends OverlayPanel
{
	private static final float AFTER_THE_GUIDE = -5;
	private static final float UNDER_CLUE_SCROLLS_BOX = PRIORITY_LOW - 0.01f;
	private static final Color DANGER = new Color(255, 60, 60);
	private static final Color NOTE = new Color(255, 170, 60);
	private static final Color UPCOMING = new Color(135, 135, 135);
	private static final int GAP_ABOVE_PICTURES = 4;
	// Three to a row they make five rows; more would make a box taller than a small game window.
	private static final int MOST_PICTURES_IN_A_NARROW_BOX = 15;
	private static final int WIDTH_FOR_MORE = ComponentConstants.STANDARD_WIDTH + 100;

	@Inject
	OverlayManager overlayManager;

	@Inject
	EventBus eventBus;

	@Inject
	ClientThread clientThread;

	@Inject
	ClueHelperConfig config;

	@Inject
	Guide guide;

	@Inject
	FactWatcher factWatcher;

	@Inject
	ClueScrollsBox clueScrollsBox;

	@Inject
	ItemPictures itemPictures;

	public void start()
	{
		setPriority(UNDER_CLUE_SCROLLS_BOX);
		setClearChildren(false);
		overlayManager.add(this);
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		overlayManager.remove(this);
		// After a tick that is still running, which would hide Clue Scroll's box again.
		clientThread.invoke(() ->
		{
			panelComponent.getChildren().clear();
			clueScrollsBox.putBack();
		});
	}

	/** Never changes: RuneLite keeps the place a player drags the box to by it. */
	@Override
	public String getName()
	{
		return "ClueHelperBox";
	}

	/** The right-click options of Clue Scroll's box while that is hidden, since nothing else would offer them. */
	@Override
	public List<OverlayMenuEntry> getMenuEntries()
	{
		Overlay hidden = clueScrollsBox.getHidden();
		return hidden == null ? super.getMenuEntries() : hidden.getMenuEntries();
	}

	/** The one whose settings RuneLite opens for the option "Configure". */
	@Override
	public Plugin getPlugin()
	{
		Overlay hidden = clueScrollsBox.getHidden();
		return hidden == null ? super.getPlugin() : hidden.getPlugin();
	}

	@Subscribe(priority = AFTER_THE_GUIDE)
	public void onStepAnswered(Routes.StepAnswered answered)
	{
		onGameTick(null);
	}

	@Subscribe(priority = AFTER_THE_GUIDE)
	public void onGameTick(GameTick tick)
	{
		panelComponent.getChildren().clear();
		panelComponent.setPreferredSize(new Dimension(ComponentConstants.STANDARD_WIDTH, 0));
		OverlayShown overlay = config.overlayShown();
		if (overlay == OverlayShown.SEPARATE)
		{
			clueScrollsBox.putBack();
		}
		else
		{
			clueScrollsBox.hide();
		}
		if (overlay == OverlayShown.COMBINED)
		{
			clueScrollsBox.lines().forEach(this::add);
		}
		if (overlay != OverlayShown.NONE && guide.getShown() != null && !guide.getShown().saysNothing())
		{
			addGap();
			add(TitleComponent.builder().text("Clue Helper").build());
			addPartsOf(guide.getShown());
		}
	}

	private void addPartsOf(Guide.Shown shown)
	{
		Missing missing = new Missing(this::sentenceOf);
		if (shown.getMissing() != null)
		{
			missing.add(shown.getMissing());
		}
		if (shown.getNow() != null && (shown.getMissing() == null || needsItsHeading(missing)))
		{
			add(new MarkedLine(shown.getNow().getSubStep().getLine(), Color.WHITE));
			if (!shown.getNow().getPictures().isEmpty())
			{
				addPictures(Set.of(List.of(shown.getNow().getPictures())));
			}
		}
		addMissing(missing);
		if (shown.getDanger() != null || !shown.getNotes().isEmpty())
		{
			addGap();
		}
		if (shown.getDanger() != null)
		{
			addText(shown.getDanger(), DANGER);
		}
		shown.getNotes().forEach(note -> addText(note, NOTE));
		if (shown.getAfter() != null && config.showTheNextStep())
		{
			addGap();
			add(LineComponent.builder()
				.left("Then: " + shown.getAfter().getLine().replaceAll("[\\[\\]{}]", ""))
				.leftFont(FontManager.getRunescapeSmallFont())
				.leftColor(UPCOMING)
				.build());
		}
	}

	/** A level, a quest and what to do once say for themselves that they are lacking; a picture and the stand-in line do not. */
	private boolean needsItsHeading(Missing missing)
	{
		return !missing.getItems().isEmpty() || missing.getOthers().contains(guide.lineOf(Guide.Line.NOT_NAMED));
	}

	private void addMissing(Missing missing)
	{
		if (!missing.getItems().isEmpty())
		{
			addPictures(missing.getItems());
		}
		addReasons("Level", missing.getLevels());
		addReasons("Quest", missing.getQuests());
		missing.getOthers().forEach(sentence ->
		{
			addGap();
			addText(sentence, NOTE);
		});
	}

	/** Where there is no route for the lack of a piece of the house the house was seen, so going there again shows nothing. */
	private String sentenceOf(Condition unnamed)
	{
		return factWatcher.getFacts().stream()
			.filter(fact -> fact.getName().equals(unnamed.getFact()) && fact.getKind() != Fact.Kind.HOUSE_PIECE && fact.getDoOnce() != null)
			.map(Fact::getDoOnce)
			.findFirst()
			.orElseGet(() -> guide.lineOf(Guide.Line.NOT_NAMED));
	}

	private void addReasons(String group, Collection<String> reasons)
	{
		if (!reasons.isEmpty())
		{
			addGap();
			addText(group, Color.WHITE);
			reasons.forEach(reason -> add(new MarkedLine("[-] " + reason, NOTE)));
		}
	}

	/**
	 * What is needed whatever the player picks stands together, first; a need with a choice has rows of its own, so that
	 * its "or" joins nothing else. A box the player made wider or narrower stays as they made it.
	 */
	private void addPictures(Collection<List<List<Guide.Picture>>> needs)
	{
		add(new ImageComponent(new BufferedImage(1, GAP_ABOVE_PICTURES, BufferedImage.TYPE_INT_ARGB)));
		if (itemPictures.howMany(needs) > MOST_PICTURES_IN_A_NARROW_BOX)
		{
			panelComponent.setPreferredSize(new Dimension(WIDTH_FOR_MORE, 0));
		}
		Dimension size = getPreferredSize() == null ? panelComponent.getPreferredSize() : getPreferredSize();
		int width = size.width - 2 * ComponentConstants.STANDARD_BORDER;
		List<Guide.Picture> neededAnyway = needs.stream()
			.filter(ways -> ways.size() == 1)
			.flatMap(ways -> ways.get(0).stream())
			.collect(Collectors.toList());
		if (!neededAnyway.isEmpty())
		{
			add(itemPictures.inRows(List.of(neededAnyway), width));
		}
		needs.stream().filter(ways -> ways.size() > 1).forEach(ways -> add(itemPictures.inRows(ways, width)));
	}

	/** An empty line, but at the top of the box and right under its title. */
	private void addGap()
	{
		List<LayoutableRenderableEntity> parts = panelComponent.getChildren();
		if (!parts.isEmpty() && !(parts.get(parts.size() - 1) instanceof TitleComponent))
		{
			addText("", Color.WHITE);
		}
	}

	private void addText(String text, Color color)
	{
		add(LineComponent.builder().left(text).leftColor(color).build());
	}

	private void add(LayoutableRenderableEntity part)
	{
		panelComponent.getChildren().add(part);
	}
}
