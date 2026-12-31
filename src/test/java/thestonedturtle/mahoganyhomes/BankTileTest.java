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

import java.util.List;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.ScriptID;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class BankTileTest
{
	private static final WorldPoint FALADOR = new WorldPoint(2946, 3368, 0);
	private static final WorldPoint CRAFTING_GUILD = new WorldPoint(2935, 3280, 0);
	private static final WorldPoint CORSAIR_COVE = new WorldPoint(2569, 2864, 0);

	private final Client client = mock(Client.class);
	private final List<BankTile> banks = BankTile.load();

	private boolean isUnlocked(final WorldPoint point)
	{
		final List<BankTile> tiles = banks.stream().filter(b -> b.point.equals(point)).collect(Collectors.toList());
		assertFalse(tiles.isEmpty());
		return tiles.stream().anyMatch(b -> b.isUnlocked(client));
	}

	// The game's script answers 2 for a finished quest and 1 for one not started
	private void setQuest(final Quest quest, final int answer)
	{
		final int[] stack = {0};
		when(client.getIntStack()).thenReturn(stack);
		doAnswer(call -> stack[0] = answer).when(client).runScript(eq(ScriptID.QUEST_STATUS_GET), eq(quest.getId()));
	}

	@Test
	public void banksWithoutAnUnlockAreOpenToAll()
	{
		assertTrue(isUnlocked(FALADOR));
		assertFalse(isUnlocked(CRAFTING_GUILD));
	}

	@Test
	public void eitherUnlockOpensTheCraftingGuild()
	{
		when(client.getBoostedSkillLevel(Skill.CRAFTING)).thenReturn(98);
		assertFalse(isUnlocked(CRAFTING_GUILD));
		when(client.getBoostedSkillLevel(Skill.CRAFTING)).thenReturn(99);
		assertTrue(isUnlocked(CRAFTING_GUILD));

		when(client.getBoostedSkillLevel(Skill.CRAFTING)).thenReturn(1);
		when(client.getVarbitValue(4464)).thenReturn(1);
		assertTrue(isUnlocked(CRAFTING_GUILD));
	}

	@Test
	public void questBanksNeedTheQuestFinished()
	{
		setQuest(Quest.THE_CORSAIR_CURSE, 1);
		assertEquals(QuestState.NOT_STARTED, Quest.THE_CORSAIR_CURSE.getState(client));
		assertFalse(isUnlocked(CORSAIR_COVE));
		setQuest(Quest.THE_CORSAIR_CURSE, 0);
		assertEquals(QuestState.IN_PROGRESS, Quest.THE_CORSAIR_CURSE.getState(client));
		assertFalse(isUnlocked(CORSAIR_COVE));
		setQuest(Quest.THE_CORSAIR_CURSE, 2);
		assertTrue(isUnlocked(CORSAIR_COVE));
	}

	@Test
	public void everyBankCanBeUnlocked()
	{
		when(client.getIntStack()).thenReturn(new int[] {2});
		when(client.getBoostedSkillLevel(any())).thenReturn(99);
		when(client.getVarbitValue(anyInt())).thenReturn(1);
		when(client.getVarpValue(anyInt())).thenReturn(2000);
		for (final BankTile bank : banks)
		{
			assertTrue(bank.name, bank.isUnlocked(client));
		}
	}

	@Test
	public void unknownQuestsLeaveABankLocked()
	{
		assertFalse(BankTile.parseUnlock("quest", "No Such Quest").test(client));
	}

	@Test
	public void varpsMustBeAboveTheirValue()
	{
		when(client.getVarpValue(4130)).thenReturn(1999);
		assertFalse(BankTile.parseUnlock("varp", "4130>1999").test(client));
		when(client.getVarpValue(4130)).thenReturn(2000);
		assertTrue(BankTile.parseUnlock("varp", "4130>1999").test(client));
	}
}
