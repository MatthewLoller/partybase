/*
 * Copyright (c) 2026, Matthew Loller <matthewloller@gmail.com>
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.matthewloller.partybase.dps.model;

import java.util.ArrayList;
import java.util.List;

/**
 * A damage meter for one NPC (by its target key, so two goblins are two meters). DPS is over the time that NPC was
 * fought: from its first hit to its death, or to now (or its last hit) while it lives.
 */
public final class TargetMeters
{
	public static final class Row
	{
		public final String name;
		public final long damage;
		public final double dps;
		public final double percent;
		public final boolean estimate;

		Row(String name, long damage, double dps, double percent, boolean estimate)
		{
			this.name = name;
			this.damage = damage;
			this.dps = dps;
			this.percent = percent;
			this.estimate = estimate;
		}
	}

	public static final class Meter
	{
		public final String key;
		public final String name;
		public final boolean dead;
		public final long durationMs;
		public final long total;
		/** Biggest damage first. */
		public final List<Row> rows;

		Meter(String key, String name, boolean dead, long durationMs, long total, List<Row> rows)
		{
			this.key = key;
			this.name = name;
			this.dead = dead;
			this.durationMs = durationMs;
			this.total = total;
			this.rows = rows;
		}
	}

	private TargetMeters()
	{
	}

	/**
	 * @param running the fight is still going on: a live target's time runs to now
	 * @return the meter for this target key, or null when it was not fought in this fight
	 */
	public static Meter of(Fight fight, String key, String fallbackName, boolean running, long now)
	{
		TargetStats t = fight == null ? null : fight.targets.get(key);
		if (t == null || t.firstMs == 0)
		{
			return null;
		}
		long end = t.died ? t.diedMs : running ? Math.max(now, t.lastMs) : t.lastMs;
		long durationMs = Math.max(0, end - t.firstMs);
		// at least one tick, so a one-hit kill doesn't divide by zero
		double seconds = Math.max(0.6, durationMs / 1000.0);

		List<Row> rows = new ArrayList<>();
		long total = 0;
		for (PlayerStats p : fight.players.values())
		{
			boolean estimate = p.kind == PlayerKind.ESTIMATE;
			TargetDamage d = (estimate ? p.estByTarget : p.byTarget).get(key);
			if (d == null || d.damage <= 0)
			{
				continue;
			}
			total += d.damage;
			rows.add(new Row(p.name, d.damage, d.damage / seconds, 0, estimate));
		}
		List<Row> withShare = new ArrayList<>();
		for (Row r : rows)
		{
			withShare.add(new Row(r.name, r.damage, r.dps, total <= 0 ? 0 : 100.0 * r.damage / total, r.estimate));
		}
		withShare.sort((a, b) -> Long.compare(b.damage, a.damage));
		String name = t.name != null ? t.name : fallbackName;
		return new Meter(key, name, t.died, durationMs, total, withShare);
	}
}
