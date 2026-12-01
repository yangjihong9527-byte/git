package com.yunchi.rc.store;

import org.apache.ibatis.session.SqlSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class StoreMapperIntegrationTest {

    private static final String QUERY =
            "com.yunchi.rc.store.StoreMapper.findEnabledByCityCode";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SqlSession sqlSession;

    @Test
    void findsOnlyEnabledStoresInTheRequestedCityInIdOrder() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String cityCode = "T5" + suffix;
        String firstStoreNo = "T5-" + suffix + "-A";
        String secondStoreNo = "T5-" + suffix + "-D";

        insertStore(firstStoreNo, "测试门店A", cityCode, "ENABLED");
        insertStore("T5-" + suffix + "-B", "测试门店B", cityCode, "DISABLED");
        insertStore("T5-" + suffix + "-C", "测试门店C", "OTHER-CITY", "ENABLED");
        insertStore(secondStoreNo, "测试门店D", cityCode, "ENABLED");

        List<?> rows = sqlSession.selectList(QUERY, cityCode);

        assertThat(rows).hasSize(2);
        assertThat(rows.stream()
                .map(StoreMapperIntegrationTest::storeNo))
                .containsExactly(firstStoreNo, secondStoreNo);
    }

    private static String storeNo(Object row) {
        try {
            return (String) row.getClass().getMethod("storeNo").invoke(row);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("查询结果缺少 storeNo record 组件", e);
        }
    }

    private void insertStore(String storeNo, String name, String cityCode, String status) {
        jdbcTemplate.update("""
                INSERT INTO store (store_no, name, city_code, address, status)
                VALUES (?, ?, ?, ?, ?)
                """, storeNo, name, cityCode, "测试地址", status);
    }
}
