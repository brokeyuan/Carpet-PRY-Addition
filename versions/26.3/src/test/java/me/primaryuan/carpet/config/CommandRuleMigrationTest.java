package me.primaryuan.carpet.config;

import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;

import static me.primaryuan.carpet.config.CommandRuleMigration.mergeValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CommandRuleMigrationTest {
    @Test
    void featureMustBeEnabledBeforeImportingItsOldPermission() {
        assertEquals("false", mergeValue("false", new JsonPrimitive("ops"), "true"));
        assertEquals("ops", mergeValue("true", new JsonPrimitive("ops"), "true"));
        assertEquals("false", mergeValue("true", new JsonPrimitive(false), "true"));
        assertEquals("3", mergeValue("true", new JsonPrimitive(3), "true"));
    }

    @Test
    void preservesRestrictedDefaultsAndExistingCombinedValues() {
        assertEquals("4", mergeValue("true", null, "4"));
        assertEquals("ops", mergeValue("true", new JsonPrimitive("invalid"), "ops"));
        assertEquals("2", mergeValue("2", new JsonPrimitive("4"), "true"));
        assertEquals("self", mergeValue("self", new JsonPrimitive("true"), "true"));
        assertEquals("ops", mergeValue("self", new JsonPrimitive("ops"), "true"));
    }
}
