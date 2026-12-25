package com.cluehelper;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Target;
import com.cluehelper.model.Transport;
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
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.overlay.OverlayManager;

/**
 * For looking at the plugin's marks in the game: draws them where a mock would be drawn, puts the two side by side in
 * pictures, times them, and names what the baked rows have clicked here and the scene does not hold.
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
	private HighlightMockSceneOverlay mock;

	private final Timings ticks = new Timings();
	private TargetFinder finder;
	private TimedOverlay marks;
	private volatile HighlightMockCase picked = HighlightMockCase.NOTHING;
	private volatile DrawnBy drawnBy = DrawnBy.THE_MOCK;
	private volatile List<Transport> rowsWithAThing = List.of();
	private List<Found> heldLast = List.of();
	private final Deque<Runnable> stillToTime = new ArrayDeque<>();
	private int ticksUntilTheNext;

	/** Who draws the highlight that is picked. */
	enum DrawnBy
	{
		THE_MOCK("the mock"),
		THE_REAL_MARK("the real mark"),
		THE_REAL_MARK_ON_A_CROWD("the real mark, on the ten nearest"),
		THE_REAL_MARK_ON_THE_LARGEST("the real mark, on the largest object in view");

		private final String nameOnPicker;

		DrawnBy(String nameOnPicker)
		{
			this.nameOnPicker = nameOnPicker;
		}

		@Override
		public String toString()
		{
			return nameOnPicker;
		}
	}

	void start(TargetFinder finder, SceneMarks marks)
	{
		this.finder = finder;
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

	void pick(HighlightMockCase picked)
	{
		this.picked = picked;
		showThePick();
	}

	void pick(DrawnBy drawnBy)
	{
		this.drawnBy = drawnBy;
		showThePick();
	}

	private void showThePick()
	{
		mock.show(drawnBy == DrawnBy.THE_MOCK ? picked : HighlightMockCase.NOTHING);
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
		if (drawnBy != DrawnBy.THE_MOCK && picked.isARealMark())
		{
			heldLast = thingsToMark();
			hold(heldLast);
		}
	}

	private List<Found> thingsToMark()
	{
		switch (drawnBy)
		{
			case THE_REAL_MARK_ON_THE_LARGEST:
				return mock.objectsByDistance()
					.max(Comparator.comparingInt(object -> areaOf(object.getConvexHull().getBounds())))
					.map(object -> List.of(new Found(null, object, picked.isFilled())))
					.orElse(List.of());
			case THE_REAL_MARK_ON_A_CROWD:
				return nearest(picked, THINGS_IN_A_CROWD);
			default:
				return nearest(picked, 1);
		}
	}

	private static int areaOf(Rectangle bounds)
	{
		return bounds.width * bounds.height;
	}

	/** Each real mark on one thing, on ten and an object's on the largest, one after the other. The times are written beside the pictures. */
	void timeEveryMark()
	{
		clientThread.invoke(() ->
		{
			stillToTime.clear();
			Stream.of(HighlightMockCase.values()).filter(HighlightMockCase::isARealMark).forEach(timed ->
				Stream.of(DrawnBy.values()).filter(by -> isTimed(timed, by)).forEach(by ->
				{
					stillToTime.add(() -> showInstead(timed, by));
					stillToTime.add(() -> writeTheTimes(timed + ", " + by));
				}));
			stillToTime.add(() -> showInstead(HighlightMockCase.NOTHING, DrawnBy.THE_MOCK));
			ticksUntilTheNext = 0;
		});
	}

	private static boolean isTimed(HighlightMockCase timed, DrawnBy by)
	{
		return by != DrawnBy.THE_MOCK && !(by == DrawnBy.THE_REAL_MARK_ON_THE_LARGEST && timed.isOfAnNpc());
	}

	private void showInstead(HighlightMockCase timed, DrawnBy by)
	{
		picked = timed;
		drawnBy = by;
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
			+ heldLast.stream().map(this::withItsSize).collect(Collectors.joining(", ")) + "\n";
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

	private List<Found> nearest(HighlightMockCase marked, int count)
	{
		Stream<Found> nearest = marked.isOfAnNpc() ? mock.npcsByDistance().map(npc -> new Found(npc, null, marked.isFilled()))
			: mock.objectsByDistance().map(object -> new Found(null, object, marked.isFilled()));
		return nearest.limit(count).collect(Collectors.toList());
	}

	private void hold(List<Found> found)
	{
		try
		{
			Field held = TargetFinder.class.getDeclaredField("found");
			held.setAccessible(true);
			held.set(finder, found);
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
		onThePanel.accept("Marked now", finder.getFound().isEmpty() ? "nothing"
			: finder.getFound().stream().map(MarkTool::inWords).collect(Collectors.joining(", ")));
		onThePanel.accept("Pairs captured", Stream.of(HighlightMockCase.values())
			.filter(captured -> pictureOf(captured, REAL).exists())
			.map(HighlightMockCase::toString)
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

	private static String inWords(Found found)
	{
		return (found.getNpc() == null ? "object " + found.getObject().getId() : "NPC " + found.getNpc().getId())
			+ (found.isLeftClick() ? ", filled" : ", outline alone");
	}

	private String withItsSize(Found found)
	{
		Shape hull = hullOf(found);
		return inWords(found) + (hull == null ? ", not in view" : " " + hull.getBounds().width + "x" + hull.getBounds().height);
	}

	private static Shape hullOf(Found found)
	{
		return found.getNpc() == null ? ((GameObject) found.getObject()).getConvexHull() : found.getNpc().getConvexHull();
	}

	/** The mock and a few frames later the real mark, so the thing under both hardly moved. */
	void captureEveryPair()
	{
		clientThread.invoke(() -> captureTheNext(Stream.of(HighlightMockCase.values())
			.filter(HighlightMockCase::isARealMark)
			.collect(Collectors.toCollection(ArrayDeque::new))));
	}

	private void captureTheNext(Deque<HighlightMockCase> stillToCapture)
	{
		HighlightMockCase captured = stillToCapture.poll();
		if (captured == null)
		{
			showThePick();
			return;
		}
		List<Found> nearest = nearest(captured, 1);
		if (nearest.isEmpty())
		{
			captureTheNext(stillToCapture);
			return;
		}
		hold(List.of());
		mock.show(captured);
		afterFrames(FRAMES_UNTIL_IT_SHOWS, withTheMock ->
		{
			write(captured, "mock", withTheMock, nearest.get(0));
			clientThread.invokeLater(() -> captureTheRealMark(captured, nearest, stillToCapture));
		});
	}

	private void captureTheRealMark(HighlightMockCase captured, List<Found> nearest, Deque<HighlightMockCase> stillToCapture)
	{
		mock.show(HighlightMockCase.NOTHING);
		hold(nearest);
		afterFrames(FRAMES_UNTIL_IT_SHOWS, withTheMark ->
		{
			write(captured, REAL, withTheMark, nearest.get(0));
			clientThread.invokeLater(() -> captureTheNext(stillToCapture));
		});
	}

	/** Asked for from in a frame's listener, the next frame would be that one again: the client thread is in between. */
	private void afterFrames(int frames, Consumer<Image> capture)
	{
		drawManager.requestNextFrameListener(frames == 0 ? capture
			: ignored -> clientThread.invokeLater(() -> afterFrames(frames - 1, capture)));
	}

	private static File pictureOf(HighlightMockCase captured, String drawnBy)
	{
		return MarkPairsPage.FOLDER.resolve(captured.name() + "-" + drawnBy + ".png").toFile();
	}

	private void write(HighlightMockCase captured, String drawnBy, Image frame, Found found)
	{
		double scale = frame.getWidth(null) / (double) client.getCanvasWidth();
		Rectangle mark = hullOf(found).getBounds();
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
}
