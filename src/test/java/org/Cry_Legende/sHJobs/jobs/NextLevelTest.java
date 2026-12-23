package org.Cry_Legende.sHJobs.jobs;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NextLevelTest {

    @Test
    void compteLesQuetesDuJourPuisLesSuivantes() {
        assertEquals(2, NextLevel.quests(100, List.of(50L, 50L, 50L), 50));
        assertEquals(1, NextLevel.quests(10, List.of(75L), 50));
        assertEquals(3, NextLevel.quests(150, List.of(75L), 50));
        assertEquals(2, NextLevel.quests(100, List.of(), 50));
        assertEquals(0, NextLevel.quests(0, List.of(50L), 50));
        assertEquals(-1, NextLevel.quests(100, List.of(), 0));
    }
}
