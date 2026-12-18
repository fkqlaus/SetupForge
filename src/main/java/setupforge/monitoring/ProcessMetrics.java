package setupforge.monitoring;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import setupforge.windows.WindowsCommand;

/** Desktop-only sampler. CPU is share of total CPU time, memory is the working set. */
public final class ProcessMetrics {
    public record Sample(Double cpuPercent, Long memoryBytes, String ports) {
        Sample(Double cpuPercent, Long memoryBytes) {
            this(cpuPercent, memoryBytes, null);
        }
    }

    private record Counter(Instant start, long cpuNanos, long timeNanos) {}

    private static final long INTERVAL = Duration.ofSeconds(5).toNanos();
    private static final String QUERY = """
            foreach ($number in $env:SF_MONITOR_PIDS.Split(',')) {
                try {
                    $p = [System.Diagnostics.Process]::GetProcessById([int]$number)
                    [Console]::WriteLine(('{0} {1}' -f $p.Id, $p.WorkingSet64))
                    $p.Dispose()
                } catch {}
            }
            """;

    private final Map<Long, Counter> previous = new HashMap<>();
    private Map<Long, Sample> cached = Map.of();
    private Map<Long, Instant> cachedStarts = Map.of();
    private long lastSample;

    synchronized Map<Long, Sample> sample(Set<Long> pids) {
        return sampleVerified(pids, startsOf(pids));
    }

    public synchronized Map<Long, Sample> sample(Map<Long, Instant> expectedStarts) {
        Map<Long, Instant> actual = startsOf(expectedStarts.keySet());
        actual.entrySet().removeIf(entry -> !entry.getValue().equals(expectedStarts.get(entry.getKey())));
        return sampleVerified(expectedStarts.keySet(), actual);
    }

    private Map<Long, Sample> sampleVerified(Set<Long> pids, Map<Long, Instant> starts) {
        long now = System.nanoTime();
        if (cached.keySet().equals(pids) && cachedStarts.equals(starts) && now - lastSample < INTERVAL) {
            return cached;
        }
        previous.keySet().retainAll(pids);
        Map<Long, Long> memory = workingSets(starts.keySet());
        Map<Long, String> ports = portsOf(starts.keySet());
        Map<Long, Instant> verified = new HashMap<>();
        Map<Long, Sample> result = new HashMap<>();
        for (long pid : pids) {
            Instant start = starts.get(pid);
            ProcessHandle.Info info = ProcessHandle.of(pid).filter(ProcessHandle::isAlive)
                    .map(ProcessHandle::info).orElse(null);
            if (start == null || info == null || info.startInstant().filter(start::equals).isEmpty()) {
                previous.remove(pid);
                result.put(pid, new Sample(null, null, null));
                continue;
            }
            verified.put(pid, start);
            Double percent = null;
            if (info.totalCpuDuration().isPresent()) {
                Counter current = new Counter(start, info.totalCpuDuration().get().toNanos(), System.nanoTime());
                Counter prior = previous.put(pid, current);
                if (prior != null && prior.start().equals(start)) {
                    percent = share(current.cpuNanos() - prior.cpuNanos(), current.timeNanos() - prior.timeNanos(),
                            Runtime.getRuntime().availableProcessors());
                }
            }
            result.put(pid, new Sample(percent, memory.get(pid), ports.get(pid)));
        }
        cachedStarts = Map.copyOf(verified);
        cached = Map.copyOf(result);
        lastSample = now;
        return cached;
    }

    private static Map<Long, Instant> startsOf(Set<Long> pids) {
        Map<Long, Instant> starts = new HashMap<>();
        pids.stream().filter(pid -> pid > 0).forEach(pid -> ProcessHandle.of(pid).filter(ProcessHandle::isAlive)
                .flatMap(process -> process.info().startInstant()).ifPresent(start -> starts.put(pid, start)));
        return starts;
    }

    static Double share(long cpu, long elapsed, int cores) {
        return cpu < 0 || elapsed <= 0 || cores <= 0 ? null : Math.min(100.0, 100.0 * cpu / elapsed / cores);
    }

    private static Map<Long, String> portsOf(Set<Long> ids) {
        try {
            return ProcessPorts.query(ids);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // The socket list may be unavailable under Windows policy.
        }
        return Map.of();
    }

    private static Map<Long, Long> workingSets(Set<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> values = new HashMap<>();
        try {
            String shell = WindowsCommand.systemTool("WindowsPowerShell/v1.0/powershell.exe").toString();
            ProcessBuilder builder = new ProcessBuilder(shell, "-NoLogo", "-NonInteractive", "-NoProfile",
                    "-WindowStyle", "Hidden", "-Command", QUERY);
            builder.environment().put("SF_MONITOR_PIDS", ids.stream().map(String::valueOf)
                    .collect(Collectors.joining(",")));
            String output = new String(WindowsCommand.output(builder, 2, 64 * 1024), StandardCharsets.US_ASCII);
            for (String line : output.lines().toList()) {
                String[] fields = line.trim().split(" ");
                if (fields.length == 2) {
                    values.put(Long.parseLong(fields[0]), Long.parseLong(fields[1]));
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException | NumberFormatException ignored) {
            // Memory may be unavailable under Windows policy.
        }
        return values;
    }
}

