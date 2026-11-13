package me.primaryuan.carpet.handler.playerHead;

import me.primaryuan.carpet.util.TestRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AnvilMenu;
import org.junit.jupiter.api.BeforeAll;
import sun.misc.Unsafe;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 关闭 universalHead 后，仍打开的铁砧应重算原版结果并同步，失效菜单不刷新。 */
class HeadAnvilRestoreTest {
    @BeforeAll static void bootstrap() { TestRegistries.bootstrap(); }

    @Test void openMenuIsRecomputedAndSynced() {
        TestPlayer player = player();
        CountingMenu menu = new CountingMenu(player.getInventory());
        player.containerMenu = menu;

        assertTrue(HeadAnvilHandler.restoreMenuIfOpen(menu, player));
        assertEquals(1, menu.results, "应重算原版结果");
        assertEquals(1, menu.broadcasts, "应同步给客户端");
    }

    @Test void closedMenuIsNotRefreshed() {
        TestPlayer player = player();
        CountingMenu menu = new CountingMenu(player.getInventory());
        player.containerMenu = null;

        assertFalse(HeadAnvilHandler.restoreMenuIfOpen(menu, player));
        assertEquals(0, menu.results);
        assertEquals(0, menu.broadcasts);
    }

    @Test void menuIsOnlyCurrentWhileOpen() {
        TestPlayer player = player();
        CountingMenu menu = new CountingMenu(player.getInventory());
        assertFalse(HeadAnvilHandler.menuStillOpen(player, menu), "菜单未打开");

        player.containerMenu = menu;
        assertTrue(HeadAnvilHandler.menuStillOpen(player, menu));
    }

    @Test void menuIsNotCurrentForDeadOrRemovedPlayer() throws Exception {
        TestPlayer player = player();
        CountingMenu menu = new CountingMenu(player.getInventory());
        player.containerMenu = menu;

        player.alive = false;
        assertFalse(HeadAnvilHandler.menuStillOpen(player, menu), "死亡后回调不得刷新");
        player.alive = true;

        markRemoved(player);
        assertFalse(HeadAnvilHandler.menuStillOpen(player, menu), "移除后回调不得刷新");
    }

    @Test void removedPlayerIsNotRefreshed() throws Exception {
        TestPlayer player = player();
        CountingMenu menu = new CountingMenu(player.getInventory());
        player.containerMenu = menu;
        markRemoved(player);

        assertFalse(HeadAnvilHandler.restoreMenuIfOpen(menu, player));
        assertEquals(0, menu.results);
    }

    private static TestPlayer player() {
        try {
            var field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            TestPlayer player = (TestPlayer) ((Unsafe) field.get(null)).allocateInstance(TestPlayer.class);
            player.inventory = new Inventory(player, new EntityEquipment());
            player.alive = true;
            return player;
        } catch (ReflectiveOperationException problem) {
            throw new IllegalStateException(problem);
        }
    }

    private static void markRemoved(TestPlayer player) throws Exception {
        var field = net.minecraft.world.entity.Entity.class.getDeclaredField("removalReason");
        field.setAccessible(true);
        field.set(player, net.minecraft.world.entity.Entity.RemovalReason.KILLED);
    }

    private static final class TestPlayer extends ServerPlayer {
        Inventory inventory;
        boolean alive = true;

        TestPlayer() {
            super(null, null, null, null);
        }

        @Override public Inventory getInventory() {
            return inventory;
        }

        @Override public boolean isAlive() {
            return alive;
        }
    }

    private static final class CountingMenu extends AnvilMenu {
        int results;
        int broadcasts;

        CountingMenu(Inventory inventory) {
            super(0, inventory);
        }

        @Override public void createResult() {
            results++;
        }

        @Override public void broadcastChanges() {
            broadcasts++;
        }
    }
}
