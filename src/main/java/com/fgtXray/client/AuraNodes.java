package com.fgtXray.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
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
	private static Field aspectMap;
	private static Method aspectName, aspectColor;

	/** One aspect in a node, ready to draw: for example "18 Ignis" in Ignis' own color. */
	public static class AspectText
	{
		public final String text;
		public final int color;
		private final int amount;

		private AspectText( String name, int amount, int color )
		{
			this.text = amount + " " + name;
			this.amount = amount;
			this.color = color;
		}
	}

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

	/** The node's aspects, largest first. Empty if the tile isn't a node or has none. */
	public static List<AspectText> aspects( TileEntity te )
	{
		List<AspectText> found = new ArrayList<AspectText>();
		if( type( te ) == null )
			return found;
		try
		{
			Object list = methods( te.getClass() )[2].invoke( te );
			if( list == null )
				return found;
			if( aspectMap == null )
				aspectMap = list.getClass().getField( "aspects" );
			for( Map.Entry<?, ?> entry : ((Map<?, ?>)aspectMap.get( list )).entrySet() )
			{
				Object aspect = entry.getKey();
				if( aspect == null || entry.getValue() == null )
					continue;
				if( aspectColor == null )
				{
					aspectName = aspect.getClass().getMethod( "getName" );
					aspectColor = aspect.getClass().getMethod( "getColor" );
				}
				found.add( new AspectText( (String)aspectName.invoke( aspect ), (Integer)entry.getValue(),
					readable( (Integer)aspectColor.invoke( aspect ) ) ) );
			}
		}
		catch( Exception e )
		{
			found.clear();
			return found;
		}
		Collections.sort( found, new Comparator<AspectText>()
		{
			@Override
			public int compare( AspectText a, AspectText b )
			{
				return a.amount == b.amount ? a.text.compareTo( b.text ) : ( a.amount > b.amount ? -1 : 1 );
			}
		} );
		return found;
	}

	// Perditio, Tenebrae and others are nearly black, so mix dark colors with white until they can be read.
	private static int readable( int color )
	{
		int r = color >> 16 & 255, g = color >> 8 & 255, b = color & 255;
		int brightness = ( r * 3 + g * 6 + b ) / 10;
		if( brightness < 130 )
		{
			float mix = ( 130 - brightness ) / (float)( 255 - brightness );
			r += (int)( ( 255 - r ) * mix );
			g += (int)( ( 255 - g ) * mix );
			b += (int)( ( 255 - b ) * mix );
		}
		return r << 16 | g << 8 | b;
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
