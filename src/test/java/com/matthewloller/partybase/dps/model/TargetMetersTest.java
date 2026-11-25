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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class TargetMetersTest
{
	private static Fight fightWithTwoGoblins()
	{
		Fight f = new Fight();
		TargetStats a = new TargetStats("302:1", 3029, "Goblin", true);
		a.hitAt(1_000);
		a.hitAt(11_000);
		TargetStats b = new TargetStats("302:2", 3029, "Goblin", true);
		b.hitAt(5_000);
		b.diedAt(7_000);
		f.targets.put(a.key, a);
		f.targets.put(b.key, b);
		PlayerStats alice = new PlayerStats("Alice", PlayerKind.LOCAL);
		alice.addHit("302:1", 30, false);
		alice.addHit("302:2", 20, false);
		PlayerStats bob = new PlayerStats("Bob", PlayerKind.PARTY);
		bob.addHit("302:1", 70, false);
		f.players.put(alice.name, alice);
		f.players.put(bob.name, bob);
		return f;
	}

	@Test
	public void eachNpcGetsItsOwnMeter()
	{
		Fight f = fightWithTwoGoblins();
		TargetMeters.Meter first = TargetMeters.of(f, "302:1", "x", false, 20_000);
		assertEquals(100, first.total);
		assertEquals("Bob", first.rows.get(0).name);
		assertEquals(70, first.rows.get(0).damage);
		assertEquals(70.0, first.rows.get(0).percent, 0.01);
		assertEquals("over its 10 s of fighting", 7.0, first.rows.get(0).dps, 0.01);

		TargetMeters.Meter second = TargetMeters.of(f, "302:2", "x", false, 20_000);
		assertTrue(second.dead);
		assertEquals("only Alice hit it", 1, second.rows.size());
		assertEquals("first hit to death", 2_000, second.durationMs);
		assertEquals(10.0, second.rows.get(0).dps, 0.01);
	}

	@Test
	public void aLiveTargetsTimeRunsWhileTheFightRuns()
	{
		TargetMeters.Meter m = TargetMeters.of(fightWithTwoGoblins(), "302:1", "x", true, 21_000);
		assertEquals(20_000, m.durationMs);
	}

	@Test
	public void npcsNotInTheFightHaveNoMeter()
	{
		assertNull(TargetMeters.of(fightWithTwoGoblins(), "302:9", "x", true, 0));
		assertNull(TargetMeters.of(null, "302:1", "x", true, 0));
	}
}
