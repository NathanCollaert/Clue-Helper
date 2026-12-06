package com.cluehelper.memory;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.Map;
import org.junit.Test;

public class GroupEditTest
{
	private static final int COINS = 995;
	private static final int SPADE = 952;

	@Test
	public void theEditedStorageIsKeptOnlyWhenTheInventoryArrivesAsEdited()
	{
		BankMemory.Seen storage = storageWithTheSpade();
		BankMemory.GroupEdit edit = edit(storage);
		assertNull("not the edited inventory yet", edit.savedBy(Map.of(COINS, 10, SPADE, 1)));
		assertSame("saved", storage, edit.savedBy(Map.of(COINS, 10)));
		assertNull("kept once only", edit.savedBy(Map.of(COINS, 10)));

		BankMemory.GroupEdit abandoned = edit(storageWithTheSpade());
		abandoned.savedBy(Map.of(COINS, 9, SPADE, 1));
		abandoned.savedBy(Map.of(COINS, 8, SPADE, 1));
		assertNull("abandoned after two other changes", abandoned.savedBy(Map.of(COINS, 10)));
	}

	private static BankMemory.Seen storageWithTheSpade()
	{
		BankMemory.Seen storage = new BankMemory.Seen();
		storage.items.put(SPADE, 1);
		return storage;
	}

	private static BankMemory.GroupEdit edit(BankMemory.Seen storage)
	{
		BankMemory.GroupEdit edit = new BankMemory.GroupEdit();
		edit.onEditedStorage(storage);
		edit.onEditedInventory(Map.of(COINS, 10));
		return edit;
	}
}
