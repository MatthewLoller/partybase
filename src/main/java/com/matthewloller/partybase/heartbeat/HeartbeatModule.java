/*
 * Copyright (c) 2021, elkcarc, JaccodR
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
package com.matthewloller.partybase.heartbeat;

import com.matthewloller.partybase.PartybaseConfig;
import com.matthewloller.partybase.PartybaseModule;
import com.matthewloller.partybase.PartybasePlugin;
import com.matthewloller.partybase.dps.PartybaseDpsUpdate;
import com.matthewloller.partybase.party.PartyLink;
import com.matthewloller.partybase.party.PartybaseMember;
import com.matthewloller.partybase.party.events.PartybasePartyChanged;
import com.matthewloller.partybase.party.events.PartybaseUserPart;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.Notifier;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Text;

/**
 * Shows when party members disconnect (ported from Party Heartbeat, BSD 2-Clause, Copyright (c) 2021, elkcarc,
 * JaccodR). Members send a heartbeat every game tick; one that stops while still listed as logged in has lost its
 * connection. A member who logs out or hops says bye first, so that is not a disconnect.
 * <p>
 * Changes from the original: members are tracked by member id, not name; the alert fires once per disconnect
 * instead of every tick; on a relay server any Partybase message counts as a heartbeat, so a separate one is only
 * sent on otherwise quiet ticks. Client thread only, apart from {@link #disconnectedNames}.
 */
@Slf4j
@Singleton
public class HeartbeatModule implements PartybaseModule
{
	static final long TICK_MS = 600;
	/**
	 * A message sent this recently already showed we are connected (just over a tick, since modules handle the tick
	 * in any order): on a relay any message, on RuneLite's party our DPS update, which goes out every tick in combat.
	 */
	private static final long PIGGYBACK_MS = TICK_MS + 100;
	/** IRONMAN varbit values of hardcore ironman and hardcore group ironman. */
	private static final int HARDCORE = 3;
	private static final int HARDCORE_GROUP = 5;

	@Inject
	private Client client;

	@Inject
	private PartyLink party;

	@Inject
	private PartybaseConfig config;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private Notifier notifier;

	/** Member id to when their last heartbeat arrived (epoch ms). Only members who sent one are tracked. */
	private final Map<Long, Long> heard = new ConcurrentHashMap<>();
	/** Members already alerted for the current disconnect. */
	private final Set<Long> alerted = new HashSet<>();
	private volatile Set<String> disconnectedNames = Collections.emptySet();
	private HeartbeatOverlay overlay;
	private Clip sound;

	@Override
	public void startUp(PartybasePlugin plugin)
	{
		party.registerMessage(PartybaseHeartbeat.class);
		overlay = new HeartbeatOverlay(client, this, config);
		overlayManager.add(overlay);
		sound = loadSound();
	}

	@Override
	public void shutDown()
	{
		overlayManager.remove(overlay);
		party.unregisterMessage(PartybaseHeartbeat.class);
		if (sound != null)
		{
			sound.close();
			sound = null;
		}
		reset();
	}

	@Subscribe
	public void onPartybaseHeartbeat(PartybaseHeartbeat e)
	{
		PartybaseMember local = party.getLocalMember();
		if (local != null && e.getMemberId() == local.getMemberId())
		{
			return;
		}
		if (e.isBye())
		{
			heard.remove(e.getMemberId());
		}
		else
		{
			heard.put(e.getMemberId(), System.currentTimeMillis());
		}
	}

	/** A member's DPS update shows they are connected too; while fighting it replaces their heartbeat. */
	@Subscribe
	public void onPartybaseDpsUpdate(PartybaseDpsUpdate e)
	{
		PartybaseMember local = party.getLocalMember();
		if ((local == null || e.getMemberId() != local.getMemberId()) && heard.containsKey(e.getMemberId()))
		{
			heard.put(e.getMemberId(), System.currentTimeMillis());
		}
	}

	@Subscribe
	public void onPartybaseUserPart(PartybaseUserPart e)
	{
		heard.remove(e.getMemberId());
	}

	@Subscribe
	public void onPartybasePartyChanged(PartybasePartyChanged e)
	{
		reset();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (e.getGameState() == GameState.HOPPING || e.getGameState() == GameState.LOGIN_SCREEN)
		{
			sendBye();
		}
	}

	@Subscribe
	public void onGameTick(GameTick e)
	{
		if (!party.isInParty())
		{
			return;
		}
		long now = System.currentTimeMillis();
		long lastSent = party.isRelay() ? party.lastSentMs() : party.lastSentMs(PartybaseDpsUpdate.class);
		if (shouldSend() && now - lastSent >= PIGGYBACK_MS)
		{
			party.send(new PartybaseHeartbeat(false));
		}
		check(now);
	}

	private boolean shouldSend()
	{
		switch (config.heartbeatSend())
		{
			case ON:
				return true;
			case HARDCORE:
				int type = client.getVarbitValue(VarbitID.IRONMAN);
				return type == HARDCORE || type == HARDCORE_GROUP;
			default:
				return false;
		}
	}

	/** Works out who is disconnected now and alerts once for each new one. */
	private void check(long now)
	{
		long after = config.heartbeatTicks() * TICK_MS;
		long until = after + config.heartbeatTimeout() * TICK_MS;
		Set<String> gone = new HashSet<>();
		Set<String> visible = config.heartbeatAllMembers() ? null : visibleNames();
		for (Map.Entry<Long, Long> h : heard.entrySet())
		{
			PartybaseMember m = party.getMemberById(h.getKey());
			long last = Math.max(h.getValue(), party.lastHeardFrom(h.getKey()));
			long silent = now - last;
			if (m == null || !m.isLoggedIn() || silent <= after || silent > until)
			{
				alerted.remove(h.getKey());
				continue;
			}
			String name = m.getDisplayName() == null ? null : Text.toJagexName(m.getDisplayName());
			if (name == null || (visible != null && !visible.contains(name)))
			{
				continue;
			}
			gone.add(name);
			if (alerted.add(h.getKey()))
			{
				alert(name);
			}
		}
		disconnectedNames = Collections.unmodifiableSet(gone);
	}

	private Set<String> visibleNames()
	{
		Set<String> out = new HashSet<>();
		if (client.getTopLevelWorldView() != null)
		{
			client.getTopLevelWorldView().players().forEach(p ->
			{
				if (p != null && p.getName() != null)
				{
					out.add(Text.toJagexName(p.getName()));
				}
			});
		}
		return out;
	}

	private void alert(String name)
	{
		if (config.heartbeatNotify())
		{
			notifier.notify("Party member " + name + " has disconnected!");
		}
		if (config.heartbeatSound())
		{
			if (sound != null)
			{
				FloatControl gain = (FloatControl) sound.getControl(FloatControl.Type.MASTER_GAIN);
				gain.setValue(Math.max(gain.getMinimum(), config.heartbeatVolume() / 2f - 45));
				sound.setFramePosition(0);
				sound.start();
			}
			else
			{
				// the game's own sound when the file can't be played
				client.playSoundEffect(3926);
			}
		}
	}

	/** Disconnected members' names as RuneLite shows them; read by the overlay on its own thread. */
	Set<String> disconnectedNames()
	{
		return disconnectedNames;
	}

	private void sendBye()
	{
		if (party.isInParty() && shouldSend())
		{
			party.send(new PartybaseHeartbeat(true));
		}
	}

	private void reset()
	{
		heard.clear();
		alerted.clear();
		disconnectedNames = Collections.emptySet();
	}

	private static Clip loadSound()
	{
		try (InputStream in = HeartbeatModule.class.getResourceAsStream("offerdeclined.wav"))
		{
			if (in == null)
			{
				return null;
			}
			AudioInputStream stream = AudioSystem.getAudioInputStream(new BufferedInputStream(in));
			Clip clip = AudioSystem.getClip();
			clip.open(stream);
			return clip;
		}
		catch (Exception e)
		{
			log.debug("Partybase: no heartbeat sound, using the game's", e);
			return null;
		}
	}
}
