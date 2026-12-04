package com.cluehelper.poh;

import com.cluehelper.*;
import com.cluehelper.memory.*;
import com.cluehelper.player.*;
import com.cluehelper.route.*;
import com.cluehelper.transport.*;
import java.util.*;
import java.util.stream.*;
import javax.inject.*;
import lombok.Getter;
import net.runelite.api.*;
import net.runelite.api.coords.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;

/** Client thread only, except {@link #getHouse()}. */
@Singleton
public class PohService
{
	private static final String PROFILE_KEY = "poh";
	/** Every piece has loaded two ticks after entering; later scans never found more. */
	private static final int SCAN_DELAY_TICKS = 2;
	private static final int[] NEXUS_SLOTS = Tables.ids("nexus slots");
	private static final int[] SETTINGS = Tables.ids("house settings");
	private static final int[] HOUSE_VARBITS = IntStream.concat(Arrays.stream(NEXUS_SLOTS), Arrays.stream(SETTINGS)).toArray();
	/** The varbits a house is read from. */
	private static final Set<Integer> WATCHED = IntStream.concat(Arrays.stream(HOUSE_VARBITS), IntStream.of(VarbitID.POH_BUILDING_MODE))
		.boxed().collect(Collectors.toUnmodifiableSet());
	private static final int[] BOXES = {ObjectID.POH_JEWELLERY_BOX_1, ObjectID.POH_JEWELLERY_BOX_2, ObjectID.POH_JEWELLERY_BOX_3};
	/** Box lines 1–9 are on every box, A–J from the fancy one, K–R only on the ornate one; varbit 2308 is 1-based. */
	private static final int FANCY_FIRST_LINE = 10;
	private static final int ORNATE_FIRST_LINE = 20;
	private static final int XERIC_FIRST = ObjectID.POH_AMULET_XERIC_LOOKOUT;
	private static final int DIGSITE_FIRST = ObjectID.POH_AMULET_DIG_DIGSITE;

	@Inject
	Client client;
	@Inject
	PlayerModel player;
	@Inject
	BundledData bundledData;
	MemorySlot<Profile> stored;
	final HouseOwnership ownership = new HouseOwnership(System::currentTimeMillis);

	volatile Set<Integer> pieces = Set.of();
	/** Any thread. */
	@Getter
	volatile HouseState house = HouseState.NONE;
	boolean seenATick;
	boolean wasInside;
	boolean wasBuildMode;
	int scanAtTick = -1;
	/** Where the scan's walk starts, so its times don't depend on how far the player ran before the scan. */
	WorldPoint walkFrom;
	boolean varsDirty = true;
	boolean houseDirty = true;
	boolean nexusLinesDirty;

	@Inject
	void init(MemoryStore memory)
	{
		stored = memory.slot(PROFILE_KEY, Profile.class, Profile::new);
	}

	public void start()
	{
		bundledData.getCatalog().thenAccept(this::learnPieces);
		seenATick = false;
		wasInside = false;
		readHouseAgain();
	}

	public void stop()
	{
		scanAtTick = -1;
	}

	public HouseOwnership.Ownership getOwnership()
	{
		return ownership.getOwnership();
	}

	public boolean isInHouse()
	{
		return ownership.isInHouse();
	}

	/** A dialog choice's words are in its widget: its target is empty. */
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		Widget widget = event.getWidget();
		String text = widget == null || widget.getText() == null ? "" : " " + widget.getText();
		ownership.observeClick(event.getMenuOption(), event.getMenuTarget() + text);
	}

	/** A nexus line drawn, with its struct id and line number, which is its hotkey. */
	public void onNexusLine(int struct, int line)
	{
		Profile profile = stored.get();
		if (!Integer.valueOf(line).equals(profile.nexusLines.get(struct)))
		{
			profile.nexusLines.put(struct, line);
			nexusLinesDirty = true;
		}
	}

	public void onVarbitChanged(VarbitChanged event)
	{
		if (WATCHED.contains(event.getVarbitId()))
		{
			varsDirty = true;
		}
	}

	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGGED_IN)
		{
			varsDirty = true;
		}
		else if (event.getGameState() == GameState.LOGIN_SCREEN || event.getGameState() == GameState.HOPPING)
		{
			ownership.left();
			wasInside = false;
			scanAtTick = -1;
		}
	}

	/** Call on {@code RuneScapeProfileChanged}, after the store reloads. */
	public void onProfileChanged()
	{
		readHouseAgain();
	}

	/** Call from a GameTick handler that runs before the player model's. */
	public void onGameTick()
	{
		if (client.getGameState() != GameState.LOGGED_IN || client.getLocalPlayer() == null)
		{
			return;
		}
		followHouseEntry();
		scanWhenDue();
		readVarsWhenDirty();
		saveNexusLinesWhenLearned();
		publish();
	}

	/**
	 * Whose house the player is in follows the entry, the exit and build mode. The house is scanned on the way in, and
	 * again as build mode ends, which reloads it with the player inside and whatever was built.
	 */
	private void followHouseEntry()
	{
		boolean buildMode = client.getVarbitValue(VarbitID.POH_BUILDING_MODE) == 1;
		boolean inside = player.getPosition().getKind() == Position.Kind.POH;
		if (inside && !wasInside)
		{
			if (seenATick)
			{
				ownership.entered(buildMode);
			}
			else
			{
				ownership.startedInside(buildMode);
			}
			scanSoon();
		}
		else if (!inside && wasInside)
		{
			ownership.left();
			scanAtTick = -1;
		}
		else if (inside && buildMode && ownership.getOwnership() != HouseOwnership.Ownership.OWNED)
		{
			ownership.buildModeSeen();
		}
		else if (inside && wasBuildMode && !buildMode)
		{
			scanSoon();
		}
		wasInside = inside;
		wasBuildMode = buildMode;
		seenATick = true;
	}

	/** Where the player stands as the house loads: the landing on the way in, their own spot as build mode ends. */
	private void scanSoon()
	{
		scanAtTick = client.getTickCount() + SCAN_DELAY_TICKS;
		walkFrom = client.getLocalPlayer().getWorldLocation();
	}

	/** The scan waits for the furniture to load, and only the player's own house is scanned. */
	private void scanWhenDue()
	{
		if (scanAtTick < 0 || client.getTickCount() < scanAtTick)
		{
			return;
		}
		scanAtTick = -1;
		if (ownership.getOwnership() == HouseOwnership.Ownership.OWNED)
		{
			scan();
		}
	}

	private void readHouseAgain()
	{
		varsDirty = true;
		houseDirty = true;
	}

	private void readVarsWhenDirty()
	{
		if (varsDirty)
		{
			varsDirty = false;
			readVars();
		}
	}

	private void saveNexusLinesWhenLearned()
	{
		if (nexusLinesDirty)
		{
			nexusLinesDirty = false;
			stored.set(stored.get());
			houseDirty = true;
		}
	}

	private void learnPieces(Catalog catalog)
	{
		pieces = catalog.getHousePieces();
		houseDirty = true;
	}

	/** POH varbits read 0 during a world hop, so an all-zero read is ignored. */
	private void readVars()
	{
		Map<Integer, Integer> values = new HashMap<>();
		boolean any = false;
		for (int id : HOUSE_VARBITS)
		{
			int value = client.getVarbitValue(id);
			values.put(id, value);
			any |= value != 0;
		}
		if (!any)
		{
			return;
		}
		Profile profile = stored.get();
		if (!values.equals(profile.vars))
		{
			profile.vars = values;
			stored.set(profile);
			houseDirty = true;
		}
	}

	/**
	 * The player model's position is a tick old here: on the tick a player lands outside it still says the house, so the
	 * player's own tile decides, or the scan would sweep the scene outside and store an empty house.
	 */
	private void scan()
	{
		WorldView view = client.getTopLevelWorldView();
		Player local = client.getLocalPlayer();
		if (view == null || local == null || !PositionRules.isInPoh(WorldPoint.fromLocalInstance(client, local.getLocalLocation())))
		{
			return;
		}
		Map<Integer, List<WorldPoint>> found = findPieces(view);
		LoadedScene scene = LoadedScene.captureLoaded(view);
		WalkCosts walk = scene == null ? null : WalkCosts.from(Ground.sceneOnly(scene), walkFrom);
		Profile profile = stored.get();
		profile.furniture = new ArrayList<>(found.keySet());
		profile.walkTicks = walkTicks(found, walk);
		profile.scannedAt = System.currentTimeMillis();
		stored.set(profile);
		houseDirty = true;
	}

	/** By piece, the run ticks to its nearest tile; a piece the walk can't reach is left out. */
	private static Map<Integer, Integer> walkTicks(Map<Integer, List<WorldPoint>> found, WalkCosts walk)
	{
		Map<Integer, Integer> ticks = new HashMap<>();
		if (walk == null)
		{
			return ticks;
		}
		found.forEach((id, cells) ->
		{
			int tiles = cells.stream().mapToInt(walk::costNear).min().orElse(WalkCosts.UNREACHED);
			if (tiles != WalkCosts.UNREACHED)
			{
				ticks.put(id, runTicks(tiles));
			}
		});
		return ticks;
	}

	/** Running covers two tiles a tick. */
	private static int runTicks(int tiles)
	{
		return (tiles + 1) / 2;
	}

	/** By piece, its tiles: a large piece is on each tile it covers. */
	private Map<Integer, List<WorldPoint>> findPieces(WorldView view)
	{
		Map<Integer, List<WorldPoint>> found = new HashMap<>();
		Tile[][][] tiles = view.getScene().getTiles();
		for (int z = 0; z < tiles.length; z++)
		{
			for (int x = 0; x < tiles[z].length; x++)
			{
				for (int y = 0; y < tiles[z][x].length; y++)
				{
					Tile tile = tiles[z][x][y];
					for (TileObject object : tile == null ? List.<TileObject>of() : LoadedScene.objectsOn(tile))
					{
						if (pieces.contains(object.getId()))
						{
							found.computeIfAbsent(object.getId(), k -> new ArrayList<>()).add(WorldPoint.fromScene(view, x, y, z));
						}
					}
				}
			}
		}
		return found;
	}

	private void publish()
	{
		if (!houseDirty)
		{
			return;
		}
		houseDirty = false;
		HouseState next = compose(stored.get());
		if (!next.equals(house))
		{
			house = next;
			player.setHouse(next);
		}
	}

	private HouseState compose(Profile profile)
	{
		HouseState.HouseStateBuilder state = HouseState.builder().walkTicks(Map.copyOf(profile.walkTicks));
		Set<Integer> furniture;
		if (profile.scannedAt > 0)
		{
			furniture = new HashSet<>(profile.furniture);
			state.source(HouseState.Source.SCAN);
		}
		else
		{
			furniture = fromVarbits(profile.vars);
			state.source(HouseState.Source.VARBITS);
		}
		boolean scannedWithoutNexus = profile.scannedAt > 0 && HouseState.NEXUS_OBJECTS.stream().noneMatch(furniture::contains);
		return state.furniture(Set.copyOf(furniture)).nexusKeys(scannedWithoutNexus ? Set.of() : nexusKeys(profile))
			.nexusLines(Map.copyOf(profile.nexusLines)).build();
	}

	/**
	 * The mounted Xeric's talisman and digsite pendant follow from their left-click settings, and the jewellery box from
	 * its left-click line, which needs at least the tier that has that line.
	 */
	private static Set<Integer> fromVarbits(Map<Integer, Integer> vars)
	{
		int xeric = vars.getOrDefault(VarbitID.POH_NEXUS_XERIC, 0);
		int digsite = vars.getOrDefault(VarbitID.POH_NEXUS_DIGSITE, 0);
		int boxLine = vars.getOrDefault(VarbitID.POH_JEWELLERYBOX_MULTI, 0);
		Set<Integer> ids = new HashSet<>();
		if (xeric > 0)
		{
			ids.add(XERIC_FIRST + xeric - 1);
		}
		if (digsite > 0)
		{
			ids.add(DIGSITE_FIRST + digsite - 1);
		}
		if (boxLine > 0)
		{
			ids.add(BOXES[boxLine >= ORNATE_FIRST_LINE ? 2 : boxLine >= FANCY_FIRST_LINE ? 1 : 0]);
		}
		return ids;
	}

	private static Set<Integer> nexusKeys(Profile profile)
	{
		return Arrays.stream(NEXUS_SLOTS).mapToObj(id -> profile.vars.getOrDefault(id, 0)).filter(key -> key > 0)
			.collect(Collectors.toUnmodifiableSet());
	}

	static final class Profile
	{
		/** By varbit id, as last read with a house present. */
		Map<Integer, Integer> vars = new HashMap<>();
		/** Base ids from the last own-house scan. */
		List<Integer> furniture = new ArrayList<>();
		Map<Integer, Integer> walkTicks = new HashMap<>();
		long scannedAt;
		/** Nexus struct id → line number, which is its hotkey. */
		Map<Integer, Integer> nexusLines = new HashMap<>();
	}
}
