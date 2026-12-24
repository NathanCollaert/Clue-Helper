package com.cluehelper.show;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.data.BakedFile;
import com.cluehelper.guide.Guide;
import com.cluehelper.model.Fact;
import com.cluehelper.player.FactWatcher;
import com.google.inject.Guice;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.imageio.ImageIO;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.SpritePixels;
import net.runelite.api.events.GameTick;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.components.LayoutableRenderableEntity;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;
import net.runelite.http.api.RuneLiteAPI;

/** Draws every kind of box outside the game, with a coloured dot for an item: gradlew boxPictures. */
public class BoxPictures
{
	private static final Path FOLDER = Path.of("build", "box-pictures");
	private static final Color GROUND = new Color(74, 82, 48);
	private static final Color CLUE_SCROLLS_GREY = new Color(190, 190, 190);
	private static final int MARGIN = 6;
	private static final Dimension LARGEST = new Dimension(400, 1600);

	private final ItemManager itemManager = itemManagerOfDots();
	private final Box box;
	private BoxCase drawn;
	private boolean isCombined;

	private BoxPictures()
	{
		// Each comes from a provider: Guice would fill the injected fields of an instance.
		box = Guice.createInjector(binder ->
		{
			binder.bind(OverlayManager.class).toProvider(() -> made(OverlayManager.class));
			binder.bind(ClientThread.class).toProvider(RunAtOnce::new);
			binder.bind(ClueHelperConfig.class).toProvider(CombinedOrNot::new);
			binder.bind(Guide.class).toProvider(HoldingTheCase::new);
			binder.bind(FactWatcher.class).toProvider(OfTheBakedFacts::new);
			binder.bind(ClueScrollsBox.class).toProvider(AnExampleOfItsLines::new);
			binder.bind(ItemManager.class).toProvider(() -> itemManager);
		}).getInstance(Box.class);
		box.setClearChildren(false);
	}

	public static void main(String[] args) throws IOException
	{
		BoxPictures pictures = new BoxPictures();
		for (BoxCase boxCase : BoxCase.all())
		{
			write(pictures.pictureOf(boxCase, boxCase.getName().contains("Combined")), boxCase.getName());
		}
	}

	/** Null for no box. */
	private BufferedImage pictureOf(BoxCase boxCase, boolean isUnderClueScrollsLines)
	{
		drawn = boxCase;
		isCombined = isUnderClueScrollsLines;
		box.onGameTick(new GameTick());
		return pictureOf(box);
	}

	/** Drawn twice: a panel's ground is as large as its parts were the frame before. */
	private static BufferedImage pictureOf(Overlay overlay)
	{
		drawnOnce(overlay);
		return drawnOnce(overlay);
	}

	private static BufferedImage drawnOnce(Overlay overlay)
	{
		BufferedImage canvas = new BufferedImage(LARGEST.width, LARGEST.height, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = canvas.createGraphics();
		graphics.setColor(GROUND);
		graphics.fillRect(0, 0, LARGEST.width, LARGEST.height);
		graphics.translate(MARGIN, MARGIN);
		graphics.setFont(FontManager.getRunescapeFont());
		Dimension size = overlay.render(graphics);
		graphics.dispose();
		return size == null ? null : canvas.getSubimage(0, 0, size.width + 2 * MARGIN, size.height + 2 * MARGIN);
	}

	private static void write(BufferedImage picture, String name) throws IOException
	{
		if (picture != null)
		{
			Files.createDirectories(FOLDER);
			ImageIO.write(picture, "png", FOLDER.resolve(name.replaceAll("[^A-Za-z0-9]+", "-") + ".png").toFile());
		}
	}

	private static ItemManager itemManagerOfDots()
	{
		Client client = answering(Client.class, Map.of(
			"getGameState", asked -> GameState.LOGGED_IN,
			"createItemSprite", asked -> answering(SpritePixels.class, Map.of("toBufferedImage", into -> drawDot((int) asked[0], (BufferedImage) into[0])))));
		ScheduledExecutorService scheduler = answering(ScheduledExecutorService.class, Map.of());
		return made(ItemManager.class, client, scheduler, new RunAtOnce(), new EventBus());
	}

	private static Object drawDot(int item, BufferedImage picture)
	{
		Graphics2D graphics = picture.createGraphics();
		graphics.setColor(Color.getHSBColor(item * 0.618f, 0.55f, 0.85f));
		graphics.fillOval(5, 3, 26, 26);
		graphics.dispose();
		return null;
	}

	/** Made by its only constructor, which is private, with null for each argument that is not given. */
	private static <T> T made(Class<T> type, Object... arguments)
	{
		try
		{
			Constructor<?> constructor = type.getDeclaredConstructors()[0];
			constructor.setAccessible(true);
			return type.cast(constructor.newInstance(Arrays.copyOf(arguments, constructor.getParameterCount())));
		}
		catch (ReflectiveOperationException changed)
		{
			throw new IllegalStateException(type + " is not made by one constructor any more", changed);
		}
	}

	/** Answers null to what it is not told to answer. */
	private static <T> T answering(Class<T> type, Map<String, Function<Object[], Object>> answerByMethod)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, asked, arguments) ->
			answerByMethod.getOrDefault(asked.getName(), ignored -> null).apply(arguments)));
	}

	private static class RunAtOnce extends ClientThread
	{
		@Override
		public void invoke(BooleanSupplier task)
		{
			task.getAsBoolean();
		}
	}

	private class CombinedOrNot implements ClueHelperConfig
	{
		@Override
		public OverlayShown overlayShown()
		{
			return isCombined ? OverlayShown.COMBINED : OverlayShown.SEPARATE;
		}
	}

	private class HoldingTheCase extends Guide
	{
		@Override
		public Shown getShown()
		{
			return drawn.getShown();
		}

		@Override
		public String lineOf(Line line, Object... numbers)
		{
			return BoxCase.lineOf(line, numbers);
		}
	}

	private static class OfTheBakedFacts extends FactWatcher
	{
		@Override
		public List<Fact> getFacts()
		{
			return new BakedFile(RuneLiteAPI.GSON).load("facts", Fact.class);
		}
	}

	private static class AnExampleOfItsLines extends ClueScrollsBox
	{
		@Override
		public void hide()
		{
		}

		@Override
		public void putBack()
		{
		}

		@Override
		public List<LayoutableRenderableEntity> lines()
		{
			return List.of(TitleComponent.builder().text("Cryptic Clue").build(),
				LineComponent.builder().left("NPC:").build(),
				LineComponent.builder().left("Hans").leftColor(CLUE_SCROLLS_GREY).build(),
				LineComponent.builder().left("Solution:").build(),
				LineComponent.builder().left("Hans can be found at Lumbridge Castle.").leftColor(CLUE_SCROLLS_GREY).build());
		}
	}
}
