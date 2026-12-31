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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.ItemID;
import net.runelite.api.coords.WorldPoint;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class ContractRouterTest
{
	private static final WorldPoint HOME = Home.BOB.getLocation();
	private static final WorldPoint PLAYER = new WorldPoint(2990, 3365, 0);
	private static final WorldPoint FALADOR = new WorldPoint(2946, 3368, 0);
	private static final WorldPoint VARROCK_EAST = new WorldPoint(3253, 3420, 0);
	private static final WorldPoint VARROCK_WEST = new WorldPoint(3185, 3440, 0);
	private static final WorldPoint GRAND_EXCHANGE = new WorldPoint(3162, 3489, 0);
	private static final WorldPoint CRAFTING_GUILD = new WorldPoint(2935, 3280, 0);
	private static final List<BankTile> BANKS = Arrays.asList(
		new BankTile(FALADOR, "Falador West", client -> true),
		new BankTile(VARROCK_EAST, "Varrock East", client -> true),
		new BankTile(new WorldPoint(3256, 3420, 0), "Varrock East", client -> true),
		new BankTile(VARROCK_WEST, "Varrock West", client -> true),
		new BankTile(GRAND_EXCHANGE, "Grand Exchange", client -> true),
		new BankTile(CRAFTING_GUILD, "Crafting Guild", client -> true));
	private static final List<Map<Integer, Integer>> ENOUGH = Collections.emptyList();
	private static final List<Map<Integer, Integer>> SHORT =
		Collections.singletonList(Collections.singletonMap(ItemID.MAHOGANY_PLANK, 17));

	private final List<Map<String, Object>> paths = new ArrayList<>();
	private final List<Map<String, Object>> queries = new ArrayList<>();
	// What Shortest Path is showing, or null when nothing
	private Object shown;
	private boolean craftingGuildUnlocked;
	private final ContractRouter router = new ContractRouter(this::receive, () -> BANKS, this::canUse);

	private boolean canUse(final BankTile bank)
	{
		return craftingGuildUnlocked || !bank.point.equals(CRAFTING_GUILD);
	}

	private void receive(final String name, final Map<String, Object> data)
	{
		switch (name)
		{
			case "path":
				paths.add(data);
				shown = data.get("target");
				break;
			case "query":
				queries.add(data);
				break;
			case "getTarget":
				final Map<String, Object> current = new HashMap<>();
				current.put("id", data.get("id"));
				current.put("set", shown != null);
				current.put("target", shown instanceof Collection ? shown : Collections.singletonList(shown));
				currentTargets.add(current);
				break;
		}
	}

	private final List<Map<String, Object>> currentTargets = new ArrayList<>();

	private void tick(final List<Map<Integer, Integer>> needed)
	{
		update(needed, PLAYER, false);
	}

	// Shortest Path answers later on the same tick
	private void update(final List<Map<Integer, Integer>> needed, final WorldPoint player, final boolean bankOpen)
	{
		router.update(HOME, needed, player, bankOpen);
		answerWhatIsShown(router);
	}

	private void answerWhatIsShown(final ContractRouter router)
	{
		while (!currentTargets.isEmpty())
		{
			router.onCurrentTarget(currentTargets.remove(0));
		}
	}

	private static Object pointOf(final Object target)
	{
		return target instanceof Map ? ((Map<?, ?>) target).get("point") : target;
	}

	private Object shownTarget()
	{
		return pointOf(paths.get(paths.size() - 1).get("target"));
	}

	private Map<String, Object> lastQuery()
	{
		return queries.get(queries.size() - 1);
	}

	private void answer(final Map<String, Object> query, final int cost, final WorldPoint target, final String status,
		final WorldPoint... path)
	{
		router.onResult(result(query, cost, target, status, path));
		answerWhatIsShown(router);
	}

	private static Map<String, Object> result(final Map<String, Object> query, final int cost, final WorldPoint target,
		final String status, final WorldPoint... path)
	{
		final Map<String, Object> result = new HashMap<>();
		result.put("id", query.get("id"));
		result.put("reached", cost >= 0);
		result.put("reason", cost >= 0 ? "TARGET_REACHED" : "SEARCH_EXHAUSTED");
		result.put("cost", cost);
		result.put("target", target);
		result.put("targetStatus", status);
		result.put("path", Arrays.asList(path));
		return result;
	}

	private void cancel(final Map<String, Object> query)
	{
		final Map<String, Object> result = new HashMap<>();
		result.put("id", query.get("id"));
		result.put("reached", false);
		result.put("reason", "CANCELLED");
		router.onResult(result);
		answerWhatIsShown(router);
	}

	private void showBank(final WorldPoint bank)
	{
		answer(lastQuery(), 50, HOME, "BANK", PLAYER, bank, HOME);
		assertEquals(bank, shownTarget());
	}

	@Test
	public void enoughSuppliesLeadHomeOnce()
	{
		tick(ENOUGH);
		tick(ENOUGH);
		assertEquals(1, paths.size());
		assertEquals(PLAYER, paths.get(0).get("start"));
		assertEquals(HOME, shownTarget());
		assertTrue(queries.isEmpty());
	}

	@Test
	public void shortSuppliesLeadToTheBankOnTheWayThenHome()
	{
		tick(SHORT);
		assertTrue(paths.isEmpty());
		final Map<?, ?> target = (Map<?, ?>) lastQuery().get("target");
		assertEquals(HOME, target.get("point"));
		assertEquals(SHORT, target.get("requirements"));
		assertFalse(lastQuery().containsKey("start"));

		answer(lastQuery(), 50, HOME, "BANK", PLAYER, new WorldPoint(3213, 3424, 0), VARROCK_EAST, HOME);
		assertEquals(1, paths.size());
		assertEquals(VARROCK_EAST, shownTarget());
		assertEquals(SHORT, ((Map<?, ?>) paths.get(0).get("target")).get("requirements"));

		tick(SHORT);
		assertEquals(1, paths.size());

		tick(ENOUGH);
		assertEquals(2, paths.size());
		assertEquals(HOME, shownTarget());
	}

	@Test
	public void usesABankOnlySomeAccountsCanWhenShortestPathDoes()
	{
		tick(SHORT);
		showBank(CRAFTING_GUILD);
	}

	@Test
	public void unseenSuppliesCompareTheWholeTripThroughEachBank()
	{
		tick(SHORT);
		// Shortest Path would go straight home
		answer(lastQuery(), 40, HOME, "UNKNOWN", PLAYER, VARROCK_EAST, HOME);
		assertTrue(paths.isEmpty());

		final Collection<?> nearest = (Collection<?>) lastQuery().get("target");
		assertTrue(nearest.contains(FALADOR));
		assertFalse(nearest.contains(CRAFTING_GUILD));
		final Map<String, Object> nearestQuery = lastQuery();
		queries.clear();
		answer(nearestQuery, 20, FALADOR, null);

		// To and from the three banks near Bob, and from Falador
		assertEquals(7, queries.size());
		for (final Map<String, Object> query : new ArrayList<>(queries))
		{
			assertTrue(paths.isEmpty());
			final Object start = query.get("start");
			final Object target = query.get("target");
			final Object bank = start == null ? target : start;
			final int toBank = 30;
			final int fromBank = bank.equals(FALADOR) ? 45 : bank.equals(VARROCK_EAST) ? 25 : 60;
			answer(query, start == null ? toBank : fromBank, (WorldPoint) target, null);
		}
		// 30 + 25 beats 20 + 45
		assertEquals(1, paths.size());
		assertEquals(VARROCK_EAST, shownTarget());
	}

	@Test
	public void unseenSuppliesConsiderABankAlongTheRoute()
	{
		// Neither the nearest to the player nor one of the three nearest the home
		final WorldPoint home = Home.JESS.getLocation();
		final List<BankTile> banks = new ArrayList<>(BANKS);
		for (int i = 0; i < 3; i++)
		{
			banks.add(new BankTile(new WorldPoint(home.getX() + 30 + i, home.getY(), 0), "Near home " + i, client -> true));
		}
		final ContractRouter router = new ContractRouter(this::receive, () -> banks, this::canUse);
		router.update(home, SHORT, PLAYER, false);
		answerWhatIsShown(router);
		router.onResult(result(lastQuery(), 200, home, "UNKNOWN", PLAYER, new WorldPoint(3184, 3508, 0),
			new WorldPoint(3165, 3489, 0), home));
		final Map<String, Object> nearest = lastQuery();
		queries.clear();
		router.onResult(result(nearest, 20, FALADOR, null));

		for (final Map<String, Object> query : new ArrayList<>(queries))
		{
			final Object start = query.get("start");
			final Object bank = start == null ? query.get("target") : start;
			assertFalse(bank.equals(CRAFTING_GUILD));
			router.onResult(result(query, bank.equals(GRAND_EXCHANGE) ? 80 : 150, (WorldPoint) query.get("target"), null));
		}
		answerWhatIsShown(router);
		assertEquals(1, paths.size());
		// 80 + 80 beats Falador's 20 + 150
		assertEquals(GRAND_EXCHANGE, shownTarget());
	}

	@Test
	public void ignoresAnswersToOtherQueries()
	{
		tick(SHORT);
		final Map<String, Object> old = lastQuery();
		final Map<String, Object> other = new HashMap<>();
		other.put("id", "another-plugin");
		answer(other, 5, HOME, "BANK", FALADOR);
		answer(new HashMap<>(), 5, HOME, "BANK", FALADOR);
		assertTrue(paths.isEmpty());

		tick(ENOUGH);
		answer(old, 5, HOME, "BANK", FALADOR);
		assertEquals(1, paths.size());
		assertEquals(HOME, shownTarget());
	}

	@Test
	public void supplyDipWhileBuildingKeepsTheHomeRoute()
	{
		tick(ENOUGH);
		for (int i = 1; i < ContractRouter.SHORT_TICKS; i++)
		{
			tick(SHORT);
		}
		tick(ENOUGH);
		for (int i = 1; i < ContractRouter.SHORT_TICKS; i++)
		{
			tick(SHORT);
		}
		assertTrue(queries.isEmpty());

		tick(SHORT);
		assertEquals(1, queries.size());
	}

	@Test
	public void searchesAgainAfterATeleport()
	{
		tick(SHORT);
		showBank(FALADOR);
		update(SHORT, new WorldPoint(PLAYER.getX() + 2, PLAYER.getY(), 0), false);
		assertEquals(1, queries.size());

		update(SHORT, new WorldPoint(3213, 3424, 0), false);
		assertEquals(2, queries.size());
		showBank(VARROCK_EAST);
	}

	@Test
	public void searchesAgainWhenTheBankClosesWithoutEnough()
	{
		final List<Map<Integer, Integer>> fewer =
			Collections.singletonList(Collections.singletonMap(ItemID.MAHOGANY_PLANK, 10));
		tick(SHORT);
		showBank(FALADOR);
		// Filling the plank sack changes what's needed, but they aren't done yet
		update(fewer, PLAYER, true);
		update(SHORT, PLAYER, true);
		assertEquals(1, queries.size());
		update(SHORT, PLAYER, false);
		assertEquals(2, queries.size());
	}

	@Test
	public void searchesAgainWhenLeavingTheBankWithoutEnough()
	{
		update(SHORT, new WorldPoint(FALADOR.getX() + 15, FALADOR.getY(), 0), false);
		showBank(FALADOR);
		update(SHORT, FALADOR, true);
		update(SHORT, FALADOR, false);
		showBank(FALADOR);
		assertEquals(2, queries.size());

		// Shortest Path drops a route that ends where the player is
		shown = null;
		update(SHORT, FALADOR, false);
		update(SHORT, new WorldPoint(FALADOR.getX() + 10, FALADOR.getY(), 0), false);
		assertEquals(2, queries.size());
		assertTrue(router.isRestocking());

		update(SHORT, new WorldPoint(FALADOR.getX() + 11, FALADOR.getY(), 0), false);
		assertEquals(3, queries.size());
		showBank(FALADOR);

		// Once is enough while they keep walking
		update(SHORT, new WorldPoint(FALADOR.getX() + 12, FALADOR.getY(), 0), false);
		assertEquals(3, queries.size());
	}

	@Test
	public void leavingTheBankWithEnoughLeadsHomeOnly()
	{
		update(SHORT, new WorldPoint(FALADOR.getX() + 15, FALADOR.getY(), 0), false);
		showBank(FALADOR);
		update(SHORT, FALADOR, true);
		update(ENOUGH, FALADOR, true);
		update(ENOUGH, new WorldPoint(FALADOR.getX() + 15, FALADOR.getY(), 0), false);
		assertEquals(1, queries.size());
		assertEquals(HOME, shownTarget());
		assertFalse(router.isRestocking());
	}

	@Test
	public void knowsTheBankOnlyWhileLeadingToIt()
	{
		tick(SHORT);
		assertEquals(null, router.getBank());
		showBank(VARROCK_EAST);
		assertEquals(VARROCK_EAST, router.getBank());
		tick(ENOUGH);
		assertEquals(null, router.getBank());
	}

	@Test
	public void leavesAnotherRouteAlone()
	{
		tick(SHORT);
		showBank(FALADOR);
		shown = new WorldPoint(3000, 3000, 0);
		update(SHORT, new WorldPoint(3213, 3424, 0), false);
		assertEquals(1, queries.size());
		assertEquals(1, paths.size());

		tick(ENOUGH);
		assertEquals(HOME, shownTarget());
	}

	@Test
	public void keepsLeavingAnotherRouteAlone()
	{
		tick(ENOUGH);
		shown = new WorldPoint(3000, 3000, 0);
		for (int i = 0; i < ContractRouter.SHORT_TICKS; i++)
		{
			tick(SHORT);
		}
		update(SHORT, new WorldPoint(3213, 3424, 0), false);
		update(SHORT, PLAYER, true);
		tick(SHORT);
		assertTrue(queries.isEmpty());
		assertEquals(1, paths.size());
	}

	@Test
	public void leavesARouteChosenDuringTheSearchAlone()
	{
		tick(SHORT);
		shown = new WorldPoint(3000, 3000, 0);
		cancel(lastQuery());
		tick(SHORT);
		answer(lastQuery(), 50, HOME, "BANK", PLAYER, FALADOR, HOME);
		assertTrue(paths.isEmpty());

		// Nor once every retry was cancelled
		update(SHORT, new WorldPoint(3213, 3424, 0), false);
		for (int i = 0; i < 4; i++)
		{
			cancel(lastQuery());
			update(SHORT, new WorldPoint(3213, 3424, 0), false);
		}
		assertTrue(paths.isEmpty());
	}

	@Test
	public void aNewContractReplacesTheRouteShownBefore()
	{
		shown = new WorldPoint(3000, 3000, 0);
		tick(SHORT);
		showBank(FALADOR);
	}

	@Test
	public void changingTheBankDoesNotCountAsLeavingIt()
	{
		update(SHORT, FALADOR, false);
		showBank(FALADOR);
		update(SHORT, FALADOR, true);
		update(SHORT, FALADOR, false);
		showBank(VARROCK_EAST);
		update(SHORT, FALADOR, false);
		assertEquals(2, queries.size());
	}

	@Test
	public void searchesAgainOnceTheRouteIsFinished()
	{
		tick(SHORT);
		showBank(FALADOR);
		shown = null;
		update(SHORT, new WorldPoint(3213, 3424, 0), false);
		assertEquals(2, queries.size());
	}

	@Test
	public void leadsHomeWhileTheBankIsStillOpen()
	{
		tick(SHORT);
		showBank(FALADOR);
		update(ENOUGH, FALADOR, true);
		assertEquals(HOME, shownTarget());
	}

	@Test
	public void retriesCancelledSearchesThenLeadsToAnyBank()
	{
		tick(SHORT);
		for (int i = 0; i < 3; i++)
		{
			cancel(lastQuery());
			assertTrue(paths.isEmpty());
			tick(SHORT);
			assertEquals(i + 2, queries.size());
		}
		cancel(lastQuery());
		assertEquals(1, paths.size());
		assertTrue(((Collection<?>) paths.get(0).get("target")).contains(FALADOR));
		tick(SHORT);
		assertEquals(4, queries.size());
	}

	@Test
	public void choosesTheNearestBankWithoutShortestPath()
	{
		for (int i = 0; i <= ContractRouter.ANSWER_TICKS + 2 * ContractRouter.SHOWN_TICKS; i++)
		{
			router.update(HOME, SHORT, PLAYER, false);
		}
		assertEquals(FALADOR, router.getBank());
	}

	@Test
	public void leadsToAnyBankWithoutAnAnswer()
	{
		for (int i = 0; i < ContractRouter.ANSWER_TICKS; i++)
		{
			tick(SHORT);
			assertTrue(paths.isEmpty());
		}
		tick(SHORT);
		assertEquals(1, paths.size());
		assertTrue(((Collection<?>) paths.get(0).get("target")).contains(FALADOR));
		// The nearest
		assertEquals(FALADOR, router.getBank());
	}

	@Test
	public void keepsTheShownBankWhenALaterSearchFails()
	{
		tick(SHORT);
		showBank(FALADOR);
		update(SHORT, new WorldPoint(1900, 5700, 0), false);
		answer(lastQuery(), -1, HOME, null);
		answer(lastQuery(), -1, FALADOR, null);
		assertEquals(1, paths.size());
	}

	@Test
	public void aNewHomeStartsOver()
	{
		tick(SHORT);
		showBank(FALADOR);
		router.update(Home.JESS.getLocation(), SHORT, PLAYER, false);
		answerWhatIsShown(router);
		assertEquals(2, queries.size());
		assertEquals(Home.JESS.getLocation(), pointOf(lastQuery().get("target")));
	}

	@Test
	public void unseenSuppliesConsiderABankOnceItIsUnlocked()
	{
		tick(SHORT);
		answer(lastQuery(), 40, HOME, "UNKNOWN", PLAYER, HOME);
		assertFalse(((Collection<?>) lastQuery().get("target")).contains(CRAFTING_GUILD));

		// Unlocked since the last search
		craftingGuildUnlocked = true;
		update(SHORT, new WorldPoint(3213, 3424, 0), false);
		answer(lastQuery(), 40, HOME, "UNKNOWN", PLAYER, HOME);
		assertTrue(((Collection<?>) lastQuery().get("target")).contains(CRAFTING_GUILD));
	}

	private static List<Map<Integer, Integer>> needed(final int planks, final int inSack, final int bars)
	{
		return MahoganyHomesPlugin.getNeededItems(new RequiredMaterials(9, 11, 0, 1), ItemID.OAK_PLANK, planks, inSack, bars);
	}

	@Test
	public void neededItemsCoverTheMostTheHomeCouldTake()
	{
		assertEquals(ENOUGH, needed(11, 0, 1));
		assertEquals(ENOUGH, needed(28, 28, 1));

		final Map<Integer, Integer> bar = Collections.singletonMap(ItemID.STEEL_BAR, 1);
		// Enough for the least it could take, but not for the most
		assertEquals(Arrays.asList(Collections.singletonMap(ItemID.OAK_PLANK, 11), bar), needed(10, 0, 1));
		assertEquals(Arrays.asList(Collections.singletonMap(ItemID.OAK_PLANK, 7), bar), needed(4, 4, 0));
		assertEquals(Collections.singletonList(bar), needed(28, 28, 0));
	}

	@Test
	public void finishedOrUnknownHomesNeedNothing()
	{
		assertEquals(ENOUGH, MahoganyHomesPlugin.getNeededItems(null, ItemID.PLANK, 0, 0, 0));
		assertEquals(ENOUGH, MahoganyHomesPlugin.getNeededItems(new RequiredMaterials(0, 0, 0, 0), ItemID.PLANK, 0, 0, 0));
	}
}
