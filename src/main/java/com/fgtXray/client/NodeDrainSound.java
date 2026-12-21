package com.fgtXray.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.MovingSound;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;

import com.fgtXray.FgtXRay;

/**
 * Thaumcraft is silent while a wand draws vis from an aura node. This plays its infusion hum for as long as vis flows.
 * The client already tracks the draining itself (for the beam), so it works on any server. Only you hear it.
 */
public class NodeDrainSound
{
	private static final String WAND = "thaumcraft.common.items.wands.ItemWandCasting";
	private static final int GRACE_TICKS = 8; // The server resends the wand as it fills, which briefly interrupts using it.

	private final Minecraft mc = Minecraft.getMinecraft();
	private final boolean thaumcraftLoaded = Loader.isModLoaded( "Thaumcraft" );
	private boolean broken = false;
	private Method getObjectInUse = null;
	private Hum hum = null;
	private int sinceDrain = GRACE_TICKS;

	@SubscribeEvent
	public void onClientTick( TickEvent.ClientTickEvent event )
	{
		if( event.phase != TickEvent.Phase.END || !thaumcraftLoaded || broken )
			return;

		TileEntity node = null;
		if( mc.theWorld != null && mc.thePlayer != null && FgtXRay.nodeDrainSound && FgtXRay.nodeDrainVolume > 0 )
		{
			try
			{
				node = drainedNode();
			}
			catch( Exception e )
			{
				broken = true; // The names we look up don't match this Thaumcraft. Don't spam the log every tick.
				System.out.println( "[Fgt XRay] Node drain sound turned off, Thaumcraft's classes did not match: " + e );
			}
		}

		if( node == null )
		{
			if( sinceDrain < GRACE_TICKS )
				sinceDrain++;
			if( hum != null && (sinceDrain >= GRACE_TICKS || mc.theWorld == null) )
			{
				hum.fadeOut = true;
				hum = null;
			}
			return;
		}

		sinceDrain = 0;
		// Start again if the game dropped the sound (sounds reloaded, too many playing). New sounds get a second to register.
		if( hum == null || hum.isDonePlaying() || (++hum.age > 20 && !mc.getSoundHandler().isSoundPlaying( hum )) )
		{
			hum = new Hum();
			hum.moveTo( node );
			mc.getSoundHandler().playSound( hum );
		}
		else
			hum.moveTo( node );
	}

	// The node our wand is pulling vis out of right now, or null. A full wand or an empty node drains nothing.
	private TileEntity drainedNode() throws Exception
	{
		ItemStack stack = mc.thePlayer.getItemInUse();
		if( stack == null || stack.getItem() == null )
			return null;
		Class<?> wand = stack.getItem().getClass();
		while( wand != null && !wand.getName().equals( WAND ) )
			wand = wand.getSuperclass();
		if( wand == null )
			return null;

		if( getObjectInUse == null )
			getObjectInUse = wand.getMethod( "getObjectInUse", ItemStack.class, World.class );
		Object target = getObjectInUse.invoke( stack.getItem(), stack, mc.theWorld );
		if( !(target instanceof TileEntity) )
			return null;

		Field drainEntity;
		try
		{
			drainEntity = target.getClass().getField( "drainEntity" );
		}
		catch( NoSuchFieldException e )
		{
			return null; // Using the wand on something that isn't a node.
		}
		return drainEntity.get( target ) == mc.thePlayer ? (TileEntity)target : null;
	}

	// Fades in, slowly rises in pitch while vis flows, and fades out.
	private static final class Hum extends MovingSound
	{
		boolean fadeOut = false;
		int age = 0;
		private float level = 0.05f; // Not 0: Minecraft refuses to start a silent sound.

		Hum()
		{
			super( new ResourceLocation( "thaumcraft", "infuser" ) );
			this.repeat = true;
			this.field_147663_c = 1.1f; // Pitch.
			this.volume = level * FgtXRay.nodeDrainVolume;
		}

		void moveTo( TileEntity te )
		{
			this.xPosF = te.xCoord + 0.5f;
			this.yPosF = te.yCoord + 0.5f;
			this.zPosF = te.zCoord + 0.5f;
		}

		@Override
		public void update()
		{
			level = fadeOut ? level - 0.1f : Math.min( 1f, level + 0.1f );
			if( level <= 0f )
			{
				level = 0f;
				this.donePlaying = true;
			}
			else if( !fadeOut )
				this.field_147663_c = Math.min( 1.5f, this.field_147663_c + 0.002f );
			this.volume = level * FgtXRay.nodeDrainVolume;
		}
	}
}
