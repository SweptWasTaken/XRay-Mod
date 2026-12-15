package com.fgtXray.client.lootgames;

import java.util.ArrayList;
import java.util.List;

/**
 * Works out which hidden minesweeper cells are certainly safe or certainly mines, using only what a player can see:
 * the revealed numbers and the total mine count. Flags are ignored, since they are only the player's guesses.
 *
 * Each group of linked hidden cells next to numbers is solved by trying every mine layout that fits the numbers.
 * The groups and the cells away from any number are then checked together against the total mine count.
 */
public final class MinesweeperSolver
{
	public static final int HIDDEN = -1;

	public static final byte UNKNOWN = 0;
	public static final byte SAFE = 1;
	public static final byte MINE = 2;

	private static final long NODE_LIMIT = 2000000L; // Per group; past this the group is left unsolved.

	private MinesweeperSolver() {}

	/**
	 * @param cells cells[x][y]: HIDDEN, or the revealed number 0-8.
	 * @param totalMines mines on the whole board.
	 * @return result[x][y]: UNKNOWN, SAFE or MINE for hidden cells, UNKNOWN for revealed ones.
	 */
	public static byte[][] solve( int[][] cells, int totalMines )
	{
		int w = cells.length;
		int h = w == 0 ? 0 : cells[0].length;
		byte[][] result = new byte[w][h];

		// Index the hidden cells.
		int[][] hiddenIndex = new int[w][h];
		int hiddenCount = 0;
		for( int x = 0; x < w; x++ )
			for( int y = 0; y < h; y++ )
				hiddenIndex[x][y] = cells[x][y] == HIDDEN ? hiddenCount++ : -1;
		if( hiddenCount == 0 )
			return result;

		// One constraint per revealed number that touches hidden cells: exactly n mines among those cells.
		List<int[]> consCells = new ArrayList<int[]>();
		List<Integer> consCount = new ArrayList<Integer>();
		for( int x = 0; x < w; x++ )
		{
			for( int y = 0; y < h; y++ )
			{
				if( cells[x][y] == HIDDEN )
					continue;
				int[] around = new int[8];
				int n = 0;
				for( int dx = -1; dx <= 1; dx++ )
					for( int dy = -1; dy <= 1; dy++ )
					{
						int nx = x + dx, ny = y + dy;
						if( (dx != 0 || dy != 0) && nx >= 0 && ny >= 0 && nx < w && ny < h && hiddenIndex[nx][ny] >= 0 )
							around[n++] = hiddenIndex[nx][ny];
					}
				if( n == 0 )
					continue;
				if( cells[x][y] > n )
					return result; // Impossible board (stale data): show nothing.
				int[] trimmed = new int[n];
				System.arraycopy( around, 0, trimmed, 0, n );
				consCells.add( trimmed );
				consCount.add( cells[x][y] );
			}
		}

		// Group linked frontier cells (cells that share a number) with union-find.
		int[] parent = new int[hiddenCount];
		boolean[] frontier = new boolean[hiddenCount];
		for( int i = 0; i < hiddenCount; i++ )
			parent[i] = i;
		for( int[] c : consCells )
		{
			for( int cell : c )
			{
				frontier[cell] = true;
				union( parent, c[0], cell );
			}
		}

		List<Group> groups = new ArrayList<Group>();
		int[] groupOf = new int[hiddenCount];
		for( int i = 0; i < hiddenCount; i++ )
			groupOf[i] = -1;
		for( int i = 0; i < hiddenCount; i++ )
		{
			if( !frontier[i] )
				continue;
			int root = find( parent, i );
			if( groupOf[root] < 0 )
			{
				groupOf[root] = groups.size();
				groups.add( new Group() );
			}
			groupOf[i] = groupOf[root];
			groups.get( groupOf[i] ).cells.add( i );
		}
		for( int c = 0; c < consCells.size(); c++ )
			groups.get( groupOf[ find( parent, consCells.get( c )[0] ) ] ).addConstraint( consCells.get( c ), consCount.get( c ) );

		int interior = 0;
		for( int i = 0; i < hiddenCount; i++ )
			if( !frontier[i] )
				interior++;

		for( Group g : groups )
			g.enumerate();

		// Which mine totals each group can have, and which totals all groups together can reach.
		int maxMines = hiddenCount;
		byte[] cellResult = new byte[hiddenCount];
		for( int gi = 0; gi < groups.size(); gi++ )
		{
			Group g = groups.get( gi );
			if( !g.solved )
				continue;
			boolean[] others = sumsExcept( groups, gi, maxMines );
			for( int local = 0; local < g.cells.size(); local++ )
			{
				boolean canMine = false, canSafe = false;
				for( int k = 0; k <= g.cells.size(); k++ )
				{
					if( !g.countPossible[k] || !fitsTotal( others, totalMines - k, interior ) )
						continue;
					canMine |= g.mineAt[local][k];
					canSafe |= g.safeAt[local][k];
				}
				if( !canMine && !canSafe )
					return result; // Nothing fits the mine count: data is out of step, show nothing.
				if( !canMine )
					cellResult[g.cells.get( local )] = SAFE;
				else if( !canSafe )
					cellResult[g.cells.get( local )] = MINE;
			}
		}

		// Cells away from every number: only the mine count says anything about them.
		if( interior > 0 )
		{
			boolean[] all = sumsExcept( groups, -1, maxMines );
			boolean canMine = false, canSafe = false;
			for( int s = 0; s < all.length; s++ )
			{
				if( !all[s] )
					continue;
				int left = totalMines - s;
				canMine |= left >= 1 && left <= interior;
				canSafe |= left >= 0 && left <= interior - 1;
			}
			for( int i = 0; i < hiddenCount; i++ )
			{
				if( frontier[i] )
					continue;
				if( canMine && !canSafe )
					cellResult[i] = MINE;
				else if( canSafe && !canMine )
					cellResult[i] = SAFE;
			}
		}

		for( int x = 0; x < w; x++ )
			for( int y = 0; y < h; y++ )
				if( hiddenIndex[x][y] >= 0 )
					result[x][y] = cellResult[ hiddenIndex[x][y] ];
		return result;
	}

	// True if, with `left` mines still to place outside this group, some reachable total from the other groups leaves 0..interior for the interior.
	private static boolean fitsTotal( boolean[] others, int left, int interior )
	{
		for( int s = 0; s < others.length; s++ )
		{
			if( others[s] && left - s >= 0 && left - s <= interior )
				return true;
		}
		return false;
	}

	// Mine totals reachable by all groups except `skip` (-1 to skip none). An unsolved group can hold any count.
	private static boolean[] sumsExcept( List<Group> groups, int skip, int max )
	{
		boolean[] sums = new boolean[max + 1];
		sums[0] = true;
		for( int gi = 0; gi < groups.size(); gi++ )
		{
			if( gi == skip )
				continue;
			Group g = groups.get( gi );
			boolean[] next = new boolean[max + 1];
			for( int s = 0; s <= max; s++ )
			{
				if( !sums[s] )
					continue;
				for( int k = 0; k <= g.cells.size() && s + k <= max; k++ )
				{
					if( !g.solved || g.countPossible[k] )
						next[s + k] = true;
				}
			}
			sums = next;
		}
		return sums;
	}

	private static int find( int[] parent, int i )
	{
		while( parent[i] != i )
		{
			parent[i] = parent[parent[i]];
			i = parent[i];
		}
		return i;
	}

	private static void union( int[] parent, int a, int b )
	{
		parent[find( parent, a )] = find( parent, b );
	}

	/** One set of linked frontier cells, solved by trying every layout that fits its numbers. */
	private static final class Group
	{
		final List<Integer> cells = new ArrayList<Integer>(); // Hidden cell indices.
		final List<int[]> constraints = new ArrayList<int[]>(); // Local cell indices per number.
		final List<Integer> counts = new ArrayList<Integer>();

		boolean solved;
		boolean[] countPossible; // [k]: some layout has k mines.
		boolean[][] mineAt;      // [cell][k]: some k-mine layout has a mine here.
		boolean[][] safeAt;      // [cell][k]: some k-mine layout has no mine here.

		private int[][] cellCons;   // Constraints each local cell is in.
		private int[] placed, open; // Per constraint: mines placed, cells not yet decided.
		private boolean[] mine;
		private int[] order;
		private long nodes;

		void addConstraint( int[] hiddenCells, int count )
		{
			int[] local = new int[hiddenCells.length];
			for( int i = 0; i < hiddenCells.length; i++ )
				local[i] = cells.indexOf( hiddenCells[i] );
			constraints.add( local );
			counts.add( count );
		}

		void enumerate()
		{
			int n = cells.size();
			countPossible = new boolean[n + 1];
			mineAt = new boolean[n][n + 1];
			safeAt = new boolean[n][n + 1];
			mine = new boolean[n];
			placed = new int[constraints.size()];
			open = new int[constraints.size()];

			List<List<Integer>> byCell = new ArrayList<List<Integer>>();
			for( int i = 0; i < n; i++ )
				byCell.add( new ArrayList<Integer>() );
			for( int c = 0; c < constraints.size(); c++ )
			{
				open[c] = constraints.get( c ).length;
				for( int cell : constraints.get( c ) )
					byCell.get( cell ).add( c );
			}
			cellCons = new int[n][];
			for( int i = 0; i < n; i++ )
			{
				cellCons[i] = new int[byCell.get( i ).size()];
				for( int j = 0; j < cellCons[i].length; j++ )
					cellCons[i][j] = byCell.get( i ).get( j );
			}

			// Visit cells in breadth-first order through shared numbers, so constraints close early and prune.
			order = new int[n];
			boolean[] seen = new boolean[n];
			int head = 0, tail = 0;
			for( int start = 0; start < n; start++ )
			{
				if( seen[start] )
					continue;
				seen[start] = true;
				order[tail++] = start;
				while( head < tail )
				{
					int cell = order[head++];
					for( int c : cellCons[cell] )
						for( int other : constraints.get( c ) )
							if( !seen[other] )
							{
								seen[other] = true;
								order[tail++] = other;
							}
				}
			}

			nodes = 0;
			solved = search( 0, 0 );
		}

		// Returns false if the node limit was hit.
		private boolean search( int depth, int minesSoFar )
		{
			if( ++nodes > NODE_LIMIT )
				return false;
			if( depth == order.length )
			{
				countPossible[minesSoFar] = true;
				for( int i = 0; i < mine.length; i++ )
				{
					if( mine[i] )
						mineAt[i][minesSoFar] = true;
					else
						safeAt[i][minesSoFar] = true;
				}
				return true;
			}
			int cell = order[depth];
			for( int asMine = 0; asMine <= 1; asMine++ )
			{
				boolean ok = true;
				for( int c : cellCons[cell] )
				{
					placed[c] += asMine;
					open[c]--;
					int need = counts.get( c ) - placed[c];
					if( need < 0 || need > open[c] )
						ok = false;
				}
				mine[cell] = asMine == 1;
				boolean finished = !ok || search( depth + 1, minesSoFar + asMine );
				for( int c : cellCons[cell] )
				{
					placed[c] -= asMine;
					open[c]++;
				}
				mine[cell] = false;
				if( !finished )
					return false;
			}
			return true;
		}
	}
}
