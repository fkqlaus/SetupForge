package setupforge.monitoring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ProcessPortsTest {
    @Test
    void acceptsLocalizedListenersAndDeduplicatesAcrossIpv4AndIpv6() {
        String output = """
                TCP    0.0.0.0:8080   0.0.0.0:0    수신 대기      1024
                TCP    [::]:8080      [::]:0       LISTENING      1024
                TCP    [::]:7641      [::]:0       LISTENING      2048
                TCP    0.0.0.0:9090   0.0.0.0:0    BOUND          1024
                TCP    127.0.0.1:22   127.0.0.1:17 ESTABLISHED    1024
                UDP    [::]:5353      *:*                         1024
                UDP    0.0.0.0:5353   *:*                         1024
                UDP    0.0.0.0:126    *:*                         9999
                """;
        Map<Long, String> expected = ProcessPorts.parse(output, Set.of(1024L, 2048L, 42L));
        assertEquals("TCP 8080, UDP 5353", expected.get(1024L));
        assertEquals("TCP 7641", expected.get(2048L));
        assertEquals("", expected.get(42L));
        assertEquals(Set.of(1024L, 2048L, 42L), expected.keySet());
    }

    @Test
    void rejectsLivePidWithDifferentExpectedStartTime() {
        long pid = ProcessHandle.current().pid();
        ProcessMetrics.Sample sample = new ProcessMetrics().sample(Map.of(pid, Instant.EPOCH)).get(pid);
        assertNull(sample.ports());
        assertNull(sample.memoryBytes());
    }

    @Test
    void samplesRealTcpAndUdpBindingsForLiveProcess() throws Exception {
        long pid = ProcessHandle.current().pid();
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        try (ServerSocket tcp = new ServerSocket(0, 1, loopback);
             DatagramSocket udp = new DatagramSocket(0, loopback)) {
            String ports = new ProcessMetrics().sample(Set.of(pid)).get(pid).ports();
            assertTrue(ports.contains("TCP " + tcp.getLocalPort()), ports);
            assertTrue(ports.contains("UDP " + udp.getLocalPort()), ports);
        }
    }
}

