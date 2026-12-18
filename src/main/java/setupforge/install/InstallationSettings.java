package setupforge.install;

import java.net.URI;
import java.util.Locale;

public final class InstallationSettings {
    public static final String OWNER_PROPERTY = "app.install-owner";

    private InstallationSettings() {}

    public static URI healthUri(String value) {
        if (value.isBlank()) {
            return null;
        }
        URI uri = URI.create(value.strip());
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ((!scheme.equals("http") && !scheme.equals("https")) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("상태 확인 주소는 HTTP 또는 HTTPS 주소여야 합니다.");
        }
        return uri;
    }
}
