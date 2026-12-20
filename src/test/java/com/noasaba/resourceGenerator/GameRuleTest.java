package com.noasaba.resourceGenerator;

import org.bukkit.GameRule;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GameRuleTest {
    @Test void paperUsesAClass() {
        assertFalse(GameRule.class.isInterface());
    }

    @Test void configVersionNine() {
        assertEquals("minecraft:advance_weather", ResourceGenerator.ruleKey("doWeatherCycle"));
        assertEquals("minecraft:advance_time", ResourceGenerator.ruleKey("doDaylightCycle"));
        assertEquals("minecraft:keep_inventory", ResourceGenerator.ruleKey("keepInventory"));
        assertEquals("minecraft:mob_griefing", ResourceGenerator.ruleKey("mobGriefing"));
        assertEquals("minecraft:random_tick_speed", ResourceGenerator.ruleKey("randomTickSpeed"));
        assertEquals("minecraft:advance_time", ResourceGenerator.ruleKey("minecraft:advance_time"));
    }
}
