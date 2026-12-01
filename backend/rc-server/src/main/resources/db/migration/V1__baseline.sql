-- 云驰租车 V1 基线表（M0-T3）
-- 依据：docs/contracts/ddl-v1-baseline.md（已冻结）与 ADR-0005。
-- 本文件与该契约逐字一致；改结构须新 ADR + 新的 V2__ 迁移，不得修改本文件。

CREATE TABLE store (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  store_no VARCHAR(32) NOT NULL COMMENT '门店编号，对外可引用，唯一',
  name VARCHAR(64) NOT NULL COMMENT '门店名称',
  city_code VARCHAR(16) NOT NULL COMMENT '城市行政区划编码',
  address VARCHAR(255) NOT NULL COMMENT '详细地址',
  lat DECIMAL(10,7) DEFAULT NULL COMMENT '纬度，WGS84',
  lng DECIMAL(10,7) DEFAULT NULL COMMENT '经度，WGS84',
  business_hours JSON DEFAULT NULL COMMENT '营业时间，结构待定（见 D2）',
  status VARCHAR(16) NOT NULL DEFAULT 'DISABLED' COMMENT 'ENABLED/DISABLED，见 D2',
  version INT NOT NULL DEFAULT 0 COMMENT '乐观锁',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_store_no (store_no),
  KEY idx_city_status (city_code, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='门店';

CREATE TABLE sys_config (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  config_key VARCHAR(64) NOT NULL COMMENT '参数键，全大写下划线，如 CANCEL_RULE',
  config_value VARCHAR(1024) NOT NULL COMMENT '参数值；结构复杂时存 JSON 文本',
  value_type VARCHAR(16) NOT NULL DEFAULT 'STRING' COMMENT 'STRING/INT/DECIMAL/BOOL/JSON',
  rule_version INT NOT NULL DEFAULT 1 COMMENT '规则版本，值变更即 +1（见 D4）',
  description VARCHAR(255) DEFAULT NULL COMMENT '含义与取值说明',
  updated_by BIGINT DEFAULT NULL COMMENT '最后修改人；审计以 operation_log 为准（见 D5）',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_config_key (config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统参数';
