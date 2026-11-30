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
package com.matthewloller.partybase.defence;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.client.plugins.specialcounter.SpecialWeapon;

/**
 * Plans the special attacks that take a target's defence to its floor, with the party's own spec weapons and spec
 * energy. Uses the defence tracker's drain rules ({@link CombatStats}) and assumes every spec hits.
 * <ul>
 * <li>Best plan: one spec at a time, always the biggest drain next, so it needs the fewest specs.</li>
 * <li>All at once: every member specs together each round; rounds until the floor.</li>
 * <li>Fewest possible: what ideal gear (Elder maul) would need, to compare.</li>
 * </ul>
 * The Bandos godsword drains by its damage, which can't be known ahead, so it is a finisher: the plan says how much
 * BGS damage is still needed.
 */
public final class DefencePlanner
{
	/** Defence-lowering specs, in the order to prefer them when they drain the same. */
	public enum Weapon
	{
		ELDER_MAUL("Elder maul", SpecialWeapon.ELDER_MAUL),
		DRAGON_WARHAMMER("DWH", SpecialWeapon.DRAGON_WARHAMMER),
		ACCURSED_SCEPTRE("Accursed sceptre", SpecialWeapon.ACCURSED_SCEPTRE),
		EMBERLIGHT("Emberlight", SpecialWeapon.EMBERLIGHT),
		ARCLIGHT("Arclight", SpecialWeapon.ARCLIGHT),
		DARKLIGHT("Darklight", SpecialWeapon.DARKLIGHT),
		BANDOS_GODSWORD("BGS", SpecialWeapon.BANDOS_GODSWORD);

		public final String label;
		final SpecialWeapon special;

		Weapon(String label, SpecialWeapon special)
		{
			this.label = label;
			this.special = special;
		}

		/** Every one of these specs costs half the bar. */
		static final int ENERGY = 50;
	}

	/** A party member's spec weapons and spec energy (0-100). */
	public static final class Member
	{
		public final String name;
		public final List<Weapon> weapons;
		public final int specEnergy;

		public Member(String name, List<Weapon> weapons, int specEnergy)
		{
			this.name = name;
			this.weapons = weapons;
			this.specEnergy = specEnergy;
		}
	}

	public static final class Step
	{
		/** Round number in an all-at-once plan; the spec number in a best plan. */
		public final int round;
		public final String member;
		public final Weapon weapon;
		public final int drain;
		/** Defence after this spec. For a BGS finisher: the damage it needs. */
		public final int after;

		Step(int round, String member, Weapon weapon, int drain, int after)
		{
			this.round = round;
			this.member = member;
			this.weapon = weapon;
			this.drain = drain;
			this.after = after;
		}

		public boolean isFinisher()
		{
			return weapon == Weapon.BANDOS_GODSWORD;
		}
	}

	public static final class Plan
	{
		public final List<Step> steps;
		/** Defence left after the plan (the floor when it gets there). */
		public final int end;
		public final boolean reachesFloor;
		/** Specs used, or rounds for an all-at-once plan. */
		public final int count;

		Plan(List<Step> steps, int end, boolean reachesFloor, int count)
		{
			this.steps = steps;
			this.end = end;
			this.reachesFloor = reachesFloor;
			this.count = count;
		}
	}

	private final String name;
	private final int base;
	private final boolean demon;
	private final int floor;
	/** Condemn already landed: the Accursed sceptre drains no more. */
	private final boolean accursedApplied;

	public DefencePlanner(String name, int base, boolean demon, int floor)
	{
		this(name, base, demon, floor, false);
	}

	public DefencePlanner(String name, int base, boolean demon, int floor, boolean accursedApplied)
	{
		this.name = name;
		this.base = base;
		this.demon = demon;
		this.floor = Math.max(0, floor);
		this.accursedApplied = accursedApplied;
	}

	/** Planned from the tracker's numbers for one target. */
	public static DefencePlanner of(String name, DefenceLevels levels)
	{
		return new DefencePlanner(name, levels.base, levels.demon, levels.floor, levels.accursedApplied);
	}

	/** One spec at a time, biggest drain first, with the specs the party has energy for. */
	public Plan best(int current, List<Member> members)
	{
		List<Step> steps = new ArrayList<>();
		Map<String, Integer> energy = energies(members);
		int def = current;
		int n = 0;
		boolean accursed = accursedApplied;
		while (def > floor)
		{
			Member who = null;
			Weapon pick = null;
			int bestDrain = 0;
			for (Member m : members)
			{
				if (energy.get(m.name) < Weapon.ENERGY)
				{
					continue;
				}
				for (Weapon w : m.weapons)
				{
					int d = drain(w, def, accursed);
					if (w != Weapon.BANDOS_GODSWORD && d > bestDrain)
					{
						bestDrain = d;
						who = m;
						pick = w;
					}
				}
			}
			if (pick == null)
			{
				break;
			}
			energy.put(who.name, energy.get(who.name) - Weapon.ENERGY);
			accursed |= pick == Weapon.ACCURSED_SCEPTRE;
			def = Math.max(floor, def - bestDrain);
			steps.add(new Step(++n, who.name, pick, bestDrain, def));
		}
		n = addFinisher(steps, members, energy, def, n);
		return new Plan(steps, finalDefence(steps, def), finalDefence(steps, def) <= floor, n);
	}

	/** Every member specs together each round (their best spec), until the floor or out of energy. */
	public Plan allAtOnce(int current, List<Member> members)
	{
		List<Step> steps = new ArrayList<>();
		Map<String, Integer> energy = energies(members);
		int def = current;
		int round = 0;
		boolean accursed = accursedApplied;
		while (def > floor)
		{
			// each member's pick for this round, from the defence at the round's start
			List<Step> picks = new ArrayList<>();
			for (Member m : members)
			{
				if (energy.get(m.name) < Weapon.ENERGY)
				{
					continue;
				}
				Weapon pick = null;
				int bestDrain = 0;
				for (Weapon w : m.weapons)
				{
					int d = w == Weapon.BANDOS_GODSWORD ? 0 : drain(w, def, accursed);
					if (pick == null || d > bestDrain)
					{
						pick = w;
						bestDrain = d;
					}
				}
				if (pick != null)
				{
					picks.add(new Step(round + 1, m.name, pick, 0, 0));
				}
			}
			if (picks.isEmpty())
			{
				break;
			}
			round++;
			// percentage drains land first; the BGS goes on what is left
			picks.sort((a, b) -> Boolean.compare(a.isFinisher(), b.isFinisher()));
			boolean progressed = false;
			for (Step p : picks)
			{
				energy.put(p.member, energy.get(p.member) - Weapon.ENERGY);
				if (p.isFinisher())
				{
					steps.add(new Step(round, p.member, p.weapon, 0, Math.max(0, def - floor)));
					def = floor;
					progressed = true;
					continue;
				}
				int d = Math.min(drain(p.weapon, def, accursed), def - floor);
				accursed |= p.weapon == Weapon.ACCURSED_SCEPTRE;
				def -= d;
				progressed |= d > 0;
				steps.add(new Step(round, p.member, p.weapon, d, def));
			}
			if (!progressed)
			{
				break;
			}
		}
		return new Plan(steps, def, def <= floor, round);
	}

	/** Ideal gear to compare with: Elder maul specs only, as many as it takes, then a BGS for the rest. */
	public Plan fewestPossible(int current)
	{
		List<Step> steps = new ArrayList<>();
		int def = current;
		int n = 0;
		while (def > floor && n < 50)
		{
			int d = drain(Weapon.ELDER_MAUL, def, accursedApplied);
			// stop when another maul takes off less than a tenth of what is left: a BGS finishes it then
			if (d <= 0 || d * 10 < def - floor)
			{
				break;
			}
			def = Math.max(floor, def - d);
			steps.add(new Step(++n, "", Weapon.ELDER_MAUL, d, def));
		}
		if (def > floor)
		{
			steps.add(new Step(++n, "", Weapon.BANDOS_GODSWORD, 0, def - floor));
		}
		return new Plan(steps, floor, true, n);
	}

	/** What one spec takes off at this defence, by the tracker's rules. */
	int drain(Weapon w, int current)
	{
		return drain(w, current, accursedApplied);
	}

	/**
	 * What one landed spec takes off at this defence, by the tracker's rules ({@link CombatStats#applyWeapon}).
	 * 0 for the BGS: it drains by its damage, which can't be known ahead.
	 */
	int drain(Weapon w, int current, boolean accursed)
	{
		if (w == Weapon.BANDOS_GODSWORD)
		{
			return 0;
		}
		CombatStats s = new CombatStats();
		s.defence = current;
		s.startDefence = base;
		s.minDefence = Math.min(floor, current);
		s.demon = demon;
		s.accursedApplied = accursed;
		// any hit above 0 lands the spec; these drains don't depend on the damage
		s.applyWeapon(w.special, 1, null, name);
		return (int) Math.max(0, current - s.defence);
	}

	/** When percentage specs can't reach the floor, a BGS finishes it: the damage it needs. */
	private int addFinisher(List<Step> steps, List<Member> members, Map<String, Integer> energy, int def, int n)
	{
		if (def <= floor)
		{
			return n;
		}
		for (Member m : members)
		{
			if (m.weapons.contains(Weapon.BANDOS_GODSWORD) && energy.get(m.name) >= Weapon.ENERGY)
			{
				steps.add(new Step(n + 1, m.name, Weapon.BANDOS_GODSWORD, 0, def - floor));
				return n + 1;
			}
		}
		return n;
	}

	private int finalDefence(List<Step> steps, int def)
	{
		return !steps.isEmpty() && steps.get(steps.size() - 1).isFinisher() ? floor : def;
	}

	private static Map<String, Integer> energies(List<Member> members)
	{
		Map<String, Integer> out = new LinkedHashMap<>();
		for (Member m : members)
		{
			out.put(m.name, Math.max(0, Math.min(100, m.specEnergy)));
		}
		return out;
	}

	/** Members who carry each weapon, for the "who has what" list. */
	public static Map<Weapon, List<String>> carriers(List<Member> members)
	{
		Map<Weapon, List<String>> out = new LinkedHashMap<>();
		for (Weapon w : Weapon.values())
		{
			List<String> who = new ArrayList<>();
			for (Member m : members)
			{
				if (m.weapons.contains(w))
				{
					who.add(m.name);
				}
			}
			if (!who.isEmpty())
			{
				out.put(w, Collections.unmodifiableList(who));
			}
		}
		return out;
	}
}
