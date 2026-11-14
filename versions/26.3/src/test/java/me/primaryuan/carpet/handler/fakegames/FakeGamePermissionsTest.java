package me.primaryuan.carpet.handler.fakegames;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 权限纯规则：访问等级、管理员在线接管与假人排除。 */
class FakeGamePermissionsTest {

    @Test
    void accessLevelsMapToRoles() {
        assertTrue(FakeGamePermissions.pureAllowed(FakeGameSettings.Access.ALL, false, false));
        assertTrue(FakeGamePermissions.pureAllowed(FakeGameSettings.Access.MEMBERS, true, false));
        assertFalse(FakeGamePermissions.pureAllowed(FakeGameSettings.Access.MEMBERS, false, true));
        assertTrue(FakeGamePermissions.pureAllowed(FakeGameSettings.Access.HOST, true, true));
        assertFalse(FakeGamePermissions.pureAllowed(FakeGameSettings.Access.HOST, true, false));
        assertFalse(FakeGamePermissions.pureAllowed(FakeGameSettings.Access.ADMIN, true, true));
    }

    @Test
    void accessParsingIsCaseInsensitiveAndFallsBack() {
        assertEquals(FakeGameSettings.Access.ALL,
                FakeGameSettings.Access.parse("ALL", null));
        assertEquals(FakeGameSettings.Access.HOST,
                FakeGameSettings.Access.parse("host", FakeGameSettings.Access.ALL));
        assertEquals(FakeGameSettings.Access.MEMBERS,
                FakeGameSettings.Access.parse("unknown", FakeGameSettings.Access.MEMBERS));
        assertNull(FakeGameSettings.Access.parse("unknown", null));
    }

    @Test
    void actionNamesHaveLocalizationKeys() {
        for (FakeGamePermissions.Action action : FakeGamePermissions.Action.values()) {
            assertTrue(FakeGamePermissions.nameKey(action)
                    .startsWith("carpetprimaryuan.fakegames.permission."));
        }
    }
}
