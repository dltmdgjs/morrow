package com.example.myserver.service.places;

import org.springframework.core.env.Environment;

/** Local development opt-in, never a source approval or a production permission. */
final class OfficialMenuCatalogMode {
    private OfficialMenuCatalogMode() {}

    static boolean strict(OfficialMenuCatalogProperties properties) {
        if (properties == null || properties.isDevelopmentPreviewEnabled()) {
            throw new IllegalArgumentException("개발 메뉴 미리보기는 로컬 실행 조건이 확인된 생성 경로에서만 사용할 수 있습니다.");
        }
        return false;
    }

    static boolean guarded(OfficialMenuCatalogProperties properties, Environment environment) {
        if (properties == null) throw new IllegalArgumentException("공식 메뉴 설정을 확인해 주세요.");
        if (!properties.isDevelopmentPreviewEnabled()) return false;
        String address = environment == null ? null : environment.getProperty("server.address");
        String[] activeProfiles = environment == null ? new String[0] : environment.getActiveProfiles();
        boolean localProfile = activeProfiles.length == 1 && "local-dining".equals(activeProfiles[0]);
        if (!localProfile || !("127.0.0.1".equals(address) || "::1".equals(address))) {
            throw new IllegalArgumentException("개발 메뉴 미리보기는 local-dining 단독 프로필과 127.0.0.1 또는 ::1 서버 주소에서만 사용할 수 있습니다.");
        }
        return true;
    }
}
