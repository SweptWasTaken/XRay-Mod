package com.fgtXray.config;

import net.minecraft.client.Minecraft;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.common.config.ConfigCategory;
import net.minecraftforge.common.config.Configuration;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import com.fgtXray.FgtXRay;
import com.fgtXray.reference.OreInfo;
import org.lwjgl.Sys;

public class ConfigHandler
{
	public static Configuration config = null; // Save the config file handle for use later.
	public static Minecraft mc = Minecraft.getMinecraft();

	public static void setup(FMLPreInitializationEvent event )
	{
		config = new Configuration( event.getSuggestedConfigurationFile() );
		config.load();
		FgtXRay.distIndex = config.get(config.CATEGORY_GENERAL, "searchdist", 0).getInt(); // Get our search distance.
		FgtXRay.lootGamesHelper = config.get(config.CATEGORY_GENERAL, "lootgameshelper", true).getBoolean(true);
		FgtXRay.nodeDrainSound = config.get(config.CATEGORY_GENERAL, "nodedrainsound", true).getBoolean(true);
		FgtXRay.nodeDrainVolume = (float)Math.max( 0.0, Math.min( 1.0, config.get(config.CATEGORY_GENERAL, "nodedrainvolume", 0.4).getDouble(0.4) ) );

		for( String category : config.getCategoryNames() ) // Iterate through each category in our config file.
		{
			ConfigCategory cat = config.getCategory( category );

			if( category.startsWith( "oredict.") ) // Dont iterate over the base category and make sure were on the oredict category.
			{
				if( !hasKeys( cat, "dictname", "guiname", "id", "meta", "color" ) )
				{
					System.out.println( "[Fgt XRay] Skipping incomplete config entry: " + category );
					continue;
				}
				String dictName = cat.get("dictname").getString();
				String guiName = cat.get("guiname").getString();
				int id = cat.get("id").getInt();
				int meta = cat.get("meta").getInt();
				int color = cat.get("color").getInt();
				boolean enabled = cat.containsKey("enabled") && cat.get("enabled").getBoolean(false);

				FgtXRay.oredictOres.put(dictName, new OreInfo( guiName, id, meta, color, enabled ) );

			}
			else if( category.startsWith("customores.") && cat.containsKey("entity") )
			{
				if( !hasKeys( cat, "name", "entity", "color" ) )
				{
					System.out.println( "[Fgt XRay] Skipping incomplete config entry: " + category );
					continue;
				}
				boolean enabled = cat.containsKey("enabled") && cat.get("enabled").getBoolean(false);
				FgtXRay.customOres.add( OreInfo.entity( cat.get("name").getString(), cat.get("entity").getString(), cat.get("color").getInt(), enabled ) );
			}
			else if( category.startsWith("customores.") && cat.containsKey("fluid") )
			{
				if( !hasKeys( cat, "name", "fluid", "color" ) )
				{
					System.out.println( "[Fgt XRay] Skipping incomplete config entry: " + category );
					continue;
				}
				boolean enabled = cat.containsKey("enabled") && cat.get("enabled").getBoolean(false);
				FgtXRay.customOres.add( OreInfo.fluid( cat.get("name").getString(), cat.get("fluid").getString(), cat.get("color").getInt(), enabled ) );
			}
			else if( category.startsWith("customores.") )
			{
				if( !hasKeys( cat, "name", "id", "meta", "color" ) )
				{
					System.out.println( "[Fgt XRay] Skipping incomplete config entry: " + category );
					continue;
				}
				String name = cat.get("name").getString();
				int id = cat.get("id").getInt();
				int meta = cat.get("meta").getInt();
				int color = cat.get("color").getInt();
				boolean enabled = cat.containsKey("enabled") && cat.get("enabled").getBoolean(false);

				FgtXRay.customOres.add( new OreInfo( name, id, meta, color, enabled ) );
			}
		}
		config.save();
	}

	private static boolean hasKeys( ConfigCategory cat, String... keys )
	{
		for( String key : keys )
		{
			if( !cat.containsKey( key ) )
				return false;
		}
		return true;
	}

	public static void add( String oreName, int oreId, int oreMeta, int color ) // oreMeta -1: every sub-id.
	{
		config.load();
		String formattedname = oreName.replaceAll("\\s+", "").toLowerCase();
		String category = "customores." + formattedname;

		// Check if the entry exists without creating it.
		if( exists( category ) )
		{
			String notify = String.format( "[Fgt XRay] %s already exists. Please enter a different name. ", oreName );
			ChatComponentText chat = new ChatComponentText( notify );
			mc.ingameGUI.getChatGUI().printChatMessage( chat );
			return;
		}

		config.get(category, "color", 0).set( color );
		config.get(category, "enabled", false).set( true );
		config.get(category, "id", 0).set( oreId );
		config.get(category, "meta", 0).set( oreMeta );
		config.get(category, "name", "").set( oreName );
		config.save();
	}

	public static void addEntity( String name, String entityName, int color )
	{
		addNamed( name, "entity", entityName, color );
	}

	public static void addFluid( String name, String fluidName, int color )
	{
		addNamed( name, "fluid", fluidName, color );
	}

	private static boolean exists( String category )
	{
		if( !config.hasCategory( category ) )
			return false;
		ConfigCategory cat = config.getCategory( category );
		return cat.containsKey( "id" ) || cat.containsKey( "entity" ) || cat.containsKey( "fluid" );
	}

	// Saves an entry that is found by name (entity or fluid) instead of id:meta.
	private static void addNamed( String name, String key, String value, int color )
	{
		config.load();
		String category = "customores." + name.replaceAll("\\s+", "").toLowerCase();

		if( exists( category ) )
		{
			String notify = String.format( "[Fgt XRay] %s already exists. Please enter a different name. ", name );
			mc.ingameGUI.getChatGUI().printChatMessage( new ChatComponentText( notify ) );
			return;
		}

		config.get(category, "color", 0).set( color );
		config.get(category, "enabled", false).set( true );
		config.get(category, key, "").set( value );
		config.get(category, "name", "").set( name );
		config.save();
	}

	// For updating single options
	public static void update(String string, boolean draw){
		if( string.equals("lootgameshelper") )
		{
			config.get(config.CATEGORY_GENERAL, "lootgameshelper", true).set( FgtXRay.lootGamesHelper );
			config.save();
			return;
		}
		if( string.equals("nodedrainsound") )
		{
			config.get(config.CATEGORY_GENERAL, "nodedrainsound", true).set( FgtXRay.nodeDrainSound );
			config.save();
			return;
		}
		if( string.equals("searchdist") ) // Save the new render distance.
		{
			config.get(config.CATEGORY_GENERAL, "searchdist", 0).set( FgtXRay.distIndex );
			config.save();
			return;
		}

		for( String category : config.getCategoryNames() ) // Figure out if this is a custom or dictionary ore.
		{
			String cleanStr = string.replaceAll("\\s+", "").toLowerCase(); // No whitespace or capitals in the config file categories.
			String[] splitCat = category.split("\\.");

			if( splitCat.length == 2 )
			{
				if( splitCat[0].equals( "oredict" ) && splitCat[1].equals( cleanStr ) ) // Check if the current iteration is the correct category (oredict.emerald)
				{
					config.get("oredict."+cleanStr, "enabled", false).set( draw );

				}
				else if ( splitCat[0].equals( "customores" ) && splitCat[1].equals( cleanStr ) )
				{
					config.get("customores."+cleanStr, "enabled", false).set( draw );
				}
			}
		}
		config.save();
	}

	// TODO: add remove option - AoKMiKeY
	public static void remove( String name )
	{

	}
}
