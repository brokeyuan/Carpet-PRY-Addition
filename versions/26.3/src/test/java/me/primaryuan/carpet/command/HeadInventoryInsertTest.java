package me.primaryuan.carpet.command;

import me.primaryuan.carpet.handler.playerHead.HeadItems;
import me.primaryuan.carpet.util.TestRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import sun.misc.Unsafe;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 通用头颅发放必须完整插入：容量不足时一个槽都不改。 */
class HeadInventoryInsertTest {
    @BeforeAll static void bootstrap() { TestRegistries.bootstrap(); }

    private static ItemStack heads(int count) {
        ItemStack stack = HeadItems.universal(1);
        stack.setCount(count);
        return stack;
    }

    private static ItemStack stone() {
        return new ItemStack(Items.STONE, 64);
    }

    private static TestPlayer player() {
        try {
            var field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            TestPlayer player = (TestPlayer) ((Unsafe) field.get(null)).allocateInstance(TestPlayer.class);
            player.inventory = new Inventory(player, new EntityEquipment());
            player.offhand = ItemStack.EMPTY;
            return player;
        } catch (ReflectiveOperationException problem) {
            throw new IllegalStateException(problem);
        }
    }

    private static void fillWithStone(Inventory inventory, int from, int to) {
        for (int slot = from; slot <= to; slot++) {
            inventory.setItem(slot, stone());
        }
    }

    @Test void fullInventoryRejectsWithoutAnyChange() {
        TestPlayer player = player();
        fillWithStone(player.getInventory(), 0, 35);
        assertFalse(HeadCommand.insertAll(player, heads(1), 1));
        for (int slot = 0; slot < 36; slot++) {
            assertEquals(Items.STONE, player.getInventory().getItem(slot).getItem(), "slot " + slot);
            assertEquals(64, player.getInventory().getItem(slot).getCount());
        }
    }

    @Test void singleRemainingStackSpaceRejects64() {
        TestPlayer player = player();
        player.getInventory().setItem(0, heads(63));
        fillWithStone(player.getInventory(), 1, 35);

        assertFalse(HeadCommand.insertAll(player, heads(64), 64),
                "63 个已有堆叠只有一个余量，64 个无法完整放下");
        assertEquals(63, player.getInventory().getItem(0).getCount(), "失败不得部分写入");
        for (int slot = 1; slot < 36; slot++) {
            assertEquals(64, player.getInventory().getItem(slot).getCount());
        }
        assertTrue(player.getOffhandItem().isEmpty());
    }

    @Test void singleRemainingStackSpaceAcceptsOne() {
        TestPlayer player = player();
        player.getInventory().setItem(0, heads(63));
        fillWithStone(player.getInventory(), 1, 35);

        assertTrue(HeadCommand.insertAll(player, heads(1), 1));
        assertEquals(64, player.getInventory().getItem(0).getCount());
    }

    @Test void partialStackAndFreeSlotSplitExactly() {
        TestPlayer player = player();
        player.getInventory().setItem(0, heads(63));
        player.getInventory().setItem(1, ItemStack.EMPTY);
        fillWithStone(player.getInventory(), 2, 35);

        assertTrue(HeadCommand.insertAll(player, heads(64), 64));
        assertEquals(64, player.getInventory().getItem(0).getCount());
        assertEquals(63, player.getInventory().getItem(1).getCount());
        assertEquals(HeadItems.universal(1).getItem(), player.getInventory().getItem(1).getItem());
        for (int slot = 2; slot < 36; slot++) {
            assertEquals(Items.STONE, player.getInventory().getItem(slot).getItem());
        }
    }

    @Test void offhandPartialStackParticipatesButEmptyOffhandIsNotASlot() {
        TestPlayer player = player();
        fillWithStone(player.getInventory(), 0, 35);
        player.setOffhand(heads(63));

        assertTrue(HeadCommand.insertAll(player, heads(1), 1), "副手同组件堆叠可接收 1 个");
        assertEquals(64, player.getOffhandItem().getCount());

        assertFalse(HeadCommand.insertAll(player, heads(64), 64), "副手已满且主背包无空间");
        assertEquals(64, player.getOffhandItem().getCount());
    }

    @Test void differentComponentsDoNotMerge() {
        TestPlayer player = player();
        ItemStack named = heads(63);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("我的宝贝"));
        player.getInventory().setItem(0, named);
        fillWithStone(player.getInventory(), 1, 35);

        assertFalse(HeadCommand.insertAll(player, heads(64), 64));
        assertEquals(63, player.getInventory().getItem(0).getCount());
        assertEquals("我的宝贝",
                player.getInventory().getItem(0).get(DataComponents.CUSTOM_NAME).getString());
    }

    @Test void multiplePartialStacksFillInVanillaOrder() {
        TestPlayer player = player();
        player.getInventory().setItem(0, heads(10));
        player.getInventory().setItem(1, heads(10));
        player.getInventory().setItem(2, heads(10));
        fillWithStone(player.getInventory(), 3, 35);

        assertTrue(HeadCommand.insertAll(player, heads(64), 64));
        assertEquals(64, player.getInventory().getItem(0).getCount());
        assertEquals(20, player.getInventory().getItem(1).getCount());
        assertEquals(10, player.getInventory().getItem(2).getCount());
    }

    @Test void zeroOrNegativeCountRejected() {
        TestPlayer player = player();
        assertFalse(HeadCommand.insertAll(player, heads(1), 0));
        assertFalse(HeadCommand.insertAll(player, heads(1), -1));
        assertTrue(player.getInventory().getItem(0).isEmpty());
    }

    static final class TestPlayer extends net.minecraft.server.level.ServerPlayer {
        Inventory inventory;
        ItemStack offhand;

        TestPlayer() {
            super(null, null, null, null);
        }

        @Override public Inventory getInventory() {
            return inventory;
        }

        @Override public ItemStack getOffhandItem() {
            return offhand;
        }

        void setOffhand(ItemStack stack) {
            this.offhand = stack;
        }
    }
}
