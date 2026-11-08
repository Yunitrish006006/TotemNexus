package dev.totem.nexus.space;

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Server-only saved records, captured without world/chunk access or a final O(n) copy. */
final class NexusSpaceUnitRecordSnapshot implements Iterable<NexusSpaceUnitRecord> {
    static final int PAGE_SIZE = 64;
    private final Page head;
    private final int size;
    private final BooleanSupplier current;

    private NexusSpaceUnitRecordSnapshot(Page head, int size, BooleanSupplier current) {
        this.head = head;
        this.size = size;
        this.current = current;
    }

    int size() {
        return size;
    }

    /** Registry validity only; player permissions, resource and busy-state epochs are separate. */
    boolean isCurrent() {
        return current.getAsBoolean();
    }

    /** Historical contents stay immutable; callers must check isCurrent before publishing a quote. */
    @Override
    public Iterator<NexusSpaceUnitRecord> iterator() {
        return new Iterator<>() {
            private Page page = head;
            private int offset;
            private int remaining = size;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public NexusSpaceUnitRecord next() {
                if (!hasNext()) throw new NoSuchElementException();
                if (offset == PAGE_SIZE) {
                    page = page.next;
                    offset = 0;
                }
                remaining--;
                return page.records[offset++];
            }
        };
    }

    /** Single server-thread owner; discard this capture if it becomes invalid. */
    static final class Capture {
        private final Iterator<NexusSpaceUnitRecord> source;
        private final BooleanSupplier current;
        private Page head;
        private Page tail;
        private int size;
        private boolean finished;
        private NexusSpaceUnitRecordSnapshot result;

        Capture(Iterator<NexusSpaceUnitRecord> source, BooleanSupplier current) {
            this.source = Objects.requireNonNull(source);
            this.current = Objects.requireNonNull(current);
        }

        /** Copies at most recordBudget record references, with bounded page allocation per record. */
        int advance(int recordBudget) {
            if (recordBudget <= 0) throw new IllegalArgumentException("Record budget must be positive");
            requireCurrent();
            if (finished) return 0;
            int used = 0;
            while (used < recordBudget && source.hasNext()) {
                NexusSpaceUnitRecord record = source.next();
                if (size % PAGE_SIZE == 0) {
                    Page next = new Page();
                    if (tail == null) head = next;
                    else tail.next = next;
                    tail = next;
                }
                tail.records[size % PAGE_SIZE] = record;
                size++;
                used++;
            }
            if (!source.hasNext()) {
                finished = true;
                result = new NexusSpaceUnitRecordSnapshot(head, size, current);
            }
            return used;
        }

        boolean complete() {
            return finished && current.getAsBoolean();
        }

        NexusSpaceUnitRecordSnapshot result() {
            requireCurrent();
            if (!finished) throw new IllegalStateException("Record snapshot capture is incomplete");
            return result;
        }

        private void requireCurrent() {
            if (!current.getAsBoolean()) {
                throw new IllegalStateException("Registry changed; restart record snapshot capture");
            }
        }
    }

    /** Mutable only while a capture is in progress; never exposed or appended after publication. */
    private static final class Page {
        private final NexusSpaceUnitRecord[] records = new NexusSpaceUnitRecord[PAGE_SIZE];
        private Page next;
    }
}
