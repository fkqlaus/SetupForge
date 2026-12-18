package setupforge.manager;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import setupforge.monitoring.ProcessMetrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CentralFrameTest {
    @Test
    void installedTableSearchesByNameAndIdAndShowsExternalOwnership() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CentralFrame.AppTableModel model = new CentralFrame.AppTableModel();
            CentralManager.App pulse = app("pulse", "현장 표시", true, true);
            CentralManager.App station = app("station", "운영 도구", false, false);
            List<CentralManager.App> all = List.of(pulse, station);
            model.replace(all, " PULSE ", Map.of(17L, new ProcessMetrics.Sample(2.5, 104857600L, null)));
            assertEquals(1, model.getRowCount());
            assertEquals("현장 표시", model.getValueAt(0, 0));
            assertEquals("실행 중", model.getValueAt(0, 1));
            assertEquals("외부", model.getValueAt(0, 2));
            assertEquals("17", model.getValueAt(0, 3));
            assertEquals("2.5%", model.getValueAt(0, 4));
            assertEquals("100.0 MiB", model.getValueAt(0, 5));

            model.replace(all, "운영", Map.of());
            assertEquals(0, model.indexOf("station"));
            assertEquals("통합", model.getValueAt(0, 2));
            assertEquals("–", model.getValueAt(0, 4));
        });
    }

    @Test
    void separatesHealthFailuresFromLiveProcessAndDistinguishesExternalWithoutPid() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CentralFrame.AppTableModel model = new CentralFrame.AppTableModel();
            CentralManager.App failedHttp = withHealth(app("http", "HTTP 서버", true, false), "응답 오류 · HTTP 503");
            CentralManager.App timeout = withHealth(app("timeout", "응답 없음", true, false), "응답 없음");
            CentralManager.App externalWithoutPid = app("external", "외부 앱", false, true);
            model.replace(List.of(failedHttp, timeout, externalWithoutPid), "", Map.of());
            assertEquals("상태 이상", model.getValueAt(0, 1));
            assertEquals("상태 이상", model.getValueAt(1, 1));
            assertEquals("외부 관리", model.getValueAt(2, 1));
            assertTrue(CentralFrame.hasHealthProblem("응답 오류 · HTTP 503"));
            assertTrue(CentralFrame.hasHealthProblem("응답 없음"));
            assertFalse(CentralFrame.hasHealthProblem("응답 정상 · HTTP 200"));
            assertFalse(CentralFrame.hasHealthProblem("상태 검사 미설정"));
        });
    }

    @Test
    void queuedAppSelectionTakesPrecedenceAndDoesNotFallBackToPreviousApp() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CentralFrame.AppTableModel model = new CentralFrame.AppTableModel();
            CentralManager.App alpha = app("alpha", "A", true, false);
            CentralManager.App beta = app("beta", "B", false, false);
            model.replace(List.of(alpha), "", Map.of());
            assertEquals(-1, model.selectionFor("alpha", "beta"));
            model.replace(List.of(alpha, beta), "", Map.of());
            assertEquals(1, model.selectionFor("alpha", "beta"));
            assertEquals(1, model.selectionFor("beta", null));
        });
    }

    @Test
    void displaysSummarizedPortsAndPreservesTransportInDetails() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CentralFrame.AppTableModel model = new CentralFrame.AppTableModel();
            CentralManager.App running = app("running", "운영 앱", true, false);
            CentralManager.App stopped = app("stopped", "중지된 앱", false, false);
            CentralManager.App external = app("external", "외부 앱", false, true);
            String ports = "TCP 8080, UDP 5353, UDP 8080, TCP 9000";
            Map<Long, ProcessMetrics.Sample> metrics = Map.of(17L, new ProcessMetrics.Sample(null, null, ports));
            model.replace(List.of(running, stopped, external), "", metrics);
            assertEquals("8080 +2", model.getValueAt(0, 6));
            assertEquals(ports, CentralFrame.portDetails(running, metrics));
            assertEquals("–", model.getValueAt(1, 6));
            assertEquals("확인 불가", model.getValueAt(2, 6));
            assertEquals("없음", CentralFrame.portDetails(running,
                    Map.of(17L, new ProcessMetrics.Sample(null, null, ""))));
        });
    }

    @Test
    void metricsRequireKnownStartAndOmitAmbiguousPids() {
        Instant start = Instant.parse("2026-12-18T01:00:00Z");
        CentralManager.App running = withIdentity(app("running", "실행 앱", true, false), 41L, start);
        CentralManager.App competing = withIdentity(app("competing", "다른 앱", true, false), 41L, start.plusSeconds(1));
        CentralManager.App unverified = withIdentity(app("external", "외부 앱", true, true), 51L, null);

        assertEquals(Map.of(41L, start), CentralFrame.expectedStarts(List.of(running, unverified)));
        assertEquals(Map.of(), CentralFrame.expectedStarts(List.of(running, competing, unverified)));
    }

    private static CentralManager.App withIdentity(CentralManager.App app, Long pid, Instant started) {
        return new CentralManager.App(app.id(), app.name(), app.state(), pid, app.health(), app.running(),
                app.external(), app.logsEnabled(), app.restartEnabled(), app.folderEnabled(), app.logDir(), started,
                app.javaVersion());
    }

    @Test
    void removalEligibilityRequiresStoppedAppWithNoExternalManager() {
        assertTrue(CentralFrame.canUninstall(app("stopped", "중지", false, false)));
        assertFalse(CentralFrame.canUninstall(app("running", "실행", true, false)));
        assertFalse(CentralFrame.canUninstall(app("external", "외부", false, true)));
        assertFalse(CentralFrame.canUninstall(null));
    }

    @Test
    void appendingFullScreenLogsPreservesSelectionWhileTailRemainsLive() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextArea area = LogFullScreen.logArea();
            LogFullScreen.updateLog(area, "first");
            assertEquals(5, area.getCaretPosition());
            area.select(0, 5);
            LogFullScreen.updateLog(area, "first\nsecond");
            assertEquals("first", area.getSelectedText());
            assertEquals("first\nsecond", area.getText());
        });
    }

    private static CentralManager.App withHealth(CentralManager.App app, String health) {
        return new CentralManager.App(app.id(), app.name(), app.state(), app.pid(), health, app.running(),
                app.external(), app.logsEnabled(), app.restartEnabled(), app.folderEnabled(), app.logDir(), app.started(),
                app.javaVersion());
    }

    @Test
    void bulkActionsExcludeExternalAppsAndSkipAppsAlreadyInTargetState() {
        CentralManager.App external = app("external", "구형 관리", true, true);
        CentralManager.App stopped = app("stopped", "준비", false, false);
        CentralManager.App running = app("running", "운영", true, false);
        List<CentralManager.App> all = List.of(external, stopped, running);
        assertEquals(List.of(stopped), CentralFrame.bulkTargets(all, true));
        assertEquals(List.of(running), CentralFrame.bulkTargets(all, false));
    }

    private static CentralManager.App app(String id, String name, boolean running, boolean external) {
        return new CentralManager.App(id, name, running ? "실행 중" : "중지됨", running ? 17L : null,
                "검사 안 함", running, external, true, true, true, null, null, "21");
    }
}