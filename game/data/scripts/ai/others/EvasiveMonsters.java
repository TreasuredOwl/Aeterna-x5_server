/*
 * Copyright (c) 2025 L2Journey Project
 * 
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 * 
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 * 
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 * 
 * ---
 * 
 * Portions of this software are derived from the L2JMobius Project, 
 * shared under the MIT License. The original license terms are preserved where 
 * applicable..
 * 
 */
package ai.others;

import java.util.List;

import com.l2journey.Config;
import com.l2journey.gameserver.GeoData;
import com.l2journey.gameserver.ai.Intention;
import com.l2journey.gameserver.model.Location;
import com.l2journey.gameserver.model.actor.Attackable;
import com.l2journey.gameserver.model.actor.Npc;
import com.l2journey.gameserver.model.actor.Player;
import com.l2journey.gameserver.model.actor.Summon;
import com.l2journey.gameserver.model.interfaces.ILocational;
import com.l2journey.gameserver.pathfinding.AbstractNodeLoc;
import com.l2journey.gameserver.pathfinding.PathFinding;
import com.l2journey.gameserver.util.LocationUtil;

import ai.AbstractNpcAI;

/**
 * Flee Monsters AI.<br>
 * When attacked, the monster runs {@value #FLEE_DISTANCE} units away from the attacker, going around obstacles, and never fights back.<br>
 * When the distance is reached it goes back to its normal state. Being attacked again starts a new escape.
 * @author KingHanker
 */
public class EvasiveMonsters extends AbstractNpcAI
{
	// NPCs
	private static final int[] MOBS =
	{
		18150, // Victim
		18151, // Victim
		18152, // Victim
		18153, // Victim
		18154, // Victim
		18155, // Victim
		18156, // Victim
		18157, // Victim
		20002, // Rabbit
		20432, // Elpy
		22228, // Grey Elpy
		25604, // Mutated Elpy
	};
	// Misc
	private static final int FLEE_DISTANCE = 500;
	private static final long CHECK_INTERVAL = 1000; // ms
	private static final int ARRIVAL_RADIUS = 40;
	private static final int MAX_PATH_LENGTH = (FLEE_DISTANCE * 3) / 2; // longest detour accepted to reach a flee point
	// Directions tried, as degrees away from the "straight away from the attacker" direction, from the most to the least preferred.
	private static final int[] ANGLE_OFFSETS =
	{
		0,
		30,
		-30,
		60,
		-60,
		90,
		-90,
		120,
		-120,
		150,
		-150
	};
	private static final String CHECK_EVENT = "FLEE_CHECK";
	private static final String DEST_X_VAR = "FLEE_X";
	private static final String DEST_Y_VAR = "FLEE_Y";
	
	private EvasiveMonsters()
	{
		addSpawnId(MOBS);
		addAttackId(MOBS);
	}
	
	@Override
	public void onSpawn(Npc npc)
	{
		// Always disabled so the monster never fights back, and set before the first hit to avoid the core AI reacting to it.
		npc.disableCoreAI(true);
		// These monsters are too low for the client, which would climb over them, so players are stopped by their collision radius.
		npc.setPlayerObstacle(true);
	}
	
	@Override
	public void onAttack(Npc npc, Player attacker, int damage, boolean isSummon)
	{
		npc.disableCoreAI(true);
		// disableCoreAI does not stop the core from sending the monster back to its spawn point, which would make it run towards the attacker.
		npc.asAttackable().setCanReturnToSpawnPoint(false);
		
		final Summon summon = isSummon ? attacker.getSummon() : null;
		final ILocational attackerLoc = summon == null ? attacker : summon;
		flee(npc, LocationUtil.calculateAngleFrom(attackerLoc, npc));
		
		// Does nothing if the timer of this NPC is already running.
		startQuestTimer(CHECK_EVENT, CHECK_INTERVAL, npc, null, true);
	}
	
	@Override
	public String onEvent(String event, Npc npc, Player player)
	{
		if (CHECK_EVENT.equals(event) && (npc != null))
		{
			if (npc.isDead())
			{
				cancelQuestTimer(CHECK_EVENT, npc, null);
			}
			else if (!npc.isMoving() || npc.isInsideRadius2D(npc.getVariables().getInt(DEST_X_VAR), npc.getVariables().getInt(DEST_Y_VAR), 0, ARRIVAL_RADIUS))
			{
				endFlee(npc);
			}
		}
		return super.onEvent(event, npc, player);
	}
	
	/**
	 * Goes back to the normal state: forgets the attackers and allows the monster to return to its spawn point.
	 * @param npc the fleeing monster
	 */
	private void endFlee(Npc npc)
	{
		cancelQuestTimer(CHECK_EVENT, npc, null);
		
		final Attackable monster = npc.asAttackable();
		monster.clearAggroList();
		monster.getAttackByList().clear();
		monster.setCanReturnToSpawnPoint(true);
		if (npc.getAI().getIntention() != Intention.MOVE_TO)
		{
			npc.getAI().setIntention(Intention.ACTIVE);
		}
	}
	
	private static void flee(Npc npc, double awayDegrees)
	{
		final Location destination = findFleePoint(npc, awayDegrees);
		npc.getVariables().set(DEST_X_VAR, destination.getX());
		npc.getVariables().set(DEST_Y_VAR, destination.getY());
		
		// Everything is calculated before the packets: setRunning() broadcasts NpcInfo, so it must be immediately followed by MOVE_TO.
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, destination);
	}
	
	/**
	 * Finds a point {@value #FLEE_DISTANCE} units away from the monster, as far as possible from the attacker.<br>
	 * The point is reachable either in a straight line or by a path that goes around obstacles; the movement code follows that path on its own.
	 * @param npc the fleeing monster
	 * @param awayDegrees the direction that leads straight away from the attacker
	 * @return the flee point
	 */
	private static Location findFleePoint(Npc npc, double awayDegrees)
	{
		final GeoData geoData = GeoData.getInstance();
		final int x = npc.getX();
		final int y = npc.getY();
		final int z = npc.getZ();
		final int instanceId = npc.getInstanceId();
		
		for (int offset : ANGLE_OFFSETS)
		{
			final double radians = Math.toRadians(awayDegrees + offset);
			final int destX = (int) (x + (FLEE_DISTANCE * Math.cos(radians)));
			final int destY = (int) (y + (FLEE_DISTANCE * Math.sin(radians)));
			final int destZ = geoData.getHeight(destX, destY, z);
			if (geoData.canMove(x, y, z, destX, destY, destZ, instanceId))
			{
				return new Location(destX, destY, destZ);
			}
			
			if ((Config.PATHFINDING > 0) && isPathShortEnough(PathFinding.getInstance().findPath(x, y, z, destX, destY, destZ, instanceId, false)))
			{
				return new Location(destX, destY, destZ);
			}
		}
		
		// Nowhere to go around: run as far as the geodata allows, straight away from the attacker.
		final double radians = Math.toRadians(awayDegrees);
		final int destX = (int) (x + (FLEE_DISTANCE * Math.cos(radians)));
		final int destY = (int) (y + (FLEE_DISTANCE * Math.sin(radians)));
		return geoData.moveCheck(x, y, z, destX, destY, z, instanceId);
	}
	
	private static boolean isPathShortEnough(List<AbstractNodeLoc> path)
	{
		if ((path == null) || (path.size() < 2))
		{
			return false;
		}
		
		double length = 0;
		for (int i = 1; i < path.size(); i++)
		{
			final AbstractNodeLoc from = path.get(i - 1);
			final AbstractNodeLoc to = path.get(i);
			length += Math.hypot(to.getX() - from.getX(), to.getY() - from.getY());
		}
		return length <= MAX_PATH_LENGTH;
	}
	
	public static void main(String[] args)
	{
		new EvasiveMonsters();
	}
}
