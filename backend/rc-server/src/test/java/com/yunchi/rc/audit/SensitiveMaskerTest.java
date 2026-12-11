package com.yunchi.rc.audit;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SensitiveMaskerTest {
    private final SensitiveMasker masker = new SensitiveMasker();

    @Test
    void masksPhoneIdentityLicenseAndNameInAuditFields() {
        var masked = masker.auditFields(Map.of(
                "phone", "13800138000",
                "idCardNo", "110101199001011234",
                "drivingLicenseNo", "DL123456789012",
                "realName", "张三"));

        assertThat(masked)
                .containsEntry("phone", "138****8000")
                .containsEntry("idCardNo", "110***********1234")
                .containsEntry("drivingLicenseNo", "DL1*******9012")
                .containsEntry("realName", "张*");
    }

    @Test
    void removesCredentialsRecursivelyButKeepsSafeBooleanFlag() {
        var masked = masker.auditFields(Map.of(
                "mustChangePassword", true,
                "profile", Map.of(
                        "sessionKey", "session-secret",
                        "accessToken", "token-secret",
                        "name", "李四")));

        assertThat(masked).containsEntry("mustChangePassword", true);
        assertThat(masked).containsEntry("profile", Map.of("name", "李*"));
    }

    @Test
    void masksCollectionFieldsWithoutMaskingBusinessNames() {
        var masked = masker.auditFields(Map.of(
                "phones", List.of("13800138000", "13900139000"),
                "names", List.of("张三", "李四"),
                "phoneList", List.of("13700137000"),
                "idCardNos", List.of("110101199001011234"),
                "realNames", List.of("王五"),
                "contactPhone", "13800138001",
                "mobileList", List.of("13500135000"),
                "roleName", "自定义审核员",
                "passengers", List.of(Map.of(
                        "name", "赵六",
                        "phone", "13600136000",
                        "idCardNo", "110101199001011234")),
                "tokens", List.of("secret-token")));

        assertThat(masked.get("phones")).isEqualTo(List.of("138****8000", "139****9000"));
        assertThat(masked.get("names")).isEqualTo(List.of("张*", "李*"));
        assertThat(masked.get("phoneList")).isEqualTo(List.of("137****7000"));
        assertThat(masked.get("idCardNos")).isEqualTo(List.of("110***********1234"));
        assertThat(masked.get("realNames")).isEqualTo(List.of("王*"));
        assertThat(masked.get("contactPhone")).isEqualTo("138****8001");
        assertThat(masked.get("mobileList")).isEqualTo(List.of("135****5000"));
        assertThat(masked).containsEntry("roleName", "自定义审核员");
        assertThat(masked.get("passengers")).isEqualTo(List.of(Map.of(
                "name", "赵*",
                "phone", "136****6000",
                "idCardNo", "110***********1234")));
        assertThat(masked).doesNotContainKey("tokens");
    }
}
