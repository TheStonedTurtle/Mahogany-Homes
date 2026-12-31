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

import com.google.inject.Guice;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.ItemContainer;
import net.runelite.api.ItemID;
import net.runelite.api.Player;
import net.runelite.api.ScriptEvent;
import net.runelite.api.ScriptEventBuilder;
import net.runelite.api.ScriptID;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.ItemQuantityMode;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.banktags.BankTagsService;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Before;
import org.junit.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The plugin leading an account with a saved expert contract for Jess (14 - 15 planks, 0 - 1 steel bars). */
public class MissingMaterialsTest
{
	private static final WorldPoint HOME = Home.JESS.getLocation();
	private static final WorldPoint AWAY = new WorldPoint(2990, 3365, 0);
	private static final WorldPoint BANK = new WorldPoint(2655, 3283, 0);
	private static final WorldPoint NEAR_BANK = new WorldPoint(2655 + 64, 3283, 0);
	private static final int PLACEHOLDER = 99999;
	private static final int EMPTY_SLOT = 6512;

	private final Client client = mock(Client.class);
	private final Player player = mock(Player.class);
	private final ItemContainer inventory = mock(ItemContainer.class);
	private final ConfigManager configManager = mock(ConfigManager.class);
	private final EventBus eventBus = mock(EventBus.class);
	private final ItemManager itemManager = mock(ItemManager.class);
	private final ClientThread clientThread = mock(ClientThread.class);
	private final BankTagsService bankTags = mock(BankTagsService.class);
	private Widget bankItems;
	private Widget storageItems;
	private int currentTab;
	private final int[] stack = new int[20];
	private final List<PluginMessage> sent = new ArrayList<>();
	private MahoganyHomesPlugin plugin;
	private MahoganyHomesConfig config;
	private WorldPoint arrow;
	// Settings turned off, by method name
	private final Set<String> off = new HashSet<>();
	private String activeTag;
	private String rememberedTab = "gear";
	// A route shown that the plugin didn't ask for
	private WorldPoint otherRoute;

	@Before
	public void setUp()
	{
		doAnswer(call ->
		{
			call.<Runnable>getArgument(0).run();
			return null;
		}).when(clientThread).invoke(any(Runnable.class));
		doAnswer(call ->
		{
			final PluginMessage message = call.getArgument(0);
			if ("getTarget".equals(message.getName()))
			{
				final Map<String, Object> current = new HashMap<>();
				current.put("id", message.getData().get("id"));
				current.put("set", otherRoute != null);
				current.put("target", Collections.singletonList(otherRoute));
				plugin.onPluginMessage(new PluginMessage("shortestpath", "currentTarget", current));
				return null;
			}
			return sent.add(message);
		}).when(eventBus).post(any());

		config = new MahoganyHomesConfig()
		{
			@Override
			public boolean useShortestPath()
			{
				return !off.contains("useShortestPath");
			}

			@Override
			public boolean missingMaterialsRoute()
			{
				return !off.contains("missingMaterialsRoute");
			}

			@Override
			public boolean missingMaterialsCounts()
			{
				return !off.contains("missingMaterialsCounts");
			}

			@Override
			public boolean missingMaterialsBankView()
			{
				return !off.contains("missingMaterialsBankView");
			}

			@Override
			public boolean checkSupplies()
			{
				return !off.contains("checkSupplies");
			}

			@Override
			public boolean worldMapIcon()
			{
				return false;
			}
		};

		doAnswer(call ->
		{
			call.<Runnable>getArgument(0).run();
			return null;
		}).when(clientThread).invokeLater(any(Runnable.class));
		doAnswer(call ->
		{
			activeTag = null;
			rememberedTab = "";
			if (bankItems != null && bankItems.getOnInvTransmitListener() != null)
			{
				// The bank is open
				buildBank();
			}
			return null;
		}).when(bankTags).closeBankTag();
		when(bankTags.getActiveTag()).thenAnswer(call -> activeTag);
		when(configManager.getConfiguration("banktags", "tab")).thenAnswer(call -> rememberedTab);
		doAnswer(call -> rememberedTab = call.getArgument(2))
			.when(configManager).setConfiguration(eq("banktags"), eq("tab"), anyString());
		when(client.getWidget(InterfaceID.Bankmain.ITEMS)).thenAnswer(call -> bankItems);
		when(client.getWidget(InterfaceID.SharedBank.ITEMS)).thenAnswer(call -> storageItems);
		doAnswer(call -> currentTab = call.getArgument(1)).when(client).setVarbit(eq(VarbitID.BANK_CURRENTTAB), anyInt());
		when(client.getVarbitValue(VarbitID.BANK_CURRENTTAB)).thenAnswer(call -> currentTab);
		when(client.getIntStack()).thenReturn(stack);
		when(client.getIntStackSize()).thenReturn(stack.length);
		when(itemManager.canonicalize(anyInt()))
			.thenAnswer(call -> call.<Integer>getArgument(0) == PLACEHOLDER ? ItemID.MAHOGANY_PLANK : call.getArgument(0));

		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getAccountHash()).thenReturn(1L);
		when(client.getLocalPlayer()).thenReturn(player);
		when(client.getItemContainer(InventoryID.INVENTORY.getId())).thenReturn(inventory);
		when(player.getWorldLocation()).thenReturn(AWAY);
		when(configManager.getConfiguration("MahoganyHomes.1", MahoganyHomesConfig.HOME_KEY)).thenReturn("Jess");
		when(configManager.getConfiguration("MahoganyHomes.1", MahoganyHomesConfig.TIER_KEY)).thenReturn("4");

		plugin = Guice.createInjector(binder ->
		{
			binder.bind(Client.class).toInstance(client);
			binder.bind(ClientThread.class).toInstance(clientThread);
			binder.bind(ConfigManager.class).toInstance(configManager);
			binder.bind(MahoganyHomesConfig.class).toInstance(config);
			binder.bind(OverlayManager.class).toInstance(mock(OverlayManager.class));
			binder.bind(MahoganyHomesOverlay.class).toInstance(mock(MahoganyHomesOverlay.class));
			binder.bind(MahoganyHomesHighlightOverlay.class).toInstance(mock(MahoganyHomesHighlightOverlay.class));
			binder.bind(MaterialsBankOverlay.class).toInstance(mock(MaterialsBankOverlay.class));
			binder.bind(ItemManager.class).toInstance(itemManager);
			binder.bind(BankTagsService.class).toInstance(bankTags);
			binder.bind(TeleportItemOverlay.class).toInstance(mock(TeleportItemOverlay.class));
			binder.bind(WorldMapPointManager.class).toInstance(mock(WorldMapPointManager.class));
			binder.bind(EventBus.class).toInstance(eventBus);
		}).getInstance(MahoganyHomesPlugin.class);
	}

	/** A widget that keeps what it's set to, with the given item. */
	private static Widget widget(final int itemId, final int quantity, final int x, final int y)
	{
		final Map<String, Object> state = new HashMap<>();
		final List<Widget> children = new ArrayList<>();
		final Widget widget = mock(Widget.class, call ->
		{
			final String name = call.getMethod().getName();
			switch (name)
			{
				case "createChild":
					final Widget child = widget(-1, 0, 0, 0);
					addChild((Widget) call.getMock(), children, child);
					return child;
				case "getChild":
					final int index = call.getArgument(0);
					return index < children.size() ? children.get(index) : null;
				case "getChildren":
					return children.toArray(new Widget[0]);
				case "setChildren":
					final Widget[] kept = call.getArgument(0);
					children.clear();
					Collections.addAll(children, kept);
					return null;
				case "isSelfHidden":
				case "isHidden":
					return state.getOrDefault("Hidden", false);
				case "toString":
					return "widget " + state;
			}
			if (name.startsWith("set"))
			{
				state.put(name.substring(3), call.getArgument(0));
				return call.getMock();
			}
			final Object value = name.startsWith("get") ? state.get(name.substring(3)) : null;
			return value == null ? RETURNS_DEFAULTS.answer(call) : value;
		});
		state.put("ItemId", itemId);
		state.put("ItemQuantity", quantity);
		state.put("OriginalX", x);
		state.put("OriginalY", y);
		return widget;
	}

	private static void addChild(final Widget parent, final List<Widget> children, final Widget child)
	{
		when(child.getIndex()).thenReturn(children.size());
		when(child.getParent()).thenReturn(parent);
		children.add(child);
	}

	/** A bank with the items in one row, then an empty slot and a line between tabs. */
	private static Widget itemsWidget(final int... items)
	{
		final Widget parent = widget(-1, 0, 0, 0);
		final List<Widget> children = new ArrayList<>();
		for (int i = 0; i < items.length; i++)
		{
			addChild(parent, children, widget(items[i], items[i] == PLACEHOLDER ? 0 : 50, 51 + 48 * i, 0));
		}
		addChild(parent, children, widget(EMPTY_SLOT, 1, 51, 36));
		addChild(parent, children, widget(-1, 0, 51, 40));
		parent.setChildren(children.toArray(new Widget[0]));
		return parent;
	}

	private void buildBank()
	{
		plugin.onScriptPreFired(new ScriptPreFired(ScriptID.BANKMAIN_BUILD));
		finishSearching(false);
		plugin.onScriptPreFired(new ScriptPreFired(ScriptID.BANKMAIN_FINISHBUILDING));
	}

	private void finishSearching(final boolean searching)
	{
		stack[stack.length - 1] = searching ? 1 : 0;
		plugin.onScriptPostFired(new ScriptPostFired(ScriptID.BANKMAIN_SEARCHING));
	}

	private void openBank(final int... items)
	{
		bankItems = itemsWidget(items);
		plugin.onScriptPreFired(new ScriptPreFired(ScriptID.BANKMAIN_INIT));
		buildBank();
	}

	private void openGroupStorage(final int... items)
	{
		storageItems = itemsWidget(items);
		when(storageItems.getWidth()).thenReturn(400);
		plugin.onScriptPreFired(new ScriptPreFired(5264));
		buildGroupStorage();
	}

	private void buildGroupStorage()
	{
		plugin.onScriptPreFired(new ScriptPreFired(ScriptID.GROUP_IRONMAN_STORAGE_BUILD));
		finishSearching(false);
		plugin.onScriptPreFired(new ScriptPreFired(5270));
	}

	private static String describe(final Widget child)
	{
		final String what = child.getText() != null && !child.getText().isEmpty() ? child.getText()
			: child.getItemId() > -1 ? child.getItemId() + "x" + child.getItemQuantity() : "line";
		return what + "@" + child.getOriginalX() + "," + child.getOriginalY();
	}

	/** Everything visible, from top to bottom. */
	private static List<String> shown(final Widget parent)
	{
		return Arrays.stream(parent.getChildren())
			.filter(child -> !child.isSelfHidden())
			.sorted(Comparator.comparingInt(Widget::getOriginalY).thenComparingInt(Widget::getOriginalX))
			.map(MissingMaterialsTest::describe)
			.collect(Collectors.toList());
	}

	private void changeSetting(final String key)
	{
		final ConfigChanged change = new ConfigChanged();
		change.setGroup(MahoganyHomesConfig.GROUP_NAME);
		change.setKey(key);
		plugin.onConfigChanged(change);
	}

	private void carry(final int planks, final int steelBars)
	{
		when(inventory.count(ItemID.MAHOGANY_PLANK)).thenReturn(planks);
		when(inventory.count(ItemID.STEEL_BAR)).thenReturn(steelBars);
	}

	private void tick()
	{
		plugin.onGameTick(new GameTick());
	}

	private void ticks(final int count)
	{
		for (int i = 0; i < count; i++)
		{
			tick();
		}
	}

	private PluginMessage last()
	{
		return sent.get(sent.size() - 1);
	}

	private void answerWithBank()
	{
		assertEquals("query", last().getName());
		final Map<String, Object> result = new HashMap<>();
		result.put("id", last().getData().get("id"));
		result.put("reached", true);
		result.put("targetStatus", "BANK");
		result.put("path", Collections.singletonList(BANK));
		plugin.onPluginMessage(new PluginMessage("shortestpath", "result", result));
		assertEquals("path", last().getName());
		assertEquals(BANK, ((Map<?, ?>) last().getData().get("target")).get("point"));
	}

	private void assertLeadsHome()
	{
		assertEquals("path", last().getName());
		assertEquals(HOME, last().getData().get("target"));
	}

	private void setHotspot(final Hotspot hotspot, final int value)
	{
		when(client.getVarbitValue(hotspot.getVarb())).thenReturn(value);
		plugin.onVarbitChanged(new VarbitChanged());
	}

	@Test
	public void leadsToABankThenHome()
	{
		// Enough for the least the home could take, but not the most
		carry(14, 1);
		plugin.startUp();
		tick();
		answerWithBank();

		carry(15, 1);
		tick();
		assertLeadsHome();
	}

	@Test
	public void hintArrowPointsToTheBankUntilThereIsEnough()
	{
		doAnswer(call -> arrow = call.getArgument(0)).when(client).setHintArrow(any(WorldPoint.class));
		doAnswer(call -> arrow = null).when(client).clearHintArrow();
		carry(0, 0);
		plugin.startUp();
		tick();
		assertEquals(null, arrow);
		answerWithBank();
		when(player.getWorldLocation()).thenReturn(NEAR_BANK);
		tick();
		assertEquals(BANK, arrow);

		// Shortest Path stops showing the way here, but the arrow stays
		when(player.getWorldLocation()).thenReturn(BANK);
		ticks(2);
		assertEquals(BANK, arrow);

		carry(15, 1);
		tick();
		assertEquals(HOME, arrow);
	}

	@Test
	public void bankOpensNormallyWithEnoughOrWhenTimedOut()
	{
		carry(15, 1);
		plugin.startUp();
		tick();
		openBank(ItemID.MAHOGANY_PLANK);
		assertFalse(plugin.isBankViewOpen());

		carry(0, 0);
		plugin.lastChanged = Instant.now().minus(Duration.ofMinutes(10));
		openBank(ItemID.MAHOGANY_PLANK);
		assertFalse(plugin.isBankViewOpen());
	}

	@Test
	public void missingMaterialSettingsAreOffByDefault()
	{
		final MahoganyHomesConfig defaults = new MahoganyHomesConfig()
		{
		};
		assertFalse(defaults.missingMaterialsRoute());
		assertFalse(defaults.missingMaterialsCounts());
		assertFalse(defaults.missingMaterialsBankView());
	}

	@Test
	public void bankOpensNormallyWithItsSettingOff()
	{
		off.add("missingMaterialsBankView");
		carry(0, 0);
		plugin.startUp();
		tick();
		openBank(ItemID.MAHOGANY_PLANK);
		assertFalse(plugin.isBankViewOpen());
		assertEquals("gear", rememberedTab);
	}

	@Test
	public void goingToABankFirstNeedsShortestPath()
	{
		doAnswer(call -> arrow = call.getArgument(0)).when(client).setHintArrow(any(WorldPoint.class));
		carry(0, 0);
		plugin.startUp();
		tick();
		answerWithBank();
		when(player.getWorldLocation()).thenReturn(NEAR_BANK);
		tick();
		assertTrue(plugin.isRestocking());
		assertEquals(BANK, arrow);

		off.add("useShortestPath");
		changeSetting(MahoganyHomesConfig.SHORTEST_PATH_KEY);
		sent.clear();
		tick();
		assertFalse(plugin.isRestocking());
		assertEquals(HOME, arrow);
		assertTrue(sent.isEmpty());
		// What to take doesn't depend on it
		openBank(ItemID.MAHOGANY_PLANK);
		assertTrue(plugin.isBankViewOpen());
	}

	@Test
	public void takingSuppliesResumesWithoutGoingToABankFirst()
	{
		off.add("missingMaterialsRoute");
		carry(1, 0);
		plugin.startUp();
		tick();
		plugin.lastChanged = Instant.now().minus(Duration.ofMinutes(10));
		tick();
		assertTrue(plugin.isPluginTimedOut());
		carry(5, 0);
		tick();
		assertFalse(plugin.isPluginTimedOut());
	}

	@Test
	public void finishedHomeDoesNotPointBackToTheBank()
	{
		doAnswer(call -> arrow = call.getArgument(0)).when(client).setHintArrow(any(WorldPoint.class));
		doAnswer(call -> arrow = null).when(client).clearHintArrow();
		carry(0, 0);
		plugin.startUp();
		tick();
		answerWithBank();
		when(player.getWorldLocation()).thenReturn(NEAR_BANK);
		tick();
		assertEquals(BANK, arrow);
		assertTrue(plugin.isRestocking());

		// Every task was done before logging in
		when(player.getWorldLocation()).thenReturn(HOME);
		tick();
		assertEquals(null, arrow);
		assertFalse(plugin.isRestocking());
	}

	@Test
	public void resumingAfterATimeoutLeavesAnotherRouteAlone()
	{
		carry(0, 0);
		plugin.startUp();
		tick();
		answerWithBank();
		plugin.lastChanged = Instant.now().minus(Duration.ofMinutes(10));
		tick();
		assertTrue(plugin.isPluginTimedOut());

		otherRoute = new WorldPoint(3000, 3000, 0);
		sent.clear();
		carry(5, 0);
		ticks(3);
		assertFalse(plugin.isPluginTimedOut());
		assertTrue(sent.isEmpty());
	}

	@Test
	public void onlyConsidersBanksTheAccountUnlocked()
	{
		final WorldPoint craftingGuild = new WorldPoint(2935, 3280, 0);
		final WorldPoint cooksGuild = new WorldPoint(3147, 3450, 0);
		when(client.getBoostedSkillLevel(Skill.CRAFTING)).thenReturn(99);
		// No quest is finished
		when(client.getIntStack()).thenReturn(new int[] {1});
		carry(0, 0);
		plugin.startUp();
		tick();

		final Map<String, Object> result = new HashMap<>();
		result.put("id", last().getData().get("id"));
		result.put("reached", true);
		result.put("targetStatus", "UNKNOWN");
		plugin.onPluginMessage(new PluginMessage("shortestpath", "result", result));
		final Collection<?> banks = (Collection<?>) last().getData().get("target");
		assertTrue(banks.contains(BANK));
		assertTrue(banks.contains(craftingGuild));
		assertFalse(banks.contains(cooksGuild));
	}

	@Test
	public void leadsHomeAfterALongRestock()
	{
		carry(0, 0);
		plugin.startUp();
		tick();
		answerWithBank();

		plugin.lastChanged = Instant.now().minus(Duration.ofMinutes(10));
		tick();
		assertTrue(plugin.isPluginTimedOut());

		carry(15, 1);
		tick();
		assertFalse(plugin.isPluginTimedOut());
		assertLeadsHome();
	}

	@Test
	public void partlyFinishedHomeOnlyNeedsTheRest()
	{
		carry(15, 1);
		plugin.startUp();
		tick();
		assertLeadsHome();
		sent.clear();

		// One table (2 planks) and one bookcase (3 planks) left
		when(player.getWorldLocation()).thenReturn(HOME);
		setHotspot(Hotspot.MAHOGANY_HOMES_HOTSPOT_1, 1);
		setHotspot(Hotspot.MAHOGANY_HOMES_HOTSPOT_5, 3);
		carry(5, 0);
		ticks(ContractRouter.SHORT_TICKS + 1);
		assertTrue(sent.isEmpty());

		when(player.getWorldLocation()).thenReturn(AWAY);
		ticks(ContractRouter.SHORT_TICKS + 1);
		assertTrue(sent.isEmpty());

		carry(4, 0);
		ticks(ContractRouter.SHORT_TICKS + 1);
		assertEquals("query", last().getName());
	}

	@Test
	public void finishedHomeNeedsNoBankAfterLoggingIn()
	{
		carry(0, 0);
		when(player.getWorldLocation()).thenReturn(HOME);
		plugin.startUp();
		ticks(ContractRouter.SHORT_TICKS + 1);
		assertTrue(sent.isEmpty());
	}

	@Test
	public void anotherAccountDoesNotKeepTheContract()
	{
		carry(0, 0);
		plugin.startUp();
		tick();
		answerWithBank();
		sent.clear();

		when(client.getAccountHash()).thenReturn(2L);
		tick();
		assertEquals(null, plugin.getCurrentHome());
		assertTrue(sent.isEmpty());
	}

	private void turnMissingMaterialOptionsOff()
	{
		Collections.addAll(off, "missingMaterialsRoute", "missingMaterialsCounts", "missingMaterialsBankView");
	}

	@Test
	public void withEverythingOffItLeadsHomeAndShowsTheRouteAgainAfterATimeout()
	{
		turnMissingMaterialOptionsOff();
		carry(0, 0);
		plugin.startUp();
		tick();
		assertEquals("path", last().getName());
		assertEquals(HOME, last().getData().get("target"));
		openBank(ItemID.MAHOGANY_PLANK);
		assertFalse(plugin.isBankViewOpen());

		plugin.lastChanged = Instant.now().minus(Duration.ofMinutes(10));
		sent.clear();
		// Supplies aren't activity
		carry(5, 0);
		ticks(2);
		assertTrue(plugin.isPluginTimedOut());
		assertTrue(sent.isEmpty());

		// Only progress on the home is
		setHotspot(Hotspot.MAHOGANY_HOMES_HOTSPOT_1, 1);
		ticks(2);
		assertFalse(plugin.isPluginTimedOut());
		assertEquals(HOME, last().getData().get("target"));
	}

	@Test
	public void withEverythingOffAPartlyFinishedHomeListsTheFullRange()
	{
		turnMissingMaterialOptionsOff();
		carry(5, 0);
		plugin.startUp();
		when(player.getWorldLocation()).thenReturn(HOME);
		setHotspot(Hotspot.MAHOGANY_HOMES_HOTSPOT_1, 1);
		ticks(2);
		when(player.getWorldLocation()).thenReturn(AWAY);
		tick();
		assertEquals(Home.JESS.getRequiredMaterialsByTier().getByTier(4).MaxPlanks, plugin.getRequiredMaterials().MaxPlanks);
	}

	@Test
	public void withEverythingOffAnotherAccountKeepsTheContract()
	{
		turnMissingMaterialOptionsOff();
		carry(0, 0);
		plugin.startUp();
		tick();
		when(client.getAccountHash()).thenReturn(2L);
		tick();
		assertEquals(Home.JESS, plugin.getCurrentHome());
	}

	@Test
	public void withEverythingOffTurningOnShortestPathShowsTheRouteAtOnceEvenTimedOut()
	{
		turnMissingMaterialOptionsOff();
		off.add("useShortestPath");
		carry(0, 0);
		plugin.startUp();
		tick();
		assertTrue(sent.isEmpty());

		plugin.lastChanged = Instant.now().minus(Duration.ofMinutes(10));
		off.remove("useShortestPath");
		changeSetting(MahoganyHomesConfig.SHORTEST_PATH_KEY);
		assertEquals(HOME, last().getData().get("target"));
	}

	@Test
	public void countsWhatIsTakenFromGroupStorageBeforeItIsSaved()
	{
		carry(0, 0);
		plugin.startUp();
		tick();
		assertEquals(Integer.valueOf(15), plugin.getMaterialsToTake().get(ItemID.MAHOGANY_PLANK));

		final Widget storage = mock(Widget.class);
		final ItemContainer unsaved = mock(ItemContainer.class);
		when(client.getWidget(InterfaceID.SharedBank.UNIVERSE)).thenReturn(storage);
		when(client.getItemContainer(InventoryID.GROUP_STORAGE_INV.getId())).thenReturn(unsaved);
		when(unsaved.count(ItemID.MAHOGANY_PLANK)).thenReturn(12);
		tick();
		assertEquals(Integer.valueOf(3), plugin.getMaterialsToTake().get(ItemID.MAHOGANY_PLANK));

		// Closed without saving
		when(storage.isHidden()).thenReturn(true);
		tick();
		assertEquals(Integer.valueOf(15), plugin.getMaterialsToTake().get(ItemID.MAHOGANY_PLANK));
	}

	@Test
	public void noArrowWhileTheBankIsFarAway()
	{
		doAnswer(call -> arrow = call.getArgument(0)).when(client).setHintArrow(any(WorldPoint.class));
		doAnswer(call -> arrow = null).when(client).clearHintArrow();
		carry(0, 0);
		plugin.startUp();
		tick();
		answerWithBank();
		when(player.getWorldLocation()).thenReturn(new WorldPoint(2655 + 65, 3283, 0));
		tick();
		assertTrue(plugin.isRestocking());
		assertEquals(null, arrow);
	}

	@Test
	public void bankShowsTheContractsMaterialsAboveEverythingElse()
	{
		carry(3, 1);
		currentTab = 3;
		plugin.startUp();
		tick();
		openBank(ItemID.HAMMER, ItemID.STEEL_BAR, ItemID.SAW, ItemID.MAHOGANY_PLANK);
		final List<String> expected = Arrays.asList(
			"line@51,0", "Mahogany Homes: Expert Contract@51,5",
			ItemID.MAHOGANY_PLANK + "x50@51,20", ItemID.STEEL_BAR + "x50@99,20",
			"line@51,56", "Non-contract items@51,61",
			ItemID.HAMMER + "x50@51,76", ItemID.SAW + "x50@99,76");
		assertEquals(expected, shown(bankItems));
		assertEquals(112, stack[stack.length - 9]);
		assertEquals(0, currentTab);
		verify(client).setVarcIntValue(VarClientID.BANK_SCROLLPOS, 0);
		// There are enough steel bars, but it's a chance to take more
		assertEquals(Integer.valueOf(12), plugin.getMaterialsToTake().get(ItemID.MAHOGANY_PLANK));
		assertEquals(Integer.valueOf(0), plugin.getMaterialsToTake().get(ItemID.STEEL_BAR));

		// Having enough doesn't move the items while the bank is open, and nothing is added twice
		carry(15, 1);
		tick();
		buildBank();
		assertEquals(expected, shown(bankItems));
	}

	@Test
	public void bankWithoutTheMaterialsShowsThereAreNone()
	{
		carry(0, 0);
		plugin.startUp();
		tick();
		openBank(PLACEHOLDER);
		assertEquals(Arrays.asList("line@51,0", "Mahogany Homes: Expert Contract@51,5", PLACEHOLDER + "x0@51,20",
			ItemID.STEEL_BAR + "x0@99,20"), shown(bankItems));
		Arrays.stream(bankItems.getChildren())
			.filter(child -> !child.isSelfHidden() && child.getItemId() > -1)
			.forEach(child -> assertEquals(ItemQuantityMode.ALWAYS, child.getItemQuantityMode()));
	}

	@Test
	public void viewingAllItemsOrATabOrSearchingLeavesTheBankView()
	{
		carry(0, 0);
		plugin.startUp();
		tick();
		final int gameWidgets = itemsWidget(ItemID.MAHOGANY_PLANK).getChildren().length;

		openBank(ItemID.MAHOGANY_PLANK);
		final MenuOptionClicked click = mock(MenuOptionClicked.class);
		when(click.getMenuOption()).thenReturn("View all items");
		plugin.onMenuOptionClicked(click);
		buildBank();
		assertFalse(plugin.isBankViewOpen());
		assertEquals(gameWidgets, bankItems.getChildren().length);

		openBank(ItemID.MAHOGANY_PLANK);
		assertTrue(plugin.isBankViewOpen());
		currentTab = 2;
		buildBank();
		assertFalse(plugin.isBankViewOpen());

		openBank(ItemID.MAHOGANY_PLANK);
		assertTrue(plugin.isBankViewOpen());
		finishSearching(true);
		plugin.onScriptPreFired(new ScriptPreFired(ScriptID.BANKMAIN_FINISHBUILDING));
		assertFalse(plugin.isBankViewOpen());

		openBank(ItemID.MAHOGANY_PLANK);
		assertTrue(plugin.isBankViewOpen());
		activeTag = "gear";
		buildBank();
		assertFalse(plugin.isBankViewOpen());
	}

	@Test
	public void bankViewKeepsTheTabBankTagsRemembers()
	{
		carry(0, 0);
		plugin.startUp();
		tick();
		activeTag = "gear";
		openBank(ItemID.MAHOGANY_PLANK);
		assertTrue(plugin.isBankViewOpen());
		assertEquals(null, activeTag);
		assertEquals("gear", rememberedTab);

		// As Bank Tags does when viewing all items
		rememberedTab = "";
		currentTab = 1;
		buildBank();
		assertEquals("gear", rememberedTab);

		// The player's own choice afterwards stands
		rememberedTab = "";
		buildBank();
		assertEquals("", rememberedTab);
	}

	@Test
	public void changingTheSettingChangesAnOpenBank()
	{
		off.add("missingMaterialsBankView");
		carry(0, 0);
		plugin.startUp();
		tick();
		openBank(ItemID.MAHOGANY_PLANK);
		final Widget bank = mock(Widget.class);
		when(client.getWidget(InterfaceID.Bankmain.UNIVERSE)).thenReturn(bank);
		when(bankItems.getOnInvTransmitListener()).thenReturn(new Object[] {ScriptID.BANKMAIN_BUILD});
		final ScriptEventBuilder builder = mock(ScriptEventBuilder.class);
		final ScriptEvent event = mock(ScriptEvent.class);
		when(client.createScriptEventBuilder(any())).thenReturn(builder);
		when(builder.setSource(any())).thenReturn(builder);
		when(builder.build()).thenReturn(event);
		doAnswer(call ->
		{
			buildBank();
			return null;
		}).when(event).run();
		final int before = shown(bankItems).size();

		off.clear();
		// The player's tag tab isn't open, but will be next time
		currentTab = 3;
		changeSetting(MahoganyHomesConfig.MISSING_MATERIALS_BANK_VIEW_KEY);
		assertTrue(shown(bankItems).contains("Mahogany Homes: Expert Contract@51,5"));

		off.add("missingMaterialsBankView");
		changeSetting(MahoganyHomesConfig.MISSING_MATERIALS_BANK_VIEW_KEY);
		assertFalse(plugin.isBankViewOpen());
		assertFalse(shown(bankItems).contains("Mahogany Homes: Expert Contract@51,5"));
		assertTrue(before > 0);
	}

	@Test
	public void groupStorageShowsTheContractsMaterialsAboveEverythingElse()
	{
		carry(0, 1);
		plugin.startUp();
		tick();
		openGroupStorage(ItemID.HAMMER, ItemID.MAHOGANY_PLANK);
		// (400 - 8 * 36) / 7 + 36 apart, as the game places them
		assertEquals(Arrays.asList("line@0,0", "Mahogany Homes: Expert Contract@0,5",
			ItemID.MAHOGANY_PLANK + "x50@0,20", ItemID.STEEL_BAR + "x0@52,20",
			"line@0,72", "Non-contract items@0,77", ItemID.HAMMER + "x50@0,92"), shown(storageItems));
		assertEquals(144, stack[stack.length - 3]);
		// Resizing the window only sets the size
		stack[stack.length - 3] = 0;
		plugin.onScriptPreFired(new ScriptPreFired(5270));
		assertEquals(0, stack[stack.length - 3]);
		verify(client).setVarcIntValue(VarClientID.RAIDS_SCROLL, 0);
		// The player's bank isn't touched
		assertEquals("gear", rememberedTab);
		verify(client, never()).setVarbit(anyInt(), anyInt());

		carry(15, 1);
		tick();
		buildGroupStorage();
		assertTrue(plugin.isBankViewOpen());

		openGroupStorage(ItemID.HAMMER, ItemID.MAHOGANY_PLANK);
		assertFalse(plugin.isBankViewOpen());
	}

	@Test
	public void leavingTheGroupStorageViewLeavesTheRememberedTabAlone()
	{
		carry(0, 0);
		plugin.startUp();
		tick();
		openBank(ItemID.MAHOGANY_PLANK);
		assertTrue(plugin.isBankViewOpen());
		rememberedTab = "";
		currentTab = 1;
		buildBank();
		assertEquals("gear", rememberedTab);

		// The player closes their tab, then uses group storage
		rememberedTab = "";
		openGroupStorage(ItemID.MAHOGANY_PLANK);
		assertTrue(plugin.isBankViewOpen());
		carry(15, 1);
		tick();
		openGroupStorage(ItemID.MAHOGANY_PLANK);
		assertFalse(plugin.isBankViewOpen());
		assertEquals("", rememberedTab);
	}

	@Test
	public void overlayShowsHowManyMaterialsThereAre()
	{
		assertEquals(Arrays.asList("5 \u2717", "14 ?", "15 \u2713"), countsShown());
		off.add("checkSupplies");
		assertEquals(Arrays.asList("5 ", "14 ", "15 "), countsShown());
		off.clear();
		off.add("missingMaterialsCounts");
		assertEquals(Arrays.asList(" \u2717", " ?", " \u2713"), countsShown());
	}

	private List<String> countsShown()
	{
		final MahoganyHomesOverlay overlay = new MahoganyHomesOverlay(plugin, config);
		for (final int have : new int[]{5, 14, 15})
		{
			overlay.addMaterialLine("Plank", 14, 15, have);
		}
		return overlay.getPanelComponent().getChildren().stream()
			.map(MaterialLineComponent.class::cast)
			.map(line -> line.getCount() + " " + line.getSymbol())
			.collect(Collectors.toList());
	}

	@Test
	public void bankViewDoesNotReplaceThePotionStore()
	{
		carry(0, 0);
		currentTab = 15;
		plugin.startUp();
		tick();
		openBank(ItemID.MAHOGANY_PLANK);
		assertFalse(plugin.isBankViewOpen());
		assertEquals(15, currentTab);
	}

	@Test
	public void itemsStayInPlaceWhenTheContractTimesOut()
	{
		carry(0, 0);
		plugin.startUp();
		tick();
		openBank(ItemID.HAMMER, ItemID.MAHOGANY_PLANK);
		final List<String> before = shown(bankItems);
		plugin.lastChanged = Instant.now().minus(Duration.ofMinutes(10));
		tick();
		buildBank();
		assertEquals(before, shown(bankItems));
	}

	@Test
	public void bankItemsSayHowManyToTake()
	{
		carry(3, 1);
		plugin.startUp();
		tick();
		openBank(ItemID.MAHOGANY_PLANK);
		assertEquals("Take 12", MaterialsBankOverlay.getText(plugin.getMaterialsToTake().get(ItemID.MAHOGANY_PLANK), true));
		assertEquals("Done", MaterialsBankOverlay.getText(plugin.getMaterialsToTake().get(ItemID.STEEL_BAR), true));
		assertEquals(null, MaterialsBankOverlay.getText(0, false));
		assertEquals(null, MaterialsBankOverlay.getText(null, true));
	}
}
