// Forge proxy for the client side.
package com.fgtXray.proxy;

import com.fgtXray.client.ClientTick;
import com.fgtXray.client.EldritchAltars;
import com.fgtXray.client.KeyBindingHandler;
import com.fgtXray.client.NodeDrainSound;
import com.fgtXray.client.RenderTick;
import com.fgtXray.client.lootgames.LootGamesOverlay;
import cpw.mods.fml.client.registry.ClientRegistry;
import cpw.mods.fml.common.FMLCommonHandler;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.common.MinecraftForge;
import com.fgtXray.FgtXRay;

public class ClientProxy extends ServerProxy
{
	@Override
	public void proxyInit()
	{
		// Setup Keybindings
		FgtXRay.keyBind_keys = new KeyBinding[ FgtXRay.keyBind_descriptions.length ];
		for( int i = 0; i < FgtXRay.keyBind_descriptions.length; ++i )
        {
			FgtXRay.keyBind_keys[i] = new KeyBinding( FgtXRay.keyBind_descriptions[i], FgtXRay.keyBind_keyValues[i], "Fgt X-Ray" );
			ClientRegistry.registerKeyBinding( FgtXRay.keyBind_keys[i] );
		}

		FMLCommonHandler.instance().bus().register( new KeyBindingHandler() );
		FMLCommonHandler.instance().bus().register( new ClientTick() );
		FMLCommonHandler.instance().bus().register( new EldritchAltars() ); // Reads altar spawners on the singleplayer server's thread.
		FMLCommonHandler.instance().bus().register( new NodeDrainSound() ); // Does nothing unless Thaumcraft is installed.
		MinecraftForge.EVENT_BUS.register( new RenderTick() );
		LootGamesOverlay lootGames = new LootGamesOverlay(); // Does nothing unless LootGames is installed.
		MinecraftForge.EVENT_BUS.register( lootGames ); // Drawing.
		FMLCommonHandler.instance().bus().register( lootGames ); // Sudoku auto-fill ticks.	// RenderTick is forge subscribed to onRenderEvent. Which is called when drawing the world.
	}
}