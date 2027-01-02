package com.cluehelper.guide;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.*;
import com.cluehelper.show.HeldSettings;
import com.google.inject.Guice;
import java.util.List;
import net.runelite.client.config.ConfigManager;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

import static org.junit.Assert.*;

/** What the box shows for a move picked in a list, by the hotkeys as Better Teleport Menu saves them. */
public class TeleportMenuHotkeysTest
{
	private final ConfigManager settings = HeldSettings.empty();
	private final BakedFile bakedFile = new BakedFile(RuneLiteAPI.GSON);
	private final List<Transport> moves = bakedFile.load("transports", Transport.class);
	private boolean areShown = true;
	private final TeleportMenuHotkeys hotkeys = Guice.createInjector(binder ->
	{
		binder.bind(ConfigManager.class).toInstance(settings);
		binder.bind(BakedFile.class).toProvider(() -> bakedFile);
		binder.bind(ClueHelperConfig.class).toProvider(() -> new ClueHelperConfig()
		{
			@Override
			public boolean hotkeys()
			{
				return areShown;
			}
		});
	}).getInstance(TeleportMenuHotkeys.class);

	@Test
	public void showsASavedHotkeyOnlyForTheListItWasSavedIn()
	{
		hotkeys.load();
		save("spirit-tree-locations-gnome-stronghold", "71:0:72:0");
		save("jewelbox-edgeville", "69:128");
		save("telenexus-exam-centre-senntisten", "_");
		save("some-list-rimmington", "70:0");
		save("spirit-tree-locations-port-sarim", "70:0");

		assertEquals("the plugin is off", "game", shown("Spirit tree", "Gnome Stronghold"));

		settings.setConfiguration("runelite", "betterteleportmenuplugin", "true");
		assertEquals("two keys", "G H", shown("Spirit tree", "Gnome Stronghold"));
		assertEquals("Ctrl+E", shown("Ornate Jewellery Box", "Edgeville"));
		assertNull("set to none, under the other plugin's name for the place", shown("Portal Nexus", "Senntisten"));
		assertNull("saved in a list whose title is not known", shown("Max cape", "Rimmington"));
		assertEquals("saved in another list", "game", shown("Charter ship", "Port Sarim"));
		assertEquals("none saved", "game", shown("Spirit tree", "Battlefield of Khazard"));

		areShown = false;
		assertNull("switched off", hotkeys.keyOf(moves.get(0), "1"));
		assertEquals("a fairy ring's code is still to be dialled", "A I Q", hotkeys.keyOf(moves.get(0), "A I Q"));

		assertTrue("the nexus puts spaces on both sides of the colon", Target.isTheLine("<col=ffffff>Ctrl+F</col> :  Falador", "Falador"));
		assertTrue(Target.isTheLine("<col=735a28>F G</col>: Varrock", "Varrock"));
		assertTrue(Target.isTheLine("<col=735a28>1</col>: Ardougne: Two-pints", "Ardougne: Two-pints"));
		assertFalse(Target.isTheLine("West Ardougne", "Ardougne"));
	}

	private void save(String name, String hotkey)
	{
		settings.setConfiguration("betterteleportmenu", "keybind." + name, hotkey);
	}

	private String shown(String name, String destination)
	{
		Transport move = moves.stream()
			.filter(row -> row.getName().equals(name) && destination.equals(row.getDestination()) && row.getTarget().getChoice() != null)
			.findFirst()
			.orElseThrow(() -> new AssertionError("no move " + name + " to " + destination));
		return hotkeys.keyOf(move, "game");
	}
}
