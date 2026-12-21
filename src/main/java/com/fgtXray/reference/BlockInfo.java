// This class (structure?) is for holding the blocks x,y,z and color to draw.
// This gets copied and accessed by RenderTick to draw the boxes around found ores/blocks.

package com.fgtXray.reference;

public class BlockInfo
{
	public int x, y, z;
	public int color;
	public boolean altar; // A Thaumcraft Eldritch Altar: gets a label saying what it spawns.
	public boolean node; // A Thaumcraft block that may hold an aura node: gets a label with the node's type.
	
	public BlockInfo( int bx, int by, int bz, int c )
	{
		this.x = bx;
		this.y = by;
		this.z = bz;
		this.color = c;
	}
}
