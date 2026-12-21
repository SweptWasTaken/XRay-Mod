package com.fgtXray.client;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.StatCollector;

/**
 * Reads what kind of aura node a Thaumcraft tile is. Thaumcraft sends a node's type, modifier and aspects to every
 * client, so unlike the Eldritch Altars this also works on multiplayer servers. Uses reflection: Thaumcraft is optional.
 */
public class AuraNodes
{
	private static final Method[] NOT_A_NODE = new Method[0];
	private static final Map<Class<?>, Method[]> methods = new HashMap<Class<?>, Method[]>(); // Render thread only.

	/** Could this block hold a node? Covers free nodes, energized nodes, silverwood knots, obsidian totems and jars. */
	public static boolean mayBeNode( Block block, int meta )
	{
		if( !block.hasTileEntity( meta ) )
			return false;
		// Check parent classes too: addons such as Gadomancy replace Thaumcraft's node block with their own subclass.
		for( Class<?> c = block.getClass(); c != null; c = c.getSuperclass() )
		{
			if( c.getName().startsWith( "thaumcraft.common.blocks." ) )
				return true;
		}
		return false;
	}

	/** For example "Bright Sinister, 412 vis", or null if the tile isn't a node. */
	public static String label( TileEntity te )
	{
		Enum<?> type = type( te );
		if( type == null )
			return null;
		try
		{
			Method[] m = methods( te.getClass() );
			String text = StatCollector.translateToLocal( "nodetype." + type.name() + ".name" );
			Object modifier = m[1].invoke( te );
			if( modifier != null )
				text = StatCollector.translateToLocal( "nodemod." + ((Enum<?>)modifier).name() + ".name" ) + " " + text;
			Object aspects = m[2].invoke( te );
			if( aspects != null )
				text += ", " + aspects.getClass().getMethod( "visSize" ).invoke( aspects ) + " vis";
			return text;
		}
		catch( Exception e )
		{
			return null;
		}
	}

	public static int color( TileEntity te )
	{
		Enum<?> type = type( te );
		String name = type == null ? "" : type.name();
		if( name.equals( "UNSTABLE" ) ) return 0xFFAA00;
		if( name.equals( "DARK" ) )     return 0x9977FF; // Shown as "Sinister".
		if( name.equals( "TAINTED" ) )  return 0xFF55FF;
		if( name.equals( "HUNGRY" ) )   return 0xFF5555;
		if( name.equals( "PURE" ) )     return 0x55FFFF;
		return 0xFFFFFF;
	}

	private static Enum<?> type( TileEntity te )
	{
		if( te == null )
			return null;
		Method[] m = methods( te.getClass() );
		if( m == NOT_A_NODE )
			return null;
		try
		{
			return (Enum<?>)m[0].invoke( te );
		}
		catch( Exception e )
		{
			return null;
		}
	}

	private static Method[] methods( Class<?> c )
	{
		Method[] m = methods.get( c );
		if( m == null )
		{
			try
			{
				m = new Method[] { c.getMethod( "getNodeType" ), c.getMethod( "getNodeModifier" ), c.getMethod( "getAspects" ) };
			}
			catch( NoSuchMethodException e )
			{
				m = NOT_A_NODE;
			}
			methods.put( c, m );
		}
		return m;
	}
}
