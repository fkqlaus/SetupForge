package setupforge.builder;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.Properties;

import setupforge.install.InstallationSettings;

record BuildProject(Path jar, String name, String id, String version, String healthUrl,
                    boolean tray, boolean logs, boolean restart, boolean folder,
                    Map<Feature, Choice> features) {
    enum Feature {
        DESKTOP("바탕 화면 바로가기", "바탕 화면에서 프로그램을 열 수 있도록 바로가기를 만듭니다."),
        START_MENU("시작 메뉴에 등록", "Windows 시작 메뉴에서 프로그램을 찾을 수 있도록 등록합니다."),
        AUTOSTART("Windows 로그인 시 자동 시작", "이 Windows 계정에 로그인할 때 프로그램을 실행합니다.");

        final String title;
        final String description;

        Feature(String title, String description) {
            this.title = title;
            this.description = description;
        }
    }

    record Choice(boolean included, boolean selected, String title, String description) {}

    BuildProject {
        features = Map.copyOf(features);
    }

    static Choice defaultChoice(Feature feature) {
        return new Choice(true, feature == Feature.START_MENU, feature.title, feature.description);
    }

    void validate() {
        if (jar == null || !Files.isRegularFile(jar)) {
            throw new IllegalArgumentException("실행할 JAR 파일을 선택하세요.");
        }
        if (!id.matches("[a-z][a-z0-9-]{1,39}")
                || id.matches("con|prn|aux|nul|com[1-9]|lpt[1-9]")) {
            throw new IllegalArgumentException("앱 ID는 영문 소문자로 시작하는 2~40자의 소문자, 숫자, 하이픈이어야 합니다.");
        }
        if (!version.matches("[0-9]{1,5}(\\.[0-9]{1,5}){0,2}")) {
            throw new IllegalArgumentException("버전을 숫자 형식으로 입력하세요. 예) 1.0.0");
        }
        validateText(name, 80, "프로그램 이름", false);
        validateText(healthUrl, 500, "상태 검사 주소", true);
        InstallationSettings.healthUri(healthUrl);
        for (Feature feature : Feature.values()) {
            Choice choice = features.getOrDefault(feature, defaultChoice(feature));
            if (choice.included()) {
                validateText(choice.title(), 80, "옵션 이름", false);
                validateText(choice.description(), 240, "옵션 설명", true);
            }
        }
    }

    private static void validateText(String value, int limit, String field, boolean allowBlank) {
        if ((!allowBlank && value.isBlank()) || value.length() > limit
                || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(field + "을(를) 한 줄 " + limit + "자 이내로 입력하세요.");
        }
    }

    Properties managerSettings() {
        Properties values = new Properties();
        values.setProperty("app.id", id);
        values.setProperty("app.name", name);
        values.setProperty("app.jar", "payload/app.jar");
        values.setProperty("tray.enabled", String.valueOf(tray));
        values.setProperty("tray.logs", String.valueOf(logs));
        values.setProperty("tray.restart", String.valueOf(restart));
        values.setProperty("tray.folder", String.valueOf(folder));
        values.setProperty("health.url", healthUrl);
        return values;
    }

    void save(Path path) throws IOException {
        Properties values = managerSettings();
        values.setProperty("setupforge.format", "1");
        values.setProperty("project.jar", jar == null ? "" : jar.toAbsolutePath().toString());
        values.setProperty("project.version", version);
        for (Feature feature : Feature.values()) {
            Choice choice = features.getOrDefault(feature, defaultChoice(feature));
            String prefix = "feature." + feature.name() + ".";
            values.setProperty(prefix + "included", String.valueOf(choice.included()));
            values.setProperty(prefix + "selected", String.valueOf(choice.selected()));
            values.setProperty(prefix + "title", choice.title());
            values.setProperty(prefix + "description", choice.description());
        }
        try (Writer writer = Files.newBufferedWriter(path)) {
            values.store(writer, "SetupForge");
        }
    }

    static BuildProject load(Path path) throws IOException {
        Properties values = new Properties();
        try (Reader reader = Files.newBufferedReader(path)) {
            values.load(reader);
        }
        if (!"1".equals(values.getProperty("setupforge.format"))) {
            throw new IOException("지원하는 SetupForge 프로젝트 파일이 아닙니다.");
        }
        Map<Feature, Choice> features = new EnumMap<>(Feature.class);
        for (Feature feature : Feature.values()) {
            Choice defaults = defaultChoice(feature);
            String prefix = "feature." + feature.name() + ".";
            features.put(feature, new Choice(
                    flag(values, prefix + "included", defaults.included()),
                    flag(values, prefix + "selected", defaults.selected()),
                    values.getProperty(prefix + "title", defaults.title()),
                    values.getProperty(prefix + "description", defaults.description())));
        }
        String jar = values.getProperty("project.jar", "");
        return new BuildProject(jar.isBlank() ? null : Path.of(jar),
                values.getProperty("app.name", ""), values.getProperty("app.id", ""),
                values.getProperty("project.version", "1.0.0"), values.getProperty("health.url", ""),
                flag(values, "tray.enabled", true), flag(values, "tray.logs", true),
                flag(values, "tray.restart", true), flag(values, "tray.folder", true), features);
    }

    private static boolean flag(Properties values, String key, boolean fallback) {
        return Boolean.parseBoolean(values.getProperty(key, String.valueOf(fallback)));
    }
}