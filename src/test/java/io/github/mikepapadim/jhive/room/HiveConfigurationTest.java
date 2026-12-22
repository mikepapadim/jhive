package io.github.mikepapadim.jhive.room;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class HiveConfigurationTest {

    @Test
    void valuesOutsideTheRangeAreRefusedByName() {
        assertDoesNotThrow(() -> Hive.inRange("jhive.fps", 1, 1, 240));
        assertDoesNotThrow(() -> Hive.inRange("jhive.fps", 240, 1, 240));
        assertThrows(IllegalArgumentException.class, () -> Hive.inRange("jhive.fps", 241, 1, 240));
        var refused = assertThrows(IllegalArgumentException.class, () -> Hive.inRange("jhive.fps", 0, 1, 240));
        assertEquals("jhive.fps must be between 1 and 240, but is 0", refused.getMessage());
    }
}
