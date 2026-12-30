package com.andye.warmod.warhead.client;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class DeferredBlastSectionsTest {
    private final DeferredBlastSections<String> queue = new DeferredBlastSections<>();
    private final List<String> sent = new ArrayList<>();

    @Test void holdOnlyOverlappingWritersAndDeduplicate() {
        for (int i = 0; i < 500; i++) queue.mark(3, i);
        queue.mark(4, 0);
        queue.drain(500, 10, Long.MAX_VALUE, k -> k == 3, Long::toString, (k,v) -> sent.add(v));
        assertEquals(List.of("4"), sent);
        assertEquals(1, queue.copies());
        assertEquals(1, queue.size());
        queue.drain(501, 10, Long.MAX_VALUE, k -> false, k -> "final", (k,v) -> sent.add(v));
        assertEquals(List.of("4", "final"), sent);
        assertEquals(0, queue.size());
    }

    @Test void saveOnLastTicketRetryAndReplaceWithLiveState() {
        queue.mark(1, 0);
        queue.beforeUnload(1, k -> "old");
        queue.beforeUnload(1, k -> fail("duplicate snapshot"));
        queue.drain(1, 5, Long.MAX_VALUE, k -> false, k -> null, (k,v) -> {
            assertEquals("old", v);
            return false;
        });
        assertEquals(1, queue.rejections());
        assertEquals(1, queue.size());
        queue.drain(2, 5, Long.MAX_VALUE, k -> false, k -> "changed", (k,v) -> sent.add(v));
        assertEquals(List.of("changed"), sent);
        assertEquals(0, queue.size());
    }

    @Test void newerMarkCannotBeClearedByAnOlderSubmission() {
        queue.mark(2, 0);
        queue.drain(1, 1, Long.MAX_VALUE, k -> false, k -> "first", (k,v) -> {
            queue.mark(k, 1);
            return true;
        });
        assertTrue(queue.contains(2));
        queue.beforeUnload(2, k -> "last");
        queue.drain(2, 5, Long.MAX_VALUE, k -> false, k -> null, (k,v) -> sent.add(v));
        assertEquals(List.of("last"), sent);
    }

    @Test void missingChunksAndOverrunsAreRetriedWithoutBlockingOtherKeys() {
        for (long i = 0; i < 8; i++) queue.mark(i, 0);
        queue.drain(1, 2, 0, k -> false, k -> fail("over budget"), (k,v) -> true);
        queue.drain(1, 2, Long.MAX_VALUE, k -> false, k -> k == 0 ? null : "" + k, (k,v) -> sent.add(v));
        assertEquals(List.of("1", "2"), sent);
        assertTrue(queue.contains(0));
        assertEquals(6, queue.size());
    }
}
