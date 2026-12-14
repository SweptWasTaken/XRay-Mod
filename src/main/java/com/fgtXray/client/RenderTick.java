package com.fgtXray.client;

/* Props goto CJB for the render functions and maths.
 * http://twitter.com/CJBMods
 * I pretty much copied this from his decompiled MoreInfo mod and bitbucket repo.
 */

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.util.AxisAlignedBB;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import com.fgtXray.reference.BlockInfo;
import com.fgtXray.reference.OreInfo;
import com.fgtXray.FgtXRay;

import org.lwjgl.opengl.GL11;

public class RenderTick
{
	private static final int BOXES_PER_DRAW = 4096; // Flush the Tessellator now and then so its buffer stays a sane size.

	private final Minecraft mc = Minecraft.getMinecraft();

	// Replaced as a whole by the ClientTick scan thread; never modified after it is published.
	public static volatile List<BlockInfo> ores = new ArrayList<BlockInfo>();

	@SubscribeEvent
	public void onRenderEvent( RenderWorldLastEvent event ) // Called when drawing the world.
	{
		if ( mc.theWorld != null && mc.thePlayer != null && FgtXRay.drawOres )
		{
			float f = event.partialTicks; // How far we are between the last tick and the next one.
			double dx = mc.thePlayer.prevPosX + ( mc.thePlayer.posX - mc.thePlayer.prevPosX ) * f;
			double dy = mc.thePlayer.prevPosY + ( mc.thePlayer.posY - mc.thePlayer.prevPosY ) * f;
			double dz = mc.thePlayer.prevPosZ + ( mc.thePlayer.posZ - mc.thePlayer.prevPosZ ) * f;
			draw( dx, dy, dz, f ); // this is a world pos of the player
		}
	}

	private void draw( double px, double py, double pz, float partialTicks )
	{
		List<OreInfo> entityTargets = new ArrayList<OreInfo>();
		for( OreInfo ore : OresSearch.searchList )
		{
			if( ore.draw && ore.isEntity() )
				entityTargets.add( ore );
		}

		List<BlockInfo> blocks = ores; // Read the volatile once; the scan thread swaps in a new list rather than editing this one.
		if( blocks.isEmpty() && entityTargets.isEmpty() )
			return;

		GL11.glDisable( GL11.GL_TEXTURE_2D );
		GL11.glDisable( GL11.GL_DEPTH_TEST );
		GL11.glDisable( GL11.GL_CULL_FACE );
		GL11.glDepthMask(false);
		GL11.glEnable( GL11.GL_BLEND );
		GL11.glBlendFunc( GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA );
		GL11.glLineWidth( 1f );
		Tessellator tes = Tessellator.instance;

		// All block outlines go out in one batch instead of one draw call per block.
		tes.startDrawing( GL11.GL_LINES );
		tes.setBrightness( 200 );
		int inBatch = 0;
		for ( BlockInfo b : blocks )
		{
			double x = b.x - px, y = b.y - py, z = b.z - pz;
			tes.setColorRGBA_I( b.color, 255 );
			addBox( tes, x, y, z, x + 1, y + 1, z + 1 );

			if( ++inBatch >= BOXES_PER_DRAW )
			{
				tes.draw();
				tes.startDrawing( GL11.GL_LINES );
				tes.setBrightness( 200 );
				inBatch = 0;
			}
		}

		if( !entityTargets.isEmpty() )
		{
			double range = FgtXRay.distNumbers[ FgtXRay.distIndex ];
			for( Object obj : mc.theWorld.loadedEntityList )
			{
				Entity e = (Entity)obj;
				if( e == mc.thePlayer || Math.abs( e.posX - px ) > range || Math.abs( e.posZ - pz ) > range )
					continue;

				OreInfo match = matchEntity( e, entityTargets );
				if( match == null )
					continue;

				// Move the hitbox from the entity's current position to where it is drawn this frame.
				AxisAlignedBB bb = e.boundingBox;
				double ox = e.lastTickPosX + ( e.posX - e.lastTickPosX ) * partialTicks - e.posX - px;
				double oy = e.lastTickPosY + ( e.posY - e.lastTickPosY ) * partialTicks - e.posY - py;
				double oz = e.lastTickPosZ + ( e.posZ - e.lastTickPosZ ) * partialTicks - e.posZ - pz;
				tes.setColorRGBA_I( match.color, 255 );
				addBox( tes, bb.minX + ox, bb.minY + oy, bb.minZ + oz, bb.maxX + ox, bb.maxY + oy, bb.maxZ + oz );

				if( ++inBatch >= BOXES_PER_DRAW )
				{
					tes.draw();
					tes.startDrawing( GL11.GL_LINES );
					tes.setBrightness( 200 );
					inBatch = 0;
				}
			}
		}
		tes.draw();

		GL11.glDepthMask(true);
		GL11.glDisable( GL11.GL_BLEND );
		GL11.glEnable( GL11.GL_TEXTURE_2D );
		GL11.glEnable( GL11.GL_DEPTH_TEST );
		GL11.glEnable( GL11.GL_CULL_FACE );
	}

	// "Minecart" matches every kind of minecart; anything else must match the entity's registered name (see Print OreDict).
	private static OreInfo matchEntity( Entity e, List<OreInfo> targets )
	{
		String name = EntityList.getEntityString( e );
		for( OreInfo target : targets )
		{
			if( target.entityName.equalsIgnoreCase( "Minecart" ) ? e instanceof EntityMinecart : target.entityName.equalsIgnoreCase( name ) )
				return target;
		}
		return null;
	}

	// The 12 edges of a box, as line segments.
	private static void addBox( Tessellator tes, double x0, double y0, double z0, double x1, double y1, double z1 )
	{
		// Top
		tes.addVertex( x0, y1, z0 ); tes.addVertex( x1, y1, z0 );
		tes.addVertex( x1, y1, z0 ); tes.addVertex( x1, y1, z1 );
		tes.addVertex( x1, y1, z1 ); tes.addVertex( x0, y1, z1 );
		tes.addVertex( x0, y1, z1 ); tes.addVertex( x0, y1, z0 );

		// Bottom
		tes.addVertex( x1, y0, z0 ); tes.addVertex( x1, y0, z1 );
		tes.addVertex( x1, y0, z1 ); tes.addVertex( x0, y0, z1 );
		tes.addVertex( x0, y0, z1 ); tes.addVertex( x0, y0, z0 );
		tes.addVertex( x0, y0, z0 ); tes.addVertex( x1, y0, z0 );

		// Corners
		tes.addVertex( x1, y0, z1 ); tes.addVertex( x1, y1, z1 );
		tes.addVertex( x1, y0, z0 ); tes.addVertex( x1, y1, z0 );
		tes.addVertex( x0, y0, z1 ); tes.addVertex( x0, y1, z1 );
		tes.addVertex( x0, y0, z0 ); tes.addVertex( x0, y1, z0 );
	}
}
