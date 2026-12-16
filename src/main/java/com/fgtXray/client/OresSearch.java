package com.fgtXray.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.fgtXray.config.ConfigHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

import com.fgtXray.FgtXRay;
import com.fgtXray.reference.OreInfo;

public class OresSearch
{
	public static List<OreInfo> searchList = new ArrayList(); // List of ores/blocks to search for.
	public static Minecraft mc = Minecraft.getMinecraft();
	
	private static boolean checkList( List<OreInfo> temp, OreInfo value, ItemStack stack ) // Used to check if a OreInfo already exists in the searchList
	{
		for( OreInfo oreCheck : temp )
		{
			if( (oreCheck.oreName == value.oreName) && (oreCheck.id == Item.getIdFromItem( stack.getItem() ) ) && (oreCheck.meta == stack.getItemDamage()) )
			{
				return true; // This ore already exists in the temp list. (Sometimes the OreDict returns duplicate entries, like gold twice) 
			}
		}
		return false;
	}
	
	// Block id and sub-id (metadata) from what the player typed, or null after telling them what's wrong.
	// Takes 1949, 1949:1, 1949/1 or #1949/1 (as NEI shows it), a * sub-id for every sub-id, and registry names
	// like minecraft:stone or TwilightForest:tile.TFLog:1, which stay the same on every world and server.
	private static int[] parseBlock( String text )
	{
		String s = text.trim();
		if( s.startsWith( "#" ) )
			s = s.substring( 1 );
		String[] parts = s.replace( '/', ':' ).split( ":" );
		int id;
		String metaText = null;
		try
		{
			if( parts.length >= 1 && parts[0].trim().matches( "\\d+" ) )
			{
				if( parts.length > 2 )
					return fail( text + " has too many parts. Try id:sub-id, for example 1949:1." );
				id = Integer.parseInt( parts[0].trim() );
				if( parts.length == 2 )
					metaText = parts[1].trim();
				if( Block.getBlockById( id ) == null || Block.getBlockById( id ) == Blocks.air )
					return fail( "There's no block with id " + id + "." );
			}
			else
			{
				if( parts.length < 2 || parts.length > 3 )
					return fail( text + " isn't an id or block name. Try 1949:1, 1949/1, 1949:* or minecraft:stone." );
				String name = parts[0].trim() + ":" + parts[1].trim();
				Object block = Block.blockRegistry.getObject( name );
				if( !(block instanceof Block) || block == Blocks.air )
					return fail( "There's no block called " + name + ". F3+H shows a block's name in its tooltip when you hover it." );
				id = Block.getIdFromBlock( (Block)block );
				if( parts.length == 3 )
					metaText = parts[2].trim();
			}

			int meta = 0;
			if( metaText != null && metaText.equals( "*" ) )
				meta = -1; // Every sub-id.
			else if( metaText != null )
				meta = Integer.parseInt( metaText );
			if( meta < -1 || meta > 65535 )
				return fail( "Sub-id " + meta + " is too big: blocks can't have sub-ids above 65535." );
			return new int[] { id, meta };
		}
		catch( NumberFormatException e )
		{
			return fail( text + " has a sub-id that isn't a number. Use a number or * for every sub-id." );
		}
	}

	private static int[] fail( String message )
	{
		mc.ingameGUI.getChatGUI().printChatMessage( new ChatComponentText( "[Fgt XRay] " + message ) );
		return null;
	}

	public static void add( String oreIdent, String name, int color ) // Takes a string of id:meta or oreName to add to our search list.
	{
		oreIdent = oreIdent.replaceAll( "\\p{C}",  "?" );
		int id = 0;
		int meta = 0;

		if( oreIdent.toLowerCase().startsWith( "entity:" ) ) // entity:MinecartChest, entity:Minecart (every minecart), ...
		{
			String entityName = oreIdent.substring( "entity:".length() ).trim();
			if( entityName.isEmpty() )
			{
				mc.ingameGUI.getChatGUI().printChatMessage( new ChatComponentText( "[Fgt XRay] Enter an entity name after entity: (example entity:MinecartChest). Print OreDict lists them in the log." ) );
				return;
			}
			OresSearch.searchList.add( OreInfo.entity( name, entityName, color, true ) );
			mc.ingameGUI.getChatGUI().printChatMessage( new ChatComponentText( String.format( "[Fgt XRay] successfully added entity %s.", entityName ) ) );
			ConfigHandler.addEntity( name, entityName, color );
			return;
		}
		
		boolean fluidPrefix = oreIdent.toLowerCase().startsWith( "fluid:" );
		if( fluidPrefix || (!oreIdent.contains( ":" ) && !oreIdent.trim().matches( "\\d+" ) && findFluid( oreIdent.trim() ) != null) ) // fluid:lava, or just lava
		{
			String fluidText = (fluidPrefix ? oreIdent.substring( "fluid:".length() ) : oreIdent).trim();
			Fluid fluid = findFluid( fluidText );
			if( fluid == null )
			{
				mc.ingameGUI.getChatGUI().printChatMessage( new ChatComponentText( String.format( "[Fgt XRay] No fluid called %s. Print OreDict lists the fluid names in the log.", fluidText ) ) );
				return;
			}
			OresSearch.searchList.add( OreInfo.fluid( name, fluid.getName(), color, true ) );
			mc.ingameGUI.getChatGUI().printChatMessage( new ChatComponentText( String.format( "[Fgt XRay] successfully added fluid %s.", fluid.getName() ) ) );
			ConfigHandler.addFluid( name, fluid.getName(), color );
			return;
		}

		int[] parsed = parseBlock( oreIdent );
		if( parsed == null )
			return; // parseBlock told the player what was wrong.
		id = parsed[0];
		meta = parsed[1];

		//System.out.println( String.format( "Adding ore: %s", oreIdent ) );
		OresSearch.searchList.add( new OreInfo( name, id, meta, color, true ) );
		String notify = String.format( "[�aFgt XRay�r] successfully added %s (%d:%s).", oreIdent.trim(), id, meta < 0 ? "*" : Integer.toString( meta ) );
		if( meta >= 0 && ClientTick.isGtOre( Block.getBlockById( id ) ) )
			notify += meta >= 16000 ? " GregTech small ore: finds this material's small ores in every stone." : " GregTech ore: finds this material in every stone.";
		ChatComponentText chat = new ChatComponentText( notify );
		mc.ingameGUI.getChatGUI().printChatMessage(chat);

		ConfigHandler.add( name, id, meta, color );
	}
	
	public static Fluid findFluid( String name ) // Forge fluid by name, ignoring case.
	{
		Fluid fluid = FluidRegistry.getFluid( name.toLowerCase() );
		if( fluid != null )
			return fluid;
		for( Fluid f : FluidRegistry.getRegisteredFluids().values() )
		{
			if( f.getName().equalsIgnoreCase( name ) )
				return f;
		}
		return null;
	}

	// Every block a fluid shows up as in the world. Vanilla water and lava have a separate block for flowing fluid.
	public static List<Block> fluidBlocks( String name )
	{
		List<Block> blocks = new ArrayList<Block>();
		Fluid fluid = findFluid( name );
		if( fluid == null )
			return blocks;
		if( fluid == FluidRegistry.LAVA )
		{
			blocks.add( Blocks.lava );
			blocks.add( Blocks.flowing_lava );
		}
		else if( fluid == FluidRegistry.WATER )
		{
			blocks.add( Blocks.water );
			blocks.add( Blocks.flowing_water );
		}
		else if( fluid.canBePlacedInWorld() && fluid.getBlock() != null )
		{
			blocks.add( fluid.getBlock() );
		}
		return blocks;
	}

	public static List<OreInfo> get() // Return the searchList, create it if needed.
	{
		if( OresSearch.searchList.isEmpty() )
		{
			System.out.println( "[Fgt XRay] --- Populating the searchList with the ore dictionary --- ");
			List<OreInfo> temp = new ArrayList(); // Temporary array of OreInfos to replace searchList
			Map<String, OreInfo> tempOredict = new HashMap<String, OreInfo>(); // Temporary oredict map to replace oredictOres
			
			// OreDictionary.getOres("string") adds the ore if it doesn't exist.
			// Here we check our oredictOres with the untouched oredict and delete any that dont exist already. This avoids polluting the oredict.
			for( String oreName : OreDictionary.getOreNames() )
			{
				if( FgtXRay.oredictOres.containsKey( oreName ) )
				{
					tempOredict.put( oreName, FgtXRay.oredictOres.get( oreName ) );
					//System.out.println( String.foramt( "[Fgt XRay]: Found ore %s in dictionary, adding.", oreName ) );
				}
			}
			// Debug loop to notify of invalid and removed oreDict names.
			for( Map.Entry<String, OreInfo> entry : FgtXRay.oredictOres.entrySet() )
			{
				String key = entry.getKey();
				if( !tempOredict.containsKey( key ) )
				{
					System.out.println( String.format( "[Fgt XRay] Ore %s doesn't exist in dictionary! Deleting.", key ) );
				}
			}
			FgtXRay.oredictOres.clear();
			FgtXRay.oredictOres.putAll( tempOredict );
			tempOredict.clear();
			
			// Now we can iterate over the clean oredictOres and get all the different types of oreName
			for( Map.Entry<String, OreInfo> entry : FgtXRay.oredictOres.entrySet() )
			{
				String key = entry.getKey(); // oreName string
				OreInfo value = entry.getValue(); // OreInfo class
				
				ArrayList<ItemStack> oreDictOres = OreDictionary.getOres( key ); // Get an itemstack array of all the oredict ores for 'key'
				if( oreDictOres.size() < 1 )
				{
					System.out.println( String.format( "[Fgt XRay] Ore %s doesn't exist! Skipping. (We shouldn't have this issue here! Please tell me about this!)", key ) );
					continue;
				}
				for( int i = 0; i < oreDictOres.size(); i++ )
				{
					ItemStack oreItem = oreDictOres.get( i );
					if( checkList( temp, value, oreItem ) )
					{	
						System.out.println("[Fgt XRay] Duplicate ore found in Ore Dictionary!!! ("+key+")");
						continue;
					}
					temp.add( new OreInfo( value.oreName, Item.getIdFromItem( oreItem.getItem() ), oreItem.getItemDamage(), value.color, value.draw ) );
					System.out.println( String.format("[Fgt XRay] Adding OreInfo( %s, %d, %d, 0x%x, %b ) ", value.oreName, Item.getIdFromItem( oreItem.getItem() ), oreItem.getItemDamage(), value.color, value.draw ) );
				}
			}
			System.out.println( "[Fgt XRay] --- Done populating searchList! --- ");
			System.out.println( "[Fgt XRay] --- Adding custom blocks --- ");
			
			for( OreInfo ore : FgtXRay.customOres ) //TODO: Check if custom already exists
			{
				System.out.println( String.format( "[Fgt XRay] Adding OreInfo( %s, %d, %d, 0x%x, %b ) ", ore.oreName, ore.id, ore.meta, ore.color, ore.draw ) );
				temp.add( ore );
			}
			System.out.println( "[Fgt XRay] --- Done adding custom blocks --- ");
			
			OresSearch.searchList.clear();
			OresSearch.searchList.addAll( temp );
			
		}
		return OresSearch.searchList;
	}
}
