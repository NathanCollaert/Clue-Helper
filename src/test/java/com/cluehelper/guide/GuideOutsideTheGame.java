package com.cluehelper.guide;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.data.BakedFile;
import com.cluehelper.player.ClueInHand;
import com.cluehelper.player.PlayerReader;
import com.cluehelper.route.DeathCosts;
import com.cluehelper.show.HeldSettings;
import com.cluehelper.travel.Walks;
import com.google.inject.Guice;
import java.lang.reflect.Proxy;
import java.util.concurrent.ScheduledExecutorService;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.cluescrolls.ClueScrollService;
import net.runelite.http.api.RuneLiteAPI;

/** The guide wired as in the client, with the words the plugin ships, for whoever asks it with a player and an answer of their own. */
final class GuideOutsideTheGame
{
	/** Read once, as every recording is played to a guide of its own. */
	private static final Walks WALKS = withTheMapRead();

	private GuideOutsideTheGame()
	{
	}

	static Guide started()
	{
		// Each comes from a provider: Guice would fill the injected fields of an instance, which here stand for the client's.
		Guide guide = Guice.createInjector(binder ->
		{
			binder.bind(Client.class).toProvider(() -> standInFor(Client.class));
			binder.bind(ScheduledExecutorService.class).toProvider(() -> standInFor(ScheduledExecutorService.class));
			binder.bind(ClueScrollService.class).toProvider(() -> standInFor(ClueScrollService.class));
			binder.bind(ClientThread.class).toProvider(ClientThread::new);
			binder.bind(ClueHelperConfig.class).toProvider(OnlyDefaults::new);
			binder.bind(BakedFile.class).toProvider(() -> new BakedFile(RuneLiteAPI.GSON));
			binder.bind(ConfigManager.class).toProvider(HeldSettings::empty);
			binder.bind(PlayerReader.class).toProvider(PlayerReader::new);
			binder.bind(ClueInHand.class).toProvider(ClueInHand::new);
			binder.bind(DeathCosts.class).toProvider(DeathCosts::new);
			binder.bind(Walks.class).toProvider(() -> WALKS);
		}).getInstance(Guide.class);
		guide.start();
		return guide;
	}

	private static Walks withTheMapRead()
	{
		Walks walks = Guice.createInjector(binder -> binder.bind(ScheduledExecutorService.class).toProvider(() -> standInFor(ScheduledExecutorService.class)))
			.getInstance(Walks.class);
		walks.load();
		return walks;
	}

	/** Runs a task it is given, and is asked nothing else. */
	private static <T> T standInFor(Class<T> type)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, asked, arguments) ->
		{
			((Runnable) arguments[0]).run();
			return null;
		}));
	}

	private static final class OnlyDefaults implements ClueHelperConfig
	{
	}
}
