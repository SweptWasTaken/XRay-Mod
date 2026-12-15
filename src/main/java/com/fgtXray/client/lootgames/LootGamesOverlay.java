package com.fgtXray.client.lootgames;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import org.lwjgl.opengl.GL11;

import com.fgtXray.FgtXRay;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.client.event.RenderWorldLastEvent;

/**
 * Colours LootGames minesweeper boards: green for cells that are certainly safe, red for certain mines.
 *
 * LootGames is not a build dependency: its classes are reached by reflection, so this does nothing when the
 * mod is missing, and switches itself off with one log line if a LootGames update changes the names it uses.
 * It only reads the board copy LootGames already keeps on the client (revealed numbers and the mine count);
 * the server never sends hidden cells, so the colours come from logic, not from hidden data.
 */
public class LootGamesOverlay
{
	private static final String MS_MASTER_TILE = "ru.timeconqueror.lootgames.common.block.tile.MSMasterTile";
	private static final double MAX_DISTANCE_SQ = 64 * 64;
	private static final int SAFE_COLOR = 0x33FF55, MINE_COLOR = 0xFF2020;

	private final Minecraft mc = Minecraft.getMinecraft();
	private final boolean lootGamesLoaded = Loader.isModLoaded( "lootgames" );
	private boolean broken = false;

	// Reflection handles, looked up the first time a board is seen.
	private Method getGame, getBoard, getBoardOrigin, boardIsGenerated, boardSize, bombCount, isHidden, getType, typeId;
	private Method vecX, vecY, vecZ;
	private Field cIsGenerated;

	private final List<TileEntity> boards = new ArrayList<TileEntity>();
	private long lastBoardSearch = Long.MIN_VALUE;
	private final Map<TileEntity, Solved> cache = new WeakHashMap<TileEntity, Solved>();

	private static final class Solved
	{
		int[][] cells;
		byte[][] result;
	}

	@SubscribeEvent
	public void onRenderWorldLast( RenderWorldLastEvent event )
	{
		if( !lootGamesLoaded || broken || !FgtXRay.lootGamesHelper || mc.theWorld == null || mc.thePlayer == null )
			return;

		findBoards();
		if( boards.isEmpty() )
			return;

		try
		{
			float f = event.partialTicks;
			double px = mc.thePlayer.prevPosX + (mc.thePlayer.posX - mc.thePlayer.prevPosX) * f;
			double py = mc.thePlayer.prevPosY + (mc.thePlayer.posY - mc.thePlayer.prevPosY) * f;
			double pz = mc.thePlayer.prevPosZ + (mc.thePlayer.posZ - mc.thePlayer.prevPosZ) * f;

			GL11.glPushAttrib( GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT );
			GL11.glDisable( GL11.GL_TEXTURE_2D );
			GL11.glDisable( GL11.GL_LIGHTING );
			GL11.glDisable( GL11.GL_CULL_FACE );
			GL11.glEnable( GL11.GL_BLEND );
			GL11.glBlendFunc( GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA );
			GL11.glDepthMask( false );

			Tessellator tes = Tessellator.instance;
			tes.startDrawingQuads();
			for( TileEntity te : boards )
			{
				if( te.getDistanceFrom( px, py, pz ) > MAX_DISTANCE_SQ )
					continue;
				try
				{
					addBoard( tes, te, px, py, pz );
				}
				catch( InvocationTargetException e )
				{
					// LootGames threw while we read its board: it is mid-change (between stages, or a packet not in yet).
					// Skip this board for this frame and try again on the next one.
				}
			}
			tes.draw();

			GL11.glPopAttrib();
		}
		catch( Exception e )
		{
			broken = true; // The names we look up no longer match LootGames. Don't spam the log every frame.
			System.out.println( "[Fgt XRay] LootGames helper turned off, LootGames' classes did not match: " + e );
			try { Tessellator.instance.draw(); } catch( Exception ignored ) {} // Leave the tessellator idle if we stopped mid-batch.
			GL11.glPopAttrib();
		}
	}

	// Re-list minesweeper boards once a second instead of walking every tile entity each frame.
	private void findBoards()
	{
		long now = mc.theWorld.getTotalWorldTime();
		if( Math.abs( now - lastBoardSearch ) < 20 )
			return;
		lastBoardSearch = now;
		boards.clear();
		for( Object obj : mc.theWorld.loadedTileEntityList )
		{
			if( obj.getClass().getName().equals( MS_MASTER_TILE ) && !((TileEntity)obj).isInvalid() )
				boards.add( (TileEntity)obj );
		}
	}

	private void addBoard( Tessellator tes, TileEntity te, double px, double py, double pz ) throws Exception
	{
		Object game = call( te, "getGame" );
		if( cIsGenerated == null )
			cIsGenerated = game.getClass().getField( "cIsGenerated" );
		// The client's own "is there a board yet" flag. Between stages the client keeps the old, smaller board
		// while the size already says the next stage's, so the board itself can't be trusted until this is set again.
		if( !cIsGenerated.getBoolean( game ) )
			return; // Nothing revealed yet; the first click is always safe.

		Object board = invoke( getBoard, "getBoard", game );
		if( !(Boolean)invoke( boardIsGenerated, "isGenerated", board ) )
			return;

		int size = (Integer)invoke( boardSize, "size", board );
		int mines = (Integer)invoke( bombCount, "getBombCount", board );
		int[][] cells = new int[size][size];
		for( int x = 0; x < size; x++ )
		{
			for( int y = 0; y < size; y++ )
			{
				if( (Boolean)invoke( isHidden, "isHidden", board, x, y ) )
				{
					cells[x][y] = MinesweeperSolver.HIDDEN;
					continue;
				}
				int id = ((Number)invoke( typeId, "getId", invoke( getType, "getType", board, x, y ) )).intValue();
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

		Object origin = invoke( getBoardOrigin, "getBoardOrigin", game );
		double ox = (Integer)invoke( vecX, "getX", origin ) - px;
		double oy = (Integer)invoke( vecY, "getY", origin ) + 1 + 0.015 - py; // Just above the board surface.
		double oz = (Integer)invoke( vecZ, "getZ", origin ) - pz;

		for( int x = 0; x < size; x++ )
		{
			for( int y = 0; y < size; y++ )
			{
				byte r = solved.result[x][y];
				if( r == MinesweeperSolver.UNKNOWN )
					continue;
				tes.setColorRGBA_I( r == MinesweeperSolver.SAFE ? SAFE_COLOR : MINE_COLOR, r == MinesweeperSolver.SAFE ? 90 : 120 );
				double x0 = ox + x + 0.06, x1 = ox + x + 0.94, z0 = oz + y + 0.06, z1 = oz + y + 0.94;
				tes.addVertex( x0, oy, z0 );
				tes.addVertex( x0, oy, z1 );
				tes.addVertex( x1, oy, z1 );
				tes.addVertex( x1, oy, z0 );
			}
		}
	}

	private Object call( Object target, String name ) throws Exception
	{
		if( getGame == null )
			getGame = target.getClass().getMethod( name );
		return getGame.invoke( target );
	}

	// Looks the method up by name on first use (public methods only), then reuses it.
	private Object invoke( Method cached, String name, Object target, Object... args ) throws Exception
	{
		Method m = cached;
		if( m == null )
		{
			for( Method candidate : target.getClass().getMethods() )
			{
				if( candidate.getName().equals( name ) && candidate.getParameterTypes().length == args.length &&
					(args.length == 0 || candidate.getParameterTypes()[0] == int.class) )
				{
					m = candidate;
					break;
				}
			}
			if( m == null )
				throw new NoSuchMethodException( target.getClass().getName() + "." + name );
			remember( name, m );
		}
		return m.invoke( target, args );
	}

	private void remember( String name, Method m )
	{
		if( name.equals( "getBoard" ) ) getBoard = m;
		else if( name.equals( "isGenerated" ) ) boardIsGenerated = m;
		else if( name.equals( "size" ) ) boardSize = m;
		else if( name.equals( "getBombCount" ) ) bombCount = m;
		else if( name.equals( "isHidden" ) ) isHidden = m;
		else if( name.equals( "getType" ) ) getType = m;
		else if( name.equals( "getId" ) ) typeId = m;
		else if( name.equals( "getBoardOrigin" ) ) getBoardOrigin = m;
		else if( name.equals( "getX" ) ) vecX = m;
		else if( name.equals( "getY" ) ) vecY = m;
		else if( name.equals( "getZ" ) ) vecZ = m;
	}
}
