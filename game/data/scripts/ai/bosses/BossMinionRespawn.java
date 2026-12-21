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
 */
package ai.bosses;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.l2journey.commons.threads.ThreadPool;

/**
 * Schedules boss minion respawns independently of a dead NPC's QuestTimer lifecycle.
 * <p>
 * Decay cancels QuestTimers registered on the corpse ({@code Npc.onDecay} → {@code stopQuestTimers}),
 * which previously wiped minion respawn timers before they fired. These {@link ThreadPool}
 * tasks survive until cancelled here (normally when the boss dies).
 * <p>
 * Spawn and boss-death cleanup share {@link #runExclusive(Runnable)} / {@link #spawnIfBossAlive}
 * so a respawn that is already running cannot leave an orphan minion after the boss dies.
 */
public final class BossMinionRespawn
{
	private final Object _lock = new Object();
	private final List<ScheduledFuture<?>> _tasks = new CopyOnWriteArrayList<>();

	/**
	 * Schedules {@code action} after {@code delayMs}. A {@code null} future from
	 * {@link ThreadPool#schedule} is ignored so later cancel never NPEs on a dead list entry.
	 * @param delayMs delay before the action runs
	 * @param action respawn action
	 */
	public void schedule(long delayMs, Runnable action)
	{
		_tasks.removeIf(task -> (task == null) || task.isDone());
		final ScheduledFuture<?> task = ThreadPool.schedule(action, delayMs);
		if (task != null)
		{
			_tasks.add(task);
		}
	}

	/**
	 * Cancels pending respawn tasks. Call under {@link #runExclusive(Runnable)} together with
	 * boss-death cleanup so a late spawn cannot race past the cancel.
	 */
	public void cancelPending()
	{
		for (ScheduledFuture<?> task : _tasks)
		{
			if ((task != null) && !task.isDone())
			{
				task.cancel(false);
			}
		}
		_tasks.clear();
	}

	/**
	 * Runs {@code action} under the same lock used by {@link #spawnIfBossAlive}.
	 * @param action boss-death cleanup (cancel tasks, and any boss-specific cleanup)
	 */
	public void runExclusive(Runnable action)
	{
		synchronized (_lock)
		{
			action.run();
		}
	}

	/**
	 * Spawns a minion only while the boss remains alive, re-checking after {@code spawner}
	 * so a boss that dies during spawn does not leave an orphan.
	 * @param <T> spawned type
	 * @param bossAlive whether the boss is still alive
	 * @param spawner creates the minion
	 * @param discard deletes a minion spawned after the boss already died
	 * @return the spawned minion, or {@code null} if aborted
	 */
	public <T> T spawnIfBossAlive(BooleanSupplier bossAlive, Supplier<T> spawner, Consumer<T> discard)
	{
		synchronized (_lock)
		{
			if (!bossAlive.getAsBoolean())
			{
				return null;
			}

			final T mob = spawner.get();
			if (mob == null)
			{
				return null;
			}

			if (!bossAlive.getAsBoolean())
			{
				discard.accept(mob);
				return null;
			}

			return mob;
		}
	}

	/**
	 * @return number of tracked futures (including done ones not yet pruned); for tests
	 */
	public int pendingTaskCount()
	{
		return _tasks.size();
	}
}
