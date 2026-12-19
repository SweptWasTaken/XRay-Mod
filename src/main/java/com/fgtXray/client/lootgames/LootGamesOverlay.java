package com.fgtXray.client.lootgames;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import org.lwjgl.opengl.GL11;

import com.fgtXray.FgtXRay;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.network.play.client.C07PacketPlayerDigging;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.client.event.RenderWorldLastEvent;

/**
 * Helpers drawn on LootGames boards.
 *
 * Minesweeper: green for cells that are certainly safe, red for certain mines. The server never sends hidden
 * cells, so these come from {@link MinesweeperSolver} working on the revealed numbers and the mine count.
 *
 * Sudoku: the server sends the client the whole solution along with the puzzle, so each empty cell shows its
 * answer in green, and a cell you filled in wrongly turns red with the right digit in its corner.
 *
 * Sudoku auto-fill: a key press clicks every cell to its answer for you, level after level, the same way your own
 * right-clicks would (one click moves a cell on by one digit). The same key on a minesweeper board left-clicks
 * the cells the solver knows are safe, one click at a time. See {@link #toggleAutoSolve()}.
 *
 * LootGames is not a build dependency: its classes are reached by reflection, so this does nothing when the
 * mod is missing, and switches itself off with one log line if a LootGames update renames what it uses.
 */
public class LootGamesOverlay
{
	private static final String MS_MASTER_TILE = "ru.timeconqueror.lootgames.common.block.tile.MSMasterTile";
	private static final String SUDOKU_TILE = "ru.timeconqueror.lootgames.common.block.tile.SudokuTile";
	private static final String GOL_TILE = "ru.timeconqueror.lootgames.common.block.tile.GOLMasterTile";
	private static final double MAX_DISTANCE_SQ = 64 * 64;
	private static final int SAFE_COLOR = 0x33FF55, MINE_COLOR = 0xFF2020;
	private static final int SUDOKU_SIZE = 9;

	private final Minecraft mc = Minecraft.getMinecraft();
	private final boolean lootGamesLoaded = Loader.isModLoaded( "lootgames" );
	private boolean broken = false;

	private final Map<String, Method> methods = new HashMap<String, Method>(); // "Class#name/argCount" -> method
	private final Map<String, Field> fields = new HashMap<String, Field>();

	private final List<TileEntity> mineBoards = new ArrayList<TileEntity>();
	private final List<TileEntity> sudokuBoards = new ArrayList<TileEntity>();
	private final List<TileEntity> golBoards = new ArrayList<TileEntity>();
	private long lastBoardSearch = Long.MIN_VALUE;
	private final Map<TileEntity, Solved> cache = new WeakHashMap<TileEntity, Solved>();

	public static LootGamesOverlay instance;

	// Sudoku auto-fill.
	private static final int CLICKS_PER_TICK = 4;
	private static final double REACH_SQ = 35.0; // The server takes a click within (reach 5 + 1)^2 = 36 of the block centre.
	private static final int IDLE_STOP_TICKS = 300; // Stop after 15 s with nothing left to click.
	private TileEntity fillTarget;
	private final ArrayDeque<int[]> fillQueue = new ArrayDeque<int[]>(); // Block positions to right-click, one entry per click.
	private int fillWait, fillIdle, lastOutOfReach;
	private long lastGenerateClick;
	private boolean fillMines; // The target is a minesweeper board, not a Sudoku.
	private boolean fillGol;   // The target is a Game of Light board.
	private List<int[]> golSequence;  // Board cells of the sequence LootGames last showed, in order.
	private Object golShownStage;     // The show stage that sequence came from, so each one is clicked once.
	private Object golClickedStage;   // The show stage whose sequence has been clicked back.
	private int golNext;              // Next cell of golSequence to click.
	private String msSentState; // Board state when the last minesweeper click went out; null when none is waiting.
	private long msSentTick;
	private String lastMsNotice;

	public LootGamesOverlay()
	{
		instance = this;
	}

	private static final class Solved
	{
		int[][] cells;
		byte[][] result;
	}

	/** One Sudoku board read from LootGames: digits to draw once the tint quads are down. */
	private static final class SudokuView
	{
		double[] origin;
		int[][] answer = new int[SUDOKU_SIZE][SUDOKU_SIZE]; // Digit to show centred in an empty cell, 0 for none.
		int[][] fix = new int[SUDOKU_SIZE][SUDOKU_SIZE];    // Right digit for a wrongly filled cell, 0 for none.
	}

	@SubscribeEvent
	public void onRenderWorldLast( RenderWorldLastEvent event )
	{
		if( !lootGamesLoaded || broken || !FgtXRay.lootGamesHelper || mc.theWorld == null || mc.thePlayer == null )
			return;

		findBoards();
		if( mineBoards.isEmpty() && sudokuBoards.isEmpty() )
			return;

		float f = event.partialTicks;
		double px = mc.thePlayer.prevPosX + (mc.thePlayer.posX - mc.thePlayer.prevPosX) * f;
		double py = mc.thePlayer.prevPosY + (mc.thePlayer.posY - mc.thePlayer.prevPosY) * f;
		double pz = mc.thePlayer.prevPosZ + (mc.thePlayer.posZ - mc.thePlayer.prevPosZ) * f;

		GL11.glPushAttrib( GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_CURRENT_BIT ); // CURRENT: the font and tessellator leave a colour set.
		boolean drawing = false;
		try
		{
			GL11.glDisable( GL11.GL_TEXTURE_2D );
			GL11.glDisable( GL11.GL_LIGHTING );
			GL11.glDisable( GL11.GL_CULL_FACE );
			GL11.glEnable( GL11.GL_BLEND );
			GL11.glBlendFunc( GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA );
			GL11.glDepthMask( false );

			// Pass 1: coloured cell tints for both games, in one batch.
			Tessellator tes = Tessellator.instance;
			tes.startDrawingQuads();
			drawing = true;
			for( TileEntity te : mineBoards )
			{
				if( te.getDistanceFrom( px, py, pz ) > MAX_DISTANCE_SQ )
					continue;
				try
				{
					addMinesweeper( tes, te, px, py, pz );
				}
				catch( InvocationTargetException e )
				{
					// LootGames threw while we read its board: it is mid-change (between stages, or a packet not in yet).
					// Skip this board for this frame and try again on the next one.
				}
			}
			List<SudokuView> sudokus = new ArrayList<SudokuView>();
			for( TileEntity te : sudokuBoards )
			{
				if( te.getDistanceFrom( px, py, pz ) > MAX_DISTANCE_SQ )
					continue;
				try
				{
					SudokuView view = readSudoku( te, px, py, pz );
					if( view != null )
					{
						addSudokuTints( tes, view );
						sudokus.add( view );
					}
				}
				catch( InvocationTargetException e )
				{
					// Same as above: try again next frame.
				}
			}
			drawing = false;
			tes.draw();

			// Pass 2: Sudoku digits, drawn with the font like LootGames draws its own.
			if( !sudokus.isEmpty() )
			{
				GL11.glEnable( GL11.GL_TEXTURE_2D );
				for( SudokuView view : sudokus )
					drawSudokuDigits( view );
			}
		}
		catch( Exception e )
		{
			broken = true; // The names we look up no longer match LootGames. Don't spam the log every frame.
			System.out.println( "[Fgt XRay] LootGames helper turned off, LootGames' classes did not match: " + e );
			if( drawing )
			{
				try { Tessellator.instance.draw(); } catch( Exception ignored ) {} // Leave the tessellator idle.
			}
		}
		finally
		{
			GL11.glPopAttrib();
		}
	}

	// Re-list game boards once a second instead of walking every tile entity each frame.
	private void findBoards()
	{
		long now = mc.theWorld.getTotalWorldTime();
		if( Math.abs( now - lastBoardSearch ) < 20 )
			return;
		lastBoardSearch = now;
		mineBoards.clear();
		sudokuBoards.clear();
		golBoards.clear();
		for( Object obj : mc.theWorld.loadedTileEntityList )
		{
			TileEntity te = (TileEntity)obj;
			if( te.isInvalid() )
				continue;
			String name = obj.getClass().getName();
			if( name.equals( MS_MASTER_TILE ) )
				mineBoards.add( te );
			else if( name.equals( SUDOKU_TILE ) )
				sudokuBoards.add( te );
			else if( name.equals( GOL_TILE ) )
				golBoards.add( te );
		}
	}

	// ---- Minesweeper ----

	private void addMinesweeper( Tessellator tes, TileEntity te, double px, double py, double pz ) throws Exception
	{
		Object game = call( te, "getGame" );
		// The client's own "is there a board yet" flag. Between stages the client keeps the old, smaller board
		// while the size already says the next stage's, so the board itself can't be trusted until this is set again.
		if( !field( game, "cIsGenerated" ).getBoolean( game ) )
			return; // Nothing revealed yet; the first click is always safe.

		Object board = call( game, "getBoard" );
		if( !(Boolean)call( board, "isGenerated" ) )
			return;

		int size = (Integer)call( board, "size" );
		int mines = (Integer)call( board, "getBombCount" );
		int[][] cells = new int[size][size];
		for( int x = 0; x < size; x++ )
		{
			for( int y = 0; y < size; y++ )
			{
				if( (Boolean)call( board, "isHidden", x, y ) )
				{
					cells[x][y] = MinesweeperSolver.HIDDEN;
					continue;
				}
				int id = ((Number)call( call( board, "getType", x, y ), "getId" )).intValue();
				if( id < 0 )
					return; // A mine went off: the board is about to reset.
				cells[x][y] = id;
			}
		}

		Solved solved = cache.get( te );
		if( solved == null || !Arrays.deepEquals( solved.cells, cells ) ) // Solve only when the board changes.
		{
			solved = new Solved();
			solved.cells = cells;
			solved.result = MinesweeperSolver.solve( cells, mines );
			cache.put( te, solved );
		}

		double[] o = origin( game, px, py, pz );
		for( int x = 0; x < size; x++ )
		{
			for( int y = 0; y < size; y++ )
			{
				byte r = solved.result[x][y];
				if( r == MinesweeperSolver.UNKNOWN )
					continue;
				tes.setColorRGBA_I( r == MinesweeperSolver.SAFE ? SAFE_COLOR : MINE_COLOR, r == MinesweeperSolver.SAFE ? 90 : 120 );
				addCellQuad( tes, o, x, y );
			}
		}
	}

	// ---- Sudoku ----

	private SudokuView readSudoku( TileEntity te, double px, double py, double pz ) throws Exception
	{
		Object game = call( te, "getGame" );
		Object board = call( game, "getBoard" );

		SudokuView view = new SudokuView();
		for( int x = 0; x < SUDOKU_SIZE; x++ )
		{
			for( int y = 0; y < SUDOKU_SIZE; y++ )
			{
				int solution = (Integer)call( board, "getSolutionValue", x, y );
				if( solution < 1 || solution > 9 )
					return null; // Not generated yet (first click), or the solution hasn't reached us.
				if( (Integer)call( board, "getPuzzleValue", x, y ) != 0 )
					continue; // A given number.
				int player = (Integer)call( board, "getPlayerValue", x, y );
				if( player == 0 )
					view.answer[x][y] = solution;
				else if( player != solution )
					view.fix[x][y] = solution;
			}
		}
		view.origin = origin( game, px, py, pz );
		return view;
	}

	private static void addSudokuTints( Tessellator tes, SudokuView view )
	{
		for( int x = 0; x < SUDOKU_SIZE; x++ )
		{
			for( int y = 0; y < SUDOKU_SIZE; y++ )
			{
				if( view.fix[x][y] == 0 )
					continue;
				tes.setColorRGBA_I( MINE_COLOR, 110 );
				addCellQuad( tes, view.origin, x, y );
			}
		}
	}

	// Lays the font flat on the board the same way LootGames' own Sudoku renderer does.
	private void drawSudokuDigits( SudokuView view )
	{
		FontRenderer font = mc.fontRenderer;
		GL11.glPushMatrix();
		GL11.glTranslated( view.origin[0], view.origin[1] - 0.015, view.origin[2] ); // Back to the board surface; the digits set their own height.
		GL11.glRotatef( 90, 1, 0, 0 );
		for( int x = 0; x < SUDOKU_SIZE; x++ )
		{
			for( int y = 0; y < SUDOKU_SIZE; y++ )
			{
				if( view.answer[x][y] != 0 )
					drawDigit( font, view.answer[x][y], x + 0.525f, y + 0.55f, 0.08f, 0xD055FF55 );
				else if( view.fix[x][y] != 0 )
					drawDigit( font, view.fix[x][y], x + 0.2f, y + 0.22f, 0.035f, 0xFF55FF55 );
			}
		}
		GL11.glPopMatrix();
	}

	private static void drawDigit( FontRenderer font, int digit, float cx, float cy, float scale, int argb )
	{
		String text = Integer.toString( digit );
		GL11.glPushMatrix();
		GL11.glTranslatef( cx, cy, -0.03f ); // After the rotation -z is up off the board; this sits above LootGames' digits.
		GL11.glScalef( scale, scale, scale );
		GL11.glTranslatef( -font.getStringWidth( text ) / 2f, -font.FONT_HEIGHT / 2f, 0 );
		font.drawString( text, 0, 0, argb, false );
		GL11.glPopMatrix();
	}

	// ---- Auto-solve (Sudoku, minesweeper and Game of Light) ----

	private String fillName()
	{
		return fillGol ? "Game of Light auto-solve" : fillMines ? "Minesweeper auto-solve" : "Sudoku auto-fill";
	}

	/** Bound to a key: start solving the nearest LootGames board, or stop if already running. */
	public void toggleAutoSolve()
	{
		if( mc.thePlayer == null )
			return;
		if( !lootGamesLoaded )
		{
			chat( "LootGames isn't installed." );
			return;
		}
		if( broken )
		{
			chat( "The LootGames helper is off: this LootGames version doesn't match." );
			return;
		}
		if( fillTarget != null )
		{
			stopFill( fillName() + " stopped." );
			return;
		}
		lastBoardSearch = Long.MIN_VALUE; // Fresh list.
		findBoards();
		TileEntity best = null;
		double bestDist = 24 * 24;
		List<TileEntity> all = new ArrayList<TileEntity>( sudokuBoards );
		all.addAll( mineBoards );
		all.addAll( golBoards );
		for( TileEntity te : all )
		{
			// Distance to the board's middle, not the master tile, which sits at one side of a big minesweeper board.
			double d;
			try
			{
				Object game = call( te, "getGame" );
				double[] o = origin( game, 0, 0, 0 );
				double half = (Integer)call( game, "getCurrentBoardSize" ) / 2.0;
				d = sq( o[0] + half - mc.thePlayer.posX ) + sq( o[2] + half - mc.thePlayer.posZ );
			}
			catch( Exception e )
			{
				d = te.getDistanceFrom( mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ );
			}
			if( d < bestDist )
			{
				best = te;
				bestDist = d;
			}
		}
		if( best == null )
		{
			chat( "No Sudoku, minesweeper or Game of Light board nearby." );
			return;
		}
		fillTarget = best;
		fillMines = mineBoards.contains( best );
		fillGol = golBoards.contains( best );
		golSequence = null;
		golShownStage = null;
		golClickedStage = null;
		msSentState = null;
		lastMsNotice = null;
		fillQueue.clear();
		fillWait = 0;
		fillIdle = 0;
		lastOutOfReach = 0;
		if( fillGol )
		{
			chat( "Game of Light auto-solve on. Stand next to the board; press the key again to stop." );
			try
			{
				if( stageName( call( call( best, "getGame" ), "getStage" ) ).equals( "StageWaitingForSequence" ) )
					chat( "Game of Light auto-solve: this round's sequence was shown before it started, so finish this round yourself. It takes over from the next one." );
			}
			catch( Exception ignored ) {}
		}
		else if( fillMines )
			chat( "Minesweeper auto-solve on. It clicks safe cells within reach, so walk around big boards; press the key again to stop." );
		else
			chat( "Sudoku auto-fill on. Stand in the middle of the board; press the key again to stop." );
	}

	@SubscribeEvent
	public void onClientTick( TickEvent.ClientTickEvent event )
	{
		if( event.phase != TickEvent.Phase.END || fillTarget == null )
			return;
		if( mc.theWorld == null || mc.thePlayer == null || mc.getNetHandler() == null )
		{
			fillTarget = null;
			fillQueue.clear();
			return;
		}
		if( fillTarget.isInvalid() || fillTarget.getWorldObj() != mc.theWorld )
		{
			stopFill( fillName() + ": the board is gone, so it's finished." );
			return;
		}
		try
		{
			if( fillGol )
				tickGol();
			else if( fillMines )
				tickMines();
			else
				tickFill();
		}
		catch( InvocationTargetException e )
		{
			fillQueue.clear(); // LootGames threw mid-change; read the board again shortly.
			fillWait = 5;
		}
		catch( Exception e )
		{
			broken = true;
			System.out.println( "[Fgt XRay] LootGames helper turned off, LootGames' classes did not match: " + e );
			stopFill( fillName() + " stopped: this LootGames version doesn't match." );
		}
	}

	private void tickFill() throws Exception
	{
		if( !fillQueue.isEmpty() )
		{
			// Sneaking with an item in hand makes the server use the item instead of clicking the board.
			if( mc.thePlayer.isSneaking() )
				return;
			for( int i = 0; i < CLICKS_PER_TICK && !fillQueue.isEmpty(); i++ )
			{
				int[] b = fillQueue.poll();
				if( inReach( b[0], b[1], b[2] ) )
					click( b[0], b[1], b[2] );
			}
			fillWait = 10; // Let the server's cell updates arrive before reading the board again.
			return;
		}
		if( fillWait > 0 )
		{
			fillWait--;
			return;
		}

		Object game = call( fillTarget, "getGame" );
		// Between levels the client holds the next board back while LootGames plays its animation.
		if( privateField( game, "cPendingNewBoard" ) != null || privateField( game, "cPendingBoardReset" ) != null )
		{
			fillWait = 5;
			return;
		}
		Object board = call( game, "getBoard" );
		Object originPos = call( game, "getBoardOrigin" );
		int ox = (Integer)call( originPos, "getX" ), oy = (Integer)call( originPos, "getY" ), oz = (Integer)call( originPos, "getZ" );

		if( (Integer)call( board, "getSolutionValue", 0, 0 ) == 0 )
		{
			// No puzzle yet: the first click on the board makes one.
			long now = mc.theWorld.getTotalWorldTime();
			if( Math.abs( now - lastGenerateClick ) >= 40 )
			{
				for( int x = 0; x < SUDOKU_SIZE && Math.abs( now - lastGenerateClick ) >= 40; x++ )
					for( int y = 0; y < SUDOKU_SIZE; y++ )
						if( inReach( ox + x, oy, oz + y ) )
						{
							click( ox + x, oy, oz + y );
							lastGenerateClick = now;
							break;
						}
			}
			fillWait = 10;
			return;
		}

		int outOfReach = 0;
		for( int x = 0; x < SUDOKU_SIZE; x++ )
		{
			for( int y = 0; y < SUDOKU_SIZE; y++ )
			{
				int solution = (Integer)call( board, "getSolutionValue", x, y );
				if( solution < 1 || solution > 9 || (Integer)call( board, "getPuzzleValue", x, y ) != 0 )
					continue;
				int player = (Integer)call( board, "getPlayerValue", x, y );
				if( player == solution )
					continue;
				if( !inReach( ox + x, oy, oz + y ) )
				{
					outOfReach++;
					continue;
				}
				for( int n = (solution - player + 10) % 10; n > 0; n-- ) // Each right-click adds one, wrapping 9 -> empty -> 1.
					fillQueue.add( new int[] { ox + x, oy, oz + y } );
			}
		}

		if( outOfReach != lastOutOfReach && outOfReach > 0 && fillQueue.isEmpty() )
			chat( "Sudoku auto-fill: " + outOfReach + " cells are out of reach. Move closer to them." );
		lastOutOfReach = outOfReach;

		if( fillQueue.isEmpty() )
		{
			if( ++fillIdle >= IDLE_STOP_TICKS )
				stopFill( "Sudoku auto-fill: nothing left to fill, stopping." );
		}
		else
			fillIdle = 0;
	}

	// One click, then wait until the server's answer shows on the board before the next. Clearing a stage resets
	// the board, so a click already on its way would land on the next stage's board, maybe on a mine.
	private void tickMines() throws Exception
	{
		Object game = call( fillTarget, "getGame" );
		Object board = call( game, "getBoard" );
		boolean generated = field( game, "cIsGenerated" ).getBoolean( game ) && (Boolean)call( board, "isGenerated" );
		int size = (Integer)call( board, "size" );
		Object originPos = call( game, "getBoardOrigin" );
		int ox = (Integer)call( originPos, "getX" ), oy = (Integer)call( originPos, "getY" ), oz = (Integer)call( originPos, "getZ" );
		long now = mc.theWorld.getTotalWorldTime();

		int[][] cells = null;
		int[][] marks = null;
		int hidden = 0, markSum = 0;
		if( generated )
		{
			cells = new int[size][size];
			marks = new int[size][size];
			for( int x = 0; x < size; x++ )
			{
				for( int y = 0; y < size; y++ )
				{
					if( (Boolean)call( board, "isHidden", x, y ) )
					{
						cells[x][y] = MinesweeperSolver.HIDDEN;
						marks[x][y] = ((Enum<?>)call( board, "getMark", x, y )).ordinal(); // NO_MARK, FLAG, QUESTION_MARK
						markSum += marks[x][y];
						hidden++;
						continue;
					}
					int id = ((Number)call( call( board, "getType", x, y ), "getId" )).intValue();
					if( id < 0 )
					{
						stopFill( "Minesweeper auto-solve: a mine went off, stopping." );
						return;
					}
					cells[x][y] = id;
				}
			}
		}

		String state = generated + "/" + size + "/" + hidden + "/" + markSum;
		if( msSentState != null )
		{
			if( state.equals( msSentState ) && Math.abs( now - msSentTick ) < 40 )
				return; // The server hasn't answered yet.
			msSentState = null;
		}
		if( mc.thePlayer.isSneaking() )
			return; // Sneaking turns a left-click into nothing and a right-click into "reveal all neighbours".

		if( !generated )
		{
			// New stage: the first click makes the board and is always safe. Click the reachable cell nearest the middle.
			int bx = -1, by = -1;
			double best = Double.MAX_VALUE;
			for( int x = 0; x < size; x++ )
				for( int y = 0; y < size; y++ )
				{
					double d = sq( x - (size - 1) / 2.0 ) + sq( y - (size - 1) / 2.0 );
					if( d < best && inLeftReach( ox + x, oy, oz + y ) )
					{
						best = d;
						bx = x;
						by = y;
					}
				}
			if( bx < 0 )
			{
				notice( "Walk onto the board to start the next stage." );
				return;
			}
			leftClick( ox + bx, oy, oz + by );
			msSentState = state;
			msSentTick = now;
			return;
		}

		Solved solved = cache.get( fillTarget );
		if( solved == null || !Arrays.deepEquals( solved.cells, cells ) )
		{
			solved = new Solved();
			solved.cells = cells;
			solved.result = MinesweeperSolver.solve( cells, (Integer)call( board, "getBombCount" ) );
			cache.put( fillTarget, solved );
		}

		// The nearest safe hidden cell in reach.
		int bx = -1, by = -1, outOfReach = 0;
		double best = Double.MAX_VALUE;
		for( int x = 0; x < size; x++ )
		{
			for( int y = 0; y < size; y++ )
			{
				if( cells[x][y] != MinesweeperSolver.HIDDEN || solved.result[x][y] != MinesweeperSolver.SAFE )
					continue;
				if( !inLeftReach( ox + x, oy, oz + y ) )
				{
					outOfReach++;
					continue;
				}
				double d = sq( ox + x + 0.5 - mc.thePlayer.posX ) + sq( oz + y + 0.5 - mc.thePlayer.posZ );
				if( d < best )
				{
					best = d;
					bx = x;
					by = y;
				}
			}
		}

		if( bx >= 0 )
		{
			fillIdle = 0;
			if( marks[bx][by] != 0 )
				click( ox + bx, oy, oz + by ); // A right-click moves the mark on: flag -> question mark -> none. Marked cells can't be revealed.
			else
				leftClick( ox + bx, oy, oz + by );
			msSentState = state;
			msSentTick = now;
			return;
		}

		if( hidden <= (Integer)call( board, "getBombCount" ) )
			return; // Only mines left: the stage is won and the next board is on its way.
		if( outOfReach > 0 )
		{
			notice( outOfReach + " safe cells are out of reach. Walk toward the green cells." );
			return;
		}
		notice( "No certain move left. The rest is a guess, so it's up to you." );
		if( ++fillIdle >= IDLE_STOP_TICKS )
			stopFill( "Minesweeper auto-solve: nothing certain left to click, stopping." );
	}

	// LootGames sends the whole sequence to the client with the show stage (that's how the client plays it back), and
	// the client waits for its own playback before it tells the server it's done. Once the server switches to
	// waiting for input, the sequence is clicked back two ticks apart.
	private void tickGol() throws Exception
	{
		Object game = call( fillTarget, "getGame" );
		Object stage = call( game, "getStage" );
		String name = stage == null ? "" : stageName( stage );
		Object originPos = call( game, "getBoardOrigin" );
		int ox = (Integer)call( originPos, "getX" ), oy = (Integer)call( originPos, "getY" ), oz = (Integer)call( originPos, "getZ" );

		if( name.equals( "StageShowSequence" ) )
		{
			if( stage != golShownStage )
			{
				List<int[]> cells = new ArrayList<int[]>();
				for( Object symbol : (List<?>)privateField( stage, "sequence" ) )
				{
					Object pos = call( symbol, "getPos" );
					cells.add( new int[] { (Integer)call( pos, "getX" ), (Integer)call( pos, "getY" ) } );
				}
				golSequence = cells;
				golShownStage = stage;
				golNext = 0;
			}
			fillIdle = 0;
			return;
		}

		if( fillWait > 0 )
		{
			fillWait--;
			return;
		}
		if( mc.thePlayer.isSneaking() )
			return; // Sneaking with an item in hand would use the item instead of clicking the board.

		if( name.equals( "StageWaitingStart" ) )
		{
			// The game starts with a click on the middle block.
			if( !inReach( ox + 1, oy, oz + 1 ) )
			{
				notice( "Game of Light auto-solve", "Walk up to the board to start the game." );
				return;
			}
			click( ox + 1, oy, oz + 1 );
			lastMsNotice = null;
			fillWait = 40; // Give the server time to start showing the sequence.
			return;
		}

		if( name.equals( "StageWaitingForSequence" ) )
		{
			if( golSequence == null || golShownStage == golClickedStage )
				return; // Missed this round's sequence (see toggleAutoSolve), or already clicked it; wait for the next.
			int[] cell = golSequence.get( golNext );
			if( !inReach( ox + cell[0], oy, oz + cell[1] ) )
			{
				notice( "Game of Light auto-solve", "Move closer to the board." );
				return;
			}
			click( ox + cell[0], oy, oz + cell[1] );
			lastMsNotice = null;
			if( ++golNext >= golSequence.size() )
				golClickedStage = golShownStage;
			fillWait = 2;
		}
	}

	private static String stageName( Object stage )
	{
		String n = stage.getClass().getName();
		return n.substring( n.lastIndexOf( '$' ) + 1 );
	}

	private void notice( String who, String message )
	{
		if( !message.equals( lastMsNotice ) )
			chat( who + ": " + message );
		lastMsNotice = message;
	}

	// Chat once per change, so a waiting message isn't repeated every tick.
	private void notice( String message )
	{
		if( !message.equals( lastMsNotice ) )
			chat( "Minesweeper auto-solve: " + message );
		lastMsNotice = message;
	}

	// The packet a left-click on the top of the block sends. The server measures this reach from 1.5 above the feet.
	private void leftClick( int x, int y, int z )
	{
		mc.getNetHandler().addToSendQueue( new C07PacketPlayerDigging( 0, x, y, z, 1 ) );
		lastMsNotice = null;
	}

	private boolean inLeftReach( int x, int y, int z )
	{
		double dx = mc.thePlayer.posX - (x + 0.5), dy = mc.thePlayer.boundingBox.minY - (y + 0.5) + 1.5, dz = mc.thePlayer.posZ - (z + 0.5);
		return dx * dx + dy * dy + dz * dz < REACH_SQ;
	}

	private static double sq( double v )
	{
		return v * v;
	}

	private boolean inReach( int x, int y, int z )
	{
		// Client-side posY is at eye height; the server measures from the feet.
		double dx = x + 0.5 - mc.thePlayer.posX, dy = y + 0.5 - mc.thePlayer.boundingBox.minY, dz = z + 0.5 - mc.thePlayer.posZ;
		return dx * dx + dy * dy + dz * dz < REACH_SQ;
	}

	// The same packet a right-click on the top of the block sends.
	private void click( int x, int y, int z )
	{
		mc.getNetHandler().addToSendQueue( new C08PacketPlayerBlockPlacement( x, y, z, 1, mc.thePlayer.inventory.getCurrentItem(), 0.5f, 1.0f, 0.5f ) );
	}

	private void stopFill( String message )
	{
		fillTarget = null;
		fillQueue.clear();
		chat( message );
	}

	private void chat( String message )
	{
		if( mc.thePlayer != null )
			mc.thePlayer.addChatMessage( new ChatComponentText( "\u00a7a[X-Ray]\u00a7r " + message ) );
	}

	// ---- Shared ----

	// Board corner relative to the camera, just above the board surface.
	private double[] origin( Object game, double px, double py, double pz ) throws Exception
	{
		Object origin = call( game, "getBoardOrigin" );
		return new double[] {
			(Integer)call( origin, "getX" ) - px,
			(Integer)call( origin, "getY" ) + 1 + 0.015 - py,
			(Integer)call( origin, "getZ" ) - pz };
	}

	// Cell (x, y) on the board is block (origin.x + x, origin.z + y) in the world.
	private static void addCellQuad( Tessellator tes, double[] o, int x, int y )
	{
		double x0 = o[0] + x + 0.06, x1 = o[0] + x + 0.94, z0 = o[2] + y + 0.06, z1 = o[2] + y + 0.94;
		tes.addVertex( x0, o[1], z0 );
		tes.addVertex( x0, o[1], z1 );
		tes.addVertex( x1, o[1], z1 );
		tes.addVertex( x1, o[1], z0 );
	}

	// Calls a public method by name; int arguments only. Lookups are cached per class, since the games
	// share method names (getBoard, getGame) on different classes.
	private Object call( Object target, String name, Object... args ) throws Exception
	{
		String key = target.getClass().getName() + "#" + name + "/" + args.length;
		Method m = methods.get( key );
		if( m == null )
		{
			for( Method candidate : target.getClass().getMethods() )
			{
				Class<?>[] params = candidate.getParameterTypes();
				if( candidate.getName().equals( name ) && params.length == args.length && (args.length == 0 || params[0] == int.class) )
				{
					m = candidate;
					break;
				}
			}
			if( m == null )
				throw new NoSuchMethodException( key );
			methods.put( key, m );
		}
		return m.invoke( target, args );
	}

	// A private field's value, or null if this LootGames version doesn't have it.
	private Object privateField( Object target, String name ) throws Exception
	{
		String key = target.getClass().getName() + "#" + name;
		if( !fields.containsKey( key ) )
		{
			Field f = null;
			try
			{
				f = target.getClass().getDeclaredField( name );
				f.setAccessible( true );
			}
			catch( NoSuchFieldException ignored ) {}
			fields.put( key, f );
		}
		Field f = fields.get( key );
		return f == null ? null : f.get( target );
	}

	private Field field( Object target, String name ) throws Exception
	{
		String key = target.getClass().getName() + "#" + name;
		Field f = fields.get( key );
		if( f == null )
		{
			f = target.getClass().getField( name );
			fields.put( key, f );
		}
		return f;
	}
}
