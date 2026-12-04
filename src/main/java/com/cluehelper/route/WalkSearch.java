package com.cluehelper.route;

/**
 * The cheapest walk from one tile over a {@link Ground}, tile by tile in {@link Directions} order: each step one tile,
 * a closed door a few more, a walk row its own cost. One search per instance; once run, read from any thread.
 */
final class WalkSearch
{
	static final int UNREACHED = Integer.MAX_VALUE;
	static final int NONE = -1;
	private static final int BUCKETS = 1024;
	/** A walk from a tile reaches tens of thousands of tiles at most: the table starts small and doubles as it fills. */
	private static final int FIRST_SLOTS = 1 << 12;

	/** Told of each tile as its cost settles: the cost after which the search may stop, or {@link #UNREACHED}. */
	interface Stop
	{
		Stop NEVER = (tile, cost) -> UNREACHED;

		int after(int tile, int cost);
	}

	final Ground ground;
	final int maxCost;
	final boolean exitsEnd;
	final boolean stepsOnly;
	final int tileLimit;
	int slotMask;
	int slotShift;
	int[] keys;
	int[] costs;
	int[] parents;
	int[] vias;
	boolean[] used;
	int stored;
	final IntList exitLandings = new IntList();
	int reached;
	int settledBelow;

	/**
	 * A search where an {@link Exit} row's landing is reached but not walked on from: a route goes on from its node.
	 *
	 * @param maxCost no tile past this cost is reached
	 */
	static WalkSearch endingAtExits(Ground ground, int maxCost)
	{
		return new WalkSearch(ground, maxCost, true, false, ground.tileLimit());
	}

	/**
	 * A search that walks on from every row's landing, exits included.
	 *
	 * @param maxCost no tile past this cost is reached
	 */
	static WalkSearch through(Ground ground, int maxCost)
	{
		return new WalkSearch(ground, maxCost, false, false, ground.tileLimit());
	}

	/**
	 * The game's own search when the player clicks a tile, as deep as {@code depth}: steps of one tile, through no row
	 * and no closed door. Sized from the depth, so a click allocates no world-sized table.
	 */
	static WalkSearch clicked(Ground ground, int depth)
	{
		int side = 2 * depth + 1;
		return new WalkSearch(ground, depth, false, true, side * side);
	}

	private WalkSearch(Ground ground, int maxCost, boolean exitsEnd, boolean stepsOnly, int tileLimit)
	{
		this.ground = ground;
		this.maxCost = maxCost;
		this.exitsEnd = exitsEnd;
		this.stepsOnly = stepsOnly;
		this.tileLimit = tileLimit;
		allocate(Math.min(FIRST_SLOTS, Integer.highestOneBit(tileLimit) << 2));
	}

	private void allocate(int slots)
	{
		slotMask = slots - 1;
		slotShift = Integer.SIZE - Integer.numberOfTrailingZeros(slots);
		keys = new int[slots];
		costs = new int[slots];
		parents = new int[slots];
		vias = new int[slots];
		used = new boolean[slots];
	}

	void run(int start, Stop stop)
	{
		IntList[] buckets = new IntList[BUCKETS];
		improve(start, 0, NONE, NONE);
		add(buckets, 0, start);
		int pending = 1;
		int stopAfter = UNREACHED;
		int cost = 0;
		for (; pending > 0 && cost <= stopAfter && reached < tileLimit; cost++)
		{
			IntList bucket = buckets[cost % BUCKETS];
			for (int i = 0; bucket != null && i < bucket.size; i++)
			{
				int tile = bucket.data[i];
				pending--;
				if (costOf(tile) != cost)
				{
					continue;
				}
				reached++;
				stopAfter = Math.min(stopAfter, stop.after(tile, cost));
				int via = vias[slot(tile)];
				if (ground.isExitRow(via))
				{
					exitLandings.add(tile);
					if (exitsEnd)
					{
						continue;
					}
				}
				pending += expand(buckets, tile, cost);
			}
			if (bucket != null)
			{
				bucket.size = 0;
			}
		}
		settledBelow = cost;
	}

	/** The tile's cost once settled, else {@link #UNREACHED}. */
	int cost(int tile)
	{
		int cost = costOf(tile);
		return cost < settledBelow ? cost : UNREACHED;
	}

	/** The tile the walk to {@code tile} came from, or {@link #NONE} at the start. */
	int parent(int tile)
	{
		return parents[slot(tile)];
	}

	/** The row the walk took into {@code tile}, or {@link #NONE} for a step. */
	int via(int tile)
	{
		return vias[slot(tile)];
	}

	int reachedTiles()
	{
		return reached;
	}

	/** The landings of the {@link Exit} rows reached, packed. */
	int[] exitLandings()
	{
		return exitLandings.toArray();
	}

	/** The walk to {@code end}, packed tiles from the start on. */
	int[] trace(int end)
	{
		IntList back = new IntList();
		for (int tile = end; tile != NONE; tile = parent(tile))
		{
			back.add(tile);
		}
		int[] path = new int[back.size];
		for (int i = 0; i < back.size; i++)
		{
			path[i] = back.data[back.size - 1 - i];
		}
		return path;
	}

	private int expand(IntList[] buckets, int tile, int cost)
	{
		int x = WalkTable.x(tile);
		int y = WalkTable.y(tile);
		int plane = WalkTable.plane(tile);
		int pushed = 0;
		for (int row : stepsOnly ? IntList.EMPTY : ground.openRowsFrom(tile))
		{
			pushed += push(buckets, ground.table.rowDest[row], cost + ground.table.rowCost[row], tile, row);
		}
		if (isSteppedOntoObstacle(tile, x, y, plane))
		{
			return pushed;
		}
		for (int d = 0; d < Directions.COUNT; d++)
		{
			int nx = x + Directions.DX[d];
			int ny = y + Directions.DY[d];
			int next = WalkTable.pack(nx, ny, plane);
			if (ground.canMove(x, y, plane, d))
			{
				int stepCost = ground.stepCost(x, y, plane, d);
				pushed += stepsOnly && stepCost != 1 ? 0 : push(buckets, next, cost + stepCost, tile, NONE);
			}
			else if (!stepsOnly && d < Directions.STRAIGHT && ground.isBlocked(nx, ny, plane) && ground.openRowsFrom(next).length > 0
				&& !ground.isWallBetween(x, y, plane, Directions.DX[d], Directions.DY[d]))
			{
				pushed += push(buckets, next, cost + 1, tile, NONE);
			}
		}
		return pushed;
	}

	/**
	 * A blocked tile walked onto (the Strange floor) is left only by its rows, as the walk generator's table is: walking
	 * off its far side would cross without the row's time or gate. The start and a row's landing walk off as usual.
	 */
	private boolean isSteppedOntoObstacle(int tile, int x, int y, int plane)
	{
		return parent(tile) != NONE && via(tile) == NONE && ground.isBlocked(x, y, plane);
	}

	private int push(IntList[] buckets, int tile, int cost, int from, int via)
	{
		if (cost > maxCost || !improve(tile, cost, from, via))
		{
			return 0;
		}
		add(buckets, cost, tile);
		return 1;
	}

	private static void add(IntList[] buckets, int cost, int tile)
	{
		int bucket = cost % BUCKETS;
		if (buckets[bucket] == null)
		{
			buckets[bucket] = new IntList();
		}
		buckets[bucket].add(tile);
	}

	private int costOf(int tile)
	{
		int h = slot(tile);
		return used[h] ? costs[h] : UNREACHED;
	}

	private boolean improve(int tile, int cost, int from, int via)
	{
		int h = slot(tile);
		if (used[h] && costs[h] <= cost)
		{
			return false;
		}
		stored += used[h] ? 0 : 1;
		put(h, tile, cost, from, via);
		if (stored * 2 > used.length)
		{
			grow();
		}
		return true;
	}

	private void put(int h, int tile, int cost, int from, int via)
	{
		used[h] = true;
		keys[h] = tile;
		costs[h] = cost;
		parents[h] = from;
		vias[h] = via;
	}

	/** Twice the slots once half are used, so a lookup stays a probe or two. */
	private void grow()
	{
		int[] oldKeys = keys;
		int[] oldCosts = costs;
		int[] oldParents = parents;
		int[] oldVias = vias;
		boolean[] oldUsed = used;
		allocate(used.length * 2);
		for (int i = 0; i < oldUsed.length; i++)
		{
			if (oldUsed[i])
			{
				put(slot(oldKeys[i]), oldKeys[i], oldCosts[i], oldParents[i], oldVias[i]);
			}
		}
	}

	private int slot(int tile)
	{
		int h = tile * 0x9E3779B1 >>> slotShift;
		while (used[h] && keys[h] != tile)
		{
			h = h + 1 & slotMask;
		}
		return h;
	}
}
