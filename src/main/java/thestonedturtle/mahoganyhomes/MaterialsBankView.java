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

import com.google.common.base.Strings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.FontID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.SpriteID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.ItemQuantityMode;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import static net.runelite.client.plugins.banktags.BankTagsPlugin.BANK_ITEMS_PER_ROW;
import static net.runelite.client.plugins.banktags.BankTagsPlugin.BANK_ITEM_HEIGHT;
import static net.runelite.client.plugins.banktags.BankTagsPlugin.BANK_ITEM_START_X;
import static net.runelite.client.plugins.banktags.BankTagsPlugin.BANK_ITEM_WIDTH;
import static net.runelite.client.plugins.banktags.BankTagsPlugin.BANK_ITEM_X_PADDING;
import static net.runelite.client.plugins.banktags.BankTagsPlugin.BANK_ITEM_Y_PADDING;
import static net.runelite.client.plugins.banktags.BankTagsPlugin.CONFIG_GROUP;
import net.runelite.client.plugins.banktags.BankTagsService;

/**
 * A temporary view of the bank or group storage, with the current contract's materials in a section above everything
 * else.
 *
 * <p>It lasts until the bank is closed, even once the player has enough, so that items don't move while they're being
 * clicked. Searching, or viewing a tab or all items, leaves it.
 *
 * <p>The game places every item again each time it builds the bank. This only moves them afterwards, so each one stays
 * in its own slot and clicking or dragging it works as usual.
 *
 * <p>Must only be used from the client thread.
 */
class MaterialsBankView
{
	private static final String REMEMBERED_TAB_KEY = "tab";
	private static final String OTHER_ITEMS = "Non-contract items";
	private static final int LINE_HEIGHT = 2;
	private static final int TITLE_MARGIN = 5;
	private static final int TITLE_HEIGHT = 15;
	private static final int TITLE_COLOR = 0xE4D8A2;
	private static final int PLACEHOLDER_OPACITY = 120;
	// The place of the height in the arguments of the script that finishes building each, from the end
	private static final int BANK_HEIGHT_ARGUMENT = 9;
	private static final int STORAGE_HEIGHT_ARGUMENT = 3;
	private static final int POTION_STORE_TAB = 15;

	private final Client client;
	private final ConfigManager configManager;
	private final ItemManager itemManager;
	private final BankTagsService bankTags;

	private boolean open;
	private String title;
	private List<Integer> materials = Collections.emptyList();
	// Whether the bank was being searched, or showing a tab made by a plugin, when last built
	private boolean searching;
	// Added after the game's own widgets, and removed before the bank is built again
	private final List<Widget> added = new ArrayList<>();
	// The tab Bank Tags will open next time
	private String rememberedTab;

	@Inject
	MaterialsBankView(final Client client, final ConfigManager configManager, final ItemManager itemManager,
		final BankTagsService bankTags)
	{
		this.client = client;
		this.configManager = configManager;
		this.itemManager = itemManager;
		this.bankTags = bankTags;
	}

	boolean isOpen()
	{
		return open;
	}

	/** Shows this view the next time group storage is built. */
	void openGroupStorage(final String title, final Collection<Integer> materials)
	{
		rememberedTab = null;
		// It opens where it was last scrolled to, which the game keeps here for several interfaces
		client.setVarcIntValue(VarClientID.RAIDS_SCROLL, 0);
		open(title, materials);
	}

	/** Shows this view the next time the bank is built. */
	void openBank(final String title, final Collection<Integer> materials)
	{
		if (client.getVarbitValue(VarbitID.BANK_CURRENTTAB) == POTION_STORE_TAB)
		{
			// Only the server can close it, and depositing doesn't work with it left open behind this view
			return;
		}

		// Bank Tags forgets the player's tab when it's closed, but it should still open next time
		rememberedTab = getRememberedTab();
		if (bankTags.getActiveTag() != null || !Strings.isNullOrEmpty(rememberedTab))
		{
			bankTags.closeBankTag();
			restoreRememberedTab();
		}
		// All items, rather than a numbered tab
		client.setVarbit(VarbitID.BANK_CURRENTTAB, 0);
		// The bank opens where it was last scrolled to
		client.setVarcIntValue(VarClientID.BANK_SCROLLPOS, 0);
		// Last, since closing a tag builds an open bank again
		open(title, materials);
	}

	private void open(final String title, final Collection<Integer> materials)
	{
		this.title = title;
		this.materials = new ArrayList<>(materials);
		open = true;
	}

	/** Stops showing this view, the next time the bank or group storage is built. */
	void close()
	{
		if (open && bankTags.getActiveTag() == null && Strings.isNullOrEmpty(getRememberedTab()))
		{
			// The player left this view, not their own tab
			restoreRememberedTab();
		}
		open = false;
	}

	/** Builds the bank or group storage again, if it's open. */
	void rebuild()
	{
		removeAdded();
		for (final int id : new int[]{InterfaceID.Bankmain.ITEMS, InterfaceID.SharedBank.ITEMS})
		{
			final Widget items = client.getWidget(id);
			final Object[] build = items == null || items.isHidden() ? null : items.getOnInvTransmitListener();
			if (build != null)
			{
				client.createScriptEventBuilder(build).setSource(items).build().run();
			}
		}
	}

	void setSearching(final boolean searching)
	{
		this.searching = searching;
	}

	/** Called before the bank or group storage is built. Bank Tags would use the added widgets as its own. */
	void onBuilding()
	{
		removeAdded();
	}

	/** Called once the bank's items are in place, just before the script that finishes building it. */
	void arrangeBank()
	{
		if (searching || bankTags.getActiveTag() != null || client.getVarbitValue(VarbitID.BANK_CURRENTTAB) != 0)
		{
			close();
		}

		final Widget items = client.getWidget(InterfaceID.Bankmain.ITEMS);
		if (open && items != null)
		{
			setHeight(BANK_HEIGHT_ARGUMENT, arrange(items, BANK_ITEM_START_X, BANK_ITEM_WIDTH + BANK_ITEM_X_PADDING,
				BANK_ITEM_HEIGHT + BANK_ITEM_Y_PADDING));
		}
	}

	/** Called once the items in group storage are in place, just before the script that sets its size. */
	void arrangeGroupStorage()
	{
		if (searching)
		{
			close();
		}

		final Widget items = client.getWidget(InterfaceID.SharedBank.ITEMS);
		if (open && items != null)
		{
			// The same spacing as the game's, which depends on the width
			final int spacing = (items.getWidth() - BANK_ITEMS_PER_ROW * BANK_ITEM_WIDTH) / (BANK_ITEMS_PER_ROW - 1)
				+ BANK_ITEM_WIDTH;
			setHeight(STORAGE_HEIGHT_ARGUMENT, arrange(items, 0, spacing, spacing));
		}
	}

	/** Changes the height to scroll through, in the arguments of the script about to run. */
	private void setHeight(final int argument, final int height)
	{
		client.getIntStack()[client.getIntStackSize() - argument] = height;
	}

	/** Places the items in their sections, and returns the height of it all. */
	private int arrange(final Widget parent, final int left, final int columnWidth, final int rowHeight)
	{
		final List<Widget> others = new ArrayList<>();
		for (final Widget widget : parent.getChildren())
		{
			if (widget == null || widget.isSelfHidden())
			{
				continue;
			}
			if (widget.getItemId() > -1 && widget.getItemId() != ItemID.BLANKOBJECT)
			{
				others.add(widget);
			}
			else
			{
				// An empty slot, or the line or name between two tabs
				widget.setHidden(true);
			}
		}
		// The bank shows its last slots first
		others.sort(Comparator.comparingInt(Widget::getOriginalY).thenComparingInt(Widget::getOriginalX));

		final List<Widget> contract = new ArrayList<>();
		for (final int itemId : materials)
		{
			final int before = contract.size();
			// Placeholders count as their item
			others.stream()
				.filter(widget -> itemManager.canonicalize(widget.getItemId()) == itemId)
				.forEach(contract::add);
			if (contract.size() == before)
			{
				contract.add(addMissingItem(parent, itemId));
			}
		}
		others.removeAll(contract);
		contract.stream()
			.filter(widget -> widget.getItemQuantity() == 0)
			.forEach(widget -> widget.setItemQuantityMode(ItemQuantityMode.ALWAYS));

		final int width = BANK_ITEMS_PER_ROW * columnWidth;
		int y = addTitle(parent, title, left, 0, width);
		y = place(contract, left, y, columnWidth, rowHeight);
		if (!others.isEmpty())
		{
			y = addTitle(parent, OTHER_ITEMS, left, y, width);
			y = place(others, left, y, columnWidth, rowHeight);
		}
		return y;
	}

	private static int place(final List<Widget> widgets, final int left, final int top, final int columnWidth,
		final int rowHeight)
	{
		for (int i = 0; i < widgets.size(); i++)
		{
			final Widget widget = widgets.get(i);
			widget.setOriginalX(left + i % BANK_ITEMS_PER_ROW * columnWidth);
			widget.setOriginalY(top + i / BANK_ITEMS_PER_ROW * rowHeight);
			widget.revalidate();
		}
		return top + (widgets.size() + BANK_ITEMS_PER_ROW - 1) / BANK_ITEMS_PER_ROW * rowHeight;
	}

	private int addTitle(final Widget parent, final String title, final int x, final int y, final int width)
	{
		final Widget line = add(parent, WidgetType.GRAPHIC, x, y, width, LINE_HEIGHT);
		line.setSpriteId(SpriteID.TRADEBACKING_DARK);
		line.revalidate();

		final Widget text = add(parent, WidgetType.TEXT, x, y + TITLE_MARGIN, width, TITLE_HEIGHT);
		text.setText(title);
		text.setFontId(FontID.PLAIN_11);
		text.setTextColor(TITLE_COLOR);
		text.setTextShadowed(true);
		text.revalidate();
		return y + TITLE_MARGIN + TITLE_HEIGHT;
	}

	/** Looks like a placeholder, so it's clear that there are none. */
	private Widget addMissingItem(final Widget parent, final int itemId)
	{
		final Widget item = add(parent, WidgetType.GRAPHIC, 0, 0, BANK_ITEM_WIDTH, BANK_ITEM_HEIGHT);
		item.setItemId(itemId);
		item.setItemQuantity(0);
		item.setOpacity(PLACEHOLDER_OPACITY);
		return item;
	}

	private Widget add(final Widget parent, final int type, final int x, final int y, final int width, final int height)
	{
		final Widget widget = parent.createChild(-1, type);
		widget.setOriginalX(x);
		widget.setOriginalY(y);
		widget.setOriginalWidth(width);
		widget.setOriginalHeight(height);
		added.add(widget);
		return widget;
	}

	private void removeAdded()
	{
		if (added.isEmpty())
		{
			return;
		}
		final Widget first = added.get(0);
		final Widget parent = first.getParent();
		// They're already gone if the bank was opened again
		if (parent != null && parent.getChild(first.getIndex()) == first)
		{
			parent.setChildren(Arrays.copyOf(parent.getChildren(), first.getIndex()));
		}
		added.clear();
	}

	private void restoreRememberedTab()
	{
		if (!Strings.isNullOrEmpty(rememberedTab))
		{
			configManager.setConfiguration(CONFIG_GROUP, REMEMBERED_TAB_KEY, rememberedTab);
		}
	}

	private String getRememberedTab()
	{
		return configManager.getConfiguration(CONFIG_GROUP, REMEMBERED_TAB_KEY);
	}
}
