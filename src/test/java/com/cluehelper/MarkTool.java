package com.cluehelper;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Target;
import com.cluehelper.model.Transport;
import com.cluehelper.show.MenuMarks;
import com.cluehelper.show.MenuMarks.Clickable;
import com.cluehelper.show.PartFinder.Part;
import com.cluehelper.show.SceneMarks;
import com.cluehelper.show.TargetFinder;
import com.cluehelper.show.TargetFinder.Found;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.inject.Inject;
import lombok.Value;
import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.overlay.OverlayManager;

/**
 * For looking at the plugin's marks in the game: draws them on whatever is near the player, takes
 * pictures of them, times them, and names what the baked rows have clicked here and the scene does not hold.
 */
class MarkTool
{
	// The plugin has found the guide's targets by then.
	private static final float AFTER_THE_FINDER = -5.5f;
	private static final int THINGS_IN_A_CROWD = 10;
	private static final int TILES_AN_NPC_IS_SEEN_FROM = 12;
	private static final int MARGIN = 30;
	private static final int TICKS_TIMED_EACH = 15;
	private static final String REAL = "real";
	/** The picture handed over is of the frame before. */
	private static final int FRAMES_UNTIL_IT_SHOWS = 3;
	private static final Path TIMES = MarkPairsPage.FOLDER.resolve("times.txt");

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private EventBus eventBus;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private DrawManager drawManager;

	@Inject
	private BakedFile bakedFile;

	@Inject
	private ThingsNearby thingsNearby;

	private final Timings ticks = new Timings();
	private TargetFinder finder;
	private TimedOverlay marks;
	private MenuMarks menuMarks;
	private volatile MarkCase picked = MarkCase.NOTHING;
	private volatile DrawnOn drawnOn = DrawnOn.THE_NEAREST;
	private volatile List<Transport> rowsWithAThing = List.of();
	private Marked heldLast = Marked.NOTHING;
	private final Deque<Runnable> stillToTime = new ArrayDeque<>();
	private int ticksUntilTheNext;

	/** On what the picked mark is drawn. */
	enum DrawnOn
	{
		THE_NEAREST("the nearest"),
		A_CROWD("the ten nearest"),
		THE_LARGEST("the largest object in view");

		private final String nameOnPicker;

		DrawnOn(String nameOnPicker)
		{
			this.nameOnPicker = nameOnPicker;
		}

		@Override
		public String toString()
		{
			return nameOnPicker;
		}
	}

	void start(TargetFinder finder, SceneMarks marks, MenuMarks menuMarks)
	{
		this.finder = finder;
		this.menuMarks = menuMarks;
		this.marks = new TimedOverlay(marks);
		eventBus.register(this);
	}

	void stop()
	{
		eventBus.unregister(this);
		overlayManager.remove(marks);
	}

	void loadTheRows()
	{
		rowsWithAThing = Stream.of("transports", "crossings")
			.flatMap(table -> bakedFile.load(table, Transport.class).stream())
			.filter(row -> row.getStart() != null && row.getTarget() != null
				&& (row.getTarget().getNpcs() != null || row.getTarget().getAt() != null))
			.collect(Collectors.toList());
	}

	void pick(MarkCase picked)
	{
		this.picked = picked;
		showThePick();
	}

	void pick(DrawnOn drawnOn)
	{
		this.drawnOn = drawnOn;
		showThePick();
	}

	private void showThePick()
	{
		clientThread.invoke(this::forgetTheTimes);
	}

	private void forgetTheTimes()
	{
		ticks.forget();
		marks.forget();
	}

	@Subscribe(priority = AFTER_THE_FINDER)
	public void onGameTick(GameTick tick)
	{
		marks.takeItsPlaceIn(overlayManager);
		timeTheNext();
		ticks.time(() -> finder.onGameTick(tick));
		if (picked.isARealMark())
		{
			heldLast = thingsToMark();
			hold(heldLast);
		}
	}

	private Marked thingsToMark()
	{
		switch (drawnOn)
		{
			case THE_LARGEST:
				return thingsNearby.objectsByDistance()
					.max(Comparator.comparingInt(object -> areaOf(object.getConvexHull().getBounds())))
					.map(object -> new Marked(List.of(new Found(null, object, null, List.of(), picked.isFilled())), List.of()))
					.orElse(Marked.NOTHING);
			case A_CROWD:
				return nearest(picked, THINGS_IN_A_CROWD);
			default:
				return nearest(picked, 1);
		}
	}

	private static int areaOf(Rectangle bounds)
	{
		return bounds.width * bounds.height;
	}

	/** Each real mark in the scene on one thing, on ten and an object's on the largest, one after the other. The times are written beside the pictures. */
	void timeEveryMark()
	{
		clientThread.invoke(() ->
		{
			stillToTime.clear();
			Stream.of(MarkCase.values()).filter(MarkCase::isARealMark).forEach(timed ->
				Stream.of(DrawnOn.values()).filter(by -> isTimed(timed, by)).forEach(by ->
				{
					stillToTime.add(() -> showInstead(timed, by));
					stillToTime.add(() -> writeTheTimes(timed + ", " + by));
				}));
			stillToTime.add(() -> showInstead(MarkCase.NOTHING, DrawnOn.THE_NEAREST));
			ticksUntilTheNext = 0;
		});
	}

	private static boolean isTimed(MarkCase timed, DrawnOn by)
	{
		return !timed.isInAnInterface() && timed != MarkCase.MENU_OPTION && (by != DrawnOn.THE_LARGEST || timed == MarkCase.OBJECT_OUTLINE || timed == MarkCase.OBJECT_FILL);
	}

	private void showInstead(MarkCase timed, DrawnOn by)
	{
		picked = timed;
		drawnOn = by;
		showThePick();
	}

	private void timeTheNext()
	{
		if (!stillToTime.isEmpty() && ticksUntilTheNext-- <= 0)
		{
			stillToTime.poll().run();
			// The one that writes is followed at once by the one that shows the next mark.
			ticksUntilTheNext = stillToTime.size() % 2 == 0 ? TICKS_TIMED_EACH : 0;
		}
	}

	private void writeTheTimes(String what)
	{
		String line = what + ": " + marks.inWords() + "; " + client.getFPS() + " frames a second; "
			+ heldLast.getFound().stream().map(this::withItsSize).collect(Collectors.joining(", ")) + "\n";
		try
		{
			Files.createDirectories(TIMES.getParent());
			Files.writeString(TIMES, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(TIMES + " cannot be written", e);
		}
	}

	private Marked nearest(MarkCase marked, int count)
	{
		if (marked.isInAnInterface())
		{
			return new Marked(List.of(), thingsNearby.marked(marked).stream()
				.map(widget -> new Part(widget, widget.getItemId(), null, false, List.of(), false)).collect(Collectors.toList()));
		}
		if (marked == MarkCase.GROUND_ITEM)
		{
			return new Marked(thingsNearby.itemsOnTheGroundByDistance()
				.map(lying -> new Found(null, lying.getPile(), lying.getItem(), List.of(), false))
				.limit(count)
				.collect(Collectors.toList()), List.of());
		}
		Stream<Found> nearest = marked.isOfAnNpc() ? thingsNearby.npcsByDistance().map(npc -> new Found(npc, null, null, marked == MarkCase.MENU_OPTION ? firstOptionOf(npc) : List.of(), marked.isFilled()))
			: thingsNearby.objectsByDistance().map(object -> new Found(null, object, null, List.of(), marked.isFilled()));
		return new Marked(nearest.limit(count).collect(Collectors.toList()), List.of());
	}

	/** Its line is blue once the player opens its menu, so there is no picture to capture by itself. */
	private static List<String> firstOptionOf(NPC npc)
	{
		return Stream.of(npc.getTransformedComposition().getActions()).filter(Objects::nonNull).limit(1).collect(Collectors.toList());
	}

	private void hold(Marked marked)
	{
		hold("found", marked.getFound());
		hold("parts", marked.getParts());
	}

	private void hold(String field, List<?> things)
	{
		try
		{
			Field held = TargetFinder.class.getDeclaredField(field);
			held.setAccessible(true);
			held.set(finder, things);
		}
		catch (ReflectiveOperationException renamed)
		{
			throw new IllegalStateException("TargetFinder holds what it found under another name now", renamed);
		}
	}

	void show(BiConsumer<String, String> onThePanel)
	{
		onThePanel.accept("Finding the targets", ticks.inWords("ticks"));
		onThePanel.accept("Drawing the marks", marks.inWords());
		onThePanel.accept("Marked now", finder.getFound().isEmpty() && finder.getParts().isEmpty() ? "nothing"
			: Stream.concat(finder.getFound().stream().map(this::inWords), finder.getParts().stream().map(MarkTool::inWords))
				.collect(Collectors.joining(", ")));
		onThePanel.accept("The left click", Stream.<Clickable>concat(finder.getFound().stream(), finder.getParts().stream())
			.filter(thing -> !thing.getWords().isEmpty())
			.map(this::fromWhatTheLeftClickIsKnown)
			.collect(Collectors.joining(", ")));
		onThePanel.accept("Marks captured", Stream.of(MarkCase.values())
			.filter(captured -> pictureOf(captured, REAL).exists())
			.map(MarkCase::toString)
			.collect(Collectors.joining(", ")));
		List<String> notFound = rowsWithAThing.stream()
			.filter(this::isHere)
			.filter(row -> finder.find(row.getTarget()).isEmpty())
			.map(row -> inWords(row.getTarget()))
			.distinct()
			.collect(Collectors.toList());
		onThePanel.accept("Not found here, open doors among them", notFound.size() + ": " + String.join("; ", notFound));
	}

	/** The scene holds an object as soon as it is loaded, and an NPC only near the player. */
	private boolean isHere(Transport row)
	{
		WorldPoint at = row.getTarget().getAt();
		if (at != null)
		{
			return at.getPlane() == client.getTopLevelWorldView().getPlane() && LocalPoint.fromWorld(client.getTopLevelWorldView(), at) != null;
		}
		WorldPoint player = client.getLocalPlayer().getWorldLocation();
		return row.getStart().getRectangles().stream().anyMatch(start -> start.getPlane() == player.getPlane()
			&& new WorldPoint(start.getWest(), start.getSouth(), start.getPlane()).distanceTo(player) <= TILES_AN_NPC_IS_SEEN_FROM);
	}

	private static String inWords(Target target)
	{
		WorldPoint at = target.getAt();
		return target.getOption() + (at == null ? " NPC " + target.getNpcs()
			: " object " + target.getObjects() + " at " + at.getX() + " " + at.getY() + " " + at.getPlane());
	}

	private String fromWhatTheLeftClickIsKnown(Clickable thing)
	{
		return thing.getId() + " " + (menuMarks.isLeftClick(thing) ? "does " : "does not do ") + thing.getWords() + ", by "
			+ (seenOnTop().containsKey(List.of(thing.getId(), thing.getWords(), thing.isLeftClick())) ? "the menu seen" : "the game's own order");
	}

	private Map<?, ?> seenOnTop()
	{
		try
		{
			Field seen = MenuMarks.class.getDeclaredField("seenOnTop");
			seen.setAccessible(true);
			return (Map<?, ?>) seen.get(menuMarks);
		}
		catch (ReflectiveOperationException renamed)
		{
			throw new IllegalStateException("MenuMarks holds what it saw under another name now", renamed);
		}
	}

	private String inWords(Found found)
	{
		return (found.getNpc() != null ? "NPC " : found.getItem() != null ? "item on the ground " : "object ") + found.getId()
			+ (menuMarks.isLeftClick(found) ? ", filled" : ", outline alone");
	}

	private static String inWords(Part part)
	{
		int id = part.getWidget().getId();
		return part.getItem() > 0 ? "item " + part.getItem() : "part " + (id >>> 16) + "." + (id & 0xffff);
	}

	private String withItsSize(Found found)
	{
		Shape hull = hullOf(found);
		return inWords(found) + (hull == null ? ", not in view" : " " + hull.getBounds().width + "x" + hull.getBounds().height);
	}

	private static Shape hullOf(Found found)
	{
		return found.getNpc() == null ? found.getObject().getClickbox() : found.getNpc().getConvexHull();
	}

	/** A picture of each mark the plugin draws. A mock taken earlier stays on the page beside it. */
	void captureEveryMark()
	{
		clientThread.invoke(() -> captureTheNext(Stream.of(MarkCase.values())
			.filter(captured -> captured.isARealMark() && captured != MarkCase.MENU_OPTION)
			.collect(Collectors.toCollection(ArrayDeque::new))));
	}

	private void captureTheNext(Deque<MarkCase> stillToCapture)
	{
		MarkCase captured = stillToCapture.poll();
		if (captured == null)
		{
			showThePick();
			return;
		}
		Marked nearest = nearest(captured, 1);
		if (nearest.place().isEmpty())
		{
			captureTheNext(stillToCapture);
			return;
		}
		hold(nearest);
		afterFrames(FRAMES_UNTIL_IT_SHOWS, frame ->
		{
			nearest.place().ifPresent(place -> write(captured, REAL, frame, place));
			clientThread.invokeLater(() -> captureTheNext(stillToCapture));
		});
	}

	/** Asked for from in a frame's listener, the next frame would be that one again: the client thread is in between. */
	private void afterFrames(int frames, Consumer<Image> capture)
	{
		drawManager.requestNextFrameListener(frames == 0 ? capture
			: ignored -> clientThread.invokeLater(() -> afterFrames(frames - 1, capture)));
	}

	private static File pictureOf(MarkCase captured, String drawnBy)
	{
		return MarkPairsPage.FOLDER.resolve(captured.name() + "-" + drawnBy + ".png").toFile();
	}

	private void write(MarkCase captured, String drawnBy, Image frame, Rectangle mark)
	{
		double scale = frame.getWidth(null) / (double) client.getCanvasWidth();
		int side = (int) (Math.max(mark.width, mark.height) * scale) + 2 * MARGIN;
		BufferedImage square = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = square.createGraphics();
		graphics.drawImage(frame, side / 2 - (int) (mark.getCenterX() * scale), side / 2 - (int) (mark.getCenterY() * scale), null);
		graphics.dispose();
		File file = pictureOf(captured, drawnBy);
		file.getParentFile().mkdirs();
		try
		{
			ImageIO.write(square, "png", file);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(file + " cannot be written", e);
		}
	}

	/** What the plugin is made to mark: things in the scene, or parts of an interface. */
	@Value
	private static class Marked
	{
		private static final Marked NOTHING = new Marked(List.of(), List.of());

		List<Found> found;
		List<Part> parts;

		/** Of the first, on the screen. Empty for nothing, and for what is out of view. */
		private Optional<Rectangle> place()
		{
			return Stream.concat(found.stream().map(MarkTool::hullOf).filter(Objects::nonNull).map(Shape::getBounds),
				parts.stream().map(part -> part.getWidget().getBounds())).findFirst();
		}
	}
}
