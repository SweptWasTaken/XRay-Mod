package com.fgtXray.client.lootgames;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.tileentity.TileEntity;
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
 * LootGames is not a build dependency: its classes are reached by reflection, so this does nothing when the
 * mod is missing, and switches itself off with one log line if a LootGames update renames what it uses.
 */
public class LootGamesOverlay
{
	private static final String MS_MASTER_TILE = "ru.timeconqueror.lootgames.common.block.tile.MSMasterTile";
	private static final String SUDOKU_TILE = "ru.timeconqueror.lootgames.common.block.tile.SudokuTile";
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
	private long lastBoardSearch = Long.MIN_VALUE;
	private final Map<TileEntity, Solved> cache = new WeakHashMap<TileEntity, Solved>();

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
