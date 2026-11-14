package me.primaryuan.carpet.magicbrush;

import me.primaryuan.carpet.command.MagicBrushCommand;
import me.primaryuan.carpet.util.TestRegistries;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 管理员清画的目标解析：必须恰好一人，多目标明确拒绝而不是取第一人 */
class MagicBrushAdminTargetTest {

    @BeforeAll
    static void bootstrap() {
        TestRegistries.bootstrap();
    }

    @Test
    void singlePlayerIsAccepted() {
        UUID id = UUID.randomUUID();
        assertEquals(id, MagicBrushCommand.singleTarget(List.of(id)));
    }

    @Test
    void multipleTargetsAreRejected() {
        assertNull(MagicBrushCommand.singleTarget(List.of(UUID.randomUUID(), UUID.randomUUID())),
                "@a 等选择器返回多人时必须拒绝");
    }

    @Test
    void emptyAndNullAreRejected() {
        assertNull(MagicBrushCommand.singleTarget(List.of()));
        assertNull(MagicBrushCommand.singleTarget(null));
    }
}
