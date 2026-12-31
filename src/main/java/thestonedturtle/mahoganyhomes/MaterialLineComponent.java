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

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.components.LayoutableRenderableEntity;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TextComponent;

/**
 * A line with a material on the left, and how many the player has and a symbol on the right.
 *
 * <p>A {@link LineComponent} has a single font for its right side, but the symbol needs another one than the numbers.
 */
@RequiredArgsConstructor
@Getter
class MaterialLineComponent implements LayoutableRenderableEntity
{
	private static final int GAP = 3;

	private final String material;
	private final String count;
	private final String symbol;
	private final Color color;

	@Setter
	private Point preferredLocation = new Point();
	@Setter
	private Dimension preferredSize = new Dimension();
	private Rectangle bounds = new Rectangle();

	@Override
	public Dimension render(final Graphics2D graphics)
	{
		final FontMetrics textMetrics = graphics.getFontMetrics();
		// Renders the symbols properly across platforms
		final FontMetrics symbolMetrics = graphics.getFontMetrics(FontManager.getDefaultFont());
		final int symbolWidth = symbol.isEmpty() ? 0 : symbolMetrics.stringWidth(symbol) + GAP;
		final int countX = preferredSize.width - symbolWidth - textMetrics.stringWidth(count);
		final boolean fits = textMetrics.stringWidth(material) + GAP <= countX;

		final LineComponent line = LineComponent.builder()
			.left(material)
			.right(fits ? symbol : (count + " " + symbol).trim())
			.rightColor(color)
			.rightFont(FontManager.getDefaultFont())
			.preferredLocation(preferredLocation)
			.preferredSize(preferredSize)
			.build();
		final Dimension dimension = line.render(graphics);
		bounds = line.getBounds();

		if (fits)
		{
			final TextComponent text = new TextComponent();
			text.setText(count);
			text.setColor(color);
			text.setPosition(new Point(preferredLocation.x + countX,
				preferredLocation.y + Math.max(textMetrics.getHeight(), symbolMetrics.getHeight())));
			text.render(graphics);
		}
		return dimension;
	}
}
