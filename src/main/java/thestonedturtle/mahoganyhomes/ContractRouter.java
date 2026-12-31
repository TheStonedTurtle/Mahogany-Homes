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
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import net.runelite.api.coords.WorldPoint;

/**
 * Decides where the 'Shortest Path' plugin should lead the player for the current contract: to a bank while they are
 * short on supplies, and to the home once they aren't.
 *
 * <p>The bank is the one that makes the whole trip, player to bank to home, cheapest. Shortest Path finds it when it
 * is asked for a route to a home that needs items the bank holds. When it doesn't see those items in the bank (it
 * hasn't been opened yet, or they're elsewhere, such as in group storage) it ignores the need for them, so this
 * compares the trip through a few likely banks instead: the nearest one, and those near the home or near the route there.
 *
 * <p>Only the leg to the bank is shown. Shortest Path drops a route as soon as the player is near its end, which would
 * lose a route through a bank whenever the player is at or passes the home on the way there.
 *
 * <p>A bank only replaces a route that is still this one, or for a new contract the route shown when it began. The player
 * may have chosen another since, even while a bank was being looked for.
 *
 * <p>Must only be used from the client thread.
 */
class ContractRouter
{
	private static final String PATH = "path";
	private static final String QUERY = "query";
	private static final String GET_TARGET = "getTarget";
	private static final String STATUS_BANK = "BANK";
	private static final String REASON_CANCELLED = "CANCELLED";
	private static final String ID_PREFIX = "mahogany-homes:";

	/** How long supplies must stay short before leaving the home route; building updates them over several events. */
	static final int SHORT_TICKS = 5;
	/** How long to wait for an answer. The first search after starting the client can take a few seconds. */
	static final int ANSWER_TICKS = 20;
	/** How long to wait to hear what is shown, which takes no searching. */
	static final int SHOWN_TICKS = 2;
	/** Moving further than this in a tick is a teleport, after which another bank may be better. */
	private static final int TELEPORT_DISTANCE = 20;
	/**
	 * How close to a bank counts as being at it. Shortest Path has dropped the route by then (by default within 5 tiles),
	 * so a player who leaves without enough needs a new one.
	 */
	private static final int AT_BANK_DISTANCE = 10;
	private static final int MAX_CANCELLED = 3;
	private static final int BANKS_NEAR_HOME = 3;
	private static final int BANKS_NEAR_ROUTE = 4;

	private enum Heading
	{
		NOWHERE,
		HOME,
		BANK
	}

	private enum Asking
	{
		NOTHING,
		BEFORE_SEARCH,
		BEFORE_SHOWING
	}

	/** A bank on the way, with the cost of each leg once known. */
	private static class Candidate
	{
		private final WorldPoint bank;
		private Integer costTo;
		private Integer costFrom;

		private Candidate(final WorldPoint bank)
		{
			this.bank = bank;
		}

		private long total()
		{
			return (long) costTo + costFrom;
		}
	}

	private final BiConsumer<String, Map<String, Object>> shortestPath;
	private final Supplier<List<BankTile>> banks;
	private final Predicate<BankTile> canUse;

	private Heading heading = Heading.NOWHERE;
	private WorldPoint home;
	private List<Map<Integer, Integer>> supplies = Collections.emptyList();
	private WorldPoint lastPlayer;
	private boolean bankWasOpen;
	private int shortTicks;

	// The search for a bank. Answers to an earlier search are recognised by their number and ignored.
	private int search;
	private boolean searching;
	private boolean retry;
	private int waited;
	private int cancelled;
	private boolean bankShown;
	private boolean atBank;
	// Where the last route shown leads
	private Set<WorldPoint> shownPoints = Collections.emptySet();
	// Whether a route was shown for this home yet
	private boolean routeShown;
	// Where another route led when the first search for this home began, or null before that
	private Set<Object> replaceable;
	private Asking asking = Asking.NOTHING;
	// The answer to show, once it's clear that it doesn't replace another route
	private Object foundTarget;
	private Set<WorldPoint> foundPoints = Collections.emptySet();
	private List<Candidate> candidates = Collections.emptyList();
	// The banks the player can use, as of when the search began comparing them
	private List<BankTile> usableBanks = Collections.emptyList();
	// The way to the home without stopping at a bank
	private List<WorldPoint> routeHome = Collections.emptyList();

	/**
	 * @param shortestPath sends a message, by name and data, to the Shortest Path plugin
	 * @param banks every bank, only asked for once one is needed
	 * @param canUse whether the player has unlocked a bank
	 */
	ContractRouter(final BiConsumer<String, Map<String, Object>> shortestPath, final Supplier<List<BankTile>> banks,
		final Predicate<BankTile> canUse)
	{
		this.shortestPath = shortestPath;
		this.banks = banks;
		this.canUse = canUse;
	}

	/** Forgets the current route, so the next update shows one again. */
	void reset()
	{
		heading = Heading.NOWHERE;
		home = null;
		supplies = Collections.emptyList();
		lastPlayer = null;
		bankWasOpen = false;
		shortTicks = 0;
		stopSearch();
		bankShown = false;
		atBank = false;
		shownPoints = Collections.emptySet();
		routeShown = false;
		replaceable = null;
	}

	/** Whether the player is being led to a bank, or a bank is being looked for. */
	boolean isRestocking()
	{
		return heading == Heading.BANK;
	}

	/** The bank the player is being led to, or null while there is none or it's still being looked for. */
	WorldPoint getBank()
	{
		if (!isRestocking() || !bankShown)
		{
			return null;
		}
		// Without an answer from Shortest Path every bank is a target
		return shownPoints.stream().min(Comparator.comparingInt(p -> p.distanceTo2D(lastPlayer))).orElse(null);
	}

	/**
	 * Called every tick there is a contract.
	 *
	 * @param needed the items the player must carry, each a map of item id to quantity, or empty when they have enough
	 */
	void update(final WorldPoint home, final List<Map<Integer, Integer>> needed, final WorldPoint player,
		final boolean bankOpen)
	{
		if (!home.equals(this.home))
		{
			reset();
			this.home = home;
		}

		final boolean teleported = lastPlayer != null && lastPlayer.distanceTo2D(player) > TELEPORT_DISTANCE;
		final boolean bankClosed = bankWasOpen && !bankOpen;
		lastPlayer = player;
		bankWasOpen = bankOpen;

		if (needed.isEmpty())
		{
			shortTicks = 0;
			if (heading != Heading.HOME)
			{
				heading = Heading.HOME;
				stopSearch();
				bankShown = false;
				atBank = false;
				shownPoints = Collections.singleton(home);
				routeShown = true;
				final Map<String, Object> data = new HashMap<>();
				data.put("start", player);
				data.put("target", home);
				shortestPath.accept(PATH, data);
			}
			return;
		}

		if (heading == Heading.HOME && ++shortTicks < SHORT_TICKS)
		{
			return;
		}

		final boolean wasAtBank = atBank;
		atBank = bankShown && shownPoints.stream().anyMatch(p -> p.distanceTo2D(player) <= AT_BANK_DISTANCE);
		final boolean leftBank = wasAtBank && !atBank;

		// While the bank is open the player is still sorting out their supplies
		final boolean changed = !bankOpen && !needed.equals(supplies);
		if (heading != Heading.BANK || teleported || bankClosed || leftBank || changed)
		{
			heading = Heading.BANK;
			supplies = needed;
			cancelled = 0;
			stopSearch();
			searching = true;
			askWhatIsShown(Asking.BEFORE_SEARCH);
		}
		else if (retry)
		{
			startSearch();
		}
		else if (searching && ++waited >= (asking == Asking.NOTHING ? ANSWER_TICKS : SHOWN_TICKS))
		{
			if (asking == Asking.NOTHING)
			{
				searchFailed();
			}
			else
			{
				// Shortest Path isn't running
				afterAsking();
			}
		}
	}

	private void askWhatIsShown(final Asking when)
	{
		asking = when;
		waited = 0;
		final Map<String, Object> data = new HashMap<>();
		data.put("id", ID_PREFIX + search + ":shown");
		shortestPath.accept(GET_TARGET, data);
	}

	/** Handles a {@code currentTarget} message from Shortest Path, which may answer another plugin. */
	void onCurrentTarget(final Map<String, Object> current)
	{
		if (asking == Asking.NOTHING || !(ID_PREFIX + search + ":shown").equals(current.get("id")))
		{
			return;
		}

		final Set<Object> currentPoints = new HashSet<>();
		if (Boolean.TRUE.equals(current.get("set")) && current.get("target") instanceof Collection)
		{
			for (final Object target : (Collection<?>) current.get("target"))
			{
				currentPoints.add(target instanceof Map ? ((Map<?, ?>) target).get("point") : target);
			}
		}

		if (replaceable == null)
		{
			replaceable = currentPoints;
		}

		final boolean ours = !Collections.disjoint(currentPoints, shownPoints);
		if (!currentPoints.isEmpty() && !ours && (routeShown || !currentPoints.equals(replaceable)))
		{
			stopSearch();
			return;
		}
		afterAsking();
	}

	private void afterAsking()
	{
		if (asking == Asking.BEFORE_SEARCH)
		{
			startSearch();
		}
		else
		{
			showBanks(foundTarget, foundPoints);
		}
	}

	private void startSearch()
	{
		stopSearch();
		searching = true;
		query("via", null, needingSupplies(home));
	}

	private void stopSearch()
	{
		search++;
		searching = false;
		retry = false;
		asking = Asking.NOTHING;
		foundTarget = null;
		foundPoints = Collections.emptySet();
		waited = 0;
		candidates = Collections.emptyList();
		routeHome = Collections.emptyList();
		usableBanks = Collections.emptyList();
	}

	/** Handles a {@code result} message from Shortest Path, which may answer another plugin's query. */
	void onResult(final Map<String, Object> result)
	{
		final Object id = result.get("id");
		final String prefix = ID_PREFIX + search + ":";
		if (!searching || !(id instanceof String) || !((String) id).startsWith(prefix))
		{
			return;
		}
		waited = 0;

		if (REASON_CANCELLED.equals(result.get("reason")))
		{
			// Another path was requested meanwhile, which drops every waiting query
			stopSearch();
			if (++cancelled > MAX_CANCELLED)
			{
				searchFailed();
			}
			else
			{
				searching = true;
				retry = true;
			}
			return;
		}

		final String[] question = ((String) id).substring(prefix.length()).split(":");
		switch (question[0])
		{
			case "via":
				onTripThroughBank(result);
				break;
			case "nearest":
				onNearestBank(result);
				break;
			case "to":
				candidates.get(Integer.parseInt(question[1])).costTo = cost(result);
				compareCandidates();
				break;
			case "from":
				candidates.get(Integer.parseInt(question[1])).costFrom = cost(result);
				compareCandidates();
				break;
			default:
				break;
		}
	}

	private void onTripThroughBank(final Map<String, Object> result)
	{
		final List<WorldPoint> path = new ArrayList<>();
		if (Boolean.TRUE.equals(result.get("reached")) && result.get("path") instanceof List)
		{
			for (final Object step : (List<?>) result.get("path"))
			{
				if (step instanceof WorldPoint)
				{
					path.add((WorldPoint) step);
				}
			}
		}

		if (STATUS_BANK.equals(result.get("targetStatus")))
		{
			final Set<WorldPoint> bankPoints = points(banks.get());
			for (final WorldPoint step : path)
			{
				if (bankPoints.contains(step))
				{
					showBank(step);
					return;
				}
			}
		}

		routeHome = path;
		usableBanks = findUsableBanks();
		query("nearest", null, points(usableBanks));
	}

	private void onNearestBank(final Map<String, Object> result)
	{
		final int cost = cost(result);
		if (cost == Integer.MAX_VALUE || !(result.get("target") instanceof WorldPoint))
		{
			searchFailed();
			return;
		}

		final Set<WorldPoint> banks = new LinkedHashSet<>();
		banks.add((WorldPoint) result.get("target"));
		banks.addAll(banksNear(Collections.singletonList(home), BANKS_NEAR_HOME));
		banks.addAll(banksNear(routeHome, BANKS_NEAR_ROUTE));
		candidates = banks.stream().map(Candidate::new).collect(Collectors.toList());
		candidates.get(0).costTo = cost;
		for (int i = 0; i < candidates.size(); i++)
		{
			final WorldPoint bank = candidates.get(i).bank;
			if (i > 0)
			{
				query("to:" + i, null, bank);
			}
			query("from:" + i, bank, home);
		}
	}

	/** The usable banks closest to any of the points, each as its closest tile. */
	private List<WorldPoint> banksNear(final List<WorldPoint> points, final int limit)
	{
		if (points.isEmpty())
		{
			return Collections.emptyList();
		}

		final Map<String, WorldPoint> nearestTiles = new HashMap<>();
		final Map<String, Integer> distances = new HashMap<>();
		for (final BankTile tile : usableBanks)
		{
			final int distance = points.stream().mapToInt(tile.point::distanceTo2D).min().getAsInt();
			if (distance < distances.getOrDefault(tile.name, Integer.MAX_VALUE))
			{
				nearestTiles.put(tile.name, tile.point);
				distances.put(tile.name, distance);
			}
		}
		return distances.entrySet().stream()
			.sorted(Map.Entry.comparingByValue())
			.limit(limit)
			.map(entry -> nearestTiles.get(entry.getKey()))
			.collect(Collectors.toList());
	}

	private void compareCandidates()
	{
		if (candidates.stream().anyMatch(c -> c.costTo == null || c.costFrom == null))
		{
			return;
		}
		// The first is the nearest to the player, which wins ties and when no bank leads to the home
		showBank(Collections.min(candidates, Comparator.comparingLong(Candidate::total)).bank);
	}

	private void showBank(final WorldPoint bank)
	{
		found(needingSupplies(bank), Collections.singleton(bank));
	}

	/** Without a usable answer, keeps the bank already shown or else leads to whichever is nearest. */
	private void searchFailed()
	{
		if (bankShown)
		{
			stopSearch();
			return;
		}
		final Set<WorldPoint> points = points(findUsableBanks());
		found(points, points);
	}

	private void found(final Object target, final Set<WorldPoint> points)
	{
		// Leaves nothing that a late answer could still change
		stopSearch();
		searching = true;
		foundTarget = target;
		foundPoints = points;
		askWhatIsShown(Asking.BEFORE_SHOWING);
	}

	private void showBanks(final Object target, final Set<WorldPoint> points)
	{
		stopSearch();
		bankShown = true;
		atBank = false;
		routeShown = true;
		shownPoints = points;
		final Map<String, Object> data = new HashMap<>();
		data.put("target", target);
		shortestPath.accept(PATH, data);
	}

	private List<BankTile> findUsableBanks()
	{
		return banks.get().stream().filter(canUse).collect(Collectors.toList());
	}

	private static Set<WorldPoint> points(final List<BankTile> banks)
	{
		return banks.stream().map(b -> b.point).collect(Collectors.toSet());
	}

	/** A target that needs the supplies on arrival, which also makes Shortest Path list them at the bank. */
	private Map<String, Object> needingSupplies(final WorldPoint point)
	{
		final Map<String, Object> target = new HashMap<>();
		target.put("point", point);
		target.put("requirements", new ArrayList<>(supplies));
		return target;
	}

	/** @param start where to start, or null for where the player is */
	private void query(final String question, final WorldPoint start, final Object target)
	{
		final Map<String, Object> data = new HashMap<>();
		data.put("id", ID_PREFIX + search + ":" + question);
		if (start != null)
		{
			data.put("start", start);
		}
		data.put("target", target);
		shortestPath.accept(QUERY, data);
	}

	private static int cost(final Map<String, Object> result)
	{
		final Object cost = result.get("cost");
		return Boolean.TRUE.equals(result.get("reached")) && cost instanceof Integer && (Integer) cost >= 0
			? (Integer) cost : Integer.MAX_VALUE;
	}
}
