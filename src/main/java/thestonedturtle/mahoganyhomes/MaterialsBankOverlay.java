/*
 * Copyright (c) 2026, FlavorTextGames <https://github.com/FlavorTextGames>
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
package thestonedturtle.mahoganyhomes;

import com.google.common.annotations.VisibleForTesting;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import javax.inject.Inject;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.WidgetItemOverlay;
import net.runelite.client.ui.overlay.components.TextComponent;

/** Shows how many of each material to take, on the items in the bank and group storage. */
class MaterialsBankOverlay extends WidgetItemOverlay
{
	private final MahoganyHomesPlugin plugin;
	private final MahoganyHomesConfig config;
	private final ItemManager itemManager;

	@Inject
	private MaterialsBankOverlay(final MahoganyHomesPlugin plugin, final MahoganyHomesConfig config,
		final ItemManager itemManager)
	{
		this.plugin = plugin;
		this.config = config;
		this.itemManager = itemManager;
		showOnBank();
	}

	@Override
	public Dimension render(final Graphics2D graphics)
	{
		return config.missingMaterialsBankView() && !plugin.getMaterialsToTake().isEmpty() ? super.render(graphics) : null;
	}

	@Override
	public void renderItemOverlay(final Graphics2D graphics, final int itemId, final WidgetItem item)
	{
		// Placeholders count as their item
		final Integer amount = plugin.getMaterialsToTake()
			.get(item.getQuantity() == 0 ? itemManager.canonicalize(itemId) : itemId);
		final String label = getText(amount, plugin.isBankViewOpen());
		if (label == null)
		{
			return;
		}

		graphics.setFont(FontManager.getRunescapeSmallFont());
		final Rectangle bounds = item.getCanvasBounds();
		final TextComponent text = new TextComponent();
		text.setText(label);
		text.setColor(amount > 0 ? Color.RED : Color.GREEN);
		text.setPosition(new Point(bounds.x, bounds.y + bounds.height));
		text.render(graphics);
	}

	@VisibleForTesting
	static String getText(final Integer amount, final boolean viewOpen)
	{
		if (amount == null || (amount == 0 && !viewOpen))
		{
			return null;
		}
		return amount > 0 ? "Take " + amount : "Done";
	}
}
