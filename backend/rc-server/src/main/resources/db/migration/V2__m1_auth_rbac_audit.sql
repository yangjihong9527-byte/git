-- Generated from docs/contracts/ddl-m1.md.

CREATE TABLE `user` (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  openid VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '微信 openid，区分大小写，唯一',
  phone VARCHAR(20) DEFAULT NULL COMMENT '手机号，明文存储、展示脱敏；不唯一，一个号可绑多个微信',
  status VARCHAR(16) NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED/DISABLED',
  token_version INT NOT NULL DEFAULT 0 COMMENT '禁用/撤销凭证时 +1，用于即时失效',
  last_login_at DATETIME DEFAULT NULL COMMENT '最后登录时间',
  version INT NOT NULL DEFAULT 0 COMMENT '乐观锁',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_openid (openid),
  KEY idx_phone (phone),
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户';

CREATE TABLE sys_employee (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  username VARCHAR(64) NOT NULL COMMENT '登录账号，唯一',
  password_hash VARCHAR(100) NOT NULL COMMENT 'bcrypt 哈希，cost=12；禁止明文',
  real_name VARCHAR(64) NOT NULL COMMENT '员工姓名',
  phone VARCHAR(32) DEFAULT NULL COMMENT '手机号，展示默认脱敏',
  data_scope VARCHAR(16) NOT NULL DEFAULT 'STORE' COMMENT 'SELF/STORE/CITY/ALL',
  store_id BIGINT DEFAULT NULL COMMENT 'STORE 范围的门店 ID',
  city_code VARCHAR(16) DEFAULT NULL COMMENT 'CITY 范围的城市编码',
  status VARCHAR(16) NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED/DISABLED',
  token_version INT NOT NULL DEFAULT 0 COMMENT '禁用/改角色/改密时 +1',
  must_change_password TINYINT NOT NULL DEFAULT 0 COMMENT '1=下次登录必须改密（D9）',
  last_login_at DATETIME DEFAULT NULL COMMENT '最后登录时间',
  deleted_at DATETIME DEFAULT NULL COMMENT '软删时间；非空即视为已删除',
  version INT NOT NULL DEFAULT 0 COMMENT '乐观锁',
  created_by BIGINT DEFAULT NULL COMMENT '创建人员工 ID',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_username (username),
  KEY idx_store_status (store_id, status),
  KEY idx_city_status (city_code, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='员工';

CREATE TABLE sys_role (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  role_code VARCHAR(32) NOT NULL COMMENT '角色编码，如 STORE_STAFF，唯一',
  role_name VARCHAR(64) NOT NULL COMMENT '角色名称',
  description VARCHAR(255) DEFAULT NULL COMMENT '职责说明',
  built_in TINYINT NOT NULL DEFAULT 0 COMMENT '1=内置角色，不可删除',
  status VARCHAR(16) NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED/DISABLED',
  deleted_at DATETIME DEFAULT NULL COMMENT '软删时间；非空即视为已删除',
  version INT NOT NULL DEFAULT 0 COMMENT '乐观锁',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_role_code (role_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色';

CREATE TABLE sys_permission (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  permission_code VARCHAR(64) NOT NULL COMMENT '<RESOURCE>_<ACTION>，如 ORDER_VIEW，唯一',
  resource VARCHAR(32) NOT NULL COMMENT '资源编码',
  action VARCHAR(16) NOT NULL COMMENT 'VIEW/APPLY/APPROVE/EXECUTE',
  permission_name VARCHAR(64) NOT NULL COMMENT '权限名称',
  description VARCHAR(255) DEFAULT NULL COMMENT '说明',
  status VARCHAR(16) NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED/DISABLED',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_permission_code (permission_code),
  KEY idx_resource_action (resource, action)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='权限';

CREATE TABLE sys_role_permission (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  role_id BIGINT NOT NULL COMMENT '角色 ID',
  permission_id BIGINT NOT NULL COMMENT '权限 ID',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_role_permission (role_id, permission_id),
  KEY idx_permission (permission_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色权限关联';

CREATE TABLE sys_employee_role (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  employee_id BIGINT NOT NULL COMMENT '员工 ID',
  role_id BIGINT NOT NULL COMMENT '角色 ID',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_employee_role (employee_id, role_id),
  KEY idx_role (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='员工角色关联';

CREATE TABLE operation_log (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  trace_id VARCHAR(64) NOT NULL COMMENT '请求 traceId',
  operator_type VARCHAR(16) NOT NULL COMMENT 'USER/STORE/ADMIN/SYSTEM',
  operator_id BIGINT DEFAULT NULL COMMENT '操作人 ID；SYSTEM 为空',
  action_code VARCHAR(64) NOT NULL COMMENT '动作或权限编码',
  resource_type VARCHAR(32) NOT NULL COMMENT '资源类型',
  resource_id BIGINT DEFAULT NULL COMMENT '资源 ID',
  before_json JSON DEFAULT NULL COMMENT '脱敏后的变更前值',
  after_json JSON DEFAULT NULL COMMENT '脱敏后的变更后值',
  reason VARCHAR(200) DEFAULT NULL COMMENT '敏感明文查看或高风险操作原因，≤200 字',
  ip VARCHAR(45) DEFAULT NULL COMMENT '来源 IP，仅取可信代理链',
  user_agent VARCHAR(255) DEFAULT NULL COMMENT '客户端标识',
  result VARCHAR(16) NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS/FAILED',
  error_code VARCHAR(16) DEFAULT NULL COMMENT '失败时的业务错误码',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_operator (operator_type, operator_id, created_at),
  KEY idx_resource (resource_type, resource_id, created_at),
  KEY idx_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='操作审计';
