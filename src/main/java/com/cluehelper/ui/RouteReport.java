package com.cluehelper.ui;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.ClueHelperPlugin;
import com.cluehelper.guide.StepGuide;
import com.cluehelper.guide.SubStep;
import com.cluehelper.route.*;
import com.google.gson.Gson;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.RuneLiteProperties;
import net.runelite.client.chat.*;
import net.runelite.client.config.*;
import net.runelite.client.externalplugins.ExternalPluginManager;
import net.runelite.client.externalplugins.PluginHubManifest;
import net.runelite.client.util.LinkBrowser;
import net.runelite.client.util.Text;
import static java.util.stream.Collectors.*;

/**
 * Everything about the current step, its routes and the guide, copied to the clipboard for a GitHub issue: a readable
 * summary, then the plan's whole input, compressed, which the developer tools plan again offline.
 */
@Singleton
public class RouteReport
{
	public static final String REPLAY_START = "--- replay data ---";
	public static final String REPLAY_END = "--- end of replay data ---";
	private static final String NEW_ISSUE = "https://github.com/NathanCollaert/Clue-Helper/issues/new?template=route-report.yml";
	/** Outside the Plugin Hub (the dev client), the plugin has no hub version. */
	private static final String NOT_FROM_THE_HUB = "dev";

	@Inject
	Client client;
	@Inject
	RoutePlanner routes;
	@Inject
	StepGuide guide;
	@Inject
	ConfigManager configManager;
	@Inject
	ClueHelperConfig config;
	@Inject
	ChatMessageManager chat;
	@Inject
	Gson gson;
	volatile PlanInput lastInput;
	volatile Plan lastPlan;
	Runnable unregister;

	public void start()
	{
		unregister = routes.addInputListener((plan, input) ->
		{
			lastPlan = plan;
			lastInput = input;
		});
	}

	public void stop()
	{
		unregister.run();
		lastPlan = null;
		lastInput = null;
	}

	/** Client thread: copies the report and opens the issue form it is pasted into. */
	public void send()
	{
		Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(write()), null);
		chat.queue(QueuedMessage.builder().type(ChatMessageType.GAMEMESSAGE)
			.runeLiteFormattedMessage("Clue Helper: route report copied. Paste it into the GitHub issue form that just opened.")
			.build());
		LinkBrowser.browse(NEW_ISSUE);
	}

	private String write()
	{
		StringBuilder out = new StringBuilder();
		out.append("Clue Helper ").append(pluginVersion()).append(" route report, RuneLite ").append(RuneLiteProperties.getVersion())
			.append(", ").append(LocalDate.now(ZoneOffset.UTC)).append('\n');
		writeSettings(out);
		writeRoutes(out, routes.getPlan());
		writeGuide(out);
		writeReplay(out);
		return out.toString();
	}

	private static String pluginVersion()
	{
		PluginHubManifest.DisplayData hub = ExternalPluginManager.getDisplayData(ClueHelperPlugin.class);
		return hub == null ? NOT_FROM_THE_HUB : hub.getVersion();
	}

	private void writeSettings(StringBuilder out)
	{
		out.append("\nSettings\n");
		for (ConfigItemDescriptor item : configManager.getConfigDescriptor(config).getItems())
		{
			line(out, item.getItem().name(), configManager.getConfiguration(ClueHelperConfig.GROUP, item.getItem().keyName()));
		}
	}

	private void writeRoutes(StringBuilder out, Plan plan)
	{
		out.append("\nRoutes\n");
		if (plan.getNote() != null)
		{
			line(out, "note", plan.getNote());
		}
		if (plan.getDanger() != null)
		{
			line(out, "danger", plan.getDanger());
		}
		route(out, "followed", routes.getCommitted());
		route(out, "best", plan.getBest());
		plan.getRequirementNotes().forEach(note -> line(out, "requirement", note));
	}

	private static void route(StringBuilder out, String label, Route route)
	{
		if (route != null)
		{
			line(out, label, route.describe() + " (" + route.getTicks() + " ticks" + (route.isBanked() ? ", banks" : "") + ")");
		}
	}

	/** What the guide shows now, for a report about a wrong highlight or path rather than a slow route. */
	private void writeGuide(StringBuilder out)
	{
		out.append("\nGuide\n");
		Player player = client.getLocalPlayer();
		line(out, "player at", player == null ? "unknown" : tile(player.getWorldLocation()));
		subStep(out, "now", guide.getCurrent());
		subStep(out, "next", guide.getNext());
		line(out, "outlined", shown(guide.getHighlightObjects(), guide.getHighlightNpcs()));
		line(out, "filled", shown(guide.getFillObjects(), guide.getFillNpcs()));
	}

	private static void subStep(StringBuilder out, String label, SubStep sub)
	{
		if (sub == null)
		{
			return;
		}
		line(out, label, sub.getKind() + " " + Text.removeTags(sub.getText())
			+ (sub.getGoal() == null ? "" : ", to " + tile(sub.getGoal()))
			+ (sub.getOption() == null ? "" : ", option " + sub.getOption())
			+ (sub.getObjectIds().isEmpty() ? "" : ", objects " + sub.getObjectIds())
			+ (sub.getNpcIds().isEmpty() ? "" : ", NPCs " + sub.getNpcIds()));
	}

	private static String shown(List<TileObject> objects, List<NPC> npcs)
	{
		String shown = Stream.concat(
			objects.stream().map(object -> "object " + object.getId() + " at " + tile(object.getWorldLocation())),
			npcs.stream().map(npc -> "NPC " + npc.getId() + " at " + tile(npc.getWorldLocation())))
			.collect(joining("; "));
		return shown.isEmpty() ? "nothing" : shown;
	}

	private void writeReplay(StringBuilder out)
	{
		Plan plan = lastPlan;
		PlanInput input = lastInput;
		if (plan == null || input == null || input.getStep() == null)
		{
			return;
		}
		String json = gson.toJson(PlanRecording.forReport(plan, input));
		out.append('\n').append(REPLAY_START).append('\n').append(gzipBase64(json)).append('\n').append(REPLAY_END).append('\n');
	}

	private static String gzipBase64(String text)
	{
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(bytes))
		{
			gzip.write(text.getBytes(StandardCharsets.UTF_8));
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("compressing the route report's replay data", e);
		}
		return Base64.getMimeEncoder().encodeToString(bytes.toByteArray());
	}

	private static void line(StringBuilder out, String label, Object value)
	{
		out.append("  ").append(label).append(": ").append(value).append('\n');
	}

	private static String tile(WorldPoint tile)
	{
		return tile == null ? "unknown" : tile.getX() + "," + tile.getY() + "," + tile.getPlane();
	}
}
