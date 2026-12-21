package com.fgtXray.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import com.fgtXray.reference.BlockInfo;
import com.fgtXray.FgtXRay;
import com.fgtXray.reference.OreInfo;

public class ClientTick implements Runnable
{
	private final Minecraft mc = Minecraft.getMinecraft();
	private final int delayMs = 200;
	private Thread thread = null;

	@SubscribeEvent
	public void tickEnd( TickEvent.ClientTickEvent event )
	{
		if ( (event.phase == TickEvent.Phase.END) && (mc.thePlayer != null) )
		{
			FgtXRay.localPlyX = MathHelper.floor_double( mc.thePlayer.posX );
			FgtXRay.localPlyY = MathHelper.floor_double( mc.thePlayer.posY );
			FgtXRay.localPlyZ = MathHelper.floor_double( mc.thePlayer.posZ );

			if( FgtXRay.drawOres && ((this.thread == null) || !this.thread.isAlive()) &&
			( (mc.theWorld != null) && (mc.thePlayer != null) ) ) // If we're in a world and want to start drawing create the thread.
			{
				this.thread = new Thread( this, "Fgt X-Ray scanner" );
				this.thread.setDaemon( true );
				this.thread.setPriority( Thread.NORM_PRIORITY - 1 ); // Background work: don't compete with the game's own threads.
				this.thread.start();
			}
		}
	}

	// What to look for in one kind of block.
	private static final class Match
	{
		OreInfo[] byMeta;               // Sub-ids 0-15.
		Map<Integer, OreInfo> bigMeta;  // Bigger sub-ids (EndlessIDs allows up to 65535).
		boolean gtOre;                  // A GregTech ore block: matched by material, see gtKey.
	}

	private static final String GT_ORE_CLASS = "gregtech.common.blocks.GTBlockOre";
	private static List<Block> gtOreBlocks = null; // Every GregTech ore block, found once.

	// GregTech ore sub-id = material (0-999) + 1000 * stone type + 8000 if generated with the world + 16000 for small ores.
	// The same ore sits in many stones and in several blocks, so an entry for one matches its material everywhere,
	// keeping normal and small ores apart.
	private static int gtKey( int meta )
	{
		return meta % 1000 + (meta >= 16000 ? 16000 : 0);
	}

	public static boolean isGtOre( Block block )
	{
		for( Class<?> c = block.getClass(); c != null; c = c.getSuperclass() )
		{
			if( c.getName().equals( GT_ORE_CLASS ) )
				return true;
		}
		return false;
	}

	private static List<Block> gtOreBlocks()
	{
		if( gtOreBlocks == null )
		{
			List<Block> list = new ArrayList<Block>();
			for( Object obj : Block.blockRegistry )
			{
				if( obj instanceof Block && isGtOre( (Block)obj ) )
					list.add( (Block)obj );
			}
			gtOreBlocks = list;
		}
		return gtOreBlocks;
	}

	private static Match match( Map<Block, Match> lookup, Block block )
	{
		Match m = lookup.get( block );
		if( m == null )
		{
			m = new Match();
			lookup.put( block, m );
		}
		return m;
	}

	// Built from the enabled block entries in the searchList. Looking blocks up by identity avoids a registry
	// lookup and a scan of the whole searchList for every block.
	private static Map<Block, Match> buildLookup( Map<Integer, OreInfo> gtOres )
	{
		Map<Block, Match> lookup = new IdentityHashMap<Block, Match>();
		for( OreInfo ore : new ArrayList<OreInfo>( OresSearch.searchList ) )
		{
			if( ore.draw && ore.isFluid() ) // A fluid matches its blocks at every level (meta), source and flowing alike.
			{
				for( Block block : OresSearch.fluidBlocks( ore.fluidName ) )
				{
					Match m = match( lookup, block );
					if( m.byMeta == null )
						m.byMeta = new OreInfo[16];
					for( int i = 0; i < 16; i++ )
					{
						if( m.byMeta[i] == null )
							m.byMeta[i] = ore;
					}
				}
				continue;
			}
			if( !ore.draw || ore.isSpecial() || ore.meta < -1 )
				continue;

			Block block = Block.getBlockById( ore.id );
			if( block == null || block == Blocks.air )
				continue;

			int wantMeta = ore.meta == 32767 ? -1 : ore.meta; // The ore dictionary's "any sub-id".
			if( wantMeta >= 0 && isGtOre( block ) )
			{
				if( !gtOres.containsKey( gtKey( wantMeta ) ) )
					gtOres.put( gtKey( wantMeta ), ore );
				for( Block gt : gtOreBlocks() )
					match( lookup, gt ).gtOre = true;
				continue;
			}

			Match m = match( lookup, block );
			if( wantMeta > 15 )
			{
				if( m.bigMeta == null )
					m.bigMeta = new HashMap<Integer, OreInfo>();
				if( !m.bigMeta.containsKey( wantMeta ) )
					m.bigMeta.put( wantMeta, ore );
				continue;
			}
			if( m.byMeta == null )
				m.byMeta = new OreInfo[16];
			for( int i = 0; i < 16; i++ ) // Meta -1 matches every sub-id. First match wins, like the old list scan.
			{
				if( (wantMeta == i || wantMeta == -1) && m.byMeta[i] == null )
					m.byMeta[i] = ore;
			}
		}
		return lookup;
	}

	private List<BlockInfo> scan( World world, Map<Block, Match> lookup, Map<Integer, OreInfo> gtOres )
	{
		List<BlockInfo> found = new ArrayList<BlockInfo>();
		if( lookup.isEmpty() )
			return found;

		int radius = FgtXRay.distNumbers[ FgtXRay.distIndex ]; // Get the radius around the player to search.
		int px = FgtXRay.localPlyX;
		int py = FgtXRay.localPlyY;
		int pz = FgtXRay.localPlyZ;

		int minX = px - radius, maxX = px + radius; // max is exclusive
		int minZ = pz - radius, maxZ = pz + radius;
		int minY = Math.max( 0, py - 96 ), maxY = Math.min( 256, py + 32 );

		for( int cx = minX >> 4; cx <= (maxX - 1) >> 4; cx++ )
		{
			for( int cz = minZ >> 4; cz <= (maxZ - 1) >> 4; cz++ )
			{
				Chunk chunk = world.getChunkFromChunkCoords( cx, cz );
				ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();

				int x0 = Math.max( minX, cx << 4 ) - (cx << 4), x1 = Math.min( maxX, (cx << 4) + 16 ) - (cx << 4);
				int z0 = Math.max( minZ, cz << 4 ) - (cz << 4), z1 = Math.min( maxZ, (cz << 4) + 16 ) - (cz << 4);

				for( ExtendedBlockStorage section : sections )
				{
					if( section == null || section.isEmpty() ) // All air (or not loaded): nothing to find.
						continue;

					int baseY = section.getYLocation();
					int y0 = Math.max( minY, baseY ) - baseY, y1 = Math.min( maxY, baseY + 16 ) - baseY;
					if( y0 >= y1 )
						continue;

					for( int ly = y0; ly < y1; ly++ )
					{
						for( int lx = x0; lx < x1; lx++ )
						{
							for( int lz = z0; lz < z1; lz++ )
							{
								Block block = section.getBlockByExtId( lx, ly, lz );
								Match m = lookup.get( block );
								if( m == null )
									continue;

								int meta = section.getExtBlockMetadata( lx, ly, lz ); // With EndlessIDs this can be above 15.
								OreInfo ore = null;
								if( m.gtOre )
									ore = gtOres.get( gtKey( meta ) );
								if( ore == null && m.bigMeta != null )
									ore = m.bigMeta.get( meta );
								if( ore == null && m.byMeta != null )
								{
									if( meta >= 0 && meta <= 15 )
										ore = m.byMeta[meta];
									// Blocks with a tile entity (chests, machines) often use the sub-id for which way they face,
									// so an entry for sub-id 0 also finds them facing any other way.
									if( ore == null && block.hasTileEntity( meta ) )
										ore = m.byMeta[0];
								}
								if( ore != null )
								{
									BlockInfo info = new BlockInfo( (cx << 4) + lx, baseY + ly, (cz << 4) + lz, ore.color );
									info.altar = EldritchAltars.isAltar( block, meta );
									info.node = AuraNodes.mayBeNode( block, meta );
									found.add( info );
								}
							}
						}
					}
				}
			}
		}
		return found;
	}

	@Override
	public void run() // Our thread code for finding ores near the player.
	{
		Thread self = Thread.currentThread();
		try
		{
			while( !self.isInterrupted() )
			{
				World world = mc.theWorld;
				if ( !FgtXRay.drawOres || OresSearch.searchList.isEmpty() || world == null || mc.thePlayer == null )
				{
					break; // Stop if we turn off xray or leave the world. ClientTick starts a new thread when needed.
				}

				long start = System.currentTimeMillis();
				Map<Integer, OreInfo> gtOres = new HashMap<Integer, OreInfo>();
				RenderTick.ores = scan( world, buildLookup( gtOres ), gtOres ); // Swap in the new list in one go; RenderTick never sees a half-filled list.

				long wait = delayMs - (System.currentTimeMillis() - start);
				if( wait > 0 )
				{
					Thread.sleep( wait ); // Sleep instead of spinning a CPU core while waiting for the next scan.
				}
			}
		}
		catch ( InterruptedException exc )
		{
			// Asked to stop.
		}
		catch ( Exception exc )
		{
			System.out.println( "[Fgt XRay] Scan thread stopped: " + exc ); // A new thread is started on the next tick.
		}
	}
}
