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
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.ToIntBiFunction;
import net.runelite.api.Client;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;

/** A tile a bank can be used from. */
final class BankTile
{
	private static final String RESOURCE = "banks.tsv";

	final WorldPoint point;
	/** The bank's name, shared by all of its tiles. */
	final String name;
	private final Predicate<Client> unlock;

	BankTile(final WorldPoint point, final String name, final Predicate<Client> unlock)
	{
		this.point = point;
		this.name = name;
		this.unlock = unlock;
	}

	/** Whether the logged in account can use this bank. Must only be called from the client thread. */
	boolean isUnlocked(final Client client)
	{
		return unlock.test(client);
	}

	static List<BankTile> load()
	{
		final List<BankTile> tiles = new ArrayList<>();
		try (BufferedReader reader = new BufferedReader(
			new InputStreamReader(BankTile.class.getResourceAsStream(RESOURCE), StandardCharsets.UTF_8)))
		{
			String line;
			while ((line = reader.readLine()) != null)
			{
				if (line.isEmpty() || line.startsWith("#"))
				{
					continue;
				}
				final String[] columns = line.split("\t");
				final WorldPoint point = new WorldPoint(Integer.parseInt(columns[0]), Integer.parseInt(columns[1]),
					Integer.parseInt(columns[2]));
				final Predicate<Client> unlock = columns.length > 4 ? parseUnlock(columns[4], columns[5]) : client -> true;
				tiles.add(new BankTile(point, columns[3], unlock));
			}
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
		return tiles;
	}

	@VisibleForTesting
	static Predicate<Client> parseUnlock(final String type, final String unlock)
	{
		switch (type)
		{
			case "quest":
				// A quest this version of RuneLite doesn't know leaves the bank locked
				final Optional<Quest> quest = Arrays.stream(Quest.values())
					.filter(q -> q.getName().equals(unlock))
					.findFirst();
				return client -> quest.isPresent() && quest.get().getState(client) == QuestState.FINISHED;
			case "skill":
				final String[] skillAndLevel = unlock.split(" ");
				final Skill skill = Skill.valueOf(skillAndLevel[0].toUpperCase(Locale.ENGLISH));
				final int level = Integer.parseInt(skillAndLevel[1]);
				return client -> client.getBoostedSkillLevel(skill) >= level;
			case "varbit":
				return parseValue(unlock, Client::getVarbitValue);
			case "varp":
				return parseValue(unlock, Client::getVarpValue);
			default:
				throw new IllegalArgumentException("Unknown unlock type: " + type);
		}
	}

	/** @param condition an id and the value it must have or be above, such as {@code 4481=1} or {@code 4130>1999} */
	private static Predicate<Client> parseValue(final String condition, final ToIntBiFunction<Client, Integer> read)
	{
		final String[] idAndValue = condition.split("[=>]");
		final int id = Integer.parseInt(idAndValue[0]);
		final int value = Integer.parseInt(idAndValue[1]);
		return condition.contains(">")
			? client -> read.applyAsInt(client, id) > value
			: client -> read.applyAsInt(client, id) == value;
	}
}
