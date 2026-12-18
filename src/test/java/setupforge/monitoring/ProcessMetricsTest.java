package setupforge.monitoring;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessMetricsTest {
    @Test
    void reportsShareOfAllCoresWithoutInventingAnInitialValue() {
        assertEquals(25.0, ProcessMetrics.share(200, 200, 4));
        assertEquals(100.0, ProcessMetrics.share(201, 200, 1));
        assertNull(ProcessMetrics.share(-1, 1, 1));
        assertNull(ProcessMetrics.share(0, 0, 1));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void readsWorkingSetFromActualWindowsProcess() {
        long pid = ProcessHandle.current().pid();
        Long bytes = new ProcessMetrics().sample(Set.of(pid)).get(pid).memoryBytes();
        assertTrue(bytes != null && bytes > 0);
    }

    @Test
    void dropsStoppedProcessesAndCachesStableSelection() {
        ProcessMetrics metrics = new ProcessMetrics();
        long pid = ProcessHandle.current().pid();
        Map<Long, ProcessMetrics.Sample> first = metrics.sample(Set.of(pid));
        assertNull(first.get(pid).cpuPercent());
        assertSame(first, metrics.sample(Set.of(pid)));
        assertTrue(metrics.sample(Set.of()).isEmpty());
    }
}
