package com.cluehelper.campaign;

import com.cluehelper.*;
import com.cluehelper.guide.Recorder;
import com.google.inject.Injector;
import java.awt.image.BufferedImage;
import javax.inject.Inject;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.*;
import net.runelite.client.ui.*;

/** Development only: puts the campaign in the sidebar and starts what it works with. */
@PluginDescriptor(
	name = "Clue Helper campaign",
	description = "Plays and records every clue step, to test Clue Helper"
)
public class CampaignPlugin extends Plugin
{
	private static final int LAST_IN_SIDEBAR = Integer.MAX_VALUE;
	private static final String[] ICON_ROWS = {
		"................",
		"................",
		"......#####.....",
		"....#########...",
		"...####...####..",
		"...###.....##...",
		"..###...........",
		"..###...........",
		"..###...........",
		"..###...........",
		"...###.....##...",
		"...####...####..",
		"....#########...",
		"......#####.....",
		"................",
		"................",
	};

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private PluginManager pluginManager;

	@Inject
	private EventBus eventBus;

	@Inject
	private MockClue mockClue;

	@Inject
	private GameLog gameLog;

	@Inject
	private CampaignInGame campaign;

	private Recorder recorder;
	private NavigationButton button;

	@Override
	protected void startUp()
	{
		Injector mainPlugin = mainPlugin().getInjector();
		recorder = mainPlugin.getInstance(Recorder.class);
		recorder.start();
		eventBus.register(mockClue);
		gameLog.start(mainPlugin);
		button = NavigationButton.builder()
			.tooltip("Clue Helper campaign")
			.icon(icon())
			.priority(LAST_IN_SIDEBAR)
			.panel(campaign.start(mainPlugin, () -> clientToolbar.openPanel(button)))
			.build();
		clientToolbar.addNavigation(button);
	}

	@Override
	protected void shutDown()
	{
		clientToolbar.removeNavigation(button);
		campaign.stop();
		gameLog.stop();
		eventBus.unregister(mockClue);
		recorder.stop();
	}

	private ClueHelperPlugin mainPlugin()
	{
		return pluginManager.getPlugins().stream()
			.filter(ClueHelperPlugin.class::isInstance)
			.map(ClueHelperPlugin.class::cast)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("ClueHelperPlugin is not loaded"));
	}

	private static BufferedImage icon()
	{
		BufferedImage icon = new BufferedImage(ICON_ROWS[0].length(), ICON_ROWS.length, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < icon.getHeight(); y++)
		{
			for (int x = 0; x < icon.getWidth(); x++)
			{
				if (ICON_ROWS[y].charAt(x) == '#')
				{
					icon.setRGB(x, y, ColorScheme.BRAND_ORANGE.getRGB());
				}
			}
		}
		return icon;
	}
}
