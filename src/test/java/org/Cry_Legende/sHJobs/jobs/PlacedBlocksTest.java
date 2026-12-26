package org.Cry_Legende.sHJobs.jobs;

import org.Cry_Legende.sHJobs.jobs.PlacedBlocks.Position;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Un gros lot de blocs (une zone au BuildStick) donne les mêmes marques que les mêmes blocs posés et cassés un par un. */
class PlacedBlocksTest {

    /** Monde dont seules les données de chunk existent ; les écritures sont comptées. */
    private static final class FakeWorld {
        final Map<String, int[]> chunks = new HashMap<>();
        final PlacedBlocks placed = new PlacedBlocks(new NamespacedKey("shjobs", "placed"));
        int writes;

        final World world = fake(World.class, Map.of(
            "getUID", (self, args) -> new UUID(1, 2),
            "getMinHeight", (self, args) -> -64,
            "getChunkAtAsync", (self, args) -> CompletableFuture.completedFuture(chunk(args[0] + "," + args[1]))));

        private Chunk chunk(String at) {
            PersistentDataContainer data = fake(PersistentDataContainer.class, Map.of(
                "get", (self, args) -> chunks.containsKey(at) ? chunks.get(at).clone() : null,
                "set", (self, args) -> write(at, ((int[]) args[2]).clone()),
                "remove", (self, args) -> write(at, null)));
            return fake(Chunk.class, Map.of("getPersistentDataContainer", (self, args) -> data));
        }

        private Object write(String at, int[] marks) {
            writes++;
            return marks == null ? chunks.remove(at) : chunks.put(at, marks);
        }

        Block block(Position at) {
            return fake(Block.class, Map.of(
                "getWorld", (self, args) -> world,
                "getX", (self, args) -> at.x(),
                "getY", (self, args) -> at.y(),
                "getZ", (self, args) -> at.z(),
                "getChunk", (self, args) -> chunk((at.x() >> 4) + "," + (at.z() >> 4))));
        }
    }

    private static <T> T fake(Class<T> type, Map<String, BiFunction<Object, Object[], Object>> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
            (self, method, args) -> answers.get(method.getName()).apply(self, args)));
    }

    private static void assertSameMarks(FakeWorld expected, FakeWorld actual) {
        assertEquals(expected.chunks.keySet(), actual.chunks.keySet());
        expected.chunks.forEach((at, marks) -> assertArrayEquals(marks, actual.chunks.get(at), at));
    }

    @Test
    void unLotVautLesMemesBlocsUnParUn() {
        Random random = new Random(26);
        FakeWorld one = new FakeWorld();
        FakeWorld all = new FakeWorld();
        for (int round = 0; round < 40; round++) {
            List<Position> blocks = new ArrayList<>();
            for (int i = random.nextInt(300); i > 0; i--) {
                blocks.add(new Position(random.nextInt(-20, 20), random.nextInt(-64, -60), random.nextInt(-20, 20)));
            }
            if (round % 2 == 0) {
                blocks.forEach(at -> one.placed.mark(one.block(at)));
                all.placed.marking(all.world, blocks).run();
            } else {
                blocks.forEach(at -> one.placed.consume(one.block(at)));
                all.placed.forgetting(all.world, blocks).run();
            }
            assertSameMarks(one, all);
        }
    }

    @Test
    void unBlocDuLotNeCompteQuUneFoisRecasse() {
        FakeWorld fake = new FakeWorld();
        Position low = new Position(-1, -64, -17);
        Position high = new Position(15, 319, 16);
        assertFalse(fake.placed.consume(fake.block(low)), "la copie du chunk est déjà lue");
        fake.placed.marking(fake.world, List.of(low, high)).run();
        assertTrue(fake.placed.consume(fake.block(low)));
        assertFalse(fake.placed.consume(fake.block(low)));
        fake.placed.forgetting(fake.world, List.of(low, high)).run();
        assertFalse(fake.placed.consume(fake.block(high)));
        assertTrue(fake.chunks.isEmpty());
    }

    @Test
    void chaqueChunkNEstEcritQuUneFoisEtGardeSaLimite() {
        FakeWorld fake = new FakeWorld();
        List<Position> column = new ArrayList<>();
        for (int i = 0; i < 40_000; i++) {
            column.add(new Position(i & 15, (i >> 8) - 64, (i >> 4) & 15));
        }
        Collections.shuffle(column, new Random(5));
        fake.placed.marking(fake.world, column).run();
        assertEquals(32_768, fake.chunks.get("0,0").length);
        fake.placed.marking(fake.world, column).run();
        assertEquals(1, fake.writes, "un chunk plein n'est pas réécrit");
        fake.placed.forgetting(fake.world, column).run();
        assertTrue(fake.chunks.isEmpty());
        assertEquals(2, fake.writes);
    }
}
