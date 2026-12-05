/*
 * Copyright (c) 2026, ocean <https://github.com/oshaunbeck>
 * Copyright (c) 2026, willzero123 <willzerodev@gmail.com>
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
package com.matthewloller.partybase.pings;

import com.google.common.base.Strings;
import com.google.inject.Injector;
import com.matthewloller.partybase.PartybaseConfig;
import com.matthewloller.partybase.PartybaseModule;
import com.matthewloller.partybase.PartybasePlugin;
import com.matthewloller.partybase.party.PartyLink;
import com.matthewloller.partybase.party.PartybaseMember;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.SwingUtilities;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.FocusChanged;
import net.runelite.api.events.GameStateChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.input.KeyManager;
import net.runelite.client.input.MouseAdapter;
import net.runelite.client.input.MouseManager;
import net.runelite.client.plugins.party.messages.TilePing;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.HotkeyListener;

@Slf4j
/**
 * League of Legends style pings (ported from Better Pings): hold the ping hotkey (Alt) and click a tile to open a
 * wheel, then drag to Danger or a prayer call. Pings go to the party through PartyLink, so they work on RuneLite's
 * party and on a relay server.
 */
@Singleton
public class PingModule implements PartybaseModule
{
	static final int WHEEL_RADIUS = 88;
	static final int WHEEL_DEAD_ZONE = 30;

	// guards against a single gesture ever double-firing; not a spam limiter
	private static final long SEND_COOLDOWN_MS = 150;
	private static final int MAX_ACTIVE_PINGS = 32;
	private static final String UNKNOWN_MEMBER_NAME = "<unknown>";

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private PartyLink party;

	/** Makes the overlays in startUp: they need this module, so they can't be injected into it. */
	@Inject
	private Injector injector;

	@Inject
	private KeyManager keyManager;

	@Inject
	private MouseManager mouseManager;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private ChatMessageManager chatMessageManager;

	@Inject
	private PartybaseConfig config;

	@Inject
	private PingSounds pingSounds;

	private PingWheelOverlay wheelOverlay;
	private PingSceneOverlay sceneOverlay;
	private PingMinimapOverlay minimapOverlay;

	@Getter
	private final List<ActivePing> activePings = Collections.synchronizedList(new ArrayList<>());

	/**
	 * The open ping wheel, or null when closed. Written on the AWT thread,
	 * read on the client thread by the overlay.
	 */
	@Getter
	private volatile WheelSession wheelSession;

	private volatile boolean hotkeyDown;
	private boolean consumeNextClick;
	private long lastSendAt;
	private final Map<String, Long> lastAlertAt = new HashMap<>();

	private final HotkeyListener hotkeyListener = new HotkeyListener(() -> config.pingHotkey())
	{
		@Override
		public void hotkeyPressed()
		{
			hotkeyDown = true;

			if (config.hotkeyOnlyWheel() && wheelSession == null && client.getGameState() == GameState.LOGGED_IN)
			{
				Tile tile = client.getSelectedSceneTile();
				net.runelite.api.Point mouse = client.getMouseCanvasPosition();
				if (tile != null && mouse != null && mouse.getX() != -1)
				{
					wheelSession = new WheelSession(new Point(mouse.getX(), mouse.getY()), tile.getWorldLocation(), true);
				}
			}
		}

		@Override
		public void hotkeyReleased()
		{
			hotkeyDown = false;

			WheelSession session = wheelSession;
			if (session != null && session.keyOnly)
			{
				wheelSession = null;

				PingType selected = hoveredType(session.center, session.getDrag());
				if (selected == null)
				{
					selected = config.quickPing().getPingType();
				}
				if (selected != null)
				{
					sendPing(selected, session.target);
				}
			}
		}

		@Override
		public void focusLost()
		{
			// alt-tab and the like: close the wheel without pinging, before
			// super's focusLost invokes hotkeyReleased
			WheelSession session = wheelSession;
			if (session != null && session.keyOnly)
			{
				wheelSession = null;
			}
			super.focusLost();
		}
	};

	private final MouseAdapter mouseAdapter = new MouseAdapter()
	{
		@Override
		public MouseEvent mousePressed(MouseEvent e)
		{
			if (e.isConsumed())
			{
				return e;
			}

			consumeNextClick = false;

			WheelSession session = wheelSession;
			if (session != null)
			{
				if (session.keyOnly)
				{
					// keyboard-opened wheel: clicks pass through untouched so
					// pinging never blocks movement
					return e;
				}
				// a second button while the wheel is open cancels it
				if (!SwingUtilities.isLeftMouseButton(e))
				{
					wheelSession = null;
				}
				consumeNextClick = true;
				e.consume();
				return e;
			}

			if (hotkeyDown && !config.hotkeyOnlyWheel()
				&& SwingUtilities.isLeftMouseButton(e) && client.getGameState() == GameState.LOGGED_IN)
			{
				Tile tile = client.getSelectedSceneTile();
				if (tile != null)
				{
					wheelSession = new WheelSession(e.getPoint(), tile.getWorldLocation(), false);
					consumeNextClick = true;
					e.consume();
				}
			}

			return e;
		}

		@Override
		public MouseEvent mouseDragged(MouseEvent e)
		{
			WheelSession session = wheelSession;
			if (session != null)
			{
				session.setDrag(e.getPoint());
				if (!session.keyOnly)
				{
					e.consume();
				}
			}
			return e;
		}

		@Override
		public MouseEvent mouseMoved(MouseEvent e)
		{
			WheelSession session = wheelSession;
			if (session != null)
			{
				session.setDrag(e.getPoint());
			}
			return e;
		}

		@Override
		public MouseEvent mouseReleased(MouseEvent e)
		{
			WheelSession session = wheelSession;
			if (session != null && !session.keyOnly && SwingUtilities.isLeftMouseButton(e))
			{
				wheelSession = null;

				PingType selected = hoveredType(session.center, session.getDrag());
				if (selected == null)
				{
					selected = config.quickPing().getPingType();
				}
				if (selected != null)
				{
					sendPing(selected, session.target);
				}
				e.consume();
			}
			return e;
		}

		@Override
		public MouseEvent mouseClicked(MouseEvent e)
		{
			// swallow the click event paired with a press/release we consumed
			if (consumeNextClick)
			{
				consumeNextClick = false;
				e.consume();
			}
			return e;
		}
	};

	@Override
	public void startUp(PartybasePlugin plugin)
	{
		wheelOverlay = injector.getInstance(PingWheelOverlay.class);
		sceneOverlay = injector.getInstance(PingSceneOverlay.class);
		minimapOverlay = injector.getInstance(PingMinimapOverlay.class);
		party.registerMessage(PartybasePing.class);
		overlayManager.add(sceneOverlay);
		overlayManager.add(minimapOverlay);
		overlayManager.add(wheelOverlay);
		keyManager.registerKeyListener(hotkeyListener);
		mouseManager.registerMouseListener(mouseAdapter);
	}

	@Override
	public void shutDown()
	{
		party.unregisterMessage(PartybasePing.class);
		overlayManager.remove(sceneOverlay);
		overlayManager.remove(minimapOverlay);
		overlayManager.remove(wheelOverlay);
		keyManager.unregisterKeyListener(hotkeyListener);
		mouseManager.unregisterMouseListener(mouseAdapter);
		wheelSession = null;
		hotkeyDown = false;
		activePings.clear();
		synchronized (lastAlertAt)
		{
			lastAlertAt.clear();
		}
	}

	@Subscribe
	public void onFocusChanged(FocusChanged event)
	{
		if (!event.isFocused())
		{
			hotkeyDown = false;
			wheelSession = null;
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		GameState state = event.getGameState();
		if (state == GameState.LOGIN_SCREEN || state == GameState.HOPPING)
		{
			wheelSession = null;
			activePings.clear();
		}
	}

	@Subscribe
	public void onPartybasePing(PartybasePing ping)
	{
		if (ping.getPingType() == null || ping.getPoint() == null)
		{
			// message from a newer plugin version with an unknown ping type
			return;
		}

		PartybaseMember local = party.getLocalMember();
		if (local != null && ping.getMemberId() == local.getMemberId())
		{
			// our own ping echoed back; it was already shown on send
			return;
		}

		PartybaseMember member = party.getMemberById(ping.getMemberId());
		String name = member != null && !Strings.isNullOrEmpty(member.getDisplayName())
			&& !UNKNOWN_MEMBER_NAME.equals(member.getDisplayName())
			? member.getDisplayName()
			: "Party member";

		if (!config.instancePings())
		{
			addPing(ping.getPingType(), ping.getPoint(), name, false);
			return;
		}
		// arrives on the websocket thread; finding our copy of the instance reads the scene, which only the client
		// thread may do (reading it here threw, and the exception dropped the RuneLite party connection)
		clientThread.invokeLater(() -> addPing(ping.getPingType(), localCopy(ping.getTemplate(), ping.getPoint()), name,
			false));
	}

	private void sendPing(PingType type, WorldPoint point)
	{
		long now = System.currentTimeMillis();
		if (now - lastSendAt < SEND_COOLDOWN_MS)
		{
			return;
		}
		lastSendAt = now;

		// show it locally right away; the party echo of this message is skipped
		addPing(type, point, localName(), true);

		if (party.isInParty())
		{
			party.send(new PartybasePing(type, point, templateOf(point)));
			// RuneLite's own tile ping only exists on RuneLite's party
			if (config.vanillaFallback() && !party.isRelay())
			{
				party.send(new TilePing(point));
			}
		}
	}

	/**
	 * The ping's tile in instance template coordinates, or null outside instances (ported from Instance Party Pings,
	 * BSD 2-Clause, Copyright (c) 2026, willzero123).
	 */
	private WorldPoint templateOf(WorldPoint point)
	{
		WorldView wv = client.getTopLevelWorldView();
		if (wv == null || !wv.isInstance())
		{
			return null;
		}
		LocalPoint lp = LocalPoint.fromWorld(wv, point);
		return lp == null ? null : WorldPoint.fromLocalInstance(client, lp, point.getPlane());
	}

	/**
	 * Where a received ping goes here: its template tile in our copy of the instance (the copy on our plane closest
	 * to us), or the sender's own tile when there is no template or we are not in that instance.
	 */
	private WorldPoint localCopy(WorldPoint template, WorldPoint fallback)
	{
		WorldView wv = client.getTopLevelWorldView();
		Player me = client.getLocalPlayer();
		if (template == null || wv == null || !wv.isInstance() || me == null)
		{
			return fallback;
		}
		Collection<WorldPoint> copies = WorldPoint.toLocalInstance(wv, template);
		WorldPoint here = me.getWorldLocation();
		WorldPoint best = null;
		for (WorldPoint p : copies)
		{
			if (p.getPlane() == wv.getPlane() && (best == null || p.distanceTo2D(here) < best.distanceTo2D(here)))
			{
				best = p;
			}
		}
		return best != null ? best : fallback;
	}

	private String localName()
	{
		PartybaseMember local = party.getLocalMember();
		if (local != null && !Strings.isNullOrEmpty(local.getDisplayName())
			&& !UNKNOWN_MEMBER_NAME.equals(local.getDisplayName()))
		{
			return local.getDisplayName();
		}

		Player player = client.getLocalPlayer();
		return player != null && player.getName() != null ? player.getName() : "You";
	}

	private void addPing(PingType type, WorldPoint point, String memberName, boolean self)
	{
		long now = System.currentTimeMillis();
		long expiresAt = now + config.pingDuration() * 1000L;

		boolean refreshed = false;
		synchronized (activePings)
		{
			for (ActivePing existing : activePings)
			{
				if (existing.getType() == type && existing.getPoint().equals(point)
					&& existing.getMemberName().equals(memberName))
				{
					// same ping again: re-pulse it instead of stacking another copy
					existing.refresh(now, expiresAt);
					refreshed = true;
					break;
				}
			}

			if (!refreshed)
			{
				while (activePings.size() >= MAX_ACTIVE_PINGS)
				{
					activePings.remove(0);
				}
				activePings.add(new ActivePing(type, point, memberName, self, now, expiresAt));
			}
		}

		alert(type, memberName);
	}

	private void alert(PingType type, String memberName)
	{
		int cooldownMs = config.alertCooldown();
		if (cooldownMs > 0)
		{
			long now = System.currentTimeMillis();
			synchronized (lastAlertAt)
			{
				Long last = lastAlertAt.get(memberName);
				if (last != null && now - last < cooldownMs)
				{
					return;
				}
				lastAlertAt.put(memberName, now);
			}
		}

		if (config.chatLines())
		{
			chatMessageManager.queue(QueuedMessage.builder()
				.type(ChatMessageType.GAMEMESSAGE)
				.runeLiteFormattedMessage(new ChatMessageBuilder()
				.append(type.getColor(), "[Ping] ")
				.append(memberName)
				.append(": ")
				.append(type.getColor(), type.getChatText())
				.build())
				.build());
		}

		if (config.playSounds())
		{
			pingSounds.play(type, config.soundVolume());
		}
	}

	/**
	 * Maps a drag position to a wheel segment; null inside the dead zone.
	 * Segment 0 is centered on top, continuing clockwise in enum order; the
	 * wheel divides evenly among however many ping types exist.
	 */
	static PingType hoveredType(Point center, Point drag)
	{
		int dx = drag.x - center.x;
		int dy = drag.y - center.y;
		if (dx * dx + dy * dy < WHEEL_DEAD_ZONE * WHEEL_DEAD_ZONE)
		{
			return null;
		}

		PingType[] types = PingType.values();
		double segment = 360.0 / types.length;
		double angle = Math.toDegrees(Math.atan2(dy, dx)); // 0 = east, clockwise positive
		int index = (int) Math.floor((((angle + 90 + segment / 2) % 360) + 360) % 360 / segment);
		return types[index];
	}

	static class WheelSession
	{
		final Point center;
		final WorldPoint target;
		final boolean keyOnly; // opened by the hotkey alone (vs hotkey+click)
		private volatile Point drag;

		WheelSession(Point center, WorldPoint target, boolean keyOnly)
		{
			this.center = center;
			this.target = target;
			this.keyOnly = keyOnly;
			this.drag = center;
		}

		Point getDrag()
		{
			return drag;
		}

		void setDrag(Point drag)
		{
			this.drag = drag;
		}
	}
}
