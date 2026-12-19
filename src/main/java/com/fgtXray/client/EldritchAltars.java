package com.fgtXray.client;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import com.fgtXray.reference.BlockInfo;

/**
 * Thaumcraft Eldritch Altars look the same whether or not they spawn anything. World gen marks some as spawners:
 * spawntype 0 brings cultists, spawntype 1 Eldritch Guardians (at night). Thaumcraft never sends those tags to the
 * client, so they are read from the singleplayer server, on its own thread, about once a second.
 */
public class EldritchAltars
{
	public static final int UNKNOWN = -1, NONE = 0, CULTISTS = 1, GUARDIANS = 2;

	private static final String ALTAR_BLOCK = "thaumcraft.common.blocks.BlockEldritch"; // Sub-id 0 is the altar.
	private static final String ALTAR_TILE = "thaumcraft.common.tiles.TileEldritchAltar";

	private static final Map<Long, Integer> status = new ConcurrentHashMap<Long, Integer>();
	private static volatile int dimension = 0;
	private static volatile boolean inWorld = false;

	private final Minecraft mc = Minecraft.getMinecraft();
	private int serverTicks = 0;

	public static boolean isAltar( Block block, int meta )
	{
		return meta == 0 && block.getClass().getName().equals( ALTAR_BLOCK );
	}

	private static long key( int x, int y, int z )
	{
		return ((long)x & 0x3FFFFFFL) << 38 | ((long)z & 0x3FFFFFFL) << 12 | (y & 0xFFFL);
	}

	public static int status( BlockInfo b )
	{
		Integer s = status.get( key( b.x, b.y, b.z ) );
		return s == null ? UNKNOWN : s;
	}

	@SubscribeEvent
	public void onClientTick( TickEvent.ClientTickEvent event )
	{
		if( event.phase != TickEvent.Phase.END )
			return;
		inWorld = mc.theWorld != null;
		int dim = inWorld ? mc.theWorld.provider.dimensionId : 0;
		if( !inWorld || dim != dimension )
			status.clear(); // Positions only mean something within one world and dimension.
		dimension = dim;
	}

	@SubscribeEvent
	public void onServerTick( TickEvent.ServerTickEvent event ) // Only fires here for the singleplayer (integrated) server.
	{
		if( event.phase != TickEvent.Phase.END || ++serverTicks % 20 != 0 || !inWorld )
			return;

		WorldServer world = DimensionManager.getWorld( dimension ); // Null instead of loading a dimension nobody is in.
		if( world == null )
			return;

		List<BlockInfo> blocks = RenderTick.ores;
		for( BlockInfo b : blocks )
		{
			if( !b.altar || !world.blockExists( b.x, b.y, b.z ) ) // Never load a chunk just to look.
				continue;
			TileEntity te = world.getTileEntity( b.x, b.y, b.z );
			if( te == null || !te.getClass().getName().equals( ALTAR_TILE ) )
				continue;

			NBTTagCompound tag = new NBTTagCompound();
			te.writeToNBT( tag );
			int s = !tag.getBoolean( "spawner" ) ? NONE : tag.getByte( "spawntype" ) == 1 ? GUARDIANS : tag.getByte( "spawntype" ) == 0 ? CULTISTS : NONE;
			status.put( key( b.x, b.y, b.z ), s );
		}
	}
}
