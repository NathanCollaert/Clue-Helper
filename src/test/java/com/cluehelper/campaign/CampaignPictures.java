package com.cluehelper.campaign;

import com.cluehelper.campaign.CampaignPanel.*;
import com.cluehelper.campaign.Ways.*;
import com.cluehelper.model.*;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.text.JTextComponent;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.laf.RuneLiteLAF;

/** Draws the campaign's panel in each of its states outside the game: gradlew campaignPictures. */
public class CampaignPictures
{
	private static final Path FOLDER = Path.of("build", "campaign-pictures");
	private static final int WIDTH = PluginPanel.PANEL_WIDTH + PluginPanel.SCROLLBAR_WIDTH;
	private static final int SCALE = 2;

	private static final Row DANCE = new Row("10200",
		"Dance at the crossroads north of Draynor. Equip an iron chain body, a sapphire ring and a longbow.", "Easy, emote, 10200");
	private static final Row PANIC_BY_THE_EGG = new Row("Panic by the big egg",
		"Panic by the big egg where no one dare goes and the ground is burnt. Beware of double agents! Equip a dragon med helm, "
			+ "a TokTz-Ket-Xil, a brine sabre, rune platebody and an uncharged amulet of glory.", "Master, emote");
	private static final List<Row> TO_COME = List.of(
		new Row("23160", "Alone", "Easy, music, 23160"),
		new Row("23165", "Talk to the Slayer Master in Burthorpe.", "Easy, cryptic, 23165"),
		new Row("12179", "Al Kharid mine", "Easy, map, 12179"));
	private static final List<Row> HARD_COORDINATES = List.of(
		new Row("3526", "2892 3675 0", "Hard, coordinate, 3526"),
		new Row("2747", "3311 3769 0", "Hard, coordinate, 2747"),
		new Row("1410 3611 0", "1410 3611 0", "Hard, coordinate"));

	public static void main(String[] args) throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			RuneLiteLAF.setup();
			draw("1-running", running().build());
			draw("2-just-ended", justEnded(), panel -> type(panel, JTextComponent.class, 0, "The crate beside it was marked"));
			draw("3-paused", paused());
			draw("4-real-clues", realClue());
			draw("5-one-clue", found(), panel -> type(panel, JTextComponent.class, 2, "dig"));
			draw("6-both-filters", filtered(), panel ->
			{
				all(panel, JComboBox.class).get(1).setSelectedItem(Tier.HARD);
				all(panel, JComboBox.class).get(2).setSelectedItem(Step.Kind.COORDINATE);
			});
			draw("7-bank-open", bankOpen());
			draw("8-special-world", specialWorld());
			draw("23-kit-to-save", easy(State.RUNNING).now("Save your medium kit")
				.why("Put on and carry what every medium step is to start with. Then pause, and press the button.").build());
			draw("25-to-play-again", running().whyAgain("Was: Perform Spin\nNow: Walk to the emote spot").putBack(1).putBackOutsideTheFilter(2).build());
			draw("24-to-pretend", running().toPretend("Pretend it is done").build());
			draw("11-kit-to-put-right", kitToPutRight());
			draw("9-longest-clue-with-flags", running().step(PANIC_BY_THE_EGG)
				.flags(List.of("The game refused a move: Annakarl Teleport", "Loading... for 9 ticks")).build());
			draw("12-clicked-through", running().measured(List.of(OPENED, BRACELET)).build());
			draw("13-not-clicked-through", running().measured(List.of(OPENED, BRACELET, WALK, notClickedThrough())).build());
			draw("14-not-measured", running().measured(List.of(OPENED, BRACELET, WALK, notClickedThrough(), LADDER)).build());
			draw("15-step-ended", wholeStep());
			draw("16-both-ways", running().ways(bothWays()).build());
			draw("17-both-ways-being-asked", running().ways(Ways.builder().thePlugins(bothWays().getThePlugins()).theFirstVersions(Way.none("Being asked...")).signedOff(LINES).build()).build());
			draw("18-neither-has-a-way", running().ways(Ways.builder().thePlugins(Way.none("No route: step cannot be done."))
				.theFirstVersions(Way.none("No route. Not done yet: Crab dance emote: chart the crab monument on Wintumber Island")).signedOff(List.of()).build()).build());
			draw("19-the-first-version-failed", running().ways(Ways.builder().thePlugins(bothWays().getThePlugins())
				.theFirstVersions(Way.none("Could not be asked: the log says why.")).build()).build());
			draw("20-look-for", running().ask(ask("P13-4.4", "Climb the staircase and stop at the top.", "The blue line runs on from you to the bedroom.", null)).build());
			draw("21-look-for-still-to-answer", easy(State.RUNNING).now("Answer \"Look for\"").why("The next step is set once it is answered.")
				.step(new Row("2677", "Search the chest in the Duke of Lumbridge's bedroom.", "Easy, cryptic: passed, ended by itself")).stepEnded(true)
				.ask(ask("P13-4.4", "Climb the staircase and stop at the top.", "The blue line runs on from you to the bedroom.", null)).build(),
				panel -> type(panel, JTextComponent.class, 1, "The line stopped at the top of the stairs"));
			draw("22-look-for-while-paused", easy(State.PAUSED).now("Paused").why("Saved kits:\nBeginner: 11 worn, 9 carried\nEasy: 10 worn, 14 carried")
				.ask(ask("P13-5.0a", "Stand at the Grand Exchange with a marked person and object in view. Click \"Time every mark\".",
					"The mean of a frame is 0.5 ms or less, the slowest 1 ms or less.", "The frame rate not capped, the GPU plugin on."))
				.marksInWords("Timed 12: a mean of 0.612 ms at the most, and 1.204 ms the slowest frame").build());
			draw("10-nothing-found-none-left", noneLeft(), panel -> type(panel, JTextComponent.class, 2, "xyz"));
		});
	}

	private static Ask ask(String id, String clicks, String seen, String needs)
	{
		return new Ask(id, clicks, seen, Ask.Ride.ANY, null, null, null, null, needs, null);
	}

	private static final Measured OPENED = Measured.builder().kind(Measured.Kind.OPENING).what("Combat bracelet: Ranging Guild").halfTicks(6).pricedAt(4).build();
	private static final Measured BRACELET = Measured.builder().kind(Measured.Kind.MOVE).what("Combat bracelet: Ranging Guild").halfTicks(12).pricedAt(8)
		.ticksToTheLanding(4).clickedThrough(true).stalls(Map.of(Measured.Stall.ANIMATION, List.of(1, 2, 3, 4, 5), Measured.Stall.LOADING, List.of(4))).build();
	private static final Measured WALK = Measured.builder().kind(Measured.Kind.WALK).halfTicks(28).pricedAt(27)
		.stalls(Map.of(Measured.Stall.STANDING_STILL, List.of(1, 2, 3))).build();
	private static final Measured LADDER = Measured.builder().kind(Measured.Kind.CROSSING).what("Climb-up Ladder").pricedAt(4)
		.notMeasured("you went another way").build();

	private static Measured notClickedThrough()
	{
		return Measured.builder().kind(Measured.Kind.CROSSING).what("Open Gate").halfTicks(4).pricedAt(4).ticksToTheLanding(2)
			.stalls(Map.of(Measured.Stall.ANIMATION, List.of(1))).build();
	}

	private static final List<SignedOff.Line> LINES = List.of(
		new SignedOff.Line("WALK", "Search the STASH unit: take the items", "to 3491,3489,0, goal 3491,3489,0 r3"),
		new SignedOff.Line("ACT", "Search the STASH unit: take the items", ""),
		new SignedOff.Line("WALK_TO_CLUE", "Walk to the clue", "goal 3492,3488,0 r0"),
		new SignedOff.Line("ACT", "Perform Dance, then Bow", "tab EMOTES"),
		new SignedOff.Line("ACT", "Talk to Uri", "npcs 1774, 1775, 1776, 6584, 7311, 7313, 8638, option Talk-to"));

	private static Ways bothWays()
	{
		return Ways.builder()
			.thePlugins(new Way(List.of(new Leg("Walk", 7), new Leg("Bank stop", 12), new Leg("Max cape: Ancient spellbook, then Kharyrll Teleport", 16), new Leg("Walk", 7)), 42,
				"Takes Max cape, Blood rune, Iron 2h sword, Green robe top, Mithril platelegs"))
			.theFirstVersions(new Way(List.of(new Leg("Walk", 8), new Leg("Bank stop", 20), new Leg("Teleport to House", 10), new Leg("Fairy ring BKR: Morytania: Mort Myre", 26), new Leg("Walk", 175)), 239,
				"Takes Green robe top, Mithril platelegs, Iron 2h sword"))
			.about("Asked from 3221 3218 0, 4 tiles from you: it can start only there. Its ticks are its own, typed in from play: compare the ways, not the ticks.")
			.signedOff(LINES).build();
	}

	private static Shown wholeStep()
	{
		return easy(State.RUNNING).now("Go to the Crafting Guild").why("The next step is set there, with the bank closed.")
			.step(new Row("3506", "Search for a crate in a building in Hemenster.", "Easy, cryptic: passed, ended by itself")).stepEnded(true)
			.measured(List.of(
				Measured.builder().kind(Measured.Kind.WALK).halfTicks(6).pricedAt(6).build(),
				Measured.builder().kind(Measured.Kind.BANK_STOP).halfTicks(18).pricedAt(8).build(),
				Measured.builder().kind(Measured.Kind.PUT_ON).what("Combat bracelet(4)").halfTicks(2).pricedAt(2).build(),
				OPENED, BRACELET, WALK, notClickedThrough(),
				Measured.builder().kind(Measured.Kind.WALK).halfTicks(15).pricedAt(14).stalls(Map.of(Measured.Stall.STANDING_STILL, List.of(4, 5))).build(),
				LADDER,
				Measured.builder().kind(Measured.Kind.DOORWAY).halfTicks(3).pricedAt(3).build(),
				Measured.builder().kind(Measured.Kind.WALK).halfTicks(5).pricedAt(5).build(),
				Measured.builder().kind(Measured.Kind.WHOLE_ROUTE).halfTicks(104).pricedAt(86).build())).build();
	}

	private static Shown.ShownBuilder running()
	{
		return easy(State.RUNNING).now("Play the step").why("Recording: 10200.jsonl, 23 ticks").step(DANCE);
	}

	private static Shown.ShownBuilder easy(State state)
	{
		return Shown.builder().state(state).tierToCome(Tier.EASY).played(41).playedForReal(2).failed(1).cannotBePlayed(0).putBack(2).left(802).toCome(TO_COME);
	}

	private static Shown justEnded()
	{
		return easy(State.RUNNING).now("Go to the Crafting Guild").why("The next step is set there, with the bank closed.")
			.step(new Row("3506", "Search for a crate in a building in Hemenster.", "Easy, cryptic: passed, ended by itself")).stepEnded(true).build();
	}

	private static Shown paused()
	{
		return easy(State.PAUSED).now("Paused").why("Saved kits:\nBeginner: 11 worn, 9 carried\nEasy: 10 worn, 14 carried").build();
	}

	private static Shown realClue()
	{
		return easy(State.REAL_CLUES).now("Play the clue you read").why("Recording: 10200-2.jsonl, 8 ticks").step(DANCE).build();
	}

	private static Shown found()
	{
		return running().found(List.of(
			new Row("19850", "Rotting next to a ditch. Dig next to the fish.", "Hard, cryptic, 19850"),
			new Row("19848", "Dig where 4 siblings and I all live with our evil overlord.", "Hard, cryptic, 19848: passed"),
			new Row("25791", "Dig in the lair of red wings, within the temple of the Sun and Moon.", "Hard, cryptic, 25791"),
			new Row("2790", "My giant guardians below the market streets would be fans of rock and roll, if only they could grab hold of it. Dig near my green bubbles!", "Hard, cryptic, 2790: failed"),
			new Row("3520", "Yanille anvils, south of the bank. You can dig from inside the building.", "Hard, map, 3520"),
			new Row("eye", "If you're feeling brave, dig beneath the dragon's eye.", "Master, cryptic"),
			new Row("a", "", ""), new Row("b", "", ""))).build();
	}

	private static Shown filtered()
	{
		return Shown.builder().state(State.RUNNING).now("Play the step").why("Recording: 12558.jsonl, 4 ticks")
			.step(new Row("12558", "2699 3251 0", "Hard, coordinate, 12558")).played(3).left(52).toCome(HARD_COORDINATES).build();
	}

	private static Shown bankOpen()
	{
		return easy(State.RUNNING).now("Close the bank").why("The next step is set once the bank is closed.").build();
	}

	private static Shown kitToPutRight()
	{
		return easy(State.RUNNING).now("Put your easy kit right").why("Withdraw: Law rune, Ring of dueling(8), Shark").build();
	}

	private static Shown specialWorld()
	{
		return easy(State.RUNNING).now("Go to a normal world").why("This is a special world: no clue is set and nothing is recorded.").build();
	}

	private static Shown noneLeft()
	{
		return Shown.builder().state(State.RUNNING).now("No step is left").why("Every step of this tier and type was played.")
			.played(11).found(List.of()).build();
	}

	private static void draw(String name, Shown shown)
	{
		draw(name, shown, panel ->
		{
		});
	}

	private static void draw(String name, Shown shown, Consumer<CampaignPanel> typed)
	{
		CampaignPanel.Controls nobody = (CampaignPanel.Controls) Proxy.newProxyInstance(CampaignPictures.class.getClassLoader(),
			new Class<?>[]{CampaignPanel.Controls.class}, (proxy, asked, arguments) -> null);
		CampaignPanel panel = new CampaignPanel(nobody);
		panel.show(shown);
		typed.accept(panel);
		write(pictureOf(panel), name);
	}

	private static BufferedImage pictureOf(CampaignPanel panel)
	{
		Container inTheSidebar = panel.getWrappedPanel();
		// A text knows its height only once its width is set, so the first pass is too high or too low.
		for (int pass = 0; pass < 3; pass++)
		{
			inTheSidebar.setSize(WIDTH, panel.getPreferredSize().height);
			layOut(inTheSidebar);
		}
		BufferedImage picture = new BufferedImage(WIDTH * SCALE, inTheSidebar.getHeight() * SCALE, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = picture.createGraphics();
		graphics.scale(SCALE, SCALE);
		RepaintManager.currentManager(inTheSidebar).setDoubleBufferingEnabled(false);
		inTheSidebar.paint(graphics);
		graphics.dispose();
		return picture;
	}

	/** Without a window nothing is laid out by itself. */
	private static void layOut(Component component)
	{
		component.doLayout();
		if (component instanceof Container)
		{
			List.of(((Container) component).getComponents()).forEach(CampaignPictures::layOut);
		}
	}

	private static <T extends JTextComponent> void type(Container panel, Class<T> field, int index, String typed)
	{
		all(panel, field).stream().filter(JTextComponent::isEditable).skip(index).findFirst().orElseThrow().setText(typed);
	}

	private static <T extends Component> List<T> all(Container container, Class<T> type)
	{
		List<T> found = new ArrayList<>();
		for (Component part : container.getComponents())
		{
			if (type.isInstance(part))
			{
				found.add(type.cast(part));
			}
			else if (part instanceof Container)
			{
				found.addAll(all((Container) part, type));
			}
		}
		return found;
	}

	private static void write(BufferedImage picture, String name)
	{
		try
		{
			Files.createDirectories(FOLDER);
			ImageIO.write(picture, "png", FOLDER.resolve(name + ".png").toFile());
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The picture " + name + " cannot be written", e);
		}
	}
}
