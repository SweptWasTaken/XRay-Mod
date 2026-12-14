// Structure for damn near everything.
package com.fgtXray.reference;

public class OreInfo
{
	public String oreName; // Clean name of this ore
	public int id;         // Id of this block
	public int meta;       // Metadata value of this block. 0 otherwise.
	public int color;	   // Color in 0xRRGGBB to draw.
	public boolean draw;   // Should we draw this ore?
	public String entityName; // Entity to outline instead of a block (EntityList name, or "Minecart" for every minecart). Null for blocks.
	public String fluidName;  // Fluid to outline instead of a block (Forge fluid name, like lava or water). Null for blocks.

	public OreInfo( String name, int id, int meta, int color, boolean draw )
	{
		this.oreName = name;
		this.id = id;
		this.meta = meta;
		this.color = color;
		this.draw = draw;
	}

	public static OreInfo entity( String name, String entityName, int color, boolean draw )
	{
		OreInfo info = new OreInfo( name, -1, 0, color, draw );
		info.entityName = entityName;
		return info;
	}

	public static OreInfo fluid( String name, String fluidName, int color, boolean draw )
	{
		OreInfo info = new OreInfo( name, -1, 0, color, draw );
		info.fluidName = fluidName;
		return info;
	}

	public boolean isEntity()
	{
		return this.entityName != null;
	}

	public boolean isFluid()
	{
		return this.fluidName != null;
	}

	public boolean isSpecial() // Entities and fluids have no single id:meta, so the menu toggles them one by one.
	{
		return isEntity() || isFluid();
	}

	public void disable() // Stop drawing this ore.
	{
		this.draw = false;
	}

	public void enable()  // Start drawing this ore.
	{
		this.draw = true;
	}
}
