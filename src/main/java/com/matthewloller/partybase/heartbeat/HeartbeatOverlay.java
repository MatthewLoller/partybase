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
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.WorldView;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayUtil;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.Text;

/** The disconnect icon over each party member who stopped sending heartbeats (ported from Party Heartbeat). */
class HeartbeatOverlay extends Overlay
{
	private final Client client;
	private final HeartbeatModule module;
	private final PartybaseConfig config;
	private final Map<HeartbeatIconSize, BufferedImage> icons = new EnumMap<>(HeartbeatIconSize.class);

	HeartbeatOverlay(Client client, HeartbeatModule module, PartybaseConfig config)
	{
		this.client = client;
		this.module = module;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		Set<String> gone = module.disconnectedNames();
		WorldView wv = client.getTopLevelWorldView();
		if (!config.heartbeatOverlay() || gone.isEmpty() || wv == null)
		{
			return null;
		}
		BufferedImage icon = icon(config.heartbeatIconSize());
		for (Player p : wv.players())
		{
			if (p != null && p.getName() != null && gone.contains(Text.toJagexName(p.getName())))
			{
				Point at = p.getCanvasImageLocation(icon, p.getLogicalHeight() / 2);
				if (at != null)
				{
					OverlayUtil.renderImageLocation(graphics, at, icon);
				}
			}
		}
		return null;
	}

	private BufferedImage icon(HeartbeatIconSize size)
	{
		return icons.computeIfAbsent(size,
				s -> ImageUtil.loadImageResource(HeartbeatOverlay.class, "icon" + s.pixels + ".png"));
	}
}
