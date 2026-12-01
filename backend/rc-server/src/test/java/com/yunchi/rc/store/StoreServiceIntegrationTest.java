package com.yunchi.rc.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class StoreServiceIntegrationTest {
    @Autowired
    private StoreService storeService;

    @Test
    void createsReadsUpdatesAndDeletesStores() {
        String storeNo = uniqueStoreNo("CRUD");
        StoreRecord original = store(storeNo, "原始门店", "310000", "ENABLED");

        try {
            storeService.createStores(List.of(original));
            assertThat(storeService.findByStoreNo(storeNo)).isNotNull()
                    .extracting(StoreRecord::name).isEqualTo("原始门店");

            storeService.updateStore(store(storeNo, "更新门店", "320000", "DISABLED"));
            assertThat(storeService.findByStoreNo(storeNo))
                    .extracting(StoreRecord::name, StoreRecord::cityCode, StoreRecord::status)
                    .containsExactly("更新门店", "320000", "DISABLED");

            storeService.deleteStore(storeNo);
            assertThat(storeService.findByStoreNo(storeNo)).isNull();
        } finally {
            storeService.deleteStore(storeNo);
        }
    }

    @Test
    void rollsBackEveryInsertWhenBatchCreationFails() {
        String existingNo = uniqueStoreNo("DUP");
        String firstNo = uniqueStoreNo("ROLLBACK");
        storeService.createStores(List.of(store(existingNo, "已存在", "310000", "ENABLED")));

        try {
            assertThatThrownBy(() -> storeService.createStores(List.of(
                    store(firstNo, "批次首项", "310000", "ENABLED"),
                    store(existingNo, "重复门店", "320000", "ENABLED"))))
                    .isInstanceOf(DataIntegrityViolationException.class);

            assertThat(storeService.findByStoreNo(firstNo)).isNull();
            assertThat(storeService.findByStoreNo(existingNo)).isNotNull();
        } finally {
            storeService.deleteStore(firstNo);
            storeService.deleteStore(existingNo);
        }
    }

    @Test
    void rejectsStaleStoreUpdateWithoutOverwritingNewerData() {
        String storeNo = uniqueStoreNo("VERSION");
        StoreRecord initial = store(storeNo, "初始门店", "310000", "ENABLED", 0);
        storeService.createStores(List.of(initial));

        try {
            assertThat(storeService.updateStore(
                    store(storeNo, "新版本门店", "320000", "ENABLED", 0))).isTrue();
            assertThat(storeService.updateStore(
                    store(storeNo, "过期门店", "330000", "DISABLED", 0))).isFalse();

            StoreRecord latest = storeService.findByStoreNo(storeNo);
            assertThat(latest.name()).isEqualTo("新版本门店");
            assertThat(latest.cityCode()).isEqualTo("320000");
            assertThat(latest.version()).isEqualTo(1);
        } finally {
            storeService.deleteStore(storeNo);
        }
    }

    private static String uniqueStoreNo(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static StoreRecord store(String storeNo, String name, String cityCode, String status) {
        return store(storeNo, name, cityCode, status, 0);
    }

    private static StoreRecord store(String storeNo, String name, String cityCode, String status, int version) {
        return new StoreRecord(null, storeNo, name, cityCode, "集成测试地址", status, version);
    }
}
