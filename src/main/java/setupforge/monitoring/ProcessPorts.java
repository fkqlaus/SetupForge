package setupforge.monitoring;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import setupforge.windows.WindowsCommand;

final class ProcessPorts {
    private ProcessPorts() {
    }

    static Map<Long, String> query(Set<Long> pids) throws IOException, InterruptedException {
        if (pids.isEmpty()) {
            return Map.of();
        }
        ProcessBuilder netstat = new ProcessBuilder(WindowsCommand.systemTool("netstat.exe").toString(), "-ano");
        byte[] output = WindowsCommand.output(netstat, 4, 8 * 1024 * 1024);
        return parse(new String(output, StandardCharsets.US_ASCII), pids);
    }

    static Map<Long, String> parse(String output, Set<Long> pids) {
        Map<Long, Ports> collected = new HashMap<>();
        for (String line : output.lines().toList()) {
            String[] fields = line.strip().split("\\s+");
            if (fields.length < 4) {
                continue;
            }
            // On Windows -ano omits TCP ports bound without listening. Listening rows have a zero remote
            // endpoint, which remains numeric with -n irrespective of the localized state text.
            boolean tcp = fields.length >= 5 && "TCP".equalsIgnoreCase(fields[0])
                    && ("0.0.0.0:0".equals(fields[2]) || "[::]:0".equals(fields[2]))
                    && !"BOUND".equalsIgnoreCase(fields[3]);
            boolean udp = "UDP".equalsIgnoreCase(fields[0]) && "*:*".equals(fields[2]);
            if (!tcp && !udp) {
                continue;
            }
            try {
                long pid = Long.parseLong(fields[fields.length - 1]);
                int colon = fields[1].lastIndexOf(':');
                if (!pids.contains(pid) || colon < 1) {
                    continue;
                }
                int port = Integer.parseInt(fields[1].substring(colon + 1));
                if (port > 0 && port <= 65535) {
                    Ports ports = collected.computeIfAbsent(pid, ignored -> new Ports(new TreeSet<>(), new TreeSet<>()));
                    (tcp ? ports.tcp() : ports.udp()).add(port);
                }
            } catch (NumberFormatException ignored) {
                // Numeric fields are required. Non-data lines are skipped.
            }
        }
        Map<Long, String> result = new HashMap<>();
        pids.forEach(pid -> result.put(pid, collected.getOrDefault(pid, new Ports(Set.of(), Set.of())).text()));
        return result;
    }

    private record Ports(Set<Integer> tcp, Set<Integer> udp) {
        String text() {
            return Stream.concat(tcp.stream().map(port -> "TCP " + port),
                            udp.stream().map(port -> "UDP " + port))
                    .collect(Collectors.joining(", "));
        }
    }
}

