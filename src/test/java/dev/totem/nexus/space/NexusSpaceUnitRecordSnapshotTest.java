package dev.totem.nexus.space;

import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class NexusSpaceUnitRecordSnapshotTest {
    private static final UUID OWNER = id(900);

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void captureBudgetsRecordsAcrossPagesAndNeverPublishesPartialData() {
        var registry = new NexusSpaceUnitSavedData();
        List<NexusSpaceUnitRecord> expected = new ArrayList<>();
        for (int index = 1; index <= 161; index++) {
            var record = record(index, SpaceUnitType.LODESTONE, SpaceUnitStatus.ACTIVE);
            expected.add(record);
            registry.put(record);
        }
        var capture = registry.beginRecordSnapshot();
        int work = 0;
        while (!capture.complete()) {
            assertThrows(IllegalStateException.class, capture::result);
            int used = capture.advance(7);
            assertTrue(used > 0 && used <= 7);
            work += used;
        }
        var snapshot = capture.result();
        assertEquals(161, work);
        assertEquals(work, snapshot.size());
        assertEquals(expected, contents(snapshot));
        assertEquals(expected, contents(snapshot)); // independent iterators
        assertEquals(0, capture.advance(1));
        assertSame(snapshot, capture.result());
        assertTrue(snapshot.isCurrent());
        Iterator<NexusSpaceUnitRecord> iterator = snapshot.iterator();
        assertSame(expected.getFirst(), iterator.next()); // no deep geometry copy
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        while (iterator.hasNext()) iterator.next();
        assertThrows(NoSuchElementException.class, iterator::next);
    }

    @Test
    void captureCreationAndResultDoNotTraverseTheSource() {
        AtomicInteger reads = new AtomicInteger();
        var value = record(1, SpaceUnitType.LODESTONE, SpaceUnitStatus.ACTIVE);
        Iterator<NexusSpaceUnitRecord> source = new Iterator<>() {
            @Override public boolean hasNext() { return reads.get() < 130; }
            @Override public NexusSpaceUnitRecord next() { reads.incrementAndGet(); return value; }
        };
        var capture = new NexusSpaceUnitRecordSnapshot.Capture(source, () -> true);
        assertEquals(0, reads.get());
        assertEquals(3, capture.advance(3));
        assertEquals(3, reads.get());
        assertEquals(127, capture.advance(200));
        assertEquals(130, reads.get());
        assertEquals(130, capture.result().size());
        assertEquals(130, reads.get());
    }

    @Test
    void everyPureRegistryMutationInvalidatesAnInProgressCapture() {
        List<Consumer<NexusSpaceUnitSavedData>> mutations = List.of(
                data -> data.put(record(4, SpaceUnitType.LODESTONE, SpaceUnitStatus.ACTIVE)),
                data -> data.put(data.get(id(1)).orElseThrow().withName("replacement", 1)),
                data -> assertTrue(data.setLodestoneName(id(1), OWNER, "renamed", 1).isPresent()),
                data -> assertTrue(data.setLodestoneVisibility(id(1), OWNER, SpaceUnitVisibility.PUBLIC, 1).isPresent()),
                data -> assertTrue(data.setLodestoneAdministrator(id(1), OWNER, id(901), true, 1).isPresent()),
                data -> assertTrue(data.setLodestoneAllowedPlayer(id(1), OWNER, id(901), true, 1).isPresent()),
                data -> assertTrue(data.disableLodestone(id(1), 1)),
                data -> assertTrue(data.bindDeathBackpack(id(2), id(21), 1)),
                data -> assertTrue(data.moveDeathBackpack(id(2), id(20), OWNER,
                        Level.OVERWORLD, new BlockPos(30, 64, 0), 1)),
                data -> assertTrue(data.disableDeathUnit(OWNER, id(2), 1)),
                data -> assertTrue(data.recoverDeathUnit(id(2), 1)),
                data -> assertTrue(data.purgeInactiveDeathUnit(id(3))));
        for (var mutation : mutations) {
            var registry = fixture();
            var capture = registry.beginRecordSnapshot();
            assertEquals(1, capture.advance(1));
            mutation.accept(registry);
            assertFalse(capture.complete());
            assertThrows(IllegalStateException.class, () -> capture.advance(1));
            assertThrows(IllegalStateException.class, capture::result);
            var restarted = registry.beginRecordSnapshot();
            while (!restarted.complete()) restarted.advance(2);
            var expected = new ArrayList<NexusSpaceUnitRecord>();
            registry.forEachRecord(expected::add);
            assertEquals(Set.copyOf(expected), Set.copyOf(contents(restarted.result())));
        }
    }

    @Test
    void changesBeforeFirstAdvanceOrAfterCompletionCannotPublishAStaleSnapshot() {
        var registry = fixture();
        var before = registry.beginRecordSnapshot();
        registry.put(registry.get(id(1)).orElseThrow());
        assertThrows(IllegalStateException.class, () -> before.advance(1));
        var after = registry.beginRecordSnapshot();
        after.advance(10);
        var snapshot = after.result();
        var original = contents(snapshot);
        registry.setLodestoneName(id(1), OWNER, "new name", 2);
        assertFalse(snapshot.isCurrent());
        assertFalse(after.complete());
        assertThrows(IllegalStateException.class, after::result);
        assertThrows(IllegalStateException.class, () -> after.advance(1));
        assertEquals(original, contents(snapshot)); // historical values do not mutate
    }

    @Test
    void readsAndRejectedMutationsDoNotInvalidateCapture() {
        var registry = fixture();
        var capture = registry.beginRecordSnapshot();
        registry.get(id(1));
        registry.activeLodestones();
        registry.deathNodes();
        assertFalse(registry.purgeInactiveDeathUnit(id(2)));
        assertTrue(registry.setLodestoneName(id(1), id(901), "unauthorized", 1).isEmpty());
        assertEquals(3, capture.advance(10));
        assertTrue(capture.result().isCurrent());
    }

    @Test
    void mutableCallerPositionCannotBypassRegistryRevisionOrChangeTheIndex() {
        var registry = new NexusSpaceUnitSavedData();
        var position = new BlockPos.MutableBlockPos(10, 64, 0);
        registry.put(new NexusSpaceUnitRecord(id(1), SpaceUnitType.LODESTONE, Level.OVERWORLD,
                position, OWNER, "fixed", SpaceUnitVisibility.PRIVATE, SpaceUnitStatus.ACTIVE,
                Set.of(), Set.of(), SpaceStructureSnapshot.EMPTY, 0, 0));
        var capture = registry.beginRecordSnapshot();
        position.set(90, 64, 0);
        capture.advance(1);
        assertEquals(new BlockPos(10, 64, 0), capture.result().iterator().next().pos());
        assertTrue(registry.getLodestone(Level.OVERWORLD, new BlockPos(10, 64, 0)).isPresent());
        assertTrue(registry.getLodestone(Level.OVERWORLD, position).isEmpty());
        assertTrue(capture.result().isCurrent());
    }

    @Test
    void codecReloadRebuildsCaptureIndexWithoutPersistingCaptureState() {
        var registry = fixture();
        var encoded = NexusSpaceUnitSavedData.CODEC.encodeStart(JsonOps.INSTANCE, registry).getOrThrow();
        var capture = registry.beginRecordSnapshot();
        capture.advance(20);
        assertEquals(encoded, NexusSpaceUnitSavedData.CODEC.encodeStart(JsonOps.INSTANCE, registry).getOrThrow());
        var restored = NexusSpaceUnitSavedData.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
        var reloaded = restored.beginRecordSnapshot();
        while (!reloaded.complete()) reloaded.advance(1);
        assertEquals(Set.copyOf(contents(capture.result())), Set.copyOf(contents(reloaded.result())));
        assertEquals(encoded, NexusSpaceUnitSavedData.CODEC.encodeStart(JsonOps.INSTANCE, restored).getOrThrow());
        restored.setLodestoneVisibility(id(1), OWNER, SpaceUnitVisibility.PUBLIC, 1);
        assertThrows(IllegalStateException.class, reloaded::result);
        assertTrue(capture.result().isCurrent()); // revisions are registry-instance-local
    }

    @Test
    void emptyRegistryAndInvalidBudgetsHaveExplicitResults() {
        var capture = new NexusSpaceUnitSavedData().beginRecordSnapshot();
        assertThrows(IllegalArgumentException.class, () -> capture.advance(0));
        assertThrows(IllegalArgumentException.class, () -> capture.advance(-1));
        assertThrows(IllegalStateException.class, capture::result);
        assertEquals(0, capture.advance(1));
        assertTrue(capture.complete());
        assertEquals(0, capture.result().size());
        assertFalse(capture.result().iterator().hasNext());
    }

    private static NexusSpaceUnitSavedData fixture() {
        var registry = new NexusSpaceUnitSavedData();
        registry.put(record(1, SpaceUnitType.LODESTONE, SpaceUnitStatus.ACTIVE));
        registry.put(record(2, SpaceUnitType.DEATH, SpaceUnitStatus.ACTIVE).withBackpackId(id(20), 0));
        registry.put(record(3, SpaceUnitType.DEATH, SpaceUnitStatus.DISABLED));
        return registry;
    }

    private static List<NexusSpaceUnitRecord> contents(NexusSpaceUnitRecordSnapshot snapshot) {
        List<NexusSpaceUnitRecord> records = new ArrayList<>();
        snapshot.forEach(records::add);
        return records;
    }

    private static NexusSpaceUnitRecord record(int value, SpaceUnitType type, SpaceUnitStatus status) {
        return new NexusSpaceUnitRecord(id(value), type, Level.OVERWORLD, new BlockPos(value, 64, 0),
                OWNER, "node " + value, SpaceUnitVisibility.PRIVATE, status,
                Set.of(), Set.of(), SpaceStructureSnapshot.EMPTY, 0, 0, Optional.empty());
    }

    private static UUID id(int value) {
        return new UUID(0, value);
    }
}
