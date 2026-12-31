package thestonedturtle.mahoganyhomes;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Suppliers;
import com.google.inject.Provides;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.inject.Inject;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.ItemContainer;
import net.runelite.api.ItemID;
import net.runelite.api.NPC;
import net.runelite.api.ScriptID;
import net.runelite.api.coords.WorldArea;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameObjectDespawned;
import net.runelite.api.events.GameObjectSpawned;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.UsernameChanged;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.ComponentID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.OverlayMenuClicked;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDependency;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.banktags.BankTagsPlugin;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.Text;

@Slf4j
@PluginDescriptor(
	name = "Mahogany Homes"
)
@PluginDependency(BankTagsPlugin.class)
public class MahoganyHomesPlugin extends Plugin
{
	@VisibleForTesting
	static final Pattern CONTRACT_PATTERN = Pattern.compile("(Please could you g|G)o see (\\w*)[ ,][\\w\\s,-]*[?.] You can get another job once you have furnished \\w* home\\.");
	@VisibleForTesting
	static final Pattern REMINDER_PATTERN = Pattern.compile("You're currently on an? (\\w*) Contract\\. Go see (\\w*)[ ,][\\w\\s,-]*\\. You can get another job once you have furnished \\w* home\\.");
	private static final Pattern CONTRACT_FINISHED = Pattern.compile("You have completed [\\d,]* contracts with a total of [\\d,]* points?\\.");
	private static final Pattern CONTRACT_ASSIGNED = Pattern.compile("(\\w*) Contract: Go see [\\w\\s,-]*\\.");
	private static final Pattern REQUEST_CONTACT_TIER = Pattern.compile("Could I have an? (\\w*) contract please\\?");

	private static final String SHORTEST_PATH_NAMESPACE = "shortestpath";

	private static final List<Integer> PLANK_IDS = Arrays.asList(ItemID.PLANK, ItemID.OAK_PLANK, ItemID.TEAK_PLANK, ItemID.MAHOGANY_PLANK);
	private static final List<String> TIER_NAMES = Arrays.asList("Beginner", "Novice", "Adept", "Expert");

	// Any further and the hint arrow only shows a direction, which misleads when the route there is a teleport
	private static final int BANK_ARROW_DISTANCE = 64;

	// [clientscript,shared_bank_init] and [proc,shared_bank_setsize], which ScriptID doesn't have
	private static final int GROUP_STORAGE_INIT = 5264;
	private static final int GROUP_STORAGE_SET_SIZE = 5270;

	@Getter
	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ConfigManager configManager;

	@Inject
	private MahoganyHomesConfig config;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private MahoganyHomesOverlay textOverlay;

	@Inject
	private MahoganyHomesHighlightOverlay highlightOverlay;

	@Inject
	private TeleportItemOverlay teleportItemOverlay;

	@Inject
	private MaterialsBankOverlay materialsBankOverlay;

	@Inject
	private MaterialsBankView bankView;

	@Inject
	private WorldMapPointManager worldMapPointManager;

	@Inject
	private EventBus eventBus;

	@Provides
	MahoganyHomesConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(MahoganyHomesConfig.class);
	}

	@Getter
	private final List<GameObject> objectsToMark = new ArrayList<>();
	@Getter
	private final List<GameObject> laddersToMark = new ArrayList<>();
	// Varb values: 0=default, 1=Needs repair, 2=Repaired, 3=Remove 4=Bulld 5-8=Built Tiers
	private final HashMap<Integer, Integer> varbMap = new HashMap<>();

	private BufferedImage mapIcon;
	private BufferedImage mapArrow;

	@Getter
	private Home currentHome;
	private boolean varbChange;
    private boolean plankSackVarbChange;
	private boolean wasTimedOut;
	@Getter
	private int contractTier = 0;

	@Getter
	public TeleportItem teleportItem;

	@Getter
	private int numPlanksInInventory = 0;
	@Getter
	private int numSteelBarsInInventory = 0;
	// The part of numPlanksInInventory that is inside the plank sack
	private int numPlanksInSack = 0;

	// What the current home still needs, once we've been there to see it
	private RequiredMaterials remainingMaterials;
	/**
	 * How many more of each material of the contract's tier to take to be sure of having enough, by item id. Those there
	 * are already enough of have 0, and it's empty without an active contract.
	 */
	@Getter
	private Map<Integer, Integer> materialsToTake = Collections.emptyMap();
	private ContractRouter router;
	private boolean buildingGroupStorage;
	// Planks and steel bars held when last checked, to notice restocking
	private int lastSupplyCount = 0;
	// The account the current contract belongs to, or -1 if none has logged in yet
	private long contractAccount = -1;

	// Used to auto disable plugin if nothing has changed recently.
	@VisibleForTesting
	Instant lastChanged;
	private int lastCompletedCount = -1;

	@Getter
	private int sessionContracts = 0;
	@Getter
	private int sessionPoints = 0;

	private Duration pluginTimeoutDuration = Duration.ofMinutes(5);

	@Override
	public void startUp()
	{
		router = new ContractRouter(
			(name, data) -> eventBus.post(new PluginMessage(SHORTEST_PATH_NAMESPACE, name, data)),
			Suppliers.memoize(BankTile::load)::get,
			bank -> bank.isUnlocked(client));
		overlayManager.add(textOverlay);
		overlayManager.add(highlightOverlay);
		overlayManager.add(teleportItemOverlay);
		overlayManager.add(materialsBankOverlay);
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			clientThread.invoke(this::loadFromConfig);
			clientThread.invoke(this::updateVarbMap);
		}
		lastChanged = Instant.now();
		lastCompletedCount = 0;
		pluginTimeoutDuration = Duration.ofMinutes(config.sessionTimeout());
	}

	@Override
	public void shutDown()
	{
		overlayManager.remove(textOverlay);
		overlayManager.remove(highlightOverlay);
		overlayManager.remove(teleportItemOverlay);
		overlayManager.remove(materialsBankOverlay);
		clientThread.invoke(this::closeBankView);
		worldMapPointManager.removeIf(MahoganyHomesWorldPoint.class::isInstance);
		client.clearHintArrow();
		varbMap.clear();
		objectsToMark.clear();
		laddersToMark.clear();
		currentHome = null;
		mapIcon = null;
		mapArrow = null;
		teleportItem = null;
		lastChanged = null;
		lastCompletedCount = -1;
		contractTier = 0;
		numPlanksInInventory = 0;
		numSteelBarsInInventory = 0;
		numPlanksInSack = 0;
		remainingMaterials = null;
		materialsToTake = Collections.emptyMap();
		router.reset();
		lastSupplyCount = 0;
		contractAccount = -1;
		wasTimedOut = false;
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged c)
	{
		if (!c.getGroup().equals(MahoganyHomesConfig.GROUP_NAME))
		{
			return;
		}

		if (c.getKey().equals(MahoganyHomesConfig.WORLD_MAP_KEY))
		{
			worldMapPointManager.removeIf(MahoganyHomesWorldPoint.class::isInstance);
			if (config.worldMapIcon() && currentHome != null)
			{
				worldMapPointManager.add(new MahoganyHomesWorldPoint(currentHome.getLocation(), this));
			}
		}
		else if (c.getKey().equals(MahoganyHomesConfig.HINT_ARROW_KEY))
		{
			client.clearHintArrow();
			if (client.getLocalPlayer() != null)
			{
				refreshHintArrow(client.getLocalPlayer().getWorldLocation());
			}
		}
		else if (c.getKey().equals(MahoganyHomesConfig.SESSION_TIMEOUT_KEY))
		{
			pluginTimeoutDuration = Duration.ofMinutes(config.sessionTimeout());
		}
		else if (c.getKey().equals(MahoganyHomesConfig.SHORTEST_PATH_KEY)
			|| c.getKey().equals(MahoganyHomesConfig.MISSING_MATERIALS_ROUTE_KEY))
		{
			clientThread.invoke(() ->
			{
				router.reset();
				showRouteHome();
			});
		}
		else if (c.getKey().equals(MahoganyHomesConfig.MISSING_MATERIALS_BANK_VIEW_KEY))
		{
			clientThread.invoke(() ->
			{
				closeBankView();
				if (isInterfaceOpen(InterfaceID.Bankmain.UNIVERSE))
				{
					openBankView();
				}
				else if (isInterfaceOpen(InterfaceID.SharedBank.UNIVERSE))
				{
					openGroupStorageView();
				}
				if (bankView.isOpen())
				{
					bankView.rebuild();
				}
			});
		}
	}

	private void closeBankView()
	{
		if (bankView.isOpen())
		{
			bankView.close();
			bankView.rebuild();
		}
	}

	private void openBankView()
	{
		if (!config.missingMaterialsBankView())
		{
			return;
		}
		updateResourcesInInventory();
		if (isMissingMaterials())
		{
			bankView.openBank(getBankTitle(), materialsToTake.keySet());
		}
	}

	private void openGroupStorageView()
	{
		if (config.missingMaterialsBankView() && isMissingMaterials())
		{
			bankView.openGroupStorage(getBankTitle(), materialsToTake.keySet());
		}
	}

	private boolean isMissingMaterials()
	{
		refreshMissingMaterials();
		return materialsToTake.values().stream().anyMatch(amount -> amount > 0);
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		// Defer to game tick for better performance
		varbChange = true;
        switch (event.getVarbitId())
        {   // Limit unnecessary resource recalculations
            // if the varbit isn't a plank sack value
            case VarbitID.PLANK_SACK_PLAIN:
            case VarbitID.PLANK_SACK_OAK:
            case VarbitID.PLANK_SACK_TEAK:
            case VarbitID.PLANK_SACK_MAHOGANY:
                plankSackVarbChange = true;
        }
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (e.getGameState() == GameState.LOADING)
		{
			objectsToMark.clear();
			laddersToMark.clear();
		}
	}

	@Subscribe
	public void onUsernameChanged(UsernameChanged e)
	{
		loadFromConfig();
	}

	@Subscribe
	public void onGameObjectSpawned(GameObjectSpawned event)
	{
		processGameObjects(event.getGameObject(), null);
	}

	@Subscribe
	public void onGameObjectDespawned(GameObjectDespawned event)
	{
		processGameObjects(null, event.getGameObject());
	}

	@Subscribe
	public void onOverlayMenuClicked(OverlayMenuClicked e)
	{
		if (!e.getOverlay().equals(textOverlay))
		{
			return;
		}

		if (e.getEntry().getOption().equals(MahoganyHomesOverlay.CLEAR_OPTION))
		{
			setCurrentHome(null);
			updateConfig();
			lastChanged = null;
		}

		if (e.getEntry().getOption().equals(MahoganyHomesOverlay.TIMEOUT_OPTION))
		{
			lastChanged = Instant.now().minus(pluginTimeoutDuration);
			// Remove worldPoint and clear hint arrow when plugin times out
			worldMapPointManager.removeIf(MahoganyHomesWorldPoint.class::isInstance);
			client.clearHintArrow();
			router.reset();
			wasTimedOut = true;
		}

		if (e.getEntry().getOption().equals(MahoganyHomesOverlay.RESET_SESSION_OPTION))
		{
			sessionContracts = 0;
			sessionPoints = 0;
		}
	}

	@Subscribe
	public void onGameTick(GameTick t)
	{
		checkForAccountChange();

		if (contractTier == 0 || currentHome == null)
		{
			checkForContractTierDialog();
		}

		checkForAssignmentDialog();

		if (currentHome == null)
		{
			refreshMissingMaterials();
			return;
		}

		if (varbChange)
		{
			varbChange = false;
			updateVarbMap();

			// If we couldn't find their contract tier recalculate it when they get close
			if (contractTier == 0)
			{
				calculateContractTier();
			}

			final int completed = getCompletedCount();
			if (completed != lastCompletedCount)
			{
				if (wasTimedOut)
				{
					resumeAfterTimeout();
				}

				lastCompletedCount = completed;
				lastChanged = Instant.now();
			}
		}

		checkForRestocking();

		// The plugin automatically disables after 5 minutes of inactivity.
		if (isPluginTimedOut())
		{
			if (!wasTimedOut)
			{
				// Remove worldPoint and clear hint arrow when plugin times out
				worldMapPointManager.removeIf(MahoganyHomesWorldPoint.class::isInstance);
				client.clearHintArrow();
			}
			wasTimedOut = true;
			refreshMissingMaterials();
			return;
		}

		WorldPoint playerLocation = client.getLocalPlayer().getWorldLocation();

		refreshTeleportItem(playerLocation);
		refreshRemainingMaterials(playerLocation);
		refreshShortestPath(playerLocation);
		refreshMissingMaterials();
		// After the route, so the arrow points to the same place
		refreshHintArrow(playerLocation);
	}

	// After Bank Tags, which opens the tab it remembers and sets its own title, and plugins that do the same through it
	@Subscribe(priority = -2)
	public void onScriptPreFired(ScriptPreFired event)
	{
		switch (event.getScriptId())
		{
			case ScriptID.BANKMAIN_INIT:
				bankView.close();
				openBankView();
				break;
			case GROUP_STORAGE_INIT:
				bankView.close();
				openGroupStorageView();
				break;
			case ScriptID.BANKMAIN_BUILD:
				bankView.onBuilding();
				break;
			case ScriptID.GROUP_IRONMAN_STORAGE_BUILD:
				bankView.onBuilding();
				buildingGroupStorage = true;
				break;
			case ScriptID.BANKMAIN_FINISHBUILDING:
				bankView.arrangeBank();
				break;
			case GROUP_STORAGE_SET_SIZE:
				// This also runs by itself when the window is resized
				if (buildingGroupStorage)
				{
					buildingGroupStorage = false;
					bankView.arrangeGroupStorage();
				}
				break;
		}
	}

	// After other plugins, which can change the result of the search script
	@Subscribe(priority = -2)
	public void onScriptPostFired(ScriptPostFired event)
	{
		if (event.getScriptId() == ScriptID.BANKMAIN_SEARCHING)
		{
			bankView.setSearching(client.getIntStack()[client.getIntStackSize() - 1] == 1);
		}
	}

	@Subscribe(priority = -2)
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		// The other tabs are noticed as the bank is built
		if (event.getMenuOption().equals("View all items"))
		{
			bankView.close();
		}
	}

	boolean isBankViewOpen()
	{
		return bankView.isOpen();
	}

	private void refreshMissingMaterials()
	{
		materialsToTake = calculateMaterialsToTake();
	}

	private Map<Integer, Integer> calculateMaterialsToTake()
	{
		final RequiredMaterials required = getRequiredMaterials();
		if (required == null || !isUsingMissingMaterials() || client.getLocalPlayer() == null || isPluginTimedOut()
			|| isHomeUnread(client.getLocalPlayer().getWorldLocation()))
		{
			return Collections.emptyMap();
		}

		final Map<Integer, Integer> materials = new LinkedHashMap<>();
		materials.put(PLANK_IDS.get(contractTier - 1), Math.max(0, required.MaxPlanks - numPlanksInInventory));
		materials.put(ItemID.STEEL_BAR, Math.max(0, required.MaxSteelBars - numSteelBarsInInventory));
		return materials;
	}

	private String getBankTitle()
	{
		return contractTier == 0 ? "" : "Mahogany Homes: " + TIER_NAMES.get(contractTier - 1) + " Contract";
	}

	@Subscribe
	public void onPluginMessage(PluginMessage event)
	{
		if (!SHORTEST_PATH_NAMESPACE.equals(event.getNamespace()) || event.getData() == null)
		{
			return;
		}

		if ("result".equals(event.getName()))
		{
			router.onResult(event.getData());
		}
		else if ("currentTarget".equals(event.getName()))
		{
			router.onCurrentTarget(event.getData());
		}
	}

	/** Whether the player is short on supplies and being led to a bank for them. */
	boolean isRestocking()
	{
		return router.isRestocking() && !isHomeUnread(client.getLocalPlayer().getWorldLocation());
	}

	/** Whether the player is in the home but it isn't clear what it needs, as when it was finished before logging in. */
	private boolean isHomeUnread(final WorldPoint playerPos)
	{
		return remainingMaterials == null && distanceBetween(currentHome.getArea(), playerPos) <= 0;
	}

	/** Whether any of the missing material options is on. */
	private boolean isUsingMissingMaterials()
	{
		return (config.missingMaterialsRoute() && config.useShortestPath()) || config.missingMaterialsCounts()
			|| config.missingMaterialsBankView();
	}

	// Drops the previous account's contract when another one logs in
	private void checkForAccountChange()
	{
		final long account = client.getAccountHash();
		if (account == contractAccount)
		{
			return;
		}

		if (contractAccount != -1 && currentHome != null && isUsingMissingMaterials())
		{
			setCurrentHome(null);
			loadFromConfig();
		}
		contractAccount = account;
	}

	// Gathering supplies counts as activity while they're short, or a long trip for them would time out the plugin
	// before it can lead to the home
	private void checkForRestocking()
	{
		if (contractTier == 0 || !isUsingMissingMaterials())
		{
			return;
		}

		updateResourcesInInventory();
		final int supplyCount = numPlanksInInventory + numSteelBarsInInventory;
		if (supplyCount == lastSupplyCount)
		{
			return;
		}

		lastSupplyCount = supplyCount;
		lastChanged = Instant.now();
		if (wasTimedOut)
		{
			resumeAfterTimeout();
		}
	}

	private void resumeAfterTimeout()
	{
		if (!config.missingMaterialsRoute())
		{
			// Shows the route to the home again
			router.reset();
		}
		// Refreshes hint arrow and world map icon if necessary
		showCurrentHome(currentHome);
		updateVarbMap();
		wasTimedOut = false;
	}

	@Subscribe
	public void onChatMessage(ChatMessage e)
	{
		if (!e.getType().equals(ChatMessageType.GAMEMESSAGE))
		{
			return;
		}

		final Matcher matcher = CONTRACT_ASSIGNED.matcher(Text.removeTags(e.getMessage()));
		if (matcher.matches())
		{
			final String type = matcher.group(1).toLowerCase();
			setContactTierFromString(type);
			updateResourcesInInventory();
		}

		if (CONTRACT_FINISHED.matcher(Text.removeTags(e.getMessage())).matches())
		{
			sessionContracts++;
			sessionPoints += getPointsForCompletingTask();
			setCurrentHome(null);
			updateConfig();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (contractTier == 0 || isPluginTimedOut())
		{
			return;
		}
		if (event.getContainerId() == InventoryID.INVENTORY.getId())
		{
			updateResourcesInInventory();
		}
	}


	private void checkForContractTierDialog()
	{
		final Widget dialog = client.getWidget(ComponentID.DIALOG_PLAYER_TEXT);
		if (dialog == null)
		{
			return;
		}

		final String text = Text.sanitizeMultilineText(dialog.getText());
		final Matcher matcher = REQUEST_CONTACT_TIER.matcher(text);
		if (matcher.matches())
		{
			final String type = matcher.group(1).toLowerCase();
			setContactTierFromString(type);
			updateResourcesInInventory();
		}
	}

	private void setContactTierFromString (String tier)
	{
		switch (tier)
		{
			case "beginner":
				contractTier = 1;
				break;
			case "novice":
				contractTier = 2;
				break;
			case "adept":
				contractTier = 3;
				break;
			case "expert":
				contractTier = 4;
				break;
		}
	}

	// Check for NPC dialog assigning or reminding us of a contract
	private void checkForAssignmentDialog()
	{
		final Widget dialog = client.getWidget(ComponentID.DIALOG_NPC_TEXT);
		if (dialog == null)
		{
			return;
		}

		final String npcText = Text.sanitizeMultilineText(dialog.getText());
		final Matcher startContractMatcher = CONTRACT_PATTERN.matcher(npcText);
		final Matcher reminderContract = REMINDER_PATTERN.matcher(npcText);
		String name = null;
		int tier = -1;
		if (startContractMatcher.matches())
		{
			name = startContractMatcher.group(2);
		}
		else if (reminderContract.matches())
		{
			name = reminderContract.group(2);
			tier = getTierByText(reminderContract.group(1));
		}

		if (name != null)
		{
			// They may have asked for a contract but already had one, check the configs
			if (contractTier == 0)
			{
				loadFromConfig();
				// If the config matches the assigned value then do nothing
				if (currentHome != null && currentHome.getName().equalsIgnoreCase(name))
				{
					return;
				}
			}

			// If we could parse the tier from the message (only for reminders) make sure the current tier matches it
			// update the tier and config with the parsed value
			if (tier != -1)
			{
				contractTier = tier;
			}
			updateResourcesInInventory();

			for (final Home h : Home.values())
			{
				if (h.getName().equalsIgnoreCase(name) && (currentHome != h || isPluginTimedOut()))
				{
					setCurrentHome(h);
					updateConfig();
					break;
				}
			}
		}
	}

	private void setCurrentHome(final Home h)
	{
		remainingMaterials = null;
		router.reset();
		showCurrentHome(h);
	}

	private void showCurrentHome(final Home h)
	{
		currentHome = h;
		client.clearHintArrow();
		lastChanged = Instant.now();
		lastCompletedCount = 0;
		varbMap.clear();

		if (currentHome == null)
		{
			worldMapPointManager.removeIf(MahoganyHomesWorldPoint.class::isInstance);
			contractTier = 0;
			teleportItem = null;
			numPlanksInInventory = 0;
			numSteelBarsInInventory = 0;
			numPlanksInSack = 0;
			return;
		}

		if (config.worldMapIcon())
		{
			worldMapPointManager.removeIf(MahoganyHomesWorldPoint.class::isInstance);
			worldMapPointManager.add(new MahoganyHomesWorldPoint(h.getLocation(), this));
		}

		showRouteHome();

		if (config.displayHintArrows() && client.getLocalPlayer() != null)
		{
			refreshHintArrow(client.getLocalPlayer().getWorldLocation());
		}

		if (config.highlightTeleports() && client.getLocalPlayer() != null)
		{
			clientThread.invoke(this::updateTeleportItem);
		}
	}

	private void updateTeleportItem()
	{
		teleportItem = currentHome.getTeleportItems().getClosestTeleportItemOnPlayer(client);
	}

	private void processGameObjects(final GameObject cur, final GameObject prev)
	{
		objectsToMark.remove(prev);
		laddersToMark.remove(prev);

		if (cur == null || (!Hotspot.isHotspotObject(cur.getId()) && !Home.isLadder(cur.getId())))
		{
			return;
		}

		if (Hotspot.isHotspotObject(cur.getId()))
		{
			objectsToMark.add(cur);
			return;
		}

		if (Home.isLadder(cur.getId()))
		{
			laddersToMark.add(cur);
		}
	}

	private void updateVarbMap()
	{
		varbMap.clear();

		for (final Hotspot spot : Hotspot.values())
		{
			varbMap.put(spot.getVarb(), client.getVarbitValue(spot.getVarb()));
		}
        if (plankSackVarbChange)
        {
            updateResourcesInInventory();
            plankSackVarbChange = false;
        }
	}

	private void loadFromConfig()
	{
		final String group = MahoganyHomesConfig.GROUP_NAME + "." + client.getAccountHash();
		final String name = configManager.getConfiguration(group, MahoganyHomesConfig.HOME_KEY);
		if (name == null)
		{
			return;
		}

		try
		{
			final Home h = Home.valueOf(name.trim().toUpperCase());
			setCurrentHome(h);
		}
		catch (IllegalArgumentException e)
		{
			log.warn("Stored unrecognized home: {}", name);
			currentHome = null;
			configManager.setConfiguration(group, MahoganyHomesConfig.HOME_KEY, null);
		}

		// Get contract tier from config if home was loaded successfully
		if (currentHome == null)
		{
			return;
		}

		final String tier = configManager.getConfiguration(group, MahoganyHomesConfig.TIER_KEY);
		if (tier == null)
		{
			return;
		}

		try
		{
			contractTier = Integer.parseInt(tier);
		}
		catch (IllegalArgumentException e)
		{
			log.warn("Stored unrecognized contract tier: {}", tier);
			contractTier = 0;
			configManager.unsetConfiguration(group, MahoganyHomesConfig.TIER_KEY);
		}
		updateResourcesInInventory();
	}

	private void updateConfig()
	{
		final String group = MahoganyHomesConfig.GROUP_NAME + "." + client.getAccountHash();
		if (currentHome == null)
		{
			configManager.unsetConfiguration(group, MahoganyHomesConfig.HOME_KEY);
			configManager.unsetConfiguration(group, MahoganyHomesConfig.TIER_KEY);
		}
		else
		{
			configManager.setConfiguration(group, MahoganyHomesConfig.HOME_KEY, currentHome.getName());
			configManager.setConfiguration(group, MahoganyHomesConfig.TIER_KEY, contractTier);
		}
	}

	private void refreshHintArrow(final WorldPoint playerPos)
	{
		client.clearHintArrow();
		if (currentHome == null || !config.displayHintArrows())
		{
			return;
		}

		if (isRestocking())
		{
			final WorldPoint bank = router.getBank();
			if (bank != null && bank.distanceTo2D(playerPos) <= BANK_ARROW_DISTANCE)
			{
				client.setHintArrow(bank);
			}
			return;
		}

		if (distanceBetween(currentHome.getArea(), playerPos) > 0)
		{
			client.setHintArrow(currentHome.getLocation());
		}
		else
		{
			// We are really close to house, only display a hint arrow if we are done.
			if (getCompletedCount() != 0)
			{
				return;
			}

			final Optional<NPC> npc = client.getNpcs().stream().filter(n -> n.getId() == currentHome.getNpcId()).findFirst();
			if (npc.isPresent())
			{
				client.setHintArrow(npc.get());
				return;
			}

			// Couldn't find the NPC, find the closest ladder to player
			WorldPoint location = null;
			int distance = Integer.MAX_VALUE;
			for (final GameObject obj : laddersToMark)
			{
				// Ensure ladder isn't in a nearby home.
				if (distanceBetween(currentHome.getArea(), obj.getWorldLocation()) > 0)
				{
					continue;
				}

				int diff = obj.getWorldLocation().distanceTo(client.getLocalPlayer().getWorldLocation());
				if (diff < distance)
				{
					distance = diff;
					location = obj.getWorldLocation();
				}
			}

			if (location != null)
			{
				client.setHintArrow(location);
			}
		}
	}

	int getCompletedCount()
	{
		if (currentHome == null)
		{
			return -1;
		}

		int count = 0;
		for (final Hotspot hotspot : Hotspot.values())
		{
			final boolean requiresAttention = doesHotspotRequireAttention(hotspot.getVarb());
			if (!requiresAttention)
			{
				continue;
			}

			count++;
		}

		return count;
	}

	boolean doesHotspotRequireAttention(final int varb)
	{
		final Integer val = varbMap.get(varb);
		if (val == null)
		{
			return false;
		}

		return val == 1 || val == 3 || val == 4;
	}

	// This check assumes objects are on the same plane as the WorldArea (ignores plane differences)
	int distanceBetween(final WorldArea area, final WorldPoint point)
	{
		return area.distanceTo(new WorldPoint(point.getX(), point.getY(), area.getPlane()));
	}

	BufferedImage getMapIcon()
	{
		if (mapIcon != null)
		{
			return mapIcon;
		}

		mapIcon = ImageUtil.getResourceStreamFromClass(getClass(), "map-icon.png");
		return mapIcon;
	}

	BufferedImage getMapArrow()
	{
		if (mapArrow != null)
		{
			return mapArrow;
		}

		mapArrow = ImageUtil.getResourceStreamFromClass(getClass(), "map-arrow-icon.png");
		return mapArrow;
	}

	boolean isPluginTimedOut()
	{
		return lastChanged != null && Duration.between(lastChanged, Instant.now()).compareTo(pluginTimeoutDuration) >= 0;
	}

	int getPointsForCompletingTask()
	{
		// Contracts reward 2-5 points depending on tier
		return getContractTier() + 1;
	}

	private void calculateContractTier()
	{
		int tier = 0;
		// Values 5-8 are the tier of contract completed
		for (int val : varbMap.values())
		{
			tier = Math.max(tier, val);
		}

		// Normalizes tier from 5-8 to 1-4
		tier -= 4;
		contractTier = Math.max(tier, 0);
	}

	public Set<Integer> getRepairableVarbs()
	{
		return varbMap.keySet()
			.stream()
			.filter(this::doesHotspotRequireAttention)
			.collect(Collectors.toSet());
	}

	private void refreshTeleportItem(final WorldPoint playerPos)
	{
		if (currentHome == null || teleportItem == null || !config.highlightTeleports())
		{
			return;
		}

		if (distanceBetween(currentHome.getArea(), playerPos) - teleportItem.Distance < 10)
		{
			teleportItem = null;
		}
	}

	private int getTierByText(final String tierText)
	{
		switch (tierText)
		{
			case "Beginner":
				return 1;
			case "Novice":
				return 2;
			case "Adept":
				return 3;
			case "Expert":
				return 4;
			default:
				return -1;
		}
	}

	void updateResourcesInInventory()
	{
		if (contractTier == 0)
		{
			this.numPlanksInInventory = 0;
			this.numSteelBarsInInventory = 0;
			this.numPlanksInSack = 0;
			return;
		}

		ItemContainer inventoryContainer = client.getItemContainer(InventoryID.INVENTORY.getId());
		if (isUsingMissingMaterials() && isInterfaceOpen(InterfaceID.SharedBank.UNIVERSE))
		{
			// Items taken from group storage only reach the inventory once it's saved
			final ItemContainer unsaved = client.getItemContainer(InventoryID.GROUP_STORAGE_INV.getId());
			inventoryContainer = unsaved != null ? unsaved : inventoryContainer;
		}
		if (inventoryContainer == null)
		{
			return;
		}
		final int plankId = PLANK_IDS.get(contractTier - 1);
		this.numPlanksInSack = inventoryContainer.contains(ItemID.PLANK_SACK) ? countPlankSackVarb(plankId) : 0;
		this.numPlanksInInventory = inventoryContainer.count(plankId) + this.numPlanksInSack;
		this.numSteelBarsInInventory = inventoryContainer.count(ItemID.STEEL_BAR);
	}

    int countPlankSackVarb(int plankID)
    {
        switch (plankID)
        {
            case ItemID.PLANK:
                return client.getVarbitValue(VarbitID.PLANK_SACK_PLAIN);
            case ItemID.OAK_PLANK:
                return client.getVarbitValue(VarbitID.PLANK_SACK_OAK);
            case ItemID.TEAK_PLANK:
                return client.getVarbitValue(VarbitID.PLANK_SACK_TEAK);
            case ItemID.MAHOGANY_PLANK:
                return client.getVarbitValue(VarbitID.PLANK_SACK_MAHOGANY);
        }
        return 0;
    }

	// The hotspots only tell us what a home needs while we're in it, so remember it for trips to the bank
	private void refreshRemainingMaterials(final WorldPoint playerPos)
	{
		if (distanceBetween(currentHome.getArea(), playerPos) > 0)
		{
			return;
		}

		// Without any task left either everything is done or the hotspots haven't loaded yet
		if (remainingMaterials != null || getCompletedCount() > 0)
		{
			remainingMaterials = currentHome.getHotspotObjects().getRequiredMaterialsForVarbs(getRepairableVarbs());
		}
	}

	/** The materials the current contract still needs, or null if that isn't known. */
	RequiredMaterials getRequiredMaterials()
	{
		if (currentHome == null || contractTier == 0)
		{
			return null;
		}
		return remainingMaterials != null && isUsingMissingMaterials() ? remainingMaterials
			: currentHome.getRequiredMaterialsByTier().getByTier(contractTier);
	}

	/** Shows the route to the home at once. One that may go to a bank waits for the next game tick. */
	private void showRouteHome()
	{
		if (!config.missingMaterialsRoute() && currentHome != null && client.getLocalPlayer() != null)
		{
			refreshShortestPath(client.getLocalPlayer().getWorldLocation());
		}
	}

	private void refreshShortestPath(final WorldPoint playerPos)
	{
		if (!config.useShortestPath())
		{
			return;
		}

		List<Map<Integer, Integer>> needed = Collections.emptyList();
		if (config.missingMaterialsRoute() && contractTier > 0)
		{
			if (client.getItemContainer(InventoryID.INVENTORY.getId()) == null)
			{
				// Still logging in, so we can't tell what they have
				return;
			}
			if (isHomeUnread(playerPos))
			{
				return;
			}
			updateResourcesInInventory();
			needed = getNeededItems(getRequiredMaterials(), PLANK_IDS.get(contractTier - 1), numPlanksInInventory,
				numPlanksInSack, numSteelBarsInInventory);
		}

		router.update(currentHome.getLocation(), needed, playerPos,
			isInterfaceOpen(InterfaceID.Bankmain.UNIVERSE) || isInterfaceOpen(InterfaceID.SharedBank.UNIVERSE));
	}

	private boolean isInterfaceOpen(final int componentId)
	{
		final Widget widget = client.getWidget(componentId);
		return widget != null && !widget.isHidden();
	}

	/**
	 * What the inventory must hold to be sure of having enough materials, each a map of item id to quantity, or empty
	 * if it already does. Planks in the plank sack are taken off, since Shortest Path can't see those.
	 */
	@VisibleForTesting
	static List<Map<Integer, Integer>> getNeededItems(final RequiredMaterials required, final int plankId,
		final int planks, final int planksInSack, final int steelBars)
	{
		if (required == null || (planks >= required.MaxPlanks && steelBars >= required.MaxSteelBars))
		{
			return Collections.emptyList();
		}

		final List<Map<Integer, Integer>> needed = new ArrayList<>();
		if (required.MaxPlanks > planksInSack)
		{
			needed.add(Collections.singletonMap(plankId, required.MaxPlanks - planksInSack));
		}
		if (required.MaxSteelBars > 0)
		{
			needed.add(Collections.singletonMap(ItemID.STEEL_BAR, required.MaxSteelBars));
		}
		return needed;
	}
}
