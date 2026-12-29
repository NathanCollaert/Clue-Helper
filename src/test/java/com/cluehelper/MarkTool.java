package com.cluehelper;

import com.cluehelper.show.PartFinder.Part;
import com.cluehelper.show.SceneMarks;
import com.cluehelper.show.TargetFinder;
import com.cluehelper.show.TargetFinder.Found;
import com.google.inject.Injector;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.*;
import javax.imageio.ImageIO;
import javax.inject.Inject;
import lombok.*;
import net.runelite.api.Client;
import net.runelite.api.events.GameTick;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.*;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.overlay.OverlayManager;

/** Draws the plugin's marks on whatever is near the player, to time them or to take pictures of them. Does nothing until it is asked. */
public class MarkTool
{
	// The plugin has found the guide's targets by then.
	private static final float AFTER_THE_FINDER = -5.5f;
	private static final int THINGS_IN_A_CROWD = 10;
	private static final int MARGIN = 30;
	private static final int TICKS_TIMED_EACH = 15;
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
	private ThingsNearby thingsNearby;

	private final Timings ticks = new Timings();
	private final Deque<Scene> stillToTime = new ArrayDeque<>();
	private TargetFinder finder;
	private TimedOverlay marks;
	/** Null while nothing is timed. */
	private Scene scene;
	private List<Found> marked = List.of();
	private int ticksLeft;
	private int timed;
	private double highestMean;
	private double slowestFrame;
	private String lastDone;

	/** On what a mark is drawn. */
	@RequiredArgsConstructor
	private enum DrawnOn
	{
		THE_NEAREST("the nearest"),
		A_CROWD("the ten nearest"),
		THE_LARGEST("the largest object in view");

		private final String words;
	}

	@Value
	private static class Scene
	{
		MarkCase mark;
		DrawnOn drawnOn;
	}

	public void start(Injector mainPlugin)
	{
		finder = mainPlugin.getInstance(TargetFinder.class);
		marks = new TimedOverlay(mainPlugin.getInstance(SceneMarks.class));
	}

	/** For the client thread. */
	public void stop()
	{
		if (scene != null)
		{
			scene = null;
			eventBus.unregister(this);
			marks.giveItsPlaceBack(overlayManager);
		}
	}

	/** What it is doing or did last. Null before it is first asked. For the client thread. */
	public String inWords()
	{
		return scene == null ? lastDone : "Timing the marks: " + (stillToTime.size() + 1) + " still to do";
	}

	/** Each mark in the scene on one thing, on ten and an object's on the largest, one after the other. The times are written beside the pictures. For the client thread. */
	public void timeEveryMark()
	{
		stop();
		stillToTime.clear();
		timed = 0;
		highestMean = 0;
		slowestFrame = 0;
		Stream.of(MarkCase.values()).filter(mark -> !mark.isInAnInterface())
			.flatMap(mark -> Stream.of(DrawnOn.values()).filter(on -> on != DrawnOn.THE_LARGEST || mark.isOfAnObject()).map(on -> new Scene(mark, on)))
			.forEach(stillToTime::add);
		eventBus.register(this);
		timeTheNext();
	}

	private void timeTheNext()
	{
		if (stillToTime.isEmpty())
		{
			stop();
			lastDone = String.format(Locale.ROOT, "Timed %d: a mean of %.3f ms at the most, and %.3f ms the slowest frame", timed, highestMean, slowestFrame);
			return;
		}
		scene = stillToTime.poll();
		ticksLeft = TICKS_TIMED_EACH;
		ticks.forget();
		marks.getFrames().forget();
	}

	@Subscribe(priority = AFTER_THE_FINDER)
	public void onGameTick(GameTick tick)
	{
		marks.takeItsPlaceIn(overlayManager);
		if (ticksLeft == 0)
		{
			writeTheTimes();
			timeTheNext();
		}
		if (scene != null)
		{
			ticksLeft--;
			ticks.time(() -> finder.onGameTick(tick));
			marked = thingsToMark();
			hold("found", marked);
			hold("parts", List.of());
		}
	}

	private List<Found> thingsToMark()
	{
		switch (scene.getDrawnOn())
		{
			case THE_LARGEST:
				return thingsNearby.objectsByDistance()
					.max(Comparator.comparingInt(object -> areaOf(object.getConvexHull().getBounds())))
					.map(object -> List.of(new Found(null, object, null, null, List.of(), scene.getMark().isFilled(), false)))
					.orElse(List.of());
			case A_CROWD:
				return nearest(scene.getMark()).limit(THINGS_IN_A_CROWD).collect(Collectors.toList());
			default:
				return nearest(scene.getMark()).limit(1).collect(Collectors.toList());
		}
	}

	private static int areaOf(Rectangle bounds)
	{
		return bounds.width * bounds.height;
	}

	private void writeTheTimes()
	{
		Timings frames = marks.getFrames();
		timed++;
		highestMean = Math.max(highestMean, frames.meanMillis());
		slowestFrame = Math.max(slowestFrame, frames.slowestMillis());
		String line = scene.getMark() + ", " + scene.getDrawnOn().words + ": " + frames.inWords("frames") + "; finding the targets " + ticks.inWords("ticks") + "; " + client.getFPS() + " frames a second; "
			+ marked.stream().map(MarkTool::withItsSize).collect(Collectors.joining(", ")) + "\n";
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

	private Stream<Found> nearest(MarkCase mark)
	{
		if (mark == MarkCase.GROUND_ITEM)
		{
			return thingsNearby.itemsOnTheGroundByDistance().map(lying -> new Found(null, lying.getPile(), lying.getItem(), null, List.of(), true, false));
		}
		return mark.isOfAnObject() ? thingsNearby.objectsByDistance().map(object -> new Found(null, object, null, null, List.of(), mark.isFilled(), false))
			: thingsNearby.npcsByDistance().map(npc -> new Found(npc, null, null, null, List.of(), mark.isFilled(), false));
	}

	private void hold(String field, List<?> things)
	{
		HiddenField.set(finder, field, things);
	}

	private static String withItsSize(Found found)
	{
		Shape hull = hullOf(found);
		String kind = found.getNpc() != null ? "NPC " : found.getItem() != null ? "item on the ground " : "object ";
		return kind + found.getId() + (hull == null ? ", not in view" : " " + hull.getBounds().width + "x" + hull.getBounds().height);
	}

	private static Shape hullOf(Found found)
	{
		return found.getNpc() == null ? found.getObject().getClickbox() : found.getNpc().getConvexHull();
	}

	/** A picture of each mark the plugin draws. For the client thread. */
	public void captureEveryMark()
	{
		stop();
		captureTheNext(new ArrayDeque<>(List.of(MarkCase.values())), 0);
	}

	private void captureTheNext(Deque<MarkCase> stillToCapture, int captured)
	{
		lastDone = "Captured " + captured + " of " + MarkCase.values().length + " marks" + (stillToCapture.isEmpty() ? ": gradlew markPairs shows them" : "");
		MarkCase mark = stillToCapture.poll();
		if (mark == null)
		{
			return;
		}
		Optional<Rectangle> place = markTheNearest(mark);
		if (place.isEmpty())
		{
			captureTheNext(stillToCapture, captured);
			return;
		}
		afterFrames(FRAMES_UNTIL_IT_SHOWS, frame ->
		{
			write(mark, frame, place.get());
			clientThread.invokeLater(() -> captureTheNext(stillToCapture, captured + 1));
		});
	}

	/** Gives where on the screen it is. Empty for nothing near, and for what is out of view. */
	private Optional<Rectangle> markTheNearest(MarkCase mark)
	{
		List<Found> found = mark.isInAnInterface() ? List.of() : nearest(mark).limit(1).collect(Collectors.toList());
		List<Part> parts = thingsNearby.marked(mark).stream()
			.map(widget -> new Part(widget, widget.getItemId(), null, false, List.of(), false)).collect(Collectors.toList());
		hold("found", found);
		hold("parts", parts);
		return Stream.concat(found.stream().map(MarkTool::hullOf).filter(Objects::nonNull).map(Shape::getBounds),
			parts.stream().map(part -> part.getWidget().getBounds())).findFirst();
	}

	/** Asked for from in a frame's listener, the next frame would be that one again: the client thread is in between. */
	private void afterFrames(int frames, Consumer<Image> capture)
	{
		drawManager.requestNextFrameListener(frames == 0 ? capture
			: ignored -> clientThread.invokeLater(() -> afterFrames(frames - 1, capture)));
	}

	private void write(MarkCase mark, Image frame, Rectangle place)
	{
		double scale = frame.getWidth(null) / (double) client.getCanvasWidth();
		int side = (int) (Math.max(place.width, place.height) * scale) + 2 * MARGIN;
		BufferedImage square = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = square.createGraphics();
		graphics.drawImage(frame, side / 2 - (int) (place.getCenterX() * scale), side / 2 - (int) (place.getCenterY() * scale), null);
		graphics.dispose();
		File file = MarkPairsPage.FOLDER.resolve(mark.name() + "-real.png").toFile();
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
